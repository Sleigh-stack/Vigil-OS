package dev.vigil.os.cloudai

/**
 * Decides whether an event leaves the device for deeper cloud reasoning.
 *
 * Rules:
 *  - the user must have enabled escalation (Settings > Privacy)
 *  - the local pass must report low confidence or ambiguous results
 *  - the provider must actually be configured
 *
 * Escalation is intentionally opt-in: the default posture of the MVP is
 * fully on-device analysis.
 */
interface CloudEscalationPolicy {
    fun shouldEscalate(local: dev.vigil.os.localai.LocalAnalysis): Boolean
}

class DefaultCloudEscalationPolicy(
    private val escalationEnabled: () -> Boolean,
    private val provider: CloudAiProvider?,
    private val confidenceThreshold: Double = 0.75,
) : CloudEscalationPolicy {

    override fun shouldEscalate(local: dev.vigil.os.localai.LocalAnalysis): Boolean {
        if (!escalationEnabled()) return false
        val activeProvider = provider ?: return false
        if (!activeProvider.isConfigured) return false
        return local.confidence < confidenceThreshold || local.escalate
    }
}
