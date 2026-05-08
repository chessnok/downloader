package org.chessnok.cli

import kotlinx.coroutines.CancellationException
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Translates a [Throwable] into a single-line, user-facing error message
 * without raw Java class noise.
 *
 * Verbose-mode stack traces remain available via the `-v` flag.
 */
internal fun friendlyError(error: Throwable): String {
    val msg = error.message?.trim().orEmpty()
    return when {
        error is CancellationException -> {
            "cancelled"
        }

        error is UnknownHostException -> {
            "host not found${if (msg.isNotEmpty()) ": $msg" else ""}"
        }

        error is ConnectException -> {
            if (msg.isNotEmpty()) "cannot connect ($msg)" else "cannot connect"
        }

        error is SocketTimeoutException -> {
            if (msg.isNotEmpty()) "connection timed out ($msg)" else "connection timed out"
        }

        error is SSLException -> {
            "TLS/SSL error" + if (msg.isNotEmpty()) ": $msg" else ""
        }

        error is EOFException -> {
            "server closed connection without sending a response"
        }

        error is IOException && msg.startsWith("unexpected end of stream", ignoreCase = true) -> {
            "server closed connection without sending an HTTP response " +
                "(the server may not support HEAD requests for this URL)"
        }

        error is IOException -> {
            if (msg.isNotEmpty()) msg else "I/O error"
        }

        error is IllegalArgumentException -> {
            if (msg.isNotEmpty()) msg else "invalid argument"
        }

        else -> {
            if (msg.isNotEmpty()) "${error.javaClass.simpleName}: $msg" else error.javaClass.simpleName
        }
    }
}
