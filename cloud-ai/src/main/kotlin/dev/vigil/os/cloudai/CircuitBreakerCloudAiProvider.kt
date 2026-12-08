package dev.vigil.os.cloudai

/**
 * Wraps any [CloudAiProvider] with an offline/outage circuit breaker.
 *
 * After [failureThreshold] consecutive failures the breaker "opens" and every
 * escalation attempt fails fast for [cooldownMs] instead of waiting on
 * timeouts. This is the offline fallback: with no reachable network, Vigil
 * degrades to local-only analysis within milliseconds rather than stalling
 * every event for the HTTP timeout. Any success closes the breaker again.
 */
class CircuitBreakerCloudAiProvider(
    private val delegate: CloudAiProvider,
    private val clock: () -> Long = System::currentTimeMillis,
    private val failureThreshold: Int = 3,
    private val cooldownMs: Long = 60_000,
) : CloudAiProvider {

    @Volatile
    private var consecutiveFailures: Int = 0

    /** -1 = closed; otherwise the epoch ms at which the breaker opened. */
    @Volatile
    private var openedAtEpochMs: Long = -1

    val isOpen: Boolean
        get() {
            val openedAt = openedAtEpochMs
            return openedAt >= 0 && clock() - openedAt < cooldownMs
        }

    override val descriptor: String get() = delegate.descriptor

    override val isConfigured: Boolean get() = delegate.isConfigured

    override suspend fun analyze(request: CloudAnalysisPayload): CloudAnalysisResponse {
        if (isOpen) {
            throw CloudAiException(
                "Cloud escalation circuit open: endpoint unreachable recently; staying local-only",
            )
        }
        return try {
            val response = delegate.analyze(request)
            consecutiveFailures = 0
            openedAtEpochMs = -1
            response
        } catch (e: CloudAiException) {
            consecutiveFailures += 1
            if (consecutiveFailures >= failureThreshold) {
                openedAtEpochMs = clock()
            }
            throw e
        }
    }
}
