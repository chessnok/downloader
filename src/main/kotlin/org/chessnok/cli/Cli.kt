package org.chessnok.cli

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.chessnok.core.Downloader
import org.chessnok.http.OkHttpHttpClient
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val parsed =
        try {
            CliArgs.parse(args)
        } catch (e: IllegalArgumentException) {
            System.err.println(e.message)
            exitProcess(1)
        }
    val http = OkHttpHttpClient()
    val listener = Listener(verbose = parsed.verbose)

    val rootJob = Job()
    val hook =
        Thread {
            rootJob.cancel(CancellationException("SIGINT"))
            runBlocking { rootJob.join() }
        }
    Runtime.getRuntime().addShutdownHook(hook)

    var sigint = false
    val exitCode =
        try {
            runBlocking(rootJob) {
                Downloader(http = http, listener = listener).download(parsed.toTask())
            }
            System.err.println("→ ${parsed.destination}")
            0
        } catch (_: CancellationException) {
            sigint = true
            System.err.println("Cancelled")
            130
        } catch (e: Exception) {
            if (parsed.verbose) e.printStackTrace(System.err)
            2
        } finally {
            runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
            http.close()
        }

    if (sigint) {
        return
    }
    exitProcess(exitCode)
}
