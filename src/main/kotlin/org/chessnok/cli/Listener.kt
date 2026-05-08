package org.chessnok.cli

import org.chessnok.core.DownloadListener
import org.chessnok.model.ByteRange
import org.chessnok.model.FileMetadata
import java.io.PrintStream
import java.util.concurrent.atomic.AtomicLong

/**
 * Renders curl-style progress to a [PrintStream] (stderr by default).
 *
 * Layout during download:
 * ```
 *   42%  128 KiB / 256 KiB  [============>             ]   1.2 MB/s   ETA 00:01
 * ```
 *
 * On completion:
 * ```
 * Downloaded 256 KiB in 0.12s — avg 2.1 MB/s, 4 chunks via 4 workers
 * ```
 *
 * If [verbose] is true, structured events (HEAD, retry attempts, chunk start/done)
 * are also emitted on their own lines, prefixed with `>` `<` `!`.
 *
 * Thread-safe: a monitor guards rendering; the per-event state is atomic.
 */
class Listener(
    private val out: PrintStream = System.err,
    private val verbose: Boolean = false,
    private val barWidth: Int = DEFAULT_BAR_WIDTH,
) : DownloadListener {
    private val startNanos = AtomicLong(0)
    private val totalBytes = AtomicLong(0)
    private val parallelism = AtomicLong(0)
    private val chunks = AtomicLong(0)
    private val renderLock = Any()

    override fun onHeadStart(url: String) {
        if (verbose) emit("> HEAD $url")
    }

    override fun onHeadDone(meta: FileMetadata) {
        if (verbose) {
            emit("< HEAD ${humanBytes(meta.contentLength)}, ranges=${meta.acceptsRanges}")
        }
    }

    override fun onStart(
        totalBytes: Long,
        parallelism: Int,
        chunks: Int,
    ) {
        startNanos.set(System.nanoTime())
        this.totalBytes.set(totalBytes)
        this.parallelism.set(parallelism.toLong())
        this.chunks.set(chunks.toLong())
        if (verbose) {
            emit("> downloading ${humanBytes(totalBytes)} in $chunks chunks via $parallelism workers")
        }
    }

    override fun onChunkStart(range: ByteRange) {
        if (verbose) emit("> chunk [${range.start}-${range.endInclusive}] start")
    }

    override fun onChunkAttemptFailed(
        range: ByteRange,
        attempt: Int,
        error: Throwable,
    ) {
        if (verbose) {
            emit("! chunk [${range.start}-${range.endInclusive}] attempt $attempt failed: ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    override fun onChunkDone(range: ByteRange) {
        if (verbose) emit("< chunk [${range.start}-${range.endInclusive}] done")
    }

    override fun onProgress(
        downloadedBytes: Long,
        totalBytes: Long,
    ) {
        if (totalBytes <= 0) return
        renderProgressLine(downloadedBytes, totalBytes)
    }

    override fun onFinish(
        downloadedBytes: Long,
        elapsedMs: Long,
    ) {
        synchronized(renderLock) {
            out.print("\r" + " ".repeat(MAX_LINE_WIDTH) + "\r")
            val avg = if (elapsedMs > 0) downloadedBytes * 1000.0 / elapsedMs else 0.0
            out.println(
                "Downloaded ${humanBytes(downloadedBytes)} in ${formatSeconds(elapsedMs)}" +
                    " — avg ${humanRate(avg)}, ${chunks.get()} chunks via ${parallelism.get()} workers",
            )
            out.flush()
        }
    }

    override fun onFailure(
        error: Throwable,
        elapsedMs: Long,
    ) {
        synchronized(renderLock) {
            out.print("\r" + " ".repeat(MAX_LINE_WIDTH) + "\r")
            out.println("Download failed after ${formatSeconds(elapsedMs)}: ${friendlyError(error)}")
            out.flush()
        }
    }

    private fun renderProgressLine(
        downloaded: Long,
        total: Long,
    ) {
        val percent = (downloaded * 100.0 / total).coerceIn(0.0, 100.0)
        val elapsedNanos = (System.nanoTime() - startNanos.get()).coerceAtLeast(1L)
        val rateBps = downloaded * 1_000_000_000.0 / elapsedNanos
        val remainingBytes = (total - downloaded).coerceAtLeast(0L)
        val etaSec: Long = if (rateBps > 0) (remainingBytes / rateBps).toLong() else -1L
        val bar = renderBar(percent, barWidth)
        val line =
            "%5.1f%%  %s / %s  %s  %s  ETA %s".format(
                percent,
                humanBytes(downloaded),
                humanBytes(total),
                bar,
                humanRate(rateBps),
                if (etaSec >= 0) formatMmSs(etaSec) else "--:--",
            )
        synchronized(renderLock) {
            val padded = line.padEnd(MAX_LINE_WIDTH).take(MAX_LINE_WIDTH)
            out.print("\r$padded")
            out.flush()
        }
    }

    private fun emit(line: String) {
        synchronized(renderLock) {
            out.print("\r" + " ".repeat(MAX_LINE_WIDTH) + "\r")
            out.println(line)
            out.flush()
        }
    }

    companion object {
        private const val DEFAULT_BAR_WIDTH = 24
        private const val MAX_LINE_WIDTH = 100

        internal fun renderBar(
            percent: Double,
            width: Int,
        ): String {
            val filled = (percent / 100.0 * width).toInt().coerceIn(0, width)
            val sb = StringBuilder(width + 2)
            sb.append('[')
            repeat(filled) { sb.append('=') }
            if (filled in 1 until width) sb[sb.length - 1] = '>'
            repeat(width - filled) { sb.append(' ') }
            sb.append(']')
            return sb.toString()
        }

        internal fun humanBytes(bytes: Long): String =
            when {
                bytes < 1024L -> "$bytes B"
                bytes < 1024L * 1024 -> "%.1f KiB".format(bytes / 1024.0)
                bytes < 1024L * 1024 * 1024 -> "%.1f MiB".format(bytes / 1024.0 / 1024.0)
                else -> "%.2f GiB".format(bytes / 1024.0 / 1024.0 / 1024.0)
            }

        internal fun humanRate(bytesPerSec: Double): String =
            when {
                bytesPerSec < 1024.0 -> "%.0f B/s".format(bytesPerSec)
                bytesPerSec < 1024.0 * 1024 -> "%.1f KiB/s".format(bytesPerSec / 1024.0)
                bytesPerSec < 1024.0 * 1024 * 1024 -> "%.1f MiB/s".format(bytesPerSec / 1024.0 / 1024.0)
                else -> "%.2f GiB/s".format(bytesPerSec / 1024.0 / 1024.0 / 1024.0)
            }

        internal fun formatMmSs(totalSeconds: Long): String {
            val s = totalSeconds.coerceAtLeast(0L)
            val mm = s / 60
            val ss = s % 60
            return "%02d:%02d".format(mm, ss)
        }

        internal fun formatSeconds(elapsedMs: Long): String {
            val s = elapsedMs / 1000.0
            return "%.2fs".format(s)
        }
    }
}
