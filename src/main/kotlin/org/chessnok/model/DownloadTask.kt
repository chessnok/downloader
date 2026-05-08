package org.chessnok.model

import java.nio.file.Path

/**
 * `parallelism` and `chunkSize` are nullable: `null` means "let the planner
 * decide from the actual file size". User-supplied values override planner
 * heuristics verbatim.
 */
data class DownloadTask(
    val url: String,
    val destination: Path,
    val parallelism: Int? = null,
    val chunkSize: Long? = null,
) {
    init {
        require(url.isNotBlank()) { "url must not be blank" }
        parallelism?.let { require(it > 0) { "parallelism must be positive: $it" } }
        chunkSize?.let { require(it > 0) { "chunkSize must be positive: $it" } }
    }
}

data class ByteRange(
    val start: Long,
    val endInclusive: Long,
) {
    init {
        require(start >= 0) { "start must be non-negative: $start" }
        require(endInclusive >= start) { "endInclusive ($endInclusive) must be >= start ($start)" }
    }

    val length: Long get() = endInclusive - start + 1
    val header: String get() = "bytes=$start-$endInclusive"
}

data class FileMetadata(
    val contentLength: Long,
    val acceptsRanges: Boolean,
)
