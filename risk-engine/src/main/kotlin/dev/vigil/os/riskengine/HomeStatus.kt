package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory

/**
 * The answer to the three dashboard questions — am I protected, did Vigil
 * find anything, do I need to do anything — derived from stored events.
 * No scores, no bands, no machinery: three plain states.
 */
sealed interface HomeStatus {

    /** 🟢 You're protected. Nothing needs your attention. */
    data object AllClear : HomeStatus

    /** 🟡 Something needs your attention. */
    data class NeedsAttention(
        val headline: String,
        val items: List<String>,
    ) : HomeStatus

    /** 🔴 Vigil found something serious. */
    data class Serious(
        val headline: String,
        val summary: String,
    ) : HomeStatus

    companion object {

        /** Live (non-seed, non-error, unhandled) events only. */
        fun liveEvents(events: List<SecurityEvent>): List<SecurityEvent> =
            events.filter {
                !it.id.startsWith("seed-") &&
                    it.decisionPath != "ERROR" &&
                    !it.handled
            }

        /**
         * Derives the home state. Precedence: serious → attention → clear.
         * A serious alert is a HIGH/CRITICAL live event; anything else live
         * that is ELEVATED or worse counts as attention.
         */
        fun from(events: List<SecurityEvent>): HomeStatus {
            val live = liveEvents(events)
            val serious = live.filter { it.band == RiskBand.HIGH || it.band == RiskBand.CRITICAL }
            if (serious.isNotEmpty()) {
                val worst = serious.first()
                return HomeStatus.Serious(
                    headline = "Vigil flagged something risky",
                    summary = UserLanguage.alertSummary(worst),
                )
            }
            val attention = live.filter {
                it.band == RiskBand.ELEVATED ||
                    (it.category == RiskCategory.APPLICATION && it.band != RiskBand.SECURE)
            }
            if (attention.isNotEmpty()) {
                return HomeStatus.NeedsAttention(
                    headline = attentionWord(attention.size),
                    items = attention.map { UserLanguage.alertTitle(it) }.distinct().take(3),
                )
            }
            return HomeStatus.AllClear
        }

        private fun attentionWord(count: Int): String =
            if (count == 1) "1 thing needs your attention" else "$count things need your attention"
    }
}
