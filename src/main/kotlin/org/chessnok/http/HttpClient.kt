package org.chessnok.http

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.chessnok.model.ByteRange
import org.chessnok.model.FileMetadata
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration

interface HttpClient {
    suspend fun head(url: String): FileMetadata

    /**
     * Streams the byte range from [url] as a [Flow]. Coroutine cancellation of
     * the collector closes the underlying socket via [Call.cancel], so
     * sibling-driven cancels and SIGINT both unblock the in-flight read
     * within milliseconds — there is no need to wait for [timeout] to fire.
     *
     * If [timeout] is positive and finite, OkHttp's per-call timeout still
     * applies as an upper bound for stalled servers when no parent cancel is
     * pending.
     */
    fun getRange(
        url: String,
        range: ByteRange,
        timeout: Duration = Duration.ZERO,
    ): Flow<ByteArray>
}

class OkHttpHttpClient(
    private val client: OkHttpClient = defaultClient(),
) : HttpClient,
    AutoCloseable {
    override suspend fun head(url: String): FileMetadata {
        val request =
            Request
                .Builder()
                .url(url)
                .head()
                .build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        response.use { resp ->
                            try {
                                if (!resp.isSuccessful) throw IOException("HEAD failed: ${resp.code}")
                                val length =
                                    resp.header("Content-Length")?.toLongOrNull()
                                        ?: throw IOException("Missing Content-Length")
                                val accepts = resp.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true
                                cont.resume(FileMetadata(length, accepts))
                            } catch (e: Throwable) {
                                if (cont.isActive) cont.resumeWithException(e)
                            }
                        }
                    }

                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                },
            )
        }
    }

    override fun getRange(
        url: String,
        range: ByteRange,
        timeout: Duration,
    ): Flow<ByteArray> {
        require(!timeout.isNegative()) { "timeout must not be negative: $timeout" }
        return channelFlow {
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("Range", range.header)
                    .get()
                    .build()
            val call = client.newCall(request)
            if (timeout.isPositive() && timeout.isFinite()) {
                call.timeout().timeout(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
            }

            val watchdog =
                launch {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
            try {
                streamBody(call, range)
            } finally {
                watchdog.cancel()
            }
        }.flowOn(Dispatchers.IO)
    }

    private suspend fun ProducerScope<ByteArray>.streamBody(
        call: Call,
        range: ByteRange,
    ) {
        val response = awaitResponse(call)
        response.use { resp ->
            validate206(resp, range)
            val stream = resp.body.byteStream()
            val buf = ByteArray(BODY_BUFFER_SIZE)
            while (true) {
                val n =
                    try {
                        stream.read(buf)
                    } catch (e: IOException) {
                        currentCoroutineContext().ensureActive()
                        throw e
                    }
                if (n < 0) break
                send(buf.copyOf(n))
            }
        }
    }

    private suspend fun awaitResponse(call: Call): Response =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        cont.resume(response) { _, r, _ -> r.close() }
                    }

                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                },
            )
        }

    private fun validate206(
        resp: Response,
        range: ByteRange,
    ) {
        if (resp.code != HTTP_PARTIAL_CONTENT) {
            throw IOException("Range GET failed: ${resp.code} (expected $HTTP_PARTIAL_CONTENT)")
        }
        val contentRange =
            resp.header("Content-Range")
                ?: throw IOException("Missing Content-Range header on 206 response")
        val match =
            CONTENT_RANGE_REGEX.matchEntire(contentRange.trim())
                ?: throw IOException("Malformed Content-Range header: \"$contentRange\"")
        val gotStart = match.groupValues[1].toLong()
        val gotEnd = match.groupValues[2].toLong()
        if (gotStart != range.start || gotEnd != range.endInclusive) {
            throw IOException(
                "Content-Range mismatch: requested ${range.start}-${range.endInclusive}, got $gotStart-$gotEnd",
            )
        }
    }

    /**
     * Releases threads held by OkHttp's dispatcher and connection pool.
     */
    override fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        client.cache?.close()
    }

    companion object {
        private const val HTTP_PARTIAL_CONTENT: Int = 206
        private const val BODY_BUFFER_SIZE: Int = 64 * 1024
        private val DEFAULT_CONNECT_TIMEOUT: java.time.Duration = java.time.Duration.ofSeconds(10)
        private val DEFAULT_READ_TIMEOUT: java.time.Duration = java.time.Duration.ofSeconds(60)
        private val CONTENT_RANGE_REGEX = Regex("""bytes\s+(\d+)-(\d+)/(?:\d+|\*)""")

        fun defaultClient(): OkHttpClient =
            OkHttpClient
                .Builder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .readTimeout(DEFAULT_READ_TIMEOUT)
                .build()
    }
}
