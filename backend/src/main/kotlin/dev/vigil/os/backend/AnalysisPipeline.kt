package dev.vigil.os.backend

import dev.vigil.os.cloudai.CloudAiException
import dev.vigil.os.cloudai.CloudAiProvider
import dev.vigil.os.cloudai.CloudAnalysisPayload
import dev.vigil.os.cloudai.CloudEscalationPolicy
import dev.vigil.os.cloudai.Redaction
import dev.vigil.os.cloudai.toRiskSignal
import dev.vigil.os.localai.AnalysisRequest
import dev.vigil.os.localai.LocalDetector
import dev.vigil.os.qranalysis.QrPayloadAnalyzer
import dev.vigil.os.riskengine.RiskEngine
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.event.SecurityEventStore
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskEvaluationInput
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.urlanalysis.UrlAnalysisInput
import dev.vigil.os.urlanalysis.UrlAnalyzer

/**
 * The single entry point from "something happened on the device" to a stored,
 * scored [SecurityEvent].
 *
 * Flow:
 *  1. the local detector performs a fast, offline pass
 *  2. link content is additionally run through the URL analyzer
 *  3. if the escalation policy allows and the provider is configured, the
 *     redacted excerpt is escalated; failures degrade to local-only
 *  4. the deterministic risk engine produces the verdict
 *  5. the event is persisted to the store and surfaced to the UI
 *
 * The pipeline never lets the cloud model decide an action — it only
 * contributes signals the engine weighs.
 */
class AnalysisPipeline(
    private val localDetector: LocalDetector,
    private val urlAnalyzer: UrlAnalyzer,
    private val qrPayloadAnalyzer: QrPayloadAnalyzer?,
    private val escalationPolicy: CloudEscalationPolicy,
    private val cloudProvider: CloudAiProvider?,
    private val riskEngine: RiskEngine,
    private val eventStore: SecurityEventStore,
    private val logger: VigilLogger,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Invoked after each successfully stored event (not for error fallbacks). */
    private val onEventStored: (suspend (SecurityEvent) -> Unit)? = null,
) {

    /**
     * Live pipeline counters for the developer diagnostics. Real measurements,
     * never fabricated: local analyses, cloud escalations, cloud failures and
     * model-fallback (detector degraded) rounds.
     */
    data class Stats(
        val localAnalyses: Int,
        val cloudEscalations: Int,
        val cloudFailures: Int,
    )

    private val _stats = kotlinx.coroutines.flow.MutableStateFlow(Stats(0, 0, 0))

    /** Observed pipeline statistics (developer mode only). */
    val stats: kotlinx.coroutines.flow.StateFlow<Stats> = _stats

    /**
     * Local-pass observations per event id, consumed by the second-opinion
     * gating policy (model uncertainty, rules/model disagreement). Bounded:
     * cleared wholesale when it grows past the cap — entries are advisory
     * only and short-lived.
     */
    private val passInputs = java.util.concurrent.ConcurrentHashMap<String, dev.vigil.os.backend.cloud.LocalPassInputs>()

    /** Gating inputs recorded during the local pass for [eventId]. */
    fun localInputsFor(eventId: String): dev.vigil.os.backend.cloud.LocalPassInputs =
        passInputs[eventId] ?: dev.vigil.os.backend.cloud.LocalPassInputs()

    private fun record(localRun: Boolean = false, cloudOk: Boolean = false, cloudFailed: Boolean = false) {
        val s = _stats.value
        _stats.value = s.copy(
            localAnalyses = s.localAnalyses + if (localRun) 1 else 0,
            cloudEscalations = s.cloudEscalations + if (cloudOk) 1 else 0,
            cloudFailures = s.cloudFailures + if (cloudFailed) 1 else 0,
        )
    }

    /**
     * Analyzes text end-to-end. When [localOnly] is true the cloud tier is
     * skipped entirely — used by always-on sources (notifications, shared
     * messages) where automatic analysis must never transmit content.
     */
    suspend fun analyzeText(request: AnalysisRequest, localOnly: Boolean = false): SecurityEvent = try {
        val local = localDetector.analyze(request)

        val signals = mutableListOf<RiskSignal>().apply { addAll(local.signals) }

        if (request.category == RiskCategory.LINK) {
            val urlResult = urlAnalyzer.analyze(UrlAnalysisInput(request.content))
            signals.addAll(urlResult.signals)
        }

        // Record the gating inputs for the second-opinion policy: how sure
        // the local model was, and whether deterministic rules fired while
        // the model saw nothing (one-sided disagreement).
        if (passInputs.size > 256) passInputs.clear()
        val ruleSignals = signals.filter { it.source != dev.vigil.os.riskengine.model.SignalSource.LOCAL_DETECTOR }
        passInputs[request.id] = dev.vigil.os.backend.cloud.LocalPassInputs(
            modelUncertain = local.confidence in 0.40..0.75,
            rulesAndModelDisagree = ruleSignals.isNotEmpty() &&
                local.signals.isEmpty() &&
                local.confidence < 0.80,
        )

        var decisionPath = "LOCAL"
        if (!localOnly && escalationPolicy.shouldEscalate(local)) {
            val provider = checkNotNull(cloudProvider)
            try {
                logger.info(TAG, "Escalating ${request.id} to cloud AI")
                val payload = CloudAnalysisPayload(
                    requestId = request.id,
                    category = request.category.name,
                    title = request.title,
                    excerpt = Redaction.redact(request.content.take(MAX_EXCERPT_LENGTH)),
                    metadata = Redaction.redactMap(request.metadata),
                )
                val response = provider.analyze(payload)
                signals.addAll(response.signals.map { it.toRiskSignal(request.category) })
                decisionPath = "CLOUD_ESCALATED"
                record(cloudOk = true)
            } catch (e: CloudAiException) {
                logger.warn(TAG, "Cloud escalation failed for ${request.id}; continuing local-only", e)
                record(cloudFailed = true)
            }
        } else {
            logger.debug(TAG, "No escalation for ${request.id} (confidence=${local.confidence})")
        }
        record(localRun = true)

        val verdict = riskEngine.evaluate(
            RiskEvaluationInput(
                category = request.category,
                title = request.title,
                signals = signals,
                context = mapOf("decisionPath" to decisionPath, "localReason" to local.reason),
            ),
        )
        val event = SecurityEvent.fromVerdict(
            id = request.id,
            category = request.category,
            title = request.title,
            detail = request.content.take(MAX_DETAIL_LENGTH),
            occurredAtEpochMs = clock(),
            verdict = verdict,
            sourcePackage = request.metadata[MetadataKeys.SOURCE_PACKAGE],
        )
        eventStore.add(event)
        logger.info(TAG, "Scored ${request.id}: ${verdict.band.label} (${verdict.score}/100, $decisionPath)")
        onEventStored?.invoke(event)
        event
    } catch (e: java.util.concurrent.CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.error(TAG, "Analysis failed for ${request.id}", e)
        val fallback = SecurityEvent(
            id = request.id,
            category = RiskCategory.SYSTEM,
            title = "Analysis error",
            detail = "Vigil could not complete analysis for '${request.title}'.",
            occurredAtEpochMs = clock(),
            score = 0,
            band = dev.vigil.os.riskengine.model.RiskBand.SECURE,
            recommendedAction = dev.vigil.os.riskengine.model.RiskAction.MONITOR,
            summary = "Analysis failed; the event was kept un-scored. Check diagnostics.",
            decisionPath = "ERROR",
        )
        eventStore.add(fallback)
        fallback
    }

    suspend fun analyzeQrPayload(requestId: String, payload: String): SecurityEvent {
        val analyzer = qrPayloadAnalyzer
            ?: error("QR analysis requires a QrPayloadAnalyzer; none was configured")
        val result = analyzer.analyze(payload)

        // Malformed or inert payloads produce no signals; the engine requires
        // at least one signal, so a clean synthetic verdict is used instead.
        val verdict = if (result.signals.isEmpty()) {
            dev.vigil.os.riskengine.model.RiskVerdict(
                score = 0,
                band = dev.vigil.os.riskengine.model.RiskBand.SECURE,
                recommendedAction = dev.vigil.os.riskengine.model.RiskAction.ALLOW,
                contributions = emptyList(),
                summary = result.summary,
                decisionPath = dev.vigil.os.riskengine.model.DecisionPath.RULES_ONLY,
                evaluatedAtEpochMs = clock(),
                confidence = 0.85,
                severity = dev.vigil.os.riskengine.model.Severity.MINIMAL,
            )
        } else {
            riskEngine.evaluate(
                RiskEvaluationInput(
                    category = RiskCategory.QR_CODE,
                    title = "QR scan: ${result.payloadType}",
                    signals = result.signals,
                    context = mapOf("payloadType" to result.payloadType),
                ),
            )
        }
        val event = SecurityEvent.fromVerdict(
            id = requestId,
            category = RiskCategory.QR_CODE,
            title = "QR scan: ${result.payloadType}",
            detail = payload.take(MAX_DETAIL_LENGTH),
            occurredAtEpochMs = clock(),
            verdict = verdict,
        )
        eventStore.add(event)
        onEventStored?.invoke(event)
        return event
    }

    private companion object {
        const val TAG = "AnalysisPipeline"
        const val MAX_EXCERPT_LENGTH = 600
        const val MAX_DETAIL_LENGTH = 280
    }
}

/** Metadata keys understood by the pipeline and its sources. */
object MetadataKeys {
    /** Package the analyzed content came from; propagated to the stored event. */
    const val SOURCE_PACKAGE = "sourcePackage"
}
