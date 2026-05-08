package org.chessnok.core

import org.chessnok.http.HttpClient
import org.chessnok.model.ByteRange
import org.chessnok.storage.ChunkFileSink
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

class ChunkDownloader(
    private val http: HttpClient,
    private val sink: ChunkFileSink,
    private val retry: RetryPolicy = RetryPolicy(),
    private val perAttemptTimeout: Duration = DEFAULT_PER_ATTEMPT_TIMEOUT,
    private val listener: DownloadListener = DownloadListener.NOOP,
    private val onProgressDelta: (Long) -> Unit = {},
) {
    init {
        require(!perAttemptTimeout.isNegative()) {
            "perAttemptTimeout must not be negative: $perAttemptTimeout"
        }
    }

    suspend fun download(
        url: String,
        range: ByteRange,
    ) {
        require(range.length <= Int.MAX_VALUE) {
            "chunk too large to buffer in a single ByteArray: ${range.length}"
        }
        listener.onChunkStart(range)
        retry.execute(
            onAttemptFailed = { attempt, error -> listener.onChunkAttemptFailed(range, attempt, error) },
        ) {
            val target = ByteArray(range.length.toInt())
            var pos = 0
            http.getRange(url, range, perAttemptTimeout).collect { chunk ->
                if (pos + chunk.size > target.size) {
                    throw IOException("Server returned more than ${range.length} bytes for $range")
                }
                chunk.copyInto(target, pos)
                pos += chunk.size
            }
            if (pos != target.size) {
                throw IOException("Premature EOF for $range: read $pos/${target.size}")
            }
            sink.writeAt(range.start, target)
        }
        onProgressDelta(range.length)
        listener.onChunkDone(range)
    }

    companion object {
        val DEFAULT_PER_ATTEMPT_TIMEOUT: Duration = 2.minutes
    }
}
