package dev.vigil.os.localai

import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskSignal

/**
 * Contract for an on-device inference engine (ONNX/LiteRT/MLKit models…).
 *
 * A model provider classifies raw content into candidate labels with
 * confidences; it never decides actions or scores. The active detector
 * converts model output into [RiskSignal]s the deterministic engine weighs.
 *
 * Swapping models later is a matter of implementing this interface — no
 * caller changes. Production binds a real classifier; a provider whose
 * model is unavailable reports `isAvailable = false` so callers degrade
 * to rules-only detection honestly.
 */
interface LocalModelProvider {
    /** Human-readable model identity surfaced in the UI and diagnostics. */
    val descriptor: String

    /**
     * True when the provider can run inference right now. A provider whose
     * model file is missing returns false instead of throwing, so callers
     * degrade to rules-only detection.
     */
    val isAvailable: Boolean

    /**
     * Classifies [content] into scored candidate labels, optionally narrowed
     * by [category]. Returns null on internal failure — callers treat that as
     * "no model signal this round", never as "content is safe".
     */
    suspend fun classify(content: String, category: RiskCategory?): ModelPrediction?

    /** Releases model resources; safe to call more than once. */
    fun close() {}
}

/** One scored candidate label from a model prediction. */
data class ModelLabel(val label: String, val confidence: Double)

/** Structured output of a model classification pass. */
data class ModelPrediction(
    val labels: List<ModelLabel>,
    val inferenceTimeMs: Long,
    val modelVersion: String,
)
