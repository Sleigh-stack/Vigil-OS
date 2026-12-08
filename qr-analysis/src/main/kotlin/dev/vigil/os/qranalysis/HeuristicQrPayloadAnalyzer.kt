package dev.vigil.os.qranalysis

import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.riskengine.model.SignalSource
import dev.vigil.os.urlanalysis.UrlAnalysisInput
import dev.vigil.os.urlanalysis.UrlAnalyzer

/**
 * Offline QR payload analyzer. QR codes are an execution surface: a scan can
 * open links, join Wi-Fi networks, compose SMS or start payment flows, so
 * each payload type carries its own risk profile. URLs found in payloads are
 * additionally run through the full URL analyzer.
 */
class HeuristicQrPayloadAnalyzer(
    private val urlAnalyzer: UrlAnalyzer,
) : QrPayloadAnalyzer {

    override suspend fun analyze(payload: String): QrAnalysisResult {
        val trimmed = payload.trim()
        val signals = mutableListOf<RiskSignal>()

        fun add(id: String, label: String, weight: Double, confidence: Double, detail: String) {
            signals.add(
                RiskSignal(id, RiskCategory.QR_CODE, label, weight, confidence, SignalSource.LOCAL_DETECTOR, detail),
            )
        }

        val payloadType: String = when {
            trimmed.startsWith("WIFI:", ignoreCase = true) -> {
                add(
                    "qr.auto-network-join", "Automatic Wi-Fi join request", 0.35, 0.85,
                    "Scanning would make the device join a network without user review.",
                )
                if (trimmed.contains("T:nopass", ignoreCase = true)) {
                    add(
                        "qr.wifi-open-network", "Open Wi-Fi network", 0.45, 0.8,
                        "The QR joins an unencrypted network where traffic can be intercepted.",
                    )
                }
                "Wi-Fi credentials"
            }
            trimmed.startsWith("tel:", ignoreCase = true) -> {
                add(
                    "qr.dialer-launch", "Dialer launch request", 0.3, 0.8,
                    "The QR opens the dialer with a pre-filled number; verify before calling.",
                )
                "Phone dialer"
            }
            trimmed.startsWith("smsto:", ignoreCase = true) || trimmed.startsWith("sms:", ignoreCase = true) -> {
                add(
                    "qr.sms-compose", "Pre-filled SMS request", 0.3, 0.75,
                    "The QR prepares an SMS to a number the user cannot easily verify.",
                )
                "SMS"
            }
            trimmed.startsWith("upi://", ignoreCase = true) || "upi://pay" in trimmed.lowercase() -> {
                add(
                    "qr.payment-flow", "Payment initiation request", 0.5, 0.85,
                    "The QR starts a payment flow; always verify the payee ID before confirming.",
                )
                "Payment link"
            }
            trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true) -> {
                val urlResult = urlAnalyzer.analyze(UrlAnalysisInput(trimmed))
                signals.addAll(urlResult.signals)
                "Web link"
            }
            trimmed.startsWith("mailto:", ignoreCase = true) -> "Email"
            else -> "Plain text"
        }

        val summary = when {
            signals.isEmpty() -> "QR payload ($payloadType) passed offline checks."
            else -> "$payloadType payload with ${signals.size} risk indicator(s)."
        }
        return QrAnalysisResult(payloadType, signals, summary)
    }
}
