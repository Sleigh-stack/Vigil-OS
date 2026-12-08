package dev.vigil.os.cloudai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudAiLayerTest {

    private fun local(confidence: Double, escalate: Boolean = false) =
        dev.vigil.os.localai.LocalAnalysis("r1", emptyList(), confidence, escalate, "test")

    @Test
    fun `escalation is opt-in`() {
        val provider = HttpCloudAiProvider() // not configured in test env
        val policy = DefaultCloudEscalationPolicy({ false }, provider)
        assertFalse(policy.shouldEscalate(local(0.1)))
    }

    @Test
    fun `escalation requires a configured provider`() {
        val policy = DefaultCloudEscalationPolicy({ true }, HttpCloudAiProvider())
        assertFalse(policy.shouldEscalate(local(0.1)))
    }

    @Test
    fun `low confidence escalates when enabled and configured`() {
        val provider = object : CloudAiProvider {
            override val descriptor = "stub"
            override val isConfigured = true
            override suspend fun analyze(request: CloudAnalysisPayload) = CloudAnalysisResponse()
        }
        val policy = DefaultCloudEscalationPolicy({ true }, provider, confidenceThreshold = 0.75)
        assertTrue(policy.shouldEscalate(local(0.5)))
        assertFalse(policy.shouldEscalate(local(0.9)))
    }

    @Test
    fun `escalate flag overrides confidence`() {
        val provider = object : CloudAiProvider {
            override val descriptor = "stub"
            override val isConfigured = true
            override suspend fun analyze(request: CloudAnalysisPayload) = CloudAnalysisResponse()
        }
        val policy = DefaultCloudEscalationPolicy({ true }, provider)
        assertTrue(policy.shouldEscalate(local(0.95, escalate = true)))
    }

    @Test
    fun `redaction masks emails numbers and digit runs`() {
        val input = "Contact me at john.doe@example.com or +1 (555) 010-9988, ref 48291"
        val redacted = Redaction.redact(input)
        assertFalse(redacted.contains("john.doe"))
        assertFalse(redacted.contains("555"))
        assertFalse(redacted.contains("48291"))
        assertTrue("[email]" in redacted)
        assertTrue("[number]" in redacted)
    }

    @Test
    fun `redaction applies to metadata maps`() {
        val redacted = Redaction.redactMap(mapOf("sender" to "agent+99@phish.example", "note" to "otp 998877"))
        assertFalse(redacted["sender"]!!.contains("agent+99"))
        assertFalse(redacted["note"]!!.contains("998877"))
    }

    @Test
    fun `endpoint configuration reads only from the environment`() {
        val endpoint = CloudEndpoint(
            providerName = "test",
            baseUrlEnvVar = "VIGIL_TEST_DEFINITELY_UNSET",
            apiKeyEnvVar = "VIGIL_TEST_DEFINITELY_UNSET_KEY",
            requestPath = "/v1/x",
        )
        assertEquals(false, endpoint.isConfigured)
        assertEquals(null, endpoint.apiKey)
    }

    @Test
    fun `cloud signals map into engine vocabulary`() {
        val signal = CloudSignal("sig1", "Brand impersonation", 1.7, -0.2, "detail")
        val mapped = signal.toRiskSignal(dev.vigil.os.riskengine.model.RiskCategory.LINK)
        assertEquals("sig1", mapped.id)
        assertEquals(1.0, mapped.weight, 0.0001)
        assertEquals(0.0, mapped.confidence, 0.0001)
        assertEquals(dev.vigil.os.riskengine.model.SignalSource.CLOUD_AI, mapped.source)
    }
}
