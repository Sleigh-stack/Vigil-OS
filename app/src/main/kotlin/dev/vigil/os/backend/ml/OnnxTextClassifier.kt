package dev.vigil.os.backend.ml

import android.content.Context
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import dev.vigil.os.localai.LocalModelProvider
import dev.vigil.os.localai.ModelLabel
import dev.vigil.os.localai.ModelPrediction
import dev.vigil.os.riskengine.model.RiskCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.LongBuffer
import java.util.concurrent.atomic.AtomicLong

/** Honest, measured model diagnostics for the developer console. */
data class ModelDiagnostics(
    val loaded: Boolean,
    val loadError: String?,
    val loadTimeMs: Long?,
    val inferenceCount: Long,
    val lastInferenceMs: Long?,
)

/**
 * Real on-device text classifier: a fine-tuned MobileBERT-family encoder
 * (google/bert_uncased_L-2_H-128_A-2, Apache-2.0) trained on the Apache-2.0
 * ealvaradob/phishing-dataset for binary message-risk classification,
 * exported to dynamically-quantized ONNX int8 (see docs/model-card.json for
 * the full provenance card and measured metrics).
 *
 * Inference runs entirely on-device via ONNX Runtime; nothing is transmitted.
 * Loading is lazy and background-dispatched. If the asset or runtime is
 * unavailable, [isAvailable] is false and callers degrade to rules-only
 * detection — a model failure never turns into a false "safe" verdict
 * (classify returns null, which the detector treats as "no model signal").
 */
class OnnxTextClassifier(
    context: Context,
    private val maxSequenceLength: Int = 96,
) : LocalModelProvider {

    private val appContext = context.applicationContext

    @Volatile
    private var session: OrtSession? = null

    @Volatile
    private var tokenizer: WordPieceTokenizer? = null

    @Volatile
    private var loadError: String? = null

    @Volatile
    private var loadTimeMs: Long? = null

    private val inferenceCount = AtomicLong()

    private val lastInferenceMs = AtomicLong(-1L)

    /** Real, measured diagnostics — never fabricated. Developer mode only. */
    fun diagnostics(): ModelDiagnostics = ModelDiagnostics(
        loaded = session != null,
        loadError = loadError,
        loadTimeMs = loadTimeMs,
        inferenceCount = inferenceCount.get(),
        lastInferenceMs = lastInferenceMs.get().takeIf { it >= 0 },
    )

    private val ortEnvironment: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    override val descriptor: String =
        "vigil-text-classifier (MobileBERT-family int8, on-device, ${MODEL_ASSET.substringAfterLast('/')})"

    override val isAvailable: Boolean
        get() = loadSession() != null

    override suspend fun classify(content: String, category: RiskCategory?): ModelPrediction? =
        withContext(Dispatchers.Default) {
            val sess = loadSession() ?: return@withContext null
            val tok = tokenizer ?: return@withContext null

            val encoding = tok.encode(content, maxSequenceLength)
            val shape = longArrayOf(1, maxSequenceLength.toLong())
            fun toLongs(values: IntArray) = LongArray(values.size) { values[it].toLong() }
            val inputs = mapOf(
                "input_ids" to OnnxTensor.createTensor(
                    ortEnvironment,
                    LongBuffer.wrap(toLongs(encoding.inputIds)),
                    shape,
                ),
                "attention_mask" to OnnxTensor.createTensor(
                    ortEnvironment,
                    LongBuffer.wrap(toLongs(encoding.attentionMask)),
                    shape,
                ),
                "token_type_ids" to OnnxTensor.createTensor(
                    ortEnvironment,
                    LongBuffer.wrap(toLongs(encoding.tokenTypeIds)),
                    shape,
                ),
            )
            try {
                val startedAt = System.nanoTime()
                sess.run(inputs).use { results ->
                    val logits = (results.get(0) as OnnxTensor).floatBuffer
                    val inferenceMs = (System.nanoTime() - startedAt) / 1_000_000
                    inferenceCount.incrementAndGet()
                    lastInferenceMs.set(inferenceMs)
                    if (inferenceMs > SLOW_INFERENCE_LOG_MS) {
                        android.util.Log.i(TAG, "on-device analysis took ${inferenceMs}ms")
                    }
                    // Two-class softmax over [benign, phishing].
                    val benign = logits.get(0).toDouble()
                    val phish = logits.get(1).toDouble()
                    val maxExp = maxOf(benign, phish)
                    val eBenign = kotlin.math.exp(benign - maxExp)
                    val ePhish = kotlin.math.exp(phish - maxExp)
                    val pPhish = ePhish / (eBenign + ePhish)
                    ModelPrediction(
                        labels = listOf(
                            ModelLabel(LABEL_BENIGN, 1.0 - pPhish),
                            ModelLabel(LABEL_PHISHING, pPhish),
                        ),
                        inferenceTimeMs = inferenceMs,
                        modelVersion = MODEL_VERSION,
                    )
                }
            } catch (t: Throwable) {
                loadError = t.message
                null // "no model signal this round", never "safe"
            } finally {
                inputs.values.forEach { runCatching { it.close() } }
            }
        }

    override fun close() {
        runCatching { session?.close() }
        session = null
    }

    /** Loads tokenizer + session once; returns null instead of throwing on failure. */
    private fun loadSession(): OrtSession? {
        session?.let { return it }
        return synchronized(this) {
            if (session != null) {
                session
            } else {
                val result = runCatching {
                    val tok = appContext.assets.open(VOCAB_ASSET).bufferedReader(Charsets.UTF_8).readLines()
                        .let(WordPieceTokenizer::fromVocabLines)
                    val loadStarted = android.os.SystemClock.elapsedRealtime()
                    val modelBytes = appContext.assets.open(MODEL_ASSET).use { it.readBytes() }
                    val created = ortEnvironment.createSession(modelBytes)
                    tokenizer = tok
                    loadTimeMs = android.os.SystemClock.elapsedRealtime() - loadStarted
                    android.util.Log.i(TAG, "on-device model loaded in ${loadTimeMs}ms")
                    created
                }
                result
                    .onFailure { loadError = it.message }
                    .getOrNull()
                    ?.also { session = it }
            }
        }
    }

    private companion object {
        const val TAG = "VigilModel"
        const val MODEL_ASSET = "model/vigil-text-classifier-int8.onnx"
        const val VOCAB_ASSET = "model/vocab.txt"
        const val MODEL_VERSION = "vigil-text-classifier-v1"
        const val LABEL_BENIGN = "benign"
        const val LABEL_PHISHING = "phishing"
        const val SLOW_INFERENCE_LOG_MS = 40L
    }
}
