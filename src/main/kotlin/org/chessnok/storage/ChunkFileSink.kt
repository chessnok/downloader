package org.chessnok.storage

import java.io.Closeable
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Path

class ChunkFileSink(
    path: Path,
    private val totalLength: Long,
) : Closeable {
    init {
        require(totalLength >= 0) { "totalLength must be non-negative: $totalLength" }
    }

    private val raf: RandomAccessFile =
        RandomAccessFile(path.toFile(), "rw").apply {
            setLength(totalLength)
        }
    private val channel: FileChannel = raf.channel

    /**
     * Writes [bytes] starting at [offset] in the file.
     *
     * Uses positional [FileChannel.write] so concurrent writers targeting disjoint
     * ranges do not need external synchronization.
     *
     * The caller is responsible for buffering chunk bytes BEFORE invoking this
     * method.
     */
    fun writeAt(
        offset: Long,
        bytes: ByteArray,
    ) {
        require(offset >= 0) { "offset must be non-negative: $offset" }
        require(offset + bytes.size <= totalLength) {
            "chunk [$offset, ${offset + bytes.size}) exceeds totalLength $totalLength"
        }
        if (bytes.isEmpty()) return
        val bb = ByteBuffer.wrap(bytes)
        var pos = offset
        while (bb.hasRemaining()) {
            val n = channel.write(bb, pos)
            if (n <= 0) throw IOException("FileChannel.write returned $n at position $pos")
            pos += n
        }
    }

    override fun close() {
        raf.close()
    }
}
