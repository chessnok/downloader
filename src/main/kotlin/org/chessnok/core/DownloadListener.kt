package org.chessnok.core

import org.chessnok.model.ByteRange
import org.chessnok.model.FileMetadata

/**
 * Receives lifecycle and progress events from a [Downloader] run.
 *
 * All callbacks have empty default implementations, so consumers only override
 * what they care about. Implementations must be thread-safe — chunk events are
 * fired from worker coroutines on `Dispatchers.IO`, while progress ticks are
 * fired from a separate ticker coroutine.
 */
interface DownloadListener {
    fun onHeadStart(url: String) {}

    fun onHeadDone(meta: FileMetadata) {}

    fun onStart(
        totalBytes: Long,
        parallelism: Int,
        chunks: Int,
    ) {}

    fun onChunkStart(range: ByteRange) {}

    fun onChunkAttemptFailed(
        range: ByteRange,
        attempt: Int,
        error: Throwable,
    ) {}

    fun onChunkDone(range: ByteRange) {}

    fun onProgress(
        downloadedBytes: Long,
        totalBytes: Long,
    ) {}

    fun onFinish(
        downloadedBytes: Long,
        elapsedMs: Long,
    ) {}

    fun onFailure(
        error: Throwable,
        elapsedMs: Long,
    ) {}

    companion object {
        val NOOP: DownloadListener = object : DownloadListener {}
    }
}
