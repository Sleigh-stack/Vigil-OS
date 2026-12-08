package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.model.RiskBand
import org.junit.Assert.assertEquals
import org.junit.Test

class PostureScorerTest {

    private val now = 1_700_000_000_000

    private fun impact(id: String, points: Double, ageHours: Double) =
        PostureScorer.EventImpact(id, "event-$id", points, now - (ageHours * 3_600_000).toLong())

    @Test
    fun `no events means perfect posture`() {
        val result = PostureScorer.aggregate(emptyList(), now)
        assertEquals(100, result.score)
        assertEquals(RiskBand.SECURE, result.band)
    }

    @Test
    fun `fresh critical event dominates the score`() {
        val result = PostureScorer.aggregate(listOf(impact("c", 20.0, 0.0)), now)
        assertEquals(80, result.score)
        // A fresh critical alert must hold the band at CRITICAL even though
        // the raw score (80) sits at the SECURE boundary of the posture scale.
        assertEquals(RiskBand.CRITICAL, result.band)
    }

    @Test
    fun `old events decay toward zero impact`() {
        // 20-point event after ~6 half-lives (12 days) contributes under 0.5 points.
        val result = PostureScorer.aggregate(listOf(impact("c", 20.0, 288.0)), now)
        assertEquals(100, result.score)
    }

    @Test
    fun `multiple events stack deductions but never go below zero`() {
        val events = (1..10).map { impact("e$it", 20.0, 0.0) }
        val result = PostureScorer.aggregate(events, now)
        assertEquals(0, result.score)
        assertEquals(RiskBand.CRITICAL, result.band)
    }

    @Test
    fun `negligible deductions are omitted from factors`() {
        val result = PostureScorer.aggregate(listOf(impact("tiny", 0.4, 0.0)), now)
        assertEquals(100, result.score)
        assertEquals(0, result.factors.size)
    }
}
