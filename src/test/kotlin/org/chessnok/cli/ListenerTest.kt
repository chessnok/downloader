package org.chessnok.cli

import org.chessnok.model.ByteRange
import org.chessnok.model.FileMetadata
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ListenerTest {
    @Test
    fun `humanBytes formats across ranges`() {
        assertEquals("0 B", Listener.humanBytes(0))
        assertEquals("512 B", Listener.humanBytes(512))
        assertEquals("1.0 KiB", Listener.humanBytes(1024))
        assertEquals("1.5 KiB", Listener.humanBytes(1536))
        assertEquals("1.0 MiB", Listener.humanBytes(1024L * 1024))
        assertEquals("1.00 GiB", Listener.humanBytes(1024L * 1024 * 1024))
    }

    @Test
    fun `humanRate formats per-second values`() {
        assertEquals("0 B/s", Listener.humanRate(0.0))
        assertEquals("512 B/s", Listener.humanRate(512.0))
        assertEquals("1.0 KiB/s", Listener.humanRate(1024.0))
        assertEquals("1.0 MiB/s", Listener.humanRate(1024.0 * 1024))
    }

    @Test
    fun `formatMmSs zero-pads minutes and seconds`() {
        assertEquals("00:00", Listener.formatMmSs(0))
        assertEquals("00:05", Listener.formatMmSs(5))
        assertEquals("01:30", Listener.formatMmSs(90))
        assertEquals("60:00", Listener.formatMmSs(3600))
    }

    @Test
    fun `renderBar fills proportionally with arrow at the head`() {
        assertEquals("[                        ]", Listener.renderBar(0.0, 24))
        val half = Listener.renderBar(50.0, 24)
        assertEquals('[', half.first())
        assertEquals(']', half.last())
        assertTrue(half.contains('>'))
        assertEquals("[========================]", Listener.renderBar(100.0, 24))
    }

    @Test
    fun `non-verbose emits only progress and summary`() {
        val out = ByteArrayOutputStream()
        val listener = Listener(PrintStream(out), verbose = false)

        listener.onHeadStart("http://x/y.bin")
        listener.onHeadDone(FileMetadata(contentLength = 1024, acceptsRanges = true))
        listener.onStart(totalBytes = 1024, parallelism = 2, chunks = 1)
        listener.onChunkStart(ByteRange(0, 1023))
        listener.onProgress(downloadedBytes = 512, totalBytes = 1024)
        listener.onChunkDone(ByteRange(0, 1023))
        listener.onFinish(downloadedBytes = 1024, elapsedMs = 100)

        val text = out.toString(Charsets.UTF_8)
        assertFalse(text.contains("HEAD"), "non-verbose should not emit HEAD lines: $text")
        assertFalse(text.contains("chunk ["), "non-verbose should not emit chunk lines: $text")
        assertTrue(text.contains("50.0%"), "should render mid-download progress: $text")
        assertTrue(text.contains("Downloaded"), "should print final summary: $text")
        assertTrue(text.contains("2 workers"), "summary mentions parallelism — got: $text")
    }

    @Test
    fun `verbose emits HEAD chunk and retry events`() {
        val out = ByteArrayOutputStream()
        val listener = Listener(PrintStream(out), verbose = true)

        listener.onHeadStart("http://x/y.bin")
        listener.onHeadDone(FileMetadata(contentLength = 1024, acceptsRanges = true))
        listener.onStart(totalBytes = 1024, parallelism = 1, chunks = 1)
        listener.onChunkStart(ByteRange(0, 1023))
        listener.onChunkAttemptFailed(ByteRange(0, 1023), attempt = 1, error = IOException("boom"))
        listener.onChunkDone(ByteRange(0, 1023))
        listener.onFinish(1024, 50)

        val text = out.toString(Charsets.UTF_8)
        assertTrue(text.contains("> HEAD http://x/y.bin"), "verbose head start: $text")
        assertTrue(text.contains("< HEAD"), "verbose head done: $text")
        assertTrue(text.contains("> chunk [0-1023] start"), "verbose chunk start: $text")
        assertTrue(text.contains("! chunk [0-1023] attempt 1 failed"), "verbose retry: $text")
        assertTrue(text.contains("< chunk [0-1023] done"), "verbose chunk done: $text")
    }

    @Test
    fun `onFailure prints error summary`() {
        val out = ByteArrayOutputStream()
        val listener = Listener(PrintStream(out), verbose = false)

        listener.onStart(1024, 1, 1)
        listener.onFailure(IOException("connection reset"), elapsedMs = 200)

        val text = out.toString(Charsets.UTF_8)
        assertTrue(text.contains("Download failed"), "should announce failure: $text")
        assertTrue(text.contains("connection reset"), "should include error message: $text")
    }
}
