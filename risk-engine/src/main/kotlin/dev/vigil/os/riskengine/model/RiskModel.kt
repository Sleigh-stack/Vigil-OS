package dev.vigil.os.riskengine.model

/**
 * One observable fact about an activity under evaluation.
 *
 * [weight] expresses how dangerous this signal is on its own (0..1).
 * [confidence] expresses how sure the producing detector is (0..1).
 * The engine multiplies the two so that a dramatic-but-uncertain signal
 * cannot dominate the score.
 */
data class RiskSignal(
    val id: String,
    val category: RiskCategory,
    val label: String,
    val weight: Double,
    val confidence: Double,
    val source: SignalSource,
    val detail: String? = null,
) {
    init {
        require(weight in 0.0..1.0) { "weight must be in [0,1]: $weight" }
        require(confidence in 0.0..1.0) { "confidence must be in [0,1]: $confidence" }
    }
}

/** Everything the engine needs to produce a verdict for one event. */
data class RiskEvaluationInput(
    val category: RiskCategory,
    val title: String,
    val signals: List<RiskSignal>,
    val context: Map<String, String> = emptyMap(),
)

/** Transparent record of how much a single signal moved the score. */
data class SignalContribution(
    val signalId: String,
    val label: String,
    val points: Double,
    val source: SignalSource,
)

/** Where the decision came from, for auditability in the UI and logs. */
enum class DecisionPath {
    RULES_ONLY,
    RULES_WITH_LOCAL_AI,
    RULES_WITH_CLOUD_ESCALATION,
}

/**
 * Final, deterministic result. An LLM may contribute signals, but it never
 * produces this object directly — that keeps security decisions auditable.
 *
 * [confidence] (0..1) expresses how much the engine trusts its own verdict:
 * it grows with the dominant signal's strength and with the number of
 * independent corroborating signals, and stays low when the verdict rests on
 * a single weak piece of evidence — which is what drives cloud escalation.
 */
data class RiskVerdict(
    val score: Int,
    val band: RiskBand,
    val recommendedAction: RiskAction,
    val contributions: List<SignalContribution>,
    val summary: String,
    val decisionPath: DecisionPath,
    val evaluatedAtEpochMs: Long,
    val confidence: Double = 0.5,
    val severity: Severity = Severity.MODERATE,
)
