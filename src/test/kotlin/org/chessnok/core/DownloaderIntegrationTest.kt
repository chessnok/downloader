package org.chessnok.core

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.chessnok.http.OkHttpHttpClient
import org.chessnok.model.DownloadTask
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import kotlin.system.measureTimeMillis
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class DownloaderIntegrationTest {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    @TempDir
    lateinit var tmp: Path

    @Test
    fun `parallel chunked download reproduces source bytes`() =
        runBlocking {
            val payload = Random(42).nextBytes(1024 * 1024 + 137)
            enqueueRangeServer(payload)

            val dest = tmp.resolve("out.bin")
            val task =
                DownloadTask(
                    url = server.url("/file.bin").toString(),
                    destination = dest,
                    parallelism = 4,
                    chunkSize = 64 * 1024,
                )

            Downloader(http = OkHttpHttpClient()).download(task)

            assertContentEquals(payload, Files.readAllBytes(dest))
        }

    @Test
    fun `single-chunk download works`() =
        runBlocking {
            val payload = Random(7).nextBytes(500)
            enqueueRangeServer(payload)

            val dest = tmp.resolve("small.bin")
            val task =
                DownloadTask(
                    url = server.url("/small.bin").toString(),
                    destination = dest,
                    parallelism = 2,
                    chunkSize = 4096,
                )

            Downloader(http = OkHttpHttpClient()).download(task)

            assertContentEquals(payload, Files.readAllBytes(dest))
        }

    @Test
    fun `per-attempt timeout interrupts a stuck blocking call`() =
        runBlocking {
            val payload = ByteArray(1024)
            server.dispatcher =
                object : mockwebserver3.Dispatcher() {
                    override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse =
                        if (request.method == "HEAD") {
                            MockResponse
                                .Builder()
                                .code(200)
                                .addHeader("Accept-Ranges", "bytes")
                                .addHeader("Content-Length", payload.size.toString())
                                .build()
                        } else {
                            MockResponse
                                .Builder()
                                .code(206)
                                .addHeader("Content-Range", "bytes 0-${payload.size - 1}/${payload.size}")
                                .body(Buffer().write(payload))
                                .bodyDelay(5, TimeUnit.SECONDS)
                                .build()
                        }
                }

            val task =
                DownloadTask(
                    url = server.url("/slow.bin").toString(),
                    destination = tmp.resolve("slow.bin"),
                    parallelism = 1,
                    chunkSize = 1024,
                )
            val downloader =
                Downloader(
                    http = OkHttpHttpClient(),
                    retry = RetryPolicy(maxAttempts = 1, initialBackoffMs = 0),
                    perAttemptTimeout = 300.milliseconds,
                )

            val elapsed =
                measureTimeMillis {
                    assertFailsWith<IOException> {
                        downloader.download(task)
                    }
                }

            assertTrue(
                elapsed < 2000,
                "Expected fast call timeout (~300ms), but took $elapsed ms — OkHttp call timeout not firing",
            )
        }

    @Test
    fun `slow chunk does not serialize the queue`() =
        runBlocking {
            // 4 chunks. The middle chunk is delayed 600ms. With parallelism=4 and
            // a Channel-based queue, fast workers drain the other three chunks
            // while one is stuck on the slow one. Total time should be near the
            // slow chunk's delay, not 4x of it.
            val chunkSize = 1024
            val numChunks = 4
            val payload = Random(11).nextBytes(chunkSize * numChunks)
            val slowOffset = chunkSize * 1 // second chunk

            server.dispatcher =
                object : mockwebserver3.Dispatcher() {
                    override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                        if (request.method == "HEAD") {
                            return MockResponse
                                .Builder()
                                .code(200)
                                .addHeader("Accept-Ranges", "bytes")
                                .addHeader("Content-Length", payload.size.toString())
                                .build()
                        }
                        val rangeHeader = request.headers["Range"]!!
                        val match = Regex("bytes=(\\d+)-(\\d+)").matchEntire(rangeHeader)!!
                        val start = match.groupValues[1].toInt()
                        val end = match.groupValues[2].toInt()
                        val builder =
                            MockResponse
                                .Builder()
                                .code(206)
                                .addHeader("Content-Range", "bytes $start-$end/${payload.size}")
                                .body(Buffer().write(payload.copyOfRange(start, end + 1)))
                        if (start == slowOffset) {
                            builder.bodyDelay(600, TimeUnit.MILLISECONDS)
                        }
                        return builder.build()
                    }
                }

            val task =
                DownloadTask(
                    url = server.url("/file.bin").toString(),
                    destination = tmp.resolve("out.bin"),
                    parallelism = numChunks,
                    chunkSize = chunkSize.toLong(),
                )

            val elapsed =
                measureTimeMillis {
                    Downloader(http = OkHttpHttpClient()).download(task)
                }

            assertContentEquals(payload, Files.readAllBytes(tmp.resolve("out.bin")))
            // Sequential would be > 4 × 600ms = 2400ms. Parallel + work-stealing
            // should be ≈ 600ms + overhead. 1500ms is a generous ceiling.
            assertTrue(
                elapsed < 1500,
                "Slow chunk serialized the queue: total $elapsed ms",
            )
        }

    @Test
    fun `sibling workers cancel in-flight on first failure`() =
        runBlocking {
            // 4 workers. The chunk at offset 0 returns HTTP 500 (retries exhaust within
            // a few ms with maxAttempts=2 + zero backoff). The other three chunks have
            // a 5s body delay. Without cooperative cancellation, sibling workers stay
            // blocked in SocketInputStream.read() until perAttemptTimeout (default 2 min)
            // — so a green test here proves Call.cancel() is unblocking the read in-flight.
            val chunkSize = 1024
            val numChunks = 4
            val payload = Random(99).nextBytes(chunkSize * numChunks)

            server.dispatcher =
                object : mockwebserver3.Dispatcher() {
                    override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                        if (request.method == "HEAD") {
                            return MockResponse
                                .Builder()
                                .code(200)
                                .addHeader("Accept-Ranges", "bytes")
                                .addHeader("Content-Length", payload.size.toString())
                                .build()
                        }
                        val rangeHeader = request.headers["Range"]!!
                        val match = Regex("bytes=(\\d+)-(\\d+)").matchEntire(rangeHeader)!!
                        val start = match.groupValues[1].toInt()
                        val end = match.groupValues[2].toInt()
                        if (start == 0) {
                            return MockResponse.Builder().code(500).build()
                        }
                        return MockResponse
                            .Builder()
                            .code(206)
                            .addHeader("Content-Range", "bytes $start-$end/${payload.size}")
                            .body(Buffer().write(payload.copyOfRange(start, end + 1)))
                            .bodyDelay(5, TimeUnit.SECONDS)
                            .build()
                    }
                }

            val failureCount = AtomicInteger(0)
            val failureError = AtomicReference<Throwable?>(null)
            val listener =
                object : DownloadListener {
                    override fun onFailure(
                        error: Throwable,
                        elapsedMs: Long,
                    ) {
                        failureCount.incrementAndGet()
                        failureError.set(error)
                    }
                }

            val downloader =
                Downloader(
                    http = OkHttpHttpClient(),
                    retry = RetryPolicy(maxAttempts = 2, initialBackoffMs = 0),
                    listener = listener,
                )
            val task =
                DownloadTask(
                    url = server.url("/f.bin").toString(),
                    destination = tmp.resolve("f.bin"),
                    parallelism = numChunks,
                    chunkSize = chunkSize.toLong(),
                )

            val elapsed =
                measureTimeMillis {
                    assertFailsWith<IOException> {
                        downloader.download(task)
                    }
                }

            assertTrue(
                elapsed < 1500,
                "Sibling workers blocked on slow body instead of cancelling in-flight: total $elapsed ms",
            )
            assertEquals(1, failureCount.get(), "onFailure should fire exactly once")
            val recorded = failureError.get()
            assertTrue(
                recorded is IOException,
                "Expected onFailure to receive the chunk-0 IOException, got ${recorded?.javaClass?.simpleName}: ${recorded?.message}",
            )
        }

    private fun enqueueRangeServer(payload: ByteArray) {
        server.dispatcher =
            object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): MockResponse {
                    if (request.method == "HEAD") {
                        return MockResponse
                            .Builder()
                            .code(200)
                            .addHeader("Accept-Ranges", "bytes")
                            .addHeader("Content-Length", payload.size.toString())
                            .build()
                    }
                    val rangeHeader =
                        request.headers["Range"] ?: return MockResponse
                            .Builder()
                            .code(200)
                            .body(Buffer().write(payload))
                            .build()
                    val match =
                        Regex("bytes=(\\d+)-(\\d+)").matchEntire(rangeHeader)
                            ?: return MockResponse.Builder().code(416).build()
                    val start = match.groupValues[1].toInt()
                    val end = match.groupValues[2].toInt()
                    val slice = payload.copyOfRange(start, end + 1)
                    return MockResponse
                        .Builder()
                        .code(206)
                        .addHeader("Content-Range", "bytes $start-$end/${payload.size}")
                        .body(Buffer().write(slice))
                        .build()
                }
            }
    }
}
