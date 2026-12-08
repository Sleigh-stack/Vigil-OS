package dev.vigil.os.backend.storage

import dev.vigil.os.riskengine.event.PersistedContribution
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskVerdict
import dev.vigil.os.riskengine.model.SignalContribution
import dev.vigil.os.riskengine.model.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mapping correctness for persisted events: a round-trip through the Room
 * entity must preserve everything the alert detail view needs, and rows
 * written by other builds must not crash the app at read time.
 */
class SecurityEventMapperTest {

    private fun sampleEvent(): SecurityEvent {
        val verdict = RiskVerdict(
            score = 62,
            band = RiskBand.HIGH,
            recommendedAction = RiskAction.WARN_USER,
            contributions = listOf(
                SignalContribution("local.credential.ask", "Credential harvesting request", 14.0, SignalSource.LOCAL_DETECTOR),
                SignalContribution("model.phishing", "Model classification: phishing", 11.9, SignalSource.LOCAL_DETECTOR),
            ),
            summary = "s",
            decisionPath = dev.vigil.os.riskengine.model.DecisionPath.RULES_WITH_LOCAL_AI,
            evaluatedAtEpochMs = 1_723_000_000_000,
            confidence = 0.9,
            severity = dev.vigil.os.riskengine.model.Severity.HIGH,
        )
        return SecurityEvent.fromVerdict(
            id = "evt-1",
            category = RiskCategory.MESSAGING,
            title = "Suspicious message",
            detail = "Verify your account now",
            occurredAtEpochMs = 1_723_000_000_000,
            verdict = verdict,
        )
    }

    @Test
    fun `round trip preserves every field the UI reads`() {
        val event = sampleEvent()
        val restored = SecurityEventMapper.toDomain(SecurityEventMapper.toEntity(event))

        assertEquals(event.id, restored.id)
        assertEquals(event.category, restored.category)
        assertEquals(event.title, restored.title)
        assertEquals(event.detail, restored.detail)
        assertEquals(event.occurredAtEpochMs, restored.occurredAtEpochMs)
        assertEquals(event.score, restored.score)
        assertEquals(event.band, restored.band)
        assertEquals(event.recommendedAction, restored.recommendedAction)
        assertEquals(event.summary, restored.summary)
        assertEquals(event.decisionPath, restored.decisionPath)
        assertEquals(event.explanation, restored.explanation)
        assertEquals(event.contributions, restored.contributions)
        assertEquals(event.redacted, restored.redacted)
    }

    @Test
    fun `contributions serialize with their signal source intact`() {
        val entity = SecurityEventMapper.toEntity(sampleEvent())
        assertTrue(entity.contributionsJson.contains("LOCAL_DETECTOR"))
        assertTrue(entity.contributionsJson.contains("local.credential.ask"))
    }

    @Test
    fun `unknown enum names from another build fall back instead of crashing`() {
        val entity = SecurityEventMapper.toEntity(sampleEvent()).copy(
            band = "SOMETHING_NEW",
            category = "FUTURE_CATEGORY",
            recommendedAction = "TELEPORT",
        )
        val restored = SecurityEventMapper.toDomain(entity)
        assertEquals(RiskBand.SECURE, restored.band)
        assertEquals(RiskCategory.SYSTEM, restored.category)
        assertEquals(RiskAction.MONITOR, restored.recommendedAction)
    }

    @Test
    fun `corrupt contribution json degrades to an empty ledger`() {
        val entity = SecurityEventMapper.toEntity(sampleEvent()).copy(contributionsJson = "{not json")
        val restored = SecurityEventMapper.toDomain(entity)
        assertTrue(restored.contributions.isEmpty())
    }
}
