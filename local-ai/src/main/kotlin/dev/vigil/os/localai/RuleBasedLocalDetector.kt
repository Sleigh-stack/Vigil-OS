package dev.vigil.os.localai

import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.riskengine.model.SignalSource

/**
 * Content handed to the local detection layer. Implementations must treat
 * this as private-by-default: nothing here should leave the device without
 * the explicit redaction + user consent pipeline in [CloudEscalationPolicy].
 */
data class AnalysisRequest(
    val id: String,
    val category: RiskCategory,
    val title: String,
    val content: String,
    val metadata: Map<String, String> = emptyMap(),
)

/**
 * Result of the fast on-device pass. [confidence] drives escalation:
 * the cloud is only consulted when this is below the policy threshold or
 * the verdict is ambiguous.
 */
data class LocalAnalysis(
    val requestId: String,
    val signals: List<RiskSignal>,
    val confidence: Double,
    val escalate: Boolean,
    val reason: String,
) {
    init {
        require(confidence in 0.0..1.0) { "confidence must be in [0,1]" }
    }
}

/**
 * Contract for the on-device detection layer: fast, offline-capable and
 * privacy-preserving. Implementations combine deterministic rules with an
 * optional [LocalModelProvider]; production builds swap the mock model for a
 * real TFLite/ONNX classifier without changing callers.
 */
interface LocalDetector {
    suspend fun analyze(request: AnalysisRequest): LocalAnalysis

    /** Human-readable description of which local model/rules version is active. */
    val descriptor: String
}

/**
 * Deterministic on-device detector (profile `vigil-local-rules-v1`) with an
 * optional model-provider back-end.
 *
 * Detection combines two evidence sources:
 *  1. high-precision pattern rules (urgency, credential asks, threats, OTP
 *     manipulation, impersonation, prize bait, payment demands, lures, links);
 *  2. an optional on-device [LocalModelProvider] whose labels are mapped to
 *     weights in [MODEL_LABEL_WEIGHTS] — unknown labels are ignored rather
 *     than guessed.
 *
 * Reported confidence is calibrated from evidence strength, not rule count:
 * `0.70 + 0.20 * maxRuleWeight + 0.03 * (distinct-1)`, capped at 0.97. A
 * single weak match therefore reports moderate confidence and sets the
 * [LocalAnalysis.escalate] hint; strong evidence never escalates.
 *
 * Signals produced here use [SignalSource.LOCAL_DETECTOR]; the rules engine,
 * not this class, decides the final verdict.
 */
class RuleBasedLocalDetector(
    private val modelProvider: LocalModelProvider? = null,
) : LocalDetector {

    /** Rounds where a configured model was unavailable and rules ran alone. */
    val modelFallbackCount: Long get() = fallbackCount.get()

    private val fallbackCount = java.util.concurrent.atomic.AtomicLong()

    override val descriptor: String
        get() = buildString {
            append("vigil-local-rules-v1 (deterministic, offline)")
            modelProvider?.let { append(" + ").append(it.descriptor) }
        }

    override suspend fun analyze(request: AnalysisRequest): LocalAnalysis {
        val haystack = request.content.lowercase()
        val signals = mutableListOf<RiskSignal>()

        for (rule in RULES) {
            if (rule.categories.isNotEmpty() && request.category !in rule.categories) continue
            if (rule.patterns.any { it in haystack }) {
                signals.add(rule.signal(request.category))
            }
        }

        modelProvider
            ?.takeIf { it.isAvailable }
            ?.classify(request.content, request.category)
            ?.let { prediction ->
                signals.addAll(prediction.toSignals(request.category))
            }
        if (modelProvider != null && !modelProvider.isAvailable) {
            fallbackCount.incrementAndGet()
        }

        return when {
            signals.isEmpty() -> LocalAnalysis(
                requestId = request.id,
                signals = emptyList(),
                confidence = CLEAN_CONFIDENCE,
                escalate = false,
                reason = "No local threat patterns matched.",
            )
            else -> {
                val maxWeight = signals.maxOf { it.weight }
                val distinct = signals.distinctBy { it.id }.size
                val confidence = (
                    CONFIDENCE_BASE +
                        CONFIDENCE_WEIGHT_FACTOR * maxWeight +
                        CONFIDENCE_CORROBORATION_STEP * (distinct - 1)
                    ).coerceAtMost(CONFIDENCE_CAP)
                LocalAnalysis(
                    requestId = request.id,
                    signals = signals.distinctBy { it.id },
                    confidence = confidence,
                    escalate = maxWeight < ESCALATE_BELOW_WEIGHT,
                    reason = "${signals.size} local indicator(s) matched.",
                )
            }
        }
    }

    /** Maps model labels to signals; labels without a mapped weight are ignored. */
    private fun ModelPrediction.toSignals(category: RiskCategory): List<RiskSignal> =
        labels.mapNotNull { label ->
            MODEL_LABEL_WEIGHTS[label.label.lowercase()]?.let { weight ->
                if (weight <= 0.0 || label.confidence < MIN_MODEL_CONFIDENCE) {
                    null // benign labels, or below the model's own decision boundary
                } else {
                    RiskSignal(
                        id = "model.${label.label.lowercase().replace(' ', '.')}",
                        category = category,
                        label = "Model classification: ${label.label.replace('_', ' ')}",
                        weight = weight.coerceIn(0.0, 1.0),
                        confidence = label.confidence.coerceIn(0.0, 1.0),
                        source = SignalSource.LOCAL_DETECTOR,
                        detail = "On-device model $modelVersion (${inferenceTimeMs} ms inference).",
                    )
                }
            }
        }

    private data class LocalRule(
        val id: String,
        val label: String,
        val weight: Double,
        val patterns: List<String>,
        val categories: Set<RiskCategory>,
        val detail: String,
    ) {
        fun signal(category: RiskCategory): RiskSignal = RiskSignal(
            id = id,
            category = if (categories.size == 1) categories.first() else category,
            label = label,
            weight = weight,
            confidence = RULE_PATTERN_CONFIDENCE,
            source = SignalSource.LOCAL_DETECTOR,
            detail = detail,
        )
    }

    private companion object {
        const val CLEAN_CONFIDENCE = 0.85
        const val CONFIDENCE_BASE = 0.70
        const val CONFIDENCE_WEIGHT_FACTOR = 0.20
        const val CONFIDENCE_CORROBORATION_STEP = 0.03
        const val CONFIDENCE_CAP = 0.97

        /** Matches whose strongest rule weighs less than this ask for a second opinion. */
        const val ESCALATE_BELOW_WEIGHT = 0.65

        /** Pattern rules are high-precision by construction; per-rule confidence is uniform. */
        const val RULE_PATTERN_CONFIDENCE = 0.9

        /** Below this probability the model itself classifies content as benign. */
        const val MIN_MODEL_CONFIDENCE = 0.5

        /**
         * Known model label → evidence weight. Deliberately small: only labels
         * we have calibrated are trusted; everything else is ignored.
         * Weights reflect the measured quality of the shipped classifier
         * (see docs/model-card.json): a confident phishing verdict is strong
         * evidence, but the deterministic engine still weighs it with rules.
         */
        val MODEL_LABEL_WEIGHTS: Map<String, Double> = mapOf(
            "phishing" to 0.85,
            "scam" to 0.7,
            "spam" to 0.5,
            "fraud" to 0.7,
            "malware" to 0.8,
            "promotion" to 0.25,
            "benign" to 0.0,
        )

        val RULES = listOf(
            LocalRule(
                id = "local.credential.ask",
                label = "Credential harvesting request",
                weight = 0.7,
                patterns = listOf("verify your account", "confirm your password", "enter your banking", "login credentials"),
                categories = setOf(RiskCategory.MESSAGING, RiskCategory.LINK, RiskCategory.QR_CODE),
                detail = "Asks for credentials, a core phishing pattern.",
            ),
            LocalRule(
                id = "local.otp.manipulation",
                label = "OTP or one-time code manipulation",
                weight = 0.7,
                patterns = listOf(
                    "share the otp", "share your otp", "otp code", "one-time password",
                    "one time password", "resend the otp", "enter the otp", "forward the code we sent",
                ),
                categories = setOf(RiskCategory.MESSAGING, RiskCategory.QR_CODE),
                detail = "Tries to obtain a one-time code; shared OTPs enable account takeover.",
            ),
            LocalRule(
                id = "local.threat.intimidation",
                label = "Threat or intimidation language",
                weight = 0.55,
                patterns = listOf(
                    "legal action", "arrest warrant", "you will be arrested", "account will be suspended",
                    "permanently closed", "report to the police", "police will", "tax raid", " penalties",
                ),
                categories = setOf(RiskCategory.MESSAGING, RiskCategory.LINK, RiskCategory.QR_CODE),
                detail = "Uses threats of legal or financial consequences to force compliance.",
            ),
            LocalRule(
                id = "local.impersonation.authority",
                label = "Authority or brand impersonation",
                weight = 0.45,
                patterns = listOf(
                    "from your bank", "bank account has", "bank official", "kyc", "income tax department",
                    "customs department", "courier is waiting", "parcel is waiting", "delivery fee",
                ),
                categories = setOf(RiskCategory.MESSAGING, RiskCategory.QR_CODE),
                detail = "Claims to be a bank, tax authority, courier or other trusted institution.",
            ),
            LocalRule(
                id = "local.urgency.pressure",
                label = "Urgency pressure language",
                weight = 0.35,
                patterns = listOf("act now", "immediately", "final warning", "urgent", "expires today"),
                categories = setOf(RiskCategory.MESSAGING, RiskCategory.LINK, RiskCategory.QR_CODE),
                detail = "Pressures the recipient to act without time to verify.",
            ),
            LocalRule(
                id = "local.prize.bait",
                label = "Prize or reward bait",
                weight = 0.4,
                patterns = listOf("you have won", "claim your prize", "lottery winner", "gift card"),
                categories = setOf(RiskCategory.MESSAGING, RiskCategory.QR_CODE),
                detail = "Too-good-to-be-true reward, common in advance-fee scams.",
            ),
            LocalRule(
                id = "local.payment.demand",
                label = "Unusual payment demand",
                weight = 0.55,
                patterns = listOf(
                    "pay in crypto", "bitcoin wallet", "gift card payment", "wire transfer only",
                    "cash app", "processing fee to release",
                ),
                categories = setOf(RiskCategory.MESSAGING, RiskCategory.QR_CODE),
                detail = "Requests payment through channels that are hard to reverse.",
            ),
            LocalRule(
                id = "local.finance.lure",
                label = "Financial lure",
                weight = 0.5,
                patterns = listOf("investment opportunity", "guaranteed returns", "double your money", "trading signals"),
                categories = setOf(RiskCategory.MESSAGING, RiskCategory.LINK),
                detail = "Financial enticement typical of investment fraud.",
            ),
            LocalRule(
                id = "local.link.shortener",
                label = "Shortened link",
                weight = 0.3,
                patterns = listOf("bit.ly/", "tinyurl.com/", "t.co/", "is.gd/", "cutt.ly/", "rb.gy/"),
                categories = setOf(RiskCategory.LINK, RiskCategory.MESSAGING, RiskCategory.QR_CODE),
                detail = "Link shortener hides the true destination from the user.",
            ),
            LocalRule(
                id = "local.link.ip.literal",
                label = "Raw IP address link",
                weight = 0.45,
                patterns = listOf("http://192.", "http://10.", "http://172.", "http://127."),
                categories = setOf(RiskCategory.LINK, RiskCategory.QR_CODE),
                detail = "Hosted on a bare IP address instead of a named domain.",
            ),
        )
    }
}
