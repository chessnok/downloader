package org.chessnok.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.milliseconds

class RetryPolicyTest {
    private val zeroBackoff =
        RetryPolicy(
            maxAttempts = 3,
            initialBackoffMs = 0,
            backoffMultiplier = 1.0,
        )

    @Test
    fun `succeeds on first attempt without retry`() =
        runBlocking {
            var calls = 0
            val result =
                zeroBackoff.execute {
                    calls++
                    "ok"
                }
            assertEquals("ok", result)
            assertEquals(1, calls)
        }

    @Test
    fun `retries on transient failure and eventually succeeds`() =
        runBlocking {
            var calls = 0
            val result =
                zeroBackoff.execute {
                    calls++
                    if (calls < 3) throw IOException("transient") else "done"
                }
            assertEquals("done", result)
            assertEquals(3, calls)
        }

    @Test
    fun `throws last error after max attempts exhausted`() =
        runBlocking {
            var calls = 0
            val finalError = IOException("attempt 3 failed")
            val thrown =
                assertFailsWith<IOException> {
                    zeroBackoff.execute {
                        calls++
                        if (calls < 3) throw IOException("attempt $calls failed") else throw finalError
                    }
                }
            assertEquals(3, calls)
            assertSame(finalError, thrown)
        }

    @Test
    fun `propagates CancellationException without retrying`() =
        runBlocking {
            var calls = 0
            assertFailsWith<CancellationException> {
                zeroBackoff.execute {
                    calls++
                    throw CancellationException("cancelled")
                }
            }
            assertEquals(1, calls)
        }

    @Test
    fun `propagates TimeoutCancellationException without retrying`() =
        runBlocking {
            var calls = 0
            assertFailsWith<TimeoutCancellationException> {
                zeroBackoff.execute {
                    calls++
                    withTimeout(1.milliseconds) { delay(1_000.milliseconds) }
                }
            }
            assertEquals(1, calls)
        }

    @Test
    fun `rejects non-positive maxAttempts`() {
        assertFailsWith<IllegalArgumentException> { RetryPolicy(maxAttempts = 0) }
        assertFailsWith<IllegalArgumentException> { RetryPolicy(maxAttempts = -1) }
    }

    @Test
    fun `rejects negative initial backoff`() {
        assertFailsWith<IllegalArgumentException> { RetryPolicy(initialBackoffMs = -1) }
    }

    @Test
    fun `rejects backoff multiplier below 1`() {
        assertFailsWith<IllegalArgumentException> { RetryPolicy(backoffMultiplier = 0.5) }
    }
}
