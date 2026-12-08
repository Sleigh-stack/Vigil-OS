package dev.vigil.os.backend.storage

import dev.vigil.os.riskengine.event.PersistedContribution
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Mapping between the domain [SecurityEvent] and the Room entity. Unknown
 * enum names (from a newer/older build reading the same file) fall back to
 * SECURE/MONITOR rather than crashing the app at startup.
 */
internal object SecurityEventMapper {

    private val json = Json { ignoreUnknownKeys = true }

    fun toEntity(event: SecurityEvent): SecurityEventEntity = SecurityEventEntity(
        id = event.id,
        category = event.category.name,
        title = event.title,
        detail = event.detail,
        occurredAtEpochMs = event.occurredAtEpochMs,
        score = event.score,
        band = event.band.name,
        recommendedAction = event.recommendedAction.name,
        summary = event.summary,
        decisionPath = event.decisionPath,
        redacted = event.redacted,
        explanation = event.explanation,
        contributionsJson = json.encodeToString(
            ListSerializer(PersistedContribution.serializer()),
            event.contributions,
        ),
        sourcePackage = event.sourcePackage,
        handled = event.handled,
        secondOpinionVerdict = event.secondOpinionVerdict,
        secondOpinionReasonsJson = json.encodeToString(
            ListSerializer(String.serializer()),
            event.secondOpinionReasons,
        ),
        secondOpinionAdvice = event.secondOpinionAdvice,
        secondOpinionStatus = event.secondOpinionStatus.name,
        secondOpinionError = event.secondOpinionError,
        secondOpinionAutomatic = event.secondOpinionAutomatic,
    )

    fun toDomain(entity: SecurityEventEntity): SecurityEvent {
        val contributions = runCatching {
            json.decodeFromString(
                ListSerializer(PersistedContribution.serializer()),
                entity.contributionsJson,
            )
        }.getOrDefault(emptyList())
        return SecurityEvent(
            id = entity.id,
            category = enumValueOrDefault(entity.category, RiskCategory.SYSTEM),
            title = entity.title,
            detail = entity.detail,
            occurredAtEpochMs = entity.occurredAtEpochMs,
            score = entity.score,
            band = enumValueOrDefault(entity.band, RiskBand.SECURE),
            recommendedAction = enumValueOrDefault(entity.recommendedAction, RiskAction.MONITOR),
            summary = entity.summary,
            decisionPath = entity.decisionPath,
            redacted = entity.redacted,
            explanation = entity.explanation,
            contributions = contributions,
            sourcePackage = entity.sourcePackage,
            handled = entity.handled,
            secondOpinionVerdict = entity.secondOpinionVerdict,
            secondOpinionReasons = runCatching {
                json.decodeFromString(
                    ListSerializer(String.serializer()),
                    entity.secondOpinionReasonsJson,
                )
            }.getOrDefault(emptyList()),
            secondOpinionAdvice = entity.secondOpinionAdvice,
            secondOpinionStatus = enumValueOrDefault(entity.secondOpinionStatus, dev.vigil.os.riskengine.event.SecondOpinionStatus.NOT_REQUESTED),
            secondOpinionError = entity.secondOpinionError,
            secondOpinionAutomatic = entity.secondOpinionAutomatic,
        )
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(name: String, fallback: T): T =
        runCatching { enumValueOf<T>(name) }.getOrDefault(fallback)
}
