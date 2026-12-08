package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.model.DecisionPath
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskEvaluationInput
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.riskengine.model.SignalSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesRiskEngineTest {

    private val engine = RulesRiskEngine(clock = { 1_700_000_000_000 })

    private fun signal(
        id: String,
        weight: Double,
        confidence: Double,
        label: String = id,
        source: SignalSource = SignalSource.LOCAL_DETECTOR,
    ) = RiskSignal(id, RiskCategory.MESSAGING, label, weight, confidence, source)

    @Test
    fun `empty signals produce a deterministic clean verdict`() = runTest {
        // A clean message is a legitimate outcome, not an analysis error.
        val verdict = engine.evaluate(RiskEvaluationInput(RiskCategory.SYSTEM, "t", emptyList()))
        assertEquals(0, verdict.score)
        assertEquals(RiskBand.SECURE, verdict.band)
        assertEquals(RiskAction.ALLOW, verdict.recommendedAction)
        assertTrue(verdict.contributions.isEmpty())
    }

    @Test
    fun `single weak signal stays in secure band`() = runTest {
        val verdict = engine.evaluate(
            RiskEvaluationInput(RiskCategory.SYSTEM, "t", listOf(signal("a", 0.1, 0.5))),
        )
        assertEquals(5, verdict.score)
        assertEquals(RiskBand.SECURE, verdict.band)
        assertEquals(RiskAction.ALLOW, verdict.recommendedAction)
    }

    @Test
    fun `strong credential signal maps to critical and quarantine`() = runTest {
        val verdict = engine.evaluate(
            RiskEvaluationInput(RiskCategory.MESSAGING, "t", listOf(signal("cred", 0.9, 0.95))),
        )
        assertEquals(85, verdict.score)
        assertEquals(RiskBand.CRITICAL, verdict.band)
        assertEquals(RiskAction.QUARANTINE, verdict.recommendedAction)
        assertEquals(DecisionPath.RULES_WITH_LOCAL_AI, verdict.decisionPath)
    }

    @Test
    fun `duplicate signal ids collapse to the strongest instance`() = runTest {
        val verdict = engine.evaluate(
            RiskEvaluationInput(
                RiskCategory.MESSAGING,
                "t",
                listOf(signal("dup", 0.2, 0.5), signal("dup", 0.8, 0.9)),
            ),
        )
        assertEquals(72, verdict.score)
        assertEquals(1, verdict.contributions.size)
    }

    @Test
    fun `correlated strong signals add a bounded bonus`() = runTest {
        val three = listOf(
            signal("a", 0.5, 0.6),
            signal("b", 0.5, 0.62),
            signal("c", 0.5, 0.64),
        )
        val verdict = engine.evaluate(RiskEvaluationInput(RiskCategory.MESSAGING, "t", three))
        // 30 + 31 + 32 = 93 base points; all three signals are strong
        // (weight >= 0.5, confidence >= 0.6), so exactly one correlation
        // step of +6 applies -> 99, below the 100 clamp where it is observable.
        assertEquals(99, verdict.score)
        assertEquals(3, verdict.contributions.size)
    }

    @Test
    fun `scores are clamped to 0-100`() = runTest {
        val verdict = engine.evaluate(
            RiskEvaluationInput(
                RiskCategory.MESSAGING,
                "t",
                listOf(signal("a", 1.0, 1.0), signal("b", 1.0, 1.0)),
            ),
        )
        assertEquals(100, verdict.score)
    }

    @Test
    fun `cloud signals mark the decision path`() = runTest {
        val verdict = engine.evaluate(
            RiskEvaluationInput(
                RiskCategory.MESSAGING,
                "t",
                listOf(signal("c", 0.5, 0.9, source = SignalSource.CLOUD_AI)),
            ),
        )
        assertEquals(DecisionPath.RULES_WITH_CLOUD_ESCALATION, verdict.decisionPath)
        assertTrue(verdict.summary.contains("/100"))
    }

    @Test
    fun `risk bands follow score ranges`() {
        assertEquals(RiskBand.SECURE, RiskBand.forScore(0))
        assertEquals(RiskBand.LOW, RiskBand.forScore(25))
        assertEquals(RiskBand.ELEVATED, RiskBand.forScore(50))
        assertEquals(RiskBand.HIGH, RiskBand.forScore(75))
        assertEquals(RiskBand.CRITICAL, RiskBand.forScore(100))
    }
}
