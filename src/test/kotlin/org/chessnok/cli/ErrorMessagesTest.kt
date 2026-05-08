package org.chessnok.cli

import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Test
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ErrorMessagesTest {
    @Test
    fun `cancellation maps to cancelled`() {
        assertEquals("cancelled", friendlyError(CancellationException("SIGINT")))
    }

    @Test
    fun `unknown host produces host-not-found message`() {
        val msg = friendlyError(UnknownHostException("nope.example: Name or service not known"))
        assertTrue(msg.startsWith("host not found"), "got: $msg")
        assertTrue(msg.contains("nope.example"), "should retain host: $msg")
    }

    @Test
    fun `connect refused produces cannot-connect message`() {
        val msg = friendlyError(ConnectException("Connection refused"))
        assertEquals("cannot connect (Connection refused)", msg)
    }

    @Test
    fun `socket timeout produces timed-out message`() {
        val msg = friendlyError(SocketTimeoutException("connect timed out"))
        assertTrue(msg.startsWith("connection timed out"), "got: $msg")
    }

    @Test
    fun `tls handshake error produces TLS-SSL prefix`() {
        val msg = friendlyError(SSLHandshakeException("PKIX path validation failed"))
        assertTrue(msg.startsWith("TLS/SSL error"), "got: $msg")
        assertTrue(msg.contains("PKIX"), "should retain detail: $msg")
    }

    @Test
    fun `EOFException produces server-closed message`() {
        val msg = friendlyError(EOFException())
        assertEquals("server closed connection without sending a response", msg)
    }

    @Test
    fun `unexpected end of stream maps to HEAD-not-supported hint`() {
        val msg = friendlyError(IOException("unexpected end of stream on https://example.com/..."))
        assertTrue(msg.startsWith("server closed connection"), "got: $msg")
        assertTrue(msg.contains("HEAD"), "should hint at HEAD support: $msg")
    }

    @Test
    fun `generic IOException uses the message verbatim`() {
        assertEquals("connection reset", friendlyError(IOException("connection reset")))
        assertEquals(
            "Range GET failed: 500 (expected 206)",
            friendlyError(IOException("Range GET failed: 500 (expected 206)")),
        )
    }

    @Test
    fun `IOException with no message falls back to generic IO error`() {
        assertEquals("I/O error", friendlyError(IOException()))
    }

    @Test
    fun `IllegalArgumentException uses the message`() {
        assertEquals("bad arg", friendlyError(IllegalArgumentException("bad arg")))
    }

    @Test
    fun `unmapped throwable falls back to class name plus message`() {
        val msg = friendlyError(RuntimeException("boom"))
        assertEquals("RuntimeException: boom", msg)
    }

    @Test
    fun `messages do not contain raw java Exception suffix for mapped types`() {
        val cases =
            listOf(
                IOException("connection reset"),
                ConnectException("Connection refused"),
                UnknownHostException("nope.example"),
                SocketTimeoutException("read timed out"),
            )
        for (e in cases) {
            val msg = friendlyError(e)
            assertFalse(msg.contains("Exception:"), "leaked Java class for $e: $msg")
        }
    }
}
