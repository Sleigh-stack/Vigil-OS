package dev.vigil.os.riskengine.event

import dev.vigil.os.riskengine.Explanations
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import kotlinx.serialization.Serializable

/**
 * Lifecycle of the second opinion attached to one stored event. Persisted so
 * a request is never duplicated for the same alert — across restarts.
 */
enum class SecondOpinionStatus {
    /** No second opinion requested (yet). */
    NOT_REQUESTED,

    /** A request is in flight; the alert updates when it lands. */
    PENDING,

    /** Completed — the verdict/reasons/advice fields are populated. */
    COMPLETED,

    /** The request failed; local result stands. User may retry manually. */
    FAILED,

    /** The finding type cannot receive a second opinion. */
    UNAVAILABLE,

    /** The user turned advanced analysis off for this alert path. */
    DISABLED,
}

/**
 * A security-relevant occurrence on the device. Events are the single
 * currency of the app: detectors produce them, the risk engine scores them,
 * the store persists them, and the timeline displays them.
 */
@Serializable
data class SecurityEvent(
    val id: String,
    val category: RiskCategory,
    val title: String,
    val detail: String,
    val occurredAtEpochMs: Long,
    val score: Int,
    val band: RiskBand,
    val recommendedAction: RiskAction,
    val summary: String,
    val decisionPath: String,
    val redacted: Boolean = true,

    /**
     * Human-facing, deterministic explanation of the verdict, e.g.
     * "Vigil flagged this because it involves a credential harvesting request
     * and urgency pressure language." Composed from the verdict's
     * contribution ledger so it always matches the actual scoring.
     */
    val explanation: String = "",

    /** Per-signal score contributions, persisted for the explainable detail view. */
    val contributions: List<PersistedContribution> = emptyList(),

    /**
     * Package name of the app the signal came from (notification source,
     * scanned app), when known. Powers alert actions like "open this app's
     * settings". Null when the event is not tied to a specific app.
     */
    val sourcePackage: String? = null,

    /**
     * True when the user has acknowledged this finding ("Mark as handled").
     * Handled events stay in history but no longer drive the home status or
     * active alert counts.
     */
    val handled: Boolean = false,
    /**
     * One-sentence verdict from a completed second opinion, in plain
     * language. Null until a second opinion completes.
     */
    val secondOpinionVerdict: String? = null,
    /** Short reasons supporting the second-opinion verdict. */
    val secondOpinionReasons: List<String> = emptyList(),
    /** Plain-language advice attached to the second-opinion result. */
    val secondOpinionAdvice: String? = null,
    /** Lifecycle state of the second opinion for this alert. */
    val secondOpinionStatus: SecondOpinionStatus = SecondOpinionStatus.NOT_REQUESTED,
    /** Machine-readable failure kind (e.g. AUTH_FAILED) when status is FAILED. */
    val secondOpinionError: String? = null,
    /** True when the second opinion was requested automatically by Vigil. */
    val secondOpinionAutomatic: Boolean = false,
) {
    val severityPoints: Double
        get() = when (band) {
            RiskBand.SECURE -> 0.0
            RiskBand.LOW -> 2.0
            RiskBand.ELEVATED -> 6.0
            RiskBand.HIGH -> 12.0
            RiskBand.CRITICAL -> 20.0
        }

    companion object {
        fun fromVerdict(
            id: String,
            category: RiskCategory,
            title: String,
            detail: String,
            occurredAtEpochMs: Long,
            verdict: dev.vigil.os.riskengine.model.RiskVerdict,
            sourcePackage: String? = null,
        ): SecurityEvent = SecurityEvent(
            id = id,
            category = category,
            title = title,
            detail = detail,
            occurredAtEpochMs = occurredAtEpochMs,
            score = verdict.score,
            band = verdict.band,
            recommendedAction = verdict.recommendedAction,
            summary = verdict.summary,
            decisionPath = verdict.decisionPath.name,
            explanation = Explanations.explain(verdict),
            contributions = verdict.contributions.map {
                PersistedContribution(it.signalId, it.label, it.points, it.source.name)
            },
            sourcePackage = sourcePackage,
        )
    }
}

/** One signal's contribution to the final score, kept with the stored event. */
@Serializable
data class PersistedContribution(
    val signalId: String,
    val label: String,
    val points: Double,
    val source: String,
)
