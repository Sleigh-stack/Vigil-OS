package dev.vigil.os.qranalysis

import dev.vigil.os.riskengine.model.RiskSignal

/**
 * Decodes a QR image supplied as ARGB pixels (framework-agnostic so it can
 * run in JVM unit tests and on Android alike).
 */
interface QrImageDecoder {
    /** Returns the decoded payload text, or null when nothing decodable is present. */
    fun decode(width: Int, height: Int, pixels: IntArray): String?
}

/**
 * Security analysis of an already-decoded QR payload. Decoding and payload
 * analysis are separate steps so the analyzer can be tested with plain text.
 */
interface QrPayloadAnalyzer {
    suspend fun analyze(payload: String): QrAnalysisResult
}

data class QrAnalysisResult(
    val payloadType: String,
    val signals: List<RiskSignal>,
    val summary: String,
) {
    val isSuspicious: Boolean get() = signals.isNotEmpty()
}
