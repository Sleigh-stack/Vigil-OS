package dev.vigil.os.backend.cloud

import dev.vigil.os.riskengine.SecondOpinionPolicy
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.event.SecurityEventStore
import dev.vigil.os.riskengine.event.SecondOpinionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Observable inputs from the local pass, used by the automatic gating
 * policy. The pipeline records them per event id as it analyses.
 */
data class LocalPassInputs(
    val modelUncertain: Boolean = false,
    val rulesAndModelDisagree: Boolean = false,
)

/**
 * Autonomy layer for second opinions.
 *
 * Given a freshly stored event, decides — purely from the user's mode —
 * whether Vigil should request a deeper check on its own:
 *
 *  - **AUTOMATIC**: the deterministic [SecondOpinionPolicy] decides (local-AI
 *    uncertainty, conflicting evidence, novel patterns, high-value findings,
 *    thin evidence). Clean verdicts are never sent.
 *  - **ALWAYS**: every eligible alert gets one.
 *  - **MANUAL**: nothing happens here; the user taps the button on the alert.
 *
 * Guarantees:
 *  - no duplicate requests — an event whose persisted status is PENDING,
 *    COMPLETED or FAILED is never re-requested automatically (FAILED waits
 *    for an explicit user retry)
 *  - failures never block or repeat — one attempt per event, local result
 *    stands, the failure is recorded on the alert
 *  - the result lands on the stored event, so the UI simply updates
 */
class SecondOpinionCoordinator(
    private val service: SecondOpinionService,
    private val scope: CoroutineScope,
    private val store: SecurityEventStore,
    private val mode: () -> SecondOpinionMode,
    private val advancedEnabled: () -> Boolean,
    private val serviceConfigured: () -> Boolean,
    private val localInputs: (String) -> LocalPassInputs = { LocalPassInputs() },
) {

    /** In-memory guard for the current process; persisted status covers restarts. */
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /**
     * Called once per freshly stored event (from the pipeline's store hook).
     * Never throws; never blocks the caller.
     */
    fun onEventStored(event: SecurityEvent) {
        if (!advancedEnabled() || !serviceConfigured()) return
        val currentMode = mode()
        if (currentMode == SecondOpinionMode.MANUAL) return
        if (!service.isAvailableFor(event)) return

        // Duplicate protection: persisted state first, then in-flight guard.
        when (event.secondOpinionStatus) {
            SecondOpinionStatus.PENDING,
            SecondOpinionStatus.COMPLETED,
            SecondOpinionStatus.FAILED,
            SecondOpinionStatus.DISABLED,
            -> return
            SecondOpinionStatus.NOT_REQUESTED,
            SecondOpinionStatus.UNAVAILABLE,
            -> Unit
        }
        if (!inFlight.add(event.id)) return

        val eligible = when (currentMode) {
            SecondOpinionMode.ALWAYS -> true
            SecondOpinionMode.AUTOMATIC -> {
                val inputs = localInputs(event.id)
                SecondOpinionPolicy.shouldRequest(
                    event,
                    modelUncertain = inputs.modelUncertain,
                    rulesAndModelDisagree = inputs.rulesAndModelDisagree,
                )
            }
            SecondOpinionMode.MANUAL -> false
        }
        if (!eligible) {
            inFlight.remove(event.id)
            return
        }

        scope.launch {
            try {
                service.request(event, automatic = true)
            } catch (ignored: Exception) {
                // Swallowed deliberately: the failure is recorded on the
                // event by the service; local protection stands. No retries,
                // no loops — the user can retry from the alert.
            } finally {
                inFlight.remove(event.id)
            }
        }
    }

    /** User-initiated request from the alert screen (manual or retry). */
    suspend fun requestManually(event: SecurityEvent): SecondOpinionResult =
        service.request(event, automatic = false)
}
