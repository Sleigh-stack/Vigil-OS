package dev.vigil.os.cloudai

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CircuitBreakerTest {

    private class FlakyProvider(private val failuresBeforeSuccess: Int) : CloudAiProvider {
        var attempts = 0
        override val descriptor = "flaky"
        override val isConfigured = true
        override suspend fun analyze(request: CloudAnalysisPayload): CloudAnalysisResponse {
            attempts += 1
            if (attempts <= failuresBeforeSuccess) throw CloudAiException("HTTP 503")
            return CloudAnalysisResponse(confidence = 0.9, rationale = "ok")
        }
    }

    private val payload = CloudAnalysisPayload("r1", "MESSAGING", "t", "excerpt")

    @Test
    fun `breaker opens after the failure threshold and fails fast`() = runTest {
        var time = 0L
        val provider = FlakyProvider(failuresBeforeSuccess = 99)
        val breaker = CircuitBreakerCloudAiProvider(
            provider,
            clock = { time },
            failureThreshold = 3,
            cooldownMs = 60_000,
        )

        repeat(3) {
            runCatching { breaker.analyze(payload) }
        }
        assertTrue(breaker.isOpen)

        // Fails fast without hitting the delegate.
        val before = provider.attempts
        val result = runCatching { breaker.analyze(payload) }
        assertTrue(result.isFailure)
        assertTrue(provider.attempts == before)
    }

    @Test
    fun `breaker closes after the cooldown and a success resets it`() = runTest {
        var time = 0L
        val provider = FlakyProvider(failuresBeforeSuccess = 3)
        val breaker = CircuitBreakerCloudAiProvider(
            provider,
            clock = { time },
            failureThreshold = 3,
            cooldownMs = 60_000,
        )

        repeat(3) { runCatching { breaker.analyze(payload) } }
        assertTrue(breaker.isOpen)

        time += 61_000 // cooldown elapsed
        assertFalse(breaker.isOpen)

        // Fourth attempt succeeds (FlakyProvider programmed for 3 failures).
        val response = breaker.analyze(payload)
        assertEquals(0.9, response.confidence, 0.0001)
        assertFalse(breaker.isOpen)
    }

    @Test
    fun `failures below the threshold never open the breaker`() = runTest {
        val provider = FlakyProvider(failuresBeforeSuccess = 1)
        val breaker = CircuitBreakerCloudAiProvider(provider, failureThreshold = 3)
        runCatching { breaker.analyze(payload) }
        assertFalse(breaker.isOpen)
    }
}
