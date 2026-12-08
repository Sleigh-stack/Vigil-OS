package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.model.RiskVerdict

/**
 * Composes the human-facing explanation shown under every event, e.g.
 * "Vigil flagged this message because it contains an urgent account warning
 * and a suspicious external link."
 *
 * Explanations are assembled deterministically from the verdict's
 * contribution ledger — the same auditable data the engine used to score the
 * event — so what the user reads always matches how the score was computed.
 */
object Explanations {

    fun explain(verdict: RiskVerdict): String {
        if (verdict.contributions.isEmpty()) {
            return "Vigil found no risk indicators here. ${actionPhrase(verdict)}"
        }
        val reasons = humanList(verdict.contributions.take(MAX_REASONS).map { it.label.lowercase() })
        val flagged = buildString {
            append("Vigil flagged this because it involves ")
            append(reasons)
            append(".")
        }
        val verdictLine =
            "Overall risk is ${verdict.band.label.lowercase()} (${verdict.score}/100). ${actionPhrase(verdict)}"
        val extraCount = verdict.contributions.size - MAX_REASONS
        val moreLine = if (extraCount > 0) " $extraCount more indicator(s) in the detailed breakdown." else ""
        return "$flagged $verdictLine$moreLine"
    }

    private fun actionPhrase(verdict: RiskVerdict): String = when (verdict.recommendedAction) {
        dev.vigil.os.riskengine.model.RiskAction.ALLOW -> "No action is needed."
        dev.vigil.os.riskengine.model.RiskAction.MONITOR -> "Vigil will keep watching; stay alert."
        dev.vigil.os.riskengine.model.RiskAction.WARN_USER -> "Review it carefully before interacting."
        dev.vigil.os.riskengine.model.RiskAction.BLOCK_INTERACTION -> "Avoid interacting with it."
        dev.vigil.os.riskengine.model.RiskAction.QUARANTINE -> "Do not interact; Vigil treats it as hostile."
    }

    /** "a, b and c" / "a, b, c and d" — the flag-and-last-join users expect. */
    private fun humanList(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        2 -> "${items[0]} and ${items[1]}"
        else -> items.dropLast(1).joinToString(", ") + " and " + items.last()
    }

    private const val MAX_REASONS = 3
}
