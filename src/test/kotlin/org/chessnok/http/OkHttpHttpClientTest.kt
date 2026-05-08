package org.chessnok.http

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.fold
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.chessnok.model.ByteRange
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class OkHttpHttpClientTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpHttpClient()

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    @Test
    fun `head returns metadata when server advertises ranges`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(200)
                    .addHeader("Accept-Ranges", "bytes")
                    .addHeader("Content-Length", "12345")
                    .build(),
            )

            val meta = client.head(server.url("/f").toString())

            assertEquals(12345L, meta.contentLength)
            assertTrue(meta.acceptsRanges)
        }

    @Test
    fun `head reports acceptsRanges=false when header missing`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(200)
                    .addHeader("Content-Length", "10")
                    .build(),
            )

            val meta = client.head(server.url("/f").toString())

            assertEquals(10L, meta.contentLength)
            assertEquals(false, meta.acceptsRanges)
        }

    @Test
    fun `head throws when Content-Length is not numeric`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(200)
                    .addHeader("Content-Length", "not-a-number")
                    .build(),
            )

            assertFailsWith<IOException> {
                client.head(server.url("/f").toString())
            }
            Unit
        }

    @Test
    fun `getRange returns body bytes on 206 Partial Content`() =
        runBlocking {
            val payload = byteArrayOf(1, 2, 3, 4, 5)
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(206)
                    .addHeader("Content-Range", "bytes 0-4/5")
                    .body(Buffer().write(payload))
                    .build(),
            )

            val bytes = client.getRange(server.url("/f").toString(), ByteRange(0, 4)).accumulate()

            assertContentEquals(payload, bytes)
        }

    @Test
    fun `getRange rejects 200 OK because server ignored Range header`() =
        runBlocking {
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(200)
                    .body(Buffer().write(ByteArray(1024)))
                    .build(),
            )

            assertFailsWith<IOException> {
                client.getRange(server.url("/f").toString(), ByteRange(0, 99)).accumulate()
            }
            Unit
        }

    @Test
    fun `getRange throws on error status`() =
        runBlocking {
            server.enqueue(MockResponse.Builder().code(416).build())

            assertFailsWith<IOException> {
                client.getRange(server.url("/f").toString(), ByteRange(0, 99)).accumulate()
            }
            Unit
        }

    @Test
    fun `getRange flow cancels in-flight when collector cancels`() =
        runBlocking {
            val payload = ByteArray(1024)
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(206)
                    .addHeader("Content-Range", "bytes 0-${payload.size - 1}/${payload.size}")
                    .body(Buffer().write(payload))
                    .bodyDelay(5, TimeUnit.SECONDS)
                    .build(),
            )

            val elapsed =
                measureTimeMillis {
                    val deferred =
                        async {
                            client
                                .getRange(server.url("/slow").toString(), ByteRange(0, payload.size - 1L))
                                .accumulate()
                        }
                    delay(50.milliseconds)
                    deferred.cancel(CancellationException("test"))
                    assertFailsWith<CancellationException> { deferred.await() }
                }

            assertTrue(
                elapsed < 1500,
                "Cancellation did not unblock the in-flight read within 1500 ms: took $elapsed ms",
            )
        }

    private suspend fun Flow<ByteArray>.accumulate(): ByteArray = fold(ByteArray(0)) { acc, chunk -> acc + chunk }
}
