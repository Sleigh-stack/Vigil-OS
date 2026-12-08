package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskEvaluationInput
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.riskengine.model.Severity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VerdictConfidenceAndSeverityTest {

    private val engine = RulesRiskEngine(clock = { 1_700_000_000_000 })

    private fun signal(id: String, weight: Double, confidence: Double) =
        RiskSignal(id, RiskCategory.MESSAGING, id, weight, confidence, dev.vigil.os.riskengine.model.SignalSource.LOCAL_DETECTOR)

    @Test
    fun `single weak signal has near-median confidence and low severity`() = runTest {
        val verdict = engine.evaluate(
            RiskEvaluationInput(RiskCategory.MESSAGING, "t", listOf(signal("a", 0.2, 0.9))),
        )
        // dominant points = 18 -> strength 0.18; 0.5 + 0.4 * 0.18 = 0.572
        assertEquals(0.572, verdict.confidence, 0.0001)
        // score 18 is below the LOW band, but a >=15-point contribution holds severity at LOW
        assertEquals(Severity.LOW, verdict.severity)
    }

    @Test
    fun `strong single signal raises confidence above the escalation threshold`() = runTest {
        val verdict = engine.evaluate(
            RiskEvaluationInput(RiskCategory.MESSAGING, "t", listOf(signal("cred", 0.7, 0.9))),
        )
        // dominant points = 63 -> strength 0.63; 0.5 + 0.4 * 0.63 = 0.752
        assertEquals(0.752, verdict.confidence, 0.0001)
        assertEquals(Severity.HIGH, verdict.severity) // score 63
    }

    @Test
    fun `corroborating signals add capped confidence spread`() = runTest {
        val six = (1..6).map { signal("s$it", 0.3, 0.9) }
        val verdict = engine.evaluate(RiskEvaluationInput(RiskCategory.MESSAGING, "t", six))
        // dominant points = 27 -> 0.5 + 0.4*0.27 + (5-1)*0.05 = 0.808
        assertEquals(0.808, verdict.confidence, 0.0001)
    }

    @Test
    fun `confidence never reaches certainty`() = runTest {
        val verdict = engine.evaluate(
            RiskEvaluationInput(
                RiskCategory.MESSAGING,
                "t",
                listOf(signal("a", 1.0, 1.0), signal("b", 1.0, 1.0), signal("c", 1.0, 1.0)),
            ),
        )
        assertEquals(0.95, verdict.confidence, 0.0001)
    }

    @Test
    fun `severity tracks score bands`() = runTest {
        val low = engine.evaluate(RiskEvaluationInput(RiskCategory.MESSAGING, "t", listOf(signal("a", 0.3, 0.9))))
        assertEquals(Severity.LOW, low.severity) // 27
        val critical = engine.evaluate(
            RiskEvaluationInput(RiskCategory.MESSAGING, "t", listOf(signal("a", 0.9, 0.95))),
        )
        assertEquals(Severity.CRITICAL, critical.severity) // 85
    }

    @Test
    fun `events persist confidence-adjacent explanation and contributions`() = runTest {
        val verdict = engine.evaluate(
            RiskEvaluationInput(RiskCategory.MESSAGING, "t", listOf(signal("cred", 0.7, 0.9))),
        )
        val event = dev.vigil.os.riskengine.event.SecurityEvent.fromVerdict(
            id = "e1",
            category = RiskCategory.MESSAGING,
            title = "t",
            detail = "d",
            occurredAtEpochMs = 1,
            verdict = verdict,
        )
        assertTrue(event.explanation.contains("Vigil flagged this because"))
        assertEquals(verdict.contributions.size, event.contributions.size)
        assertEquals("cred", event.contributions.single().signalId)
    }
}
