package org.chessnok.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

data class RetryPolicy(
    val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    val initialBackoffMs: Long = DEFAULT_INITIAL_BACKOFF_MS,
    val backoffMultiplier: Double = DEFAULT_BACKOFF_MULTIPLIER,
    val maxBackoffMs: Long = DEFAULT_MAX_BACKOFF_MS,
) {
    init {
        require(maxAttempts > 0) { "maxAttempts must be positive: $maxAttempts" }
        require(initialBackoffMs >= 0) { "initialBackoffMs must be non-negative: $initialBackoffMs" }
        require(backoffMultiplier >= 1.0) { "backoffMultiplier must be >= 1.0: $backoffMultiplier" }
        require(maxBackoffMs >= initialBackoffMs) {
            "maxBackoffMs ($maxBackoffMs) must be >= initialBackoffMs ($initialBackoffMs)"
        }
    }

    suspend fun <T> execute(
        onAttemptFailed: (attempt: Int, error: Throwable) -> Unit = { _, _ -> },
        block: suspend () -> T,
    ): T {
        var attempt = 0
        var backoff = initialBackoffMs.coerceAtMost(maxBackoffMs)
        var lastError: Throwable? = null
        while (attempt < maxAttempts) {
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                attempt++
                onAttemptFailed(attempt, e)
                if (attempt >= maxAttempts) break
                delay(backoff.milliseconds)
                backoff = nextBackoff(backoff)
            }
        }
        throw lastError ?: IllegalStateException("Retry exhausted without error")
    }

    private fun nextBackoff(current: Long): Long {
        val scaled = current.toDouble() * backoffMultiplier
        val capped = if (scaled >= maxBackoffMs.toDouble()) maxBackoffMs else scaled.toLong()
        return capped.coerceAtMost(maxBackoffMs)
    }

    companion object {
        const val DEFAULT_MAX_ATTEMPTS: Int = 3
        const val DEFAULT_INITIAL_BACKOFF_MS: Long = 200L
        const val DEFAULT_BACKOFF_MULTIPLIER: Double = 2.0
        const val DEFAULT_MAX_BACKOFF_MS: Long = 30_000L
    }
}
