package dev.vigil.os.backend.cloud

import dev.vigil.os.cloudai.CloudAiException
import dev.vigil.os.cloudai.CloudAiProvider
import dev.vigil.os.cloudai.CloudAnalysisPayload
import dev.vigil.os.cloudai.CloudAnalysisResponse
import dev.vigil.os.cloudai.CloudFailureKind
import dev.vigil.os.cloudai.CloudSignal
import dev.vigil.os.riskengine.RulesRiskEngine
import dev.vigil.os.riskengine.event.InMemorySecurityEventStore
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.riskengine.model.SignalSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Second-opinion flow tests: the payload Vigil sends is minimal and
 * redacted, the deterministic engine — not the remote model — decides the
 * verdict, and the stored event is updated with a human-readable result.
 */
class SecondOpinionServiceTest {

    private class StubProvider(
        private val response: CloudAnalysisResponse? = null,
        private val error: CloudAiException? = null,
    ) : CloudAiProvider {
        var lastPayload: CloudAnalysisPayload? = null
        override val descriptor = "stub"
        override val isConfigured = true
        override suspend fun analyze(request: CloudAnalysisPayload): CloudAnalysisResponse {
            lastPayload = request
            error?.let { throw it }
            return response!!
        }
    }

    private fun event(
        category: RiskCategory = RiskCategory.MESSAGING,
        band: RiskBand = RiskBand.ELEVATED,
    ) = SecurityEvent(
        id = "sms-shared-1",
        category = category,
        title = "Shared message analysis",
        detail = "Contact me at john.doe@example.com or +1 555 010 9988, ref 48291 to verify",
        occurredAtEpochMs = 1_000L,
        score = 40,
        band = band,
        recommendedAction = RiskAction.WARN_USER,
        summary = "This message has suspicious traits.",
        decisionPath = "RULES_WITH_LOCAL_AI",
        explanation = "it creates urgency",
        contributions = listOf(dev.vigil.os.riskengine.event.PersistedContribution("local.urgency", "Urgency", 12.0, "LOCAL_DETECTOR")),
    )

    private fun service(
        provider: CloudAiProvider,
        redact: () -> Boolean = { true },
    ): SecondOpinionService {
        val store = InMemorySecurityEventStore()
        kotlinx.coroutines.runBlocking { store.add(event()) }
        return SecondOpinionService(
            provider = provider,
            engine = RulesRiskEngine(),
            eventStore = store,
            redact = redact,
        )
    }

    @Test
    fun `payload is minimal and redacted`() = runBlocking {
        val provider = StubProvider(
            CloudAnalysisResponse(
                signals = listOf(CloudSignal("cloud.phish", "Phishing", 0.9, 0.9, "Classic phishing pattern.")),
                confidence = 0.9,
                rationale = "Clear phishing.",
            ),
        )
        val svc = service(provider)
        svc.request(event())
        val sent = provider.lastPayload!!
        // Redaction applied to the excerpt.
        assertFalse(sent.excerpt.contains("john.doe@example.com"))
        assertFalse(sent.excerpt.contains("48291"))
        // Metadata carries local context, redacted.
        assertTrue(sent.metadata.containsKey("localSignals"))
        assertFalse(sent.metadata.values.any { it.contains("555") })
        // No unrelated data is attached.
        assertFalse(sent.metadata.containsKey("history"))
    }

    @Test
    fun `redaction can be disabled by preference`() = runBlocking {
        val provider = StubProvider(
            CloudAnalysisResponse(signals = listOf(CloudSignal("s", "S", 0.5, 0.5, "d"))),
        )
        val svc = service(provider, redact = { false })
        svc.request(event())
        assertTrue(provider.lastPayload!!.excerpt.contains("john.doe@example.com"))
    }

    @Test
    fun `result is re-scored by the engine and stored on the event`() = runBlocking {
        val provider = StubProvider(
            CloudAnalysisResponse(
                signals = listOf(
                    CloudSignal("cloud.phish", "Phishing", 0.95, 0.95, "Classic phishing pattern."),
                    CloudSignal("cloud.urgency", "Urgency", 0.9, 0.9, "Pressures the reader to act."),
                ),
                confidence = 0.92,
                rationale = "Strong phishing indicators.",
            ),
        )
        val store = InMemorySecurityEventStore()
        kotlinx.coroutines.runBlocking { store.add(event()) }
        val svc = SecondOpinionService(provider, RulesRiskEngine(), store)
        val result = svc.request(event())
        // The verdict comes from Vigil's own engine given the advisory signals;
        // two strong confident signals land in the CRITICAL band.
        assertTrue(result.newScore > 0)
        assertEquals("This is very likely a scam.", result.verdict.take(27))
        assertTrue(result.reasons.isNotEmpty())
        assertNotNull(result.advice)
        // The stored event was updated in place with the human-readable result.
        val updated = store.events.value.first()
        assertEquals("This is very likely a scam.", updated.secondOpinionVerdict?.take(27))
        assertTrue(updated.secondOpinionReasons.isNotEmpty())
        assertNotNull(updated.secondOpinionAdvice)
        assertTrue(updated.score >= 40)
    }

    @Test
    fun `unavailable categories are rejected`() = runBlocking {
        val svc = service(StubProvider(CloudAnalysisResponse(signals = listOf(CloudSignal("s", "S", 0.5, 0.5, "d")))))
        try {
            svc.request(event(category = RiskCategory.SYSTEM))
            fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // gating works
        }
    }

    @Test
    fun `auth failure produces a human message`() {
        val e = CloudAiException("401", CloudFailureKind.AUTH_FAILED)
        assertEquals("The service rejected the API key. Check it in Settings.", e.userMessage())
    }

    @Test
    fun `offline failure produces a human message`() {
        val e = CloudAiException("offline", CloudFailureKind.NETWORK)
        assertEquals("Vigil couldn't reach the service. Check your connection and try again.", e.userMessage())
    }

    @Test
    fun `malformed failure produces a human message`() {
        val e = CloudAiException("bad json", CloudFailureKind.MALFORMED_RESPONSE)
        assertEquals("The service answered in a form Vigil couldn't understand.", e.userMessage())
    }
}
