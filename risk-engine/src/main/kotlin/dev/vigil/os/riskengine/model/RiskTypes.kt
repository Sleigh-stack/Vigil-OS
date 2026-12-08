package dev.vigil.os.riskengine.model

import kotlinx.serialization.Serializable

/**
 * Signal categories Vigil can evaluate. The set intentionally mirrors the
 * product surfaces (messages, links, QR codes, apps, files, privacy, calls)
 * so detectors, the risk engine and the UI share one vocabulary.
 */
@Serializable
enum class RiskCategory {
    MESSAGING,
    LINK,
    QR_CODE,
    APPLICATION,
    PERMISSION,
    FILE,
    PRIVACY,
    NETWORK,
    CALL,
    SYSTEM,
}

/** How severe a final verdict is, expressed in human terms for the UI. */
enum class RiskBand(val label: String, val range: IntRange) {
    SECURE("Secure", 0..19),
    LOW("Low", 20..39),
    ELEVATED("Elevated", 40..59),
    HIGH("High", 60..79),
    CRITICAL("Critical", 80..100);

    companion object {
        fun forScore(score: Int): RiskBand = entries.first { score in it.range }
    }
}

/** Recommended action produced by the risk engine. The UI treats this as the source of truth. */
enum class RiskAction {
    ALLOW,
    MONITOR,
    WARN_USER,
    BLOCK_INTERACTION,
    QUARANTINE,
}

/**
 * How severe the final verdict is, independent of the score's absolute value.
 * Derived by the engine from signal weights/confidences; the UI and
 * posture aggregation consume it instead of re-deriving severity themselves.
 */
@Serializable
enum class Severity(val label: String) {
    MINIMAL("Minimal"),
    LOW("Low"),
    MODERATE("Moderate"),
    HIGH("High"),
    CRITICAL("Critical"),
}

/** Where a single signal came from. Cloud AI output is advisory only. */
enum class SignalSource {
    LOCAL_DETECTOR,
    CLOUD_AI,
    RULE,
    REPUTATION,
    USER_REPORT,
    DEVICE_TELEMETRY,
}
