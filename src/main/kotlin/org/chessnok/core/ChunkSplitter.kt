package org.chessnok.core

import org.chessnok.model.ByteRange

object ChunkSplitter {
    fun split(
        contentLength: Long,
        chunkSize: Long,
    ): List<ByteRange> {
        require(contentLength >= 0) { "contentLength must be non-negative" }
        require(chunkSize > 0) { "chunkSize must be positive" }
        if (contentLength == 0L) return emptyList()
        val ranges = ArrayList<ByteRange>()
        var start = 0L
        while (start < contentLength) {
            val end = minOf(start + chunkSize - 1, contentLength - 1)
            ranges.add(ByteRange(start, end))
            start = end + 1
        }
        return ranges
    }
}
