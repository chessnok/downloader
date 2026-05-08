package org.chessnok.cli

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CliArgsTest {
    @Test
    fun `parses required args with auto-planning defaults`() {
        val args = CliArgs.parse(arrayOf("http://x/y.bin", "/tmp/out.bin"))
        assertEquals("http://x/y.bin", args.url)
        assertEquals(Path.of("/tmp/out.bin"), args.destination)
        assertNull(args.parallelism)
        assertNull(args.chunkSize)
        assertFalse(args.verbose)
    }

    @Test
    fun `parses workers and chunk size short flags`() {
        val args = CliArgs.parse(arrayOf("-w", "8", "-c", "1048576", "http://x/y", "/tmp/o"))
        assertEquals(8, args.parallelism)
        assertEquals(1048576L, args.chunkSize)
    }

    @Test
    fun `parses workers and chunk size long flags`() {
        val args =
            CliArgs.parse(
                arrayOf("--workers", "4", "--chunk-size", "2048", "http://x/y", "/tmp/o"),
            )
        assertEquals(4, args.parallelism)
        assertEquals(2048L, args.chunkSize)
    }

    @Test
    fun `flags can appear after positional args`() {
        val args = CliArgs.parse(arrayOf("http://x/y", "/tmp/o", "-w", "2", "-c", "512"))
        assertEquals(2, args.parallelism)
        assertEquals(512L, args.chunkSize)
    }

    @Test
    fun `parses verbose short flag`() {
        val args = CliArgs.parse(arrayOf("-v", "http://x/y", "/tmp/o"))
        assertTrue(args.verbose)
        assertEquals("http://x/y", args.url)
    }

    @Test
    fun `parses verbose long flag`() {
        val args = CliArgs.parse(arrayOf("http://x/y", "/tmp/o", "--verbose"))
        assertTrue(args.verbose)
        assertNull(args.parallelism)
    }

    @Test
    fun `combines verbose with workers and chunk flags`() {
        val args =
            CliArgs.parse(
                arrayOf("-v", "-w", "8", "-c", "1048576", "http://x/y", "/tmp/o"),
            )
        assertTrue(args.verbose)
        assertEquals(8, args.parallelism)
        assertEquals(1048576L, args.chunkSize)
    }

    @Test
    fun `rejects too few args`() {
        assertFailsWith<IllegalArgumentException> { CliArgs.parse(arrayOf("only-url")) }
    }

    @Test
    fun `rejects extra positional args`() {
        assertFailsWith<IllegalArgumentException> {
            CliArgs.parse(arrayOf("http://x/y", "/tmp/o", "extra"))
        }
    }

    @Test
    fun `rejects non-numeric workers`() {
        assertFailsWith<IllegalArgumentException> {
            CliArgs.parse(arrayOf("-w", "abc", "u", "d"))
        }
    }

    @Test
    fun `rejects zero workers`() {
        assertFailsWith<IllegalArgumentException> {
            CliArgs.parse(arrayOf("-w", "0", "u", "d"))
        }
    }

    @Test
    fun `rejects non-numeric chunk size`() {
        assertFailsWith<IllegalArgumentException> {
            CliArgs.parse(arrayOf("-c", "big", "u", "d"))
        }
    }

    @Test
    fun `rejects zero chunk size`() {
        assertFailsWith<IllegalArgumentException> {
            CliArgs.parse(arrayOf("-c", "0", "u", "d"))
        }
    }

    @Test
    fun `rejects workers flag without value`() {
        assertFailsWith<IllegalArgumentException> {
            CliArgs.parse(arrayOf("u", "d", "-w"))
        }
    }

    @Test
    fun `rejects chunk size flag without value`() {
        assertFailsWith<IllegalArgumentException> {
            CliArgs.parse(arrayOf("u", "d", "--chunk-size"))
        }
    }
}
