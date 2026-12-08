package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.riskengine.model.RiskVerdict
import dev.vigil.os.riskengine.model.SignalContribution
import dev.vigil.os.riskengine.model.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplanationsTest {

    private fun verdict(
        labels: List<String>,
        score: Int = 74,
        band: RiskBand = RiskBand.HIGH,
        action: RiskAction = RiskAction.BLOCK_INTERACTION,
    ) = RiskVerdict(
        score = score,
        band = band,
        recommendedAction = action,
        contributions = labels.mapIndexed { i, label ->
            SignalContribution("s$i", label, 40.0 - i, SignalSource.LOCAL_DETECTOR)
        },
        summary = "summary",
        decisionPath = dev.vigil.os.riskengine.model.DecisionPath.RULES_WITH_LOCAL_AI,
        evaluatedAtEpochMs = 0,
    )

    @Test
    fun `explanation names the contributing signals`() {
        val text = Explanations.explain(
            verdict(listOf("Urgent account warning", "Suspicious external link")),
        )
        assertTrue(text.contains("Vigil flagged this because it involves"))
        assertTrue(text.contains("urgent account warning"))
        assertTrue(text.contains("suspicious external link"))
        assertTrue(text.contains("and"))
    }

    @Test
    fun `more than three signals are summarized with a count`() {
        val text = Explanations.explain(verdict(listOf("A", "B", "C", "D", "E")))
        assertTrue(text.contains("2 more indicator(s)"))
    }

    @Test
    fun `empty contributions read as no findings`() {
        val text = Explanations.explain(verdict(emptyList()))
        assertTrue(text.contains("no risk indicators"))
    }

    @Test
    fun `action phrasing matches the recommended action`() {
        assertTrue(Explanations.explain(verdict(emptyList(), action = RiskAction.QUARANTINE)).contains("Do not interact"))
        assertTrue(Explanations.explain(verdict(emptyList(), action = RiskAction.ALLOW)).contains("No action is needed"))
    }

    @Test
    fun `signals are lower-cased and joined with and`() {
        val text = Explanations.explain(verdict(listOf("One", "Two", "Three")))
        assertTrue(text.contains("one, two and three"))
    }
}
