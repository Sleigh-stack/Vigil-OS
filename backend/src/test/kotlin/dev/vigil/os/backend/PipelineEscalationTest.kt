package dev.vigil.os.backend

import dev.vigil.os.cloudai.CloudAiException
import dev.vigil.os.cloudai.CloudAiProvider
import dev.vigil.os.cloudai.CloudAnalysisPayload
import dev.vigil.os.cloudai.CloudAnalysisResponse
import dev.vigil.os.cloudai.CircuitBreakerCloudAiProvider
import dev.vigil.os.cloudai.CloudSignal
import dev.vigil.os.cloudai.DefaultCloudEscalationPolicy
import dev.vigil.os.localai.AnalysisRequest
import dev.vigil.os.localai.RuleBasedLocalDetector
import dev.vigil.os.qranalysis.HeuristicQrPayloadAnalyzer
import dev.vigil.os.riskengine.RulesRiskEngine
import dev.vigil.os.riskengine.event.InMemorySecurityEventStore
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.urlanalysis.HeuristicUrlAnalyzer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelineEscalationTest {

    /** Provider that always fails, simulating no network / dead endpoint. */
    private class DyingProvider : CloudAiProvider {
        var attempts = 0
        override val descriptor = "dying"
        override val isConfigured = true
        override suspend fun analyze(request: CloudAnalysisPayload): CloudAnalysisResponse {
            attempts += 1
            throw CloudAiException("network unreachable")
        }
    }

    /** Provider returning one strong cloud signal. */
    private class WorkingProvider : CloudAiProvider {
        override val descriptor = "working"
        override val isConfigured = true
        override suspend fun analyze(request: CloudAnalysisPayload): CloudAnalysisResponse =
            CloudAnalysisResponse(
                signals = listOf(
                    CloudSignal(id = "cloud.corroboration", label = "Cloud confirms phishing", weight = 0.6, confidence = 0.9),
                ),
                confidence = 0.9,
                rationale = "structured test response",
            )
    }

    private fun pipeline(
        provider: CloudAiProvider?,
        escalationEnabled: Boolean = true,
    ): AnalysisPipeline {
        val logger = RecordingLogger()
        val urlAnalyzer = HeuristicUrlAnalyzer()
        return AnalysisPipeline(
            localDetector = RuleBasedLocalDetector(),
            urlAnalyzer = urlAnalyzer,
            qrPayloadAnalyzer = HeuristicQrPayloadAnalyzer(urlAnalyzer),
            escalationPolicy = DefaultCloudEscalationPolicy({ escalationEnabled }, provider),
            cloudProvider = provider,
            riskEngine = RulesRiskEngine(),
            eventStore = InMemorySecurityEventStore(),
            logger = logger,
            clock = { 1_700_000_000_000 },
        )
    }

    private class RecordingLogger : VigilLogger {
        val warnings = mutableListOf<String>()
        override fun debug(tag: String, message: String) = Unit
        override fun info(tag: String, message: String) = Unit
        override fun warn(tag: String, message: String, throwable: Throwable?) {
            warnings.add(message)
        }
        override fun error(tag: String, message: String, throwable: Throwable?) = Unit
    }

    @Test
    fun `low-confidence ambiguous content escalates to a working cloud`() = runTest {
        val provider = WorkingProvider()
        val pipe = pipeline(provider)
        // Prize bait matches weakly (weight 0.4) -> escalate hint.
        val event = pipe.analyzeText(
            AnalysisRequest("t1", RiskCategory.MESSAGING, "SMS", "You have won a prize, claim your reward."),
        )
        assertEquals("RULES_WITH_CLOUD_ESCALATION", event.decisionPath)
        assertTrue(event.explanation.contains("cloud confirms phishing"))
    }

    @Test
    fun `cloud outage degrades to local-only without crashing`() = runTest {
        val pipe = pipeline(DyingProvider())
        val event = pipe.analyzeText(
            AnalysisRequest("t2", RiskCategory.MESSAGING, "SMS", "You have won a prize, claim your reward."),
        )
        assertEquals("RULES_WITH_LOCAL_AI", event.decisionPath)
        assertTrue(event.score > 0)
    }

    @Test
    fun `escalation disabled keeps everything local`() = runTest {
        val pipe = pipeline(WorkingProvider(), escalationEnabled = false)
        val event = pipe.analyzeText(
            AnalysisRequest("t3", RiskCategory.MESSAGING, "SMS", "You have won a prize, claim your reward."),
        )
        assertEquals("RULES_WITH_LOCAL_AI", event.decisionPath)
    }

    @Test
    fun `strong local evidence never escalates`() = runTest {
        val provider = WorkingProvider()
        val pipe = pipeline(provider)
        val event = pipe.analyzeText(
            AnalysisRequest("t4", RiskCategory.MESSAGING, "SMS", "Verify your account now or face legal action."),
        )
        assertEquals("RULES_WITH_LOCAL_AI", event.decisionPath)
    }

    @Test
    fun `redaction is applied before the cloud payload is built`() = runTest {
        var captured: CloudAnalysisPayload? = null
        val provider = object : CloudAiProvider {
            override val descriptor = "capturing"
            override val isConfigured = true
            override suspend fun analyze(request: CloudAnalysisPayload): CloudAnalysisResponse {
                captured = request
                return CloudAnalysisResponse(confidence = 0.9, rationale = "ok")
            }
        }
        val pipe = pipeline(provider)
        pipe.analyzeText(
            AnalysisRequest(
                "t5",
                RiskCategory.MESSAGING,
                "SMS",
                "You have won! Call +91 98765 43210 or email me@mail.com to claim your reward.",
            ),
        )
        val payload = captured
        assertTrue(payload != null)
        assertTrue(payload!!.excerpt.contains("[number]"))
        assertTrue(payload!!.excerpt.contains("[email]"))
        assertTrue("98765" !in payload!!.excerpt)
        assertTrue("me@mail.com" !in payload!!.excerpt)
    }

    @Test
    fun `malformed qr payloads never crash the pipeline`() = runTest {
        val pipe = pipeline(null, escalationEnabled = false)
        for (payload in listOf("WIFI:", "WIFI:T:WPA;S:", "::::", "", "  ", "https://", "tel:")) {
            val event = pipe.analyzeQrPayload("qr-$payload".trim().ifEmpty { "qr-blank" }, payload)
            assertTrue(event.decisionPath != "ERROR")
        }
    }
}
