package dev.vigil.os.backend.cloud

import dev.vigil.os.cloudai.CloudAiException
import dev.vigil.os.cloudai.CloudAnalysisPayload
import dev.vigil.os.cloudai.CloudAiProvider
import dev.vigil.os.cloudai.Redaction
import dev.vigil.os.cloudai.toRiskSignal
import dev.vigil.os.riskengine.RiskEngine
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.event.SecurityEventStore
import dev.vigil.os.riskengine.model.RiskEvaluationInput
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.riskengine.model.SignalSource
import java.io.IOException

/** A completed second opinion, ready for display and persistence. */
data class SecondOpinionResult(
    /** One-plain-sentence verdict, e.g. "This looks like a phishing attempt.". */
    val verdict: String,
    /** Short human-readable reasons supporting the verdict. */
    val reasons: List<String>,
    /** What the user should do, in plain language. */
    val advice: String,
    /** The provider's own rationale, kept for the technical disclosure. */
    val rationale: String,
    /** New score/band after the deterministic engine re-evaluated with the result. */
    val newScore: Int,
    val newBandLabel: String,
)

/**
 * User-initiated "Ask for a second opinion".
 *
 * Flow: the original event's finding plus the minimum relevant content is
 * redacted, sent to the configured service, parsed, converted into advisory
 * [RiskSignal]s and re-evaluated by Vigil's own deterministic engine — the
 * remote model never sets verdicts or performs actions directly. The stored
 * event is updated in place so the alert reflects the deeper analysis.
 */
class SecondOpinionService(
    private val provider: CloudAiProvider,
    private val engine: RiskEngine,
    private val eventStore: SecurityEventStore,
    /** Honours the user's redaction preference, evaluated per request. */
    private val redact: () -> Boolean = { true },
    /**
     * Diagnostics hook: success, latency, failure kind, automatic flag and
     * the excerpt that was sent (already redacted). Developer UI only.
     */
    private val onCompleted: (ok: Boolean, latencyMs: Long, failureKind: String?, automatic: Boolean, excerpt: String) -> Unit =
        { _, _, _, _, _ -> },
) {

    /** True when the button should be offered for this event. */
    fun isAvailableFor(event: SecurityEvent): Boolean =
        provider.isConfigured &&
            event.decisionPath != "ERROR" &&
            event.category in SUPPORTED_CATEGORIES

    /**
     * Runs the second opinion for [event] and returns the result.
     * Failures raise [CloudAiException]; the UI maps [CloudAiException.kind]
     * to one honest human sentence and never shows raw errors.
     *
     * [automatic] marks requests Vigil made on its own (Automatic/Always
     * modes) so the alert can show where the deeper check came from.
     */
    suspend fun request(event: SecurityEvent, automatic: Boolean = false): SecondOpinionResult {
        require(event.category in SUPPORTED_CATEGORIES) {
            "Second opinions are not offered for ${event.category} findings"
        }

        // In-flight marker so a concurrent or restarted request never
        // duplicates work; cleared on completion or failure below.
        markPending(event, automatic)

        val excerpt = buildExcerpt(event)
        val redactNow = redact()
        val payload = CloudAnalysisPayload(
            requestId = "second-opinion-${event.id}",
            category = event.category.name,
            title = event.title,
            excerpt = if (redactNow) Redaction.redact(excerpt) else excerpt,
            metadata = if (redactNow) {
                Redaction.redactMap(buildMetadata(event))
            } else {
                buildMetadata(event)
            },
        )

        val startedAt = System.currentTimeMillis()
        return try {
            val result = runSecondOpinion(event, payload, automatic)
            onCompleted(true, System.currentTimeMillis() - startedAt, null, automatic, payload.excerpt)
            result
        } catch (e: CloudAiException) {
            onCompleted(false, System.currentTimeMillis() - startedAt, e.kind.name, automatic, payload.excerpt)
            markFailed(event, e.kind.name, automatic)
            throw e
        } catch (e: IOException) {
            onCompleted(false, System.currentTimeMillis() - startedAt, "NETWORK", automatic, payload.excerpt)
            markFailed(event, "NETWORK", automatic)
            throw e
        }
    }

    private suspend fun markPending(event: SecurityEvent, automatic: Boolean) {
        runCatching {
            eventStore.add(
                event.copy(
                    secondOpinionStatus = dev.vigil.os.riskengine.event.SecondOpinionStatus.PENDING,
                    secondOpinionError = null,
                    secondOpinionAutomatic = automatic,
                ),
            )
        }
    }

    private suspend fun markFailed(event: SecurityEvent, error: String, automatic: Boolean) {
        runCatching {
            eventStore.add(
                event.copy(
                    secondOpinionStatus = dev.vigil.os.riskengine.event.SecondOpinionStatus.FAILED,
                    secondOpinionError = error,
                    secondOpinionAutomatic = automatic,
                ),
            )
        }
    }

    private suspend fun runSecondOpinion(
        event: SecurityEvent,
        payload: CloudAnalysisPayload,
        automatic: Boolean,
    ): SecondOpinionResult {
        val response = provider.analyze(payload)
        val advisory = response.signals.map { it.toRiskSignal(event.category) }
        if (advisory.isEmpty()) {
            throw CloudAiException(
                "The service returned no findings",
                dev.vigil.os.cloudai.CloudFailureKind.MALFORMED_RESPONSE,
            )
        }

        // The deterministic engine — not the remote model — decides what the
        // second opinion means for the verdict.
        val verdict = engine.evaluate(
            RiskEvaluationInput(
                category = event.category,
                title = event.title,
                signals = advisory,
                context = mapOf("decisionPath" to "SECOND_OPINION"),
            ),
        )

        val result = SecondOpinionResult(
            verdict = secondOpinionVerdict(verdict.band, response.rationale, advisory),
            reasons = advisory.mapNotNull { it.detail?.takeIf(String::isNotBlank) }.ifEmpty {
                advisory.map { it.label }
            },
            advice = dev.vigil.os.riskengine.UserLanguage.actionAdvice(verdict.recommendedAction),
            rationale = response.rationale,
            newScore = verdict.score,
            newBandLabel = verdict.band.label,
        )

        // Persist on the event so the result survives restarts and shows in
        // the alert without a fresh request.
        val updated = event.copy(
            score = verdict.score,
            band = verdict.band,
            recommendedAction = verdict.recommendedAction,
            summary = verdict.summary,
            explanation = dev.vigil.os.riskengine.Explanations.explain(verdict),
            contributions = event.contributions + verdict.contributions.map {
                dev.vigil.os.riskengine.event.PersistedContribution(
                    it.signalId,
                    it.label,
                    it.points,
                    it.source.name,
                )
            },
            secondOpinionVerdict = result.verdict,
            secondOpinionReasons = result.reasons.take(5),
            secondOpinionAdvice = result.advice,
            secondOpinionStatus = dev.vigil.os.riskengine.event.SecondOpinionStatus.COMPLETED,
            secondOpinionError = null,
            secondOpinionAutomatic = automatic,
        )
        eventStore.add(updated)

        return result
    }

    /**
     * Connection test used by the setup screen. Returns null on success or
     * one human-readable sentence on failure. Never throws.
     */
    suspend fun testConnection(config: dev.vigil.os.cloudai.CloudRuntimeConfig?): String? = try {
        val provider = if (config != null) {
            dev.vigil.os.cloudai.HttpCloudAiProvider(runtimeConfig = config)
        } else {
            this.provider
        }
        provider.analyze(
            CloudAnalysisPayload(
                requestId = "connection-test",
                category = "SYSTEM",
                title = "Connection test",
                excerpt = "Vigil connection test. Respond with an empty signals list.",
            ),
        )
        null
    } catch (e: CloudAiException) {
        e.userMessage()
    } catch (e: IOException) {
        "Vigil couldn't reach the service. Check your connection and try again."
    }

    /** Minimum relevant content only — never history, never unrelated data. */
    private fun buildExcerpt(event: SecurityEvent): String = when (event.category) {
        dev.vigil.os.riskengine.model.RiskCategory.APPLICATION ->
            "Finding: ${event.summary}. Target app package: ${event.detail.take(120)}. " +
                "Observed signals: ${event.contributions.joinToString("; ") { it.label }}."
        else -> "${event.summary}. Content: ${event.detail.take(400)}."
    }

    /** Signals already found locally, so the analyst knows what to verify. */
    private fun buildMetadata(event: SecurityEvent): Map<String, String> {
        val local = event.contributions.take(6).joinToString("; ") { c ->
            "${c.label} (+${"%.0f".format(c.points)} ${c.source})"
        }
        val meta = mutableMapOf(
            "localFinding" to event.summary.take(300),
            "localSignals" to local,
            "priorScore" to "${event.score}/100",
        )
        event.sourcePackage?.let { meta["sourcePackage"] = it }
        return meta
    }

    private fun secondOpinionVerdict(
        band: dev.vigil.os.riskengine.model.RiskBand,
        rationale: String,
        advisory: List<RiskSignal>,
    ): String {
        val lead = when (band) {
            dev.vigil.os.riskengine.model.RiskBand.CRITICAL -> "This is very likely a scam."
            dev.vigil.os.riskengine.model.RiskBand.HIGH -> "This looks like a scam."
            dev.vigil.os.riskengine.model.RiskBand.ELEVATED -> "This has suspicious traits worth treating carefully."
            dev.vigil.os.riskengine.model.RiskBand.LOW -> "This looks mostly harmless, with minor points to note."
            dev.vigil.os.riskengine.model.RiskBand.SECURE -> "No signs of a scam were found."
        }
        val evidence = advisory.firstOrNull()?.detail?.takeIf(String::isNotBlank) ?: rationale
        return if (evidence.isNotBlank()) "$lead $evidence".take(400) else lead
    }

    private companion object {
        val SUPPORTED_CATEGORIES = setOf(
            dev.vigil.os.riskengine.model.RiskCategory.MESSAGING,
            dev.vigil.os.riskengine.model.RiskCategory.LINK,
            dev.vigil.os.riskengine.model.RiskCategory.QR_CODE,
            dev.vigil.os.riskengine.model.RiskCategory.APPLICATION,
            dev.vigil.os.riskengine.model.RiskCategory.PERMISSION,
        )
    }
}

/** Maps a provider failure to the one sentence users actually see. */
fun CloudAiException.userMessage(): String = when (kind) {
    dev.vigil.os.cloudai.CloudFailureKind.NOT_CONFIGURED ->
        "Advanced analysis isn't set up on this device."
    dev.vigil.os.cloudai.CloudFailureKind.AUTH_FAILED ->
        "The service rejected the API key. Check it in Settings."
    dev.vigil.os.cloudai.CloudFailureKind.REQUEST_REJECTED ->
        "The service refused this request. It may be rate-limited or the address may be wrong."
    dev.vigil.os.cloudai.CloudFailureKind.MALFORMED_RESPONSE ->
        "The service answered in a form Vigil couldn't understand."
    dev.vigil.os.cloudai.CloudFailureKind.NETWORK ->
        "Vigil couldn't reach the service. Check your connection and try again."
}
