package dev.vigil.os.urlanalysis

import dev.vigil.os.riskengine.model.RiskSignal

/**
 * Optional reputation layer for URL analysis (Safe Browsing, corporate
 * blocklists, self-hosted reputation feeds…).
 *
 * Contract:
 *  - implementations receive only the URL — never message context, never
 *    device data;
 *  - implementations must be wrapped by the caller in timeouts; an
 *    unreachable reputation service must degrade to heuristics-only;
 *  - a null [ReputationVerdict] means "no opinion", not "safe".
 */
interface UrlReputationService {
    val descriptor: String
    val isConfigured: Boolean
    suspend fun lookup(normalizedUrl: String, host: String): ReputationVerdict?
}

/** Reputation outcome for one URL, expressed in engine vocabulary. */
data class ReputationVerdict(
    val signals: List<RiskSignal>,
    val confidence: Double,
    val sourceName: String,
)

/**
 * Default reputation state: nothing is configured, nothing is queried, and
 * no URL data leaves the device. This is the honest baseline — until a real
 * reputation backend is wired in, Vigil never claims a URL is reputable.
 */
class NoOpUrlReputationService : UrlReputationService {
    override val descriptor: String = "none configured (URLs are not sent anywhere)"
    override val isConfigured: Boolean = false
    override suspend fun lookup(normalizedUrl: String, host: String): ReputationVerdict? = null
}
