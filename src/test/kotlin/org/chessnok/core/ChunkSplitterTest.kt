package org.chessnok.core

import org.chessnok.model.ByteRange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChunkSplitterTest {
    @Test
    fun `splits exact multiple`() {
        val ranges = ChunkSplitter.split(contentLength = 1000, chunkSize = 250)
        assertEquals(
            listOf(
                ByteRange(0, 249),
                ByteRange(250, 499),
                ByteRange(500, 749),
                ByteRange(750, 999),
            ),
            ranges,
        )
    }

    @Test
    fun `splits with remainder`() {
        val ranges = ChunkSplitter.split(contentLength = 1024, chunkSize = 400)
        assertEquals(
            listOf(
                ByteRange(0, 399),
                ByteRange(400, 799),
                ByteRange(800, 1023),
            ),
            ranges,
        )
        assertEquals(1024L, ranges.sumOf { it.length })
    }

    @Test
    fun `single chunk when chunk larger than content`() {
        val ranges = ChunkSplitter.split(contentLength = 100, chunkSize = 4096)
        assertEquals(listOf(ByteRange(0, 99)), ranges)
    }

    @Test
    fun `empty content yields empty list`() {
        assertTrue(ChunkSplitter.split(0, 1024).isEmpty())
    }

    @Test
    fun `negative content rejected`() {
        assertFailsWith<IllegalArgumentException> { ChunkSplitter.split(-1, 1024) }
    }

    @Test
    fun `zero chunk rejected`() {
        assertFailsWith<IllegalArgumentException> { ChunkSplitter.split(100, 0) }
    }

    @Test
    fun `byte range header formatted correctly`() {
        assertEquals("bytes=1024-2047", ByteRange(1024, 2047).header)
        assertEquals(1024L, ByteRange(1024, 2047).length)
    }
}
