package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.model.DecisionPath
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskEvaluationInput
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.riskengine.model.RiskVerdict
import dev.vigil.os.riskengine.model.Severity
import dev.vigil.os.riskengine.model.SignalContribution
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.cancellation.CancellationException

/**
 * Contract for Vigil's deterministic risk engine. Implementations must be
 * pure: same input, same output, no network, no model inference.
 */
interface RiskEngine {
    suspend fun evaluate(input: RiskEvaluationInput): RiskVerdict
}

/**
 * Reference rules engine (profile `vigil-rules-v1`).
 *
 * Scoring model:
 *  - each signal contributes `weight * confidence * 100` points
 *  - identical signals (same id) are collapsed so a detector cannot stack
 *    the same evidence several times
 *  - independent evidence interacts: three or more distinct high-confidence
 *    signals add a small correlation bonus, reflecting real phishing patterns
 *    where urgency + credential ask + unfamiliar sender appear together
 *  - the total is clamped to 0..100
 *
 * The action mapping is intentionally conservative: only [RiskBand.CRITICAL]
 * scores produce blocking actions, and everything at or above ELEVATED is
 * surfaced to the user. AI output influences scores only through signals.
 */
class RulesRiskEngine(
    private val clock: () -> Long = System::currentTimeMillis,
) : RiskEngine {

    override suspend fun evaluate(input: RiskEvaluationInput): RiskVerdict {
        try {
            // No signals is a legitimate outcome — a genuinely clean message —
            // not an error. Produce a deterministic clean verdict instead of
            // throwing (which used to surface as "Analysis error" in the UI).
            if (input.signals.isEmpty()) {
                return RiskVerdict(
                    score = 0,
                    band = RiskBand.SECURE,
                    recommendedAction = RiskAction.ALLOW,
                    contributions = emptyList(),
                    summary = "${input.title}: no risk indicators found.",
                    decisionPath = DecisionPath.RULES_ONLY,
                    evaluatedAtEpochMs = clock(),
                    confidence = 0.85,
                    severity = Severity.MINIMAL,
                )
            }
            val contributions = collapseAndScore(input.signals)
            var total = contributions.sumOf { it.points }

            val distinctStrongSignals = input.signals
                .filter { it.confidence >= STRONG_CONFIDENCE && it.weight >= STRONG_WEIGHT }
                .distinctBy { it.label }
            if (distinctStrongSignals.size >= CORRELATION_THRESHOLD) {
                total += CORRELATION_BONUS * (distinctStrongSignals.size - CORRELATION_THRESHOLD + 1)
            }

            val score = total.coerceIn(0.0, 100.0).toInt()
            val band = RiskBand.forScore(score)
            return RiskVerdict(
                score = score,
                band = band,
                recommendedAction = actionFor(band),
                contributions = contributions,
                summary = summarize(band, score, input, contributions),
                decisionPath = decisionPathFor(input.signals),
                evaluatedAtEpochMs = clock(),
                confidence = confidenceFor(input.signals, contributions),
                severity = severityFor(score, contributions),
            )
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw e
        }
    }

    private fun collapseAndScore(signals: List<RiskSignal>): List<SignalContribution> =
        signals
            .groupBy { it.id }
            .map { (_, group) ->
                val signal = group.maxBy { it.weight * it.confidence }
                SignalContribution(
                    signalId = signal.id,
                    label = signal.label,
                    points = signal.weight * signal.confidence * 100.0,
                    source = signal.source,
                )
            }
            .sortedByDescending { it.points }

    private fun actionFor(band: RiskBand): RiskAction = when (band) {
        RiskBand.SECURE -> RiskAction.ALLOW
        RiskBand.LOW -> RiskAction.MONITOR
        RiskBand.ELEVATED -> RiskAction.WARN_USER
        RiskBand.HIGH -> RiskAction.BLOCK_INTERACTION
        RiskBand.CRITICAL -> RiskAction.QUARANTINE
    }

    /**
     * Verdict confidence (0..1), deliberately kept away from 0 and 1:
     *  - the dominant signal's strength (weight × confidence) contributes most;
     *  - independent corroborating signals add a smaller, capped term;
     *  - a verdict resting on one weak signal stays near the middle, which is
     *    what drives cloud escalation for genuinely ambiguous events.
     */
    private fun confidenceFor(signals: List<RiskSignal>, contributions: List<SignalContribution>): Double {
        val dominant = contributions.maxOfOrNull { it.points } ?: 0.0
        val strength = (dominant / 100.0).coerceIn(0.0, 1.0)
        val independent = contributions.size.coerceAtMost(5)
        val spread = (independent - 1) * 0.05
        return (0.5 + 0.4 * strength + spread).coerceIn(0.25, 0.95)
    }

    /** Severity reflects the score first, then how strong the evidence behind it is. */
    private fun severityFor(score: Int, contributions: List<SignalContribution>): Severity = when {
        score >= 80 -> Severity.CRITICAL
        score >= 60 -> Severity.HIGH
        score >= 40 -> Severity.MODERATE
        score >= 20 -> Severity.LOW
        else -> if (contributions.any { it.points >= 15.0 }) Severity.LOW else Severity.MINIMAL
    }

    private fun decisionPathFor(signals: List<RiskSignal>): DecisionPath = when {
        signals.any { it.source == dev.vigil.os.riskengine.model.SignalSource.CLOUD_AI } ->
            DecisionPath.RULES_WITH_CLOUD_ESCALATION
        signals.any { it.source == dev.vigil.os.riskengine.model.SignalSource.LOCAL_DETECTOR } ->
            DecisionPath.RULES_WITH_LOCAL_AI
        else -> DecisionPath.RULES_ONLY
    }

    private fun summarize(
        band: RiskBand,
        score: Int,
        input: RiskEvaluationInput,
        contributions: List<SignalContribution>,
    ): String {
        val top = contributions.take(2).joinToString("; ") { it.label.lowercase() }
        return "${input.title}: ${band.label} at $score/100, driven by $top."
    }

    private companion object {
        const val STRONG_CONFIDENCE = 0.6
        const val STRONG_WEIGHT = 0.5
        const val CORRELATION_THRESHOLD = 3
        const val CORRELATION_BONUS = 6.0
    }
}
