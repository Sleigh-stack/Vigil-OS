package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.event.PersistedContribution
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic gating policy for automatic second opinions. Locks the
 * behaviour: clean verdicts never escalate, high-value findings always do,
 * and the four heuristic factors each independently trigger a request.
 */
class SecondOpinionPolicyTest {

    private fun event(
        band: RiskBand,
        contributions: List<PersistedContribution> = listOf(PersistedContribution("local.urgency", "Urgency", 40.0, "LOCAL_DETECTOR")),
        decisionPath: String = "RULES_WITH_LOCAL_AI",
    ) = SecurityEvent(
        id = "e1",
        category = RiskCategory.MESSAGING,
        title = "t",
        detail = "d",
        occurredAtEpochMs = 0L,
        score = when (band) {
            RiskBand.SECURE -> 0
            RiskBand.LOW -> 15
            RiskBand.ELEVATED -> 45
            RiskBand.HIGH -> 70
            RiskBand.CRITICAL -> 95
        },
        band = band,
        recommendedAction = RiskAction.WARN_USER,
        summary = "s",
        decisionPath = decisionPath,
        contributions = contributions,
    )

    @Test
    fun `clean verdicts are never escalated`() {
        assertFalse(SecondOpinionPolicy.shouldRequest(event(RiskBand.SECURE)))
    }

    @Test
    fun `error paths are never escalated`() {
        assertFalse(SecondOpinionPolicy.shouldRequest(event(RiskBand.ELEVATED, decisionPath = "ERROR")))
    }

    @Test
    fun `high-value findings always escalate`() {
        assertTrue(SecondOpinionPolicy.shouldRequest(event(RiskBand.HIGH)))
        assertTrue(SecondOpinionPolicy.shouldRequest(event(RiskBand.CRITICAL)))
    }

    @Test
    fun `uncertain local model escalates`() {
        assertTrue(
            SecondOpinionPolicy.shouldRequest(
                event(RiskBand.ELEVATED),
                modelUncertain = true,
            ),
        )
    }

    @Test
    fun `conflicting rules and model escalate`() {
        assertTrue(
            SecondOpinionPolicy.shouldRequest(
                event(RiskBand.ELEVATED),
                rulesAndModelDisagree = true,
            ),
        )
    }

    @Test
    fun `novel unknown signals escalate`() {
        val novel = listOf(
            PersistedContribution("zebra.unusual", "Unusual", 20.0, "LOCAL_DETECTOR"),
            PersistedContribution("yak.strange", "Strange", 15.0, "LOCAL_DETECTOR"),
        )
        assertTrue(SecondOpinionPolicy.shouldRequest(event(RiskBand.ELEVATED, contributions = novel)))
    }

    @Test
    fun `thin single-signal evidence escalates`() {
        val thin = listOf(PersistedContribution("local.urgency", "Urgency", 10.0, "LOCAL_DETECTOR"))
        assertTrue(SecondOpinionPolicy.shouldRequest(event(RiskBand.ELEVATED, contributions = thin)))
    }

    @Test
    fun `confident common-pattern elevated finding does not escalate`() {
        val solid = listOf(
            PersistedContribution("local.urgency", "Urgency", 25.0, "LOCAL_DETECTOR"),
            PersistedContribution("local.otp", "OTP", 20.0, "LOCAL_DETECTOR"),
        )
        assertFalse(
            SecondOpinionPolicy.shouldRequest(
                event(RiskBand.ELEVATED, contributions = solid),
                modelUncertain = false,
                rulesAndModelDisagree = false,
            ),
        )
    }
}
