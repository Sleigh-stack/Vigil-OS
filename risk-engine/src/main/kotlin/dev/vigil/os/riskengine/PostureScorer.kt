package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.model.RiskBand
import kotlin.math.roundToInt

/**
 * Aggregates individual verdicts into the single "device posture" score
 * shown on the dashboard.
 *
 * Recent events reduce the score by severity; older events decay with a
 * [HALF_LIFE_HOURS] half-life. Two rules keep the result honest:
 *  - the score is rounded, not truncated, so negligible deductions do not
 *    silently show a 99 as anything other than a perfect posture;
 *  - the band is never better than the band of any event whose decayed
 *    penalty still matters (>= 1 point) — ten critical alerts can drain the
 *    score to 0, and that must still read as CRITICAL, not SECURE.
 * The result is deterministic and explainable: [PostureBreakdown] lists each
 * event's contribution for the UI.
 */
object PostureScorer {

    data class PostureBreakdown(
        val score: Int,
        val band: RiskBand,
        val factors: List<String>,
    )

    fun aggregate(
        events: List<EventImpact>,
        nowEpochMs: Long,
    ): PostureBreakdown {
        if (events.isEmpty()) {
            return PostureBreakdown(100, RiskBand.SECURE, emptyList())
        }
        val factors = mutableListOf<String>()
        var score = 100.0
        var floorBand = RiskBand.SECURE
        for (event in events) {
            val ageHours = ((nowEpochMs - event.occurredAtEpochMs) / 3_600_000.0).coerceAtLeast(0.0)
            val decay = 0.5.pow(ageHours / HALF_LIFE_HOURS)
            val penalty = event.severityPoints * decay
            if (penalty >= 0.5) {
                factors.add("-${penalty.toInt()}: ${event.label}")
            }
            score -= penalty
            if (penalty >= 1.0) {
                bandForSeverity(event.severityPoints)?.let { floorBand = maxOf(floorBand, it) }
            }
        }
        val finalScore = score.coerceIn(0.0, 100.0).roundToInt()
        val band = maxOf(postureBandFor(finalScore), floorBand)
        return PostureBreakdown(finalScore, band, factors)
    }

    /** A single security event's contribution to posture. */
    data class EventImpact(
        val id: String,
        val label: String,
        val severityPoints: Double,
        val occurredAtEpochMs: Long,
    )

    private fun bandForSeverity(points: Double): RiskBand? = when {
        points >= 20.0 -> RiskBand.CRITICAL
        points >= 12.0 -> RiskBand.HIGH
        points >= 6.0 -> RiskBand.ELEVATED
        points >= 2.0 -> RiskBand.LOW
        else -> null
    }

    /**
     * Posture scores run opposite to event scores: 100 is a healthy device.
     * RiskBand.forScore must not be reused here — it would label a 99/100
     * posture as CRITICAL.
     */
    private fun postureBandFor(score: Int): RiskBand = when {
        score >= 80 -> RiskBand.SECURE
        score >= 60 -> RiskBand.LOW
        score >= 40 -> RiskBand.ELEVATED
        score >= 20 -> RiskBand.HIGH
        else -> RiskBand.CRITICAL
    }

    private fun Double.pow(n: Double) = Math.pow(this, n)

    private const val HALF_LIFE_HOURS = 48.0
}
