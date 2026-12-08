package dev.vigil.os.backend

import dev.vigil.os.cloudai.DefaultCloudEscalationPolicy
import dev.vigil.os.cloudai.HttpCloudAiProvider
import dev.vigil.os.localai.AnalysisRequest
import dev.vigil.os.localai.RuleBasedLocalDetector
import dev.vigil.os.qranalysis.HeuristicQrPayloadAnalyzer
import dev.vigil.os.riskengine.RulesRiskEngine
import dev.vigil.os.riskengine.event.InMemorySecurityEventStore
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.urlanalysis.HeuristicUrlAnalyzer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisPipelineTest {

    private class RecordingLogger : VigilLogger {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        override fun debug(tag: String, message: String) = Unit
        override fun info(tag: String, message: String) = Unit
        override fun warn(tag: String, message: String, throwable: Throwable?) {
            warnings.add(message)
        }
        override fun error(tag: String, message: String, throwable: Throwable?) {
            errors.add(message)
        }
    }

    private fun pipeline(logger: RecordingLogger): Pair<AnalysisPipeline, InMemorySecurityEventStore> {
        val urlAnalyzer = HeuristicUrlAnalyzer()
        val cloud = HttpCloudAiProvider() // unconfigured in tests: escalation skipped
        val store = InMemorySecurityEventStore()
        val pipe = AnalysisPipeline(
            localDetector = RuleBasedLocalDetector(),
            urlAnalyzer = urlAnalyzer,
            qrPayloadAnalyzer = HeuristicQrPayloadAnalyzer(urlAnalyzer),
            escalationPolicy = DefaultCloudEscalationPolicy({ true }, cloud),
            cloudProvider = cloud,
            riskEngine = RulesRiskEngine(),
            eventStore = store,
            logger = logger,
            clock = { 1_700_000_000_000 },
        )
        return pipe to store
    }

    @Test
    fun `phishing message scores critical and is stored`() = runTest {
        val logger = RecordingLogger()
        val (pipe, store) = pipeline(logger)
        val event = pipe.analyzeText(
            AnalysisRequest(
                id = "t1",
                category = RiskCategory.MESSAGING,
                title = "SMS",
                content = "Final warning: verify your account now, or pay in crypto to restore access. http://bit.ly/zz",
            ),
        )
        assertEquals(RiskBand.CRITICAL, event.band)
        assertTrue(event.score >= 80)
        assertEquals(1, store.events.value.size)
    }

    @Test
    fun `benign message stays clean`() = runTest {
        val (pipe, _) = pipeline(RecordingLogger())
        val event = pipe.analyzeText(
            AnalysisRequest("t2", RiskCategory.MESSAGING, "SMS", "Lunch at the usual place tomorrow?"),
        )
        assertEquals(RiskBand.SECURE, event.band)
        assertEquals(0, event.score)
    }

    @Test
    fun `link category also runs the url analyzer`() = runTest {
        val (pipe, _) = pipeline(RecordingLogger())
        val event = pipe.analyzeText(
            AnalysisRequest("t3", RiskCategory.LINK, "Link", "https://paypa1.com/login"),
        )
        assertTrue(event.summary.contains("impersonation") || event.score > 0)
    }

    @Test
    fun `qr payloads are analyzed end to end`() = runTest {
        val (pipe, _) = pipeline(RecordingLogger())
        val event = pipe.analyzeQrPayload("t4", "WIFI:T:nopass;S:EvilTwin;P:;")
        assertTrue(event.score > 0)
        assertEquals(RiskCategory.QR_CODE, event.category)
    }

    @Test
    fun `pipeline failures degrade to an un-scored system event`() = runTest {
        val logger = RecordingLogger()
        val urlAnalyzer = HeuristicUrlAnalyzer()
        val pipe = AnalysisPipeline(
            localDetector = FailingDetector(),
            urlAnalyzer = urlAnalyzer,
            qrPayloadAnalyzer = null,
            escalationPolicy = DefaultCloudEscalationPolicy({ false }, null),
            cloudProvider = null,
            riskEngine = RulesRiskEngine(),
            eventStore = InMemorySecurityEventStore(),
            logger = logger,
        )
        val event = pipe.analyzeText(AnalysisRequest("t5", RiskCategory.MESSAGING, "SMS", "anything"))
        assertEquals("ERROR", event.decisionPath)
        assertEquals(1, logger.errors.size)
    }

    @Test
    fun `synthetic signal sets produce a mixed band timeline`() = runTest {
        val engine = RulesRiskEngine()
        fun signal(id: String, weight: Double) = dev.vigil.os.riskengine.model.RiskSignal(
            id = id,
            category = RiskCategory.MESSAGING,
            label = id,
            weight = weight,
            confidence = 0.9,
            source = dev.vigil.os.riskengine.model.SignalSource.RULE,
            detail = "test",
        )
        suspend fun scored(signals: List<dev.vigil.os.riskengine.model.RiskSignal>) =
            dev.vigil.os.riskengine.event.SecurityEvent.fromVerdict(
                id = "synthetic-${signals.hashCode()}${System.nanoTime()}",
                category = RiskCategory.MESSAGING,
                title = "Synthetic event",
                detail = "",
                occurredAtEpochMs = 1_700_000_000_000,
                verdict = engine.evaluate(
                    dev.vigil.os.riskengine.model.RiskEvaluationInput(
                        category = RiskCategory.MESSAGING,
                        title = "Synthetic event",
                        signals = signals,
                    ),
                ),
            )
        val mixed = listOf(
            scored(listOf(signal("credential", 0.7), signal("threat", 0.55), signal("urgency", 0.35))),
            scored(listOf(signal("shortener", 0.3))),
            scored(listOf(signal("posture", 0.0))),
        )
        assertTrue(mixed.size >= 3)
        assertTrue(mixed.any { it.band == RiskBand.CRITICAL || it.band == RiskBand.HIGH })
        assertTrue(mixed.any { it.band == RiskBand.SECURE })
    }

    private class FailingDetector : dev.vigil.os.localai.LocalDetector {
        override val descriptor = "failing"
        override suspend fun analyze(request: AnalysisRequest): Nothing =
            throw IllegalStateException("boom")
    }
}
