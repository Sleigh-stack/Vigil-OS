package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.event.PersistedContribution
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.SignalSource

/**
 * Deterministic gating for automatic second opinions.
 *
 * A second opinion is proposed when additional analysis could MATERIALLY
 * help — never as a blanket rule on score alone. The policy combines five
 * orthogonal factors, each with a clear rationale:
 *
 *  1. **Uncertain local AI** — the on-device model was unsure; a deeper
 *     check can resolve it.
 *  2. **Conflicting evidence** — rules and the local model pulled the verdict
 *     in different directions (one flagged, one did not); a third view helps.
 *  3. **New or rare pattern** — the contributing signal ids are not part of
 *     the run's everyday signature set; something novel deserves a check.
 *  4. **High-value finding** — a HIGH/CRITICAL alert benefits from stronger
 *     evidence before the user acts on it.
 *  5. **Thin evidence** — a flagged verdict built on a single low-weight
 *     contribution is fragile; more input reduces false certainty.
 *
 * Clean (SECURE) verdicts are never escalated: local protection already
 * cleared them and sending benign content would be pure waste.
 */
object SecondOpinionPolicy {

    /** Signal ids treated as everyday phishing/scam signatures. */
    private val COMMON_SIGNAL_PREFIXES = listOf(
        "local.",
        "url.",
        "qr.",
        "keyword.",
        "sender.",
        "rules.",
    )

    fun shouldRequest(
        event: SecurityEvent,
        modelUncertain: Boolean = false,
        rulesAndModelDisagree: Boolean = false,
    ): Boolean {
        if (event.band == RiskBand.SECURE) return false
        if (event.decisionPath == "ERROR") return false

        // Factor 4 — high-value finding: act with stronger evidence.
        if (event.band == RiskBand.HIGH || event.band == RiskBand.CRITICAL) return true

        val signals = event.contributions
        val totalPoints = signals.sumOf { it.points }
        val distinctSignals = signals.map { it.signalId }.distinct().size

        // Factor 1 — uncertain local AI.
        if (modelUncertain) return true

        // Factor 2 — conflicting evidence between rules and model.
        if (rulesAndModelDisagree) return true

        // Factor 3 — new/rare pattern: mostly novel signal ids.
        if (signals.isNotEmpty()) {
            val common = signals.count { c -> COMMON_SIGNAL_PREFIXES.any { c.signalId.startsWith(it) } }
            if (common == 0 || common * 2 < signals.size) return true
        }

        // Factor 5 — thin evidence: flagged on a single weak contribution.
        if (distinctSignals <= 1 && totalPoints < 30.0) return true

        return false
    }
}
