package org.chessnok.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.chessnok.http.HttpClient
import org.chessnok.http.OkHttpHttpClient
import org.chessnok.model.ByteRange
import org.chessnok.model.DownloadTask
import org.chessnok.storage.ChunkFileSink
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

class Downloader(
    private val http: HttpClient = OkHttpHttpClient(),
    private val retry: RetryPolicy = RetryPolicy(),
    private val perAttemptTimeout: Duration = ChunkDownloader.DEFAULT_PER_ATTEMPT_TIMEOUT,
    private val listener: DownloadListener = DownloadListener.NOOP,
) {
    suspend fun download(task: DownloadTask) {
        val startMs = System.currentTimeMillis()
        try {
            coroutineScope {
                listener.onHeadStart(task.url)
                val meta = http.head(task.url)
                listener.onHeadDone(meta)
                require(meta.acceptsRanges) { "Server does not advertise Accept-Ranges: bytes" }
                val plan =
                    DownloadPlanner.plan(
                        contentLength = meta.contentLength,
                        requestedWorkers = task.parallelism,
                        requestedChunkSize = task.chunkSize,
                    )
                val ranges = ChunkSplitter.split(meta.contentLength, plan.chunkSize)
                val workerCount = minOf(plan.workers, ranges.size).coerceAtLeast(1)
                listener.onStart(meta.contentLength, workerCount, ranges.size)

                val downloaded = AtomicLong(0)
                val ticker =
                    launch {
                        while (coroutineContext.isActive) {
                            listener.onProgress(downloaded.get(), meta.contentLength)
                            delay(PROGRESS_TICK_MS.milliseconds)
                        }
                    }

                try {
                    ChunkFileSink(task.destination, meta.contentLength).use { sink ->
                        val chunkDownloader =
                            ChunkDownloader(
                                http = http,
                                sink = sink,
                                retry = retry,
                                perAttemptTimeout = perAttemptTimeout,
                                listener = listener,
                                onProgressDelta = { delta -> downloaded.addAndGet(delta) },
                            )

                        val queue = Channel<ByteRange>(Channel.UNLIMITED)
                        ranges.forEach { check(queue.trySend(it).isSuccess) { "queue rejected $it" } }
                        queue.close()

                        (1..workerCount)
                            .map {
                                async(Dispatchers.IO) {
                                    for (range in queue) {
                                        chunkDownloader.download(task.url, range)
                                    }
                                }
                            }.awaitAll()
                    }
                } finally {
                    ticker.cancel()
                }

                val finalDownloaded = downloaded.get()
                listener.onProgress(finalDownloaded, meta.contentLength)
                listener.onFinish(finalDownloaded, System.currentTimeMillis() - startMs)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            listener.onFailure(e, System.currentTimeMillis() - startMs)
            throw e
        }
    }

    companion object {
        private const val PROGRESS_TICK_MS = 100L
    }
}
