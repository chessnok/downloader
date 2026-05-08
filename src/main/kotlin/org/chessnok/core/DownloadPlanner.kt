package org.chessnok.core

/**
 * Picks worker count and chunk size based on the file's content length.
 *
 * Goal: maximize throughput while keeping per-chunk overhead (TCP handshake,
 * headers) amortized. Each worker should get at least a few chunks so that
 * faster workers can steal work from slower ones via the shared queue.
 */
object DownloadPlanner {
    private const val MB: Long = 1024L * 1024L

    /** Minimum chunk size; below this, network overhead dominates. */
    const val MIN_CHUNK_SIZE: Long = 2L * MB

    /** Hard cap on workers: more rarely helps, often triggers throttling. */
    const val MAX_WORKERS: Int = 8

    /** Target chunks per worker — gives the queue room to balance the load. */
    private const val CHUNKS_PER_WORKER_TARGET: Int = 3

    data class Plan(
        val workers: Int,
        val chunkSize: Long,
    )

    fun plan(
        contentLength: Long,
        requestedWorkers: Int? = null,
        requestedChunkSize: Long? = null,
    ): Plan {
        require(contentLength >= 0) { "contentLength must be non-negative: $contentLength" }
        if (contentLength == 0L) {
            return Plan(workers = 1, chunkSize = MIN_CHUNK_SIZE)
        }
        val workers =
            (requestedWorkers ?: workersFor(contentLength))
                .coerceAtLeast(1)
                .coerceAtMost(MAX_WORKERS)
        val chunkSize =
            (requestedChunkSize ?: chunkSizeFor(contentLength, workers))
                .coerceAtLeast(1)
        return Plan(workers, chunkSize)
    }

    private fun workersFor(size: Long): Int =
        when {
            size < 5L * MB -> 1
            size < 50L * MB -> 2
            size < 200L * MB -> 4
            size < 1024L * MB -> 6
            else -> MAX_WORKERS
        }

    private fun chunkSizeFor(
        size: Long,
        workers: Int,
    ): Long {
        val divisor = (workers.toLong() * CHUNKS_PER_WORKER_TARGET).coerceAtLeast(1)
        val target = (size + divisor - 1) / divisor
        return target.coerceAtLeast(MIN_CHUNK_SIZE)
    }
}
