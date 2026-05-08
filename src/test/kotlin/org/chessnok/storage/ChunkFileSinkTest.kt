package org.chessnok.storage

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChunkFileSinkTest {
    @TempDir
    lateinit var tmp: Path

    @Test
    fun `writes exact bytes at offset`() {
        val total = 1024L
        val payload = Random(1).nextBytes(256)
        val dest = tmp.resolve("a.bin")

        ChunkFileSink(dest, total).use { sink ->
            sink.writeAt(offset = 100, bytes = payload)
        }

        val bytes = Files.readAllBytes(dest)
        assertEquals(total, bytes.size.toLong())
        assertContentEquals(payload, bytes.copyOfRange(100, 100 + payload.size))
        // Bytes outside the chunk are zero (preallocated).
        for (i in 0 until 100) assertEquals(0.toByte(), bytes[i])
        for (i in (100 + payload.size) until bytes.size) assertEquals(0.toByte(), bytes[i])
    }

    @Test
    fun `empty bytes is a no-op`() {
        val dest = tmp.resolve("empty.bin")
        ChunkFileSink(dest, totalLength = 100).use { sink ->
            sink.writeAt(offset = 50, bytes = ByteArray(0))
        }
        val bytes = Files.readAllBytes(dest)
        assertEquals(100, bytes.size)
    }

    @Test
    fun `rejects out-of-bounds chunk`() {
        val dest = tmp.resolve("d.bin")
        ChunkFileSink(dest, totalLength = 100).use { sink ->
            assertFailsWith<IllegalArgumentException> {
                sink.writeAt(offset = 50, bytes = ByteArray(100))
            }
        }
    }

    @Test
    fun `rejects negative offset`() {
        val dest = tmp.resolve("neg.bin")
        ChunkFileSink(dest, totalLength = 100).use { sink ->
            assertFailsWith<IllegalArgumentException> {
                sink.writeAt(offset = -1, bytes = ByteArray(10))
            }
        }
    }

    @Test
    fun `rejects negative totalLength`() {
        val dest = tmp.resolve("negtotal.bin")
        assertFailsWith<IllegalArgumentException> {
            ChunkFileSink(dest, totalLength = -1)
        }
    }

    @Test
    fun `concurrent writes to disjoint ranges produce correct file`() {
        val chunkSize = 4096
        val numChunks = 16
        val total = (chunkSize * numChunks).toLong()
        val payload = Random(7).nextBytes(total.toInt())
        val dest = tmp.resolve("concurrent.bin")

        val pool = Executors.newFixedThreadPool(8)
        try {
            ChunkFileSink(dest, total).use { sink ->
                val futures =
                    (0 until numChunks).map { i ->
                        pool.submit {
                            val offset = (i * chunkSize).toLong()
                            val slice = payload.copyOfRange(offset.toInt(), offset.toInt() + chunkSize)
                            sink.writeAt(offset, slice)
                        }
                    }
                futures.forEach { it.get(10, TimeUnit.SECONDS) }
            }
        } finally {
            pool.shutdown()
            pool.awaitTermination(5, TimeUnit.SECONDS)
        }

        assertContentEquals(payload, Files.readAllBytes(dest))
    }
}
