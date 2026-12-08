package dev.vigil.os.backend.alert

import dev.vigil.os.backend.VigilLogger
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.event.SecurityEventStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/**
 * Bridges the pipeline to the user-notification layer: events that qualify
 * (high-risk messaging verdicts) raise a warning notification.
 *
 * The pipeline invokes [onEventAdded] through its `onEventStored` hook, so
 * warnings fire exactly once per analyzed event — never for seed events,
 * which would otherwise spam notifications on first launch.
 */
class EventAlertDispatcher(
    private val notifier: SmsWarningNotifier,
    private val warningsEnabled: () -> Boolean,
    private val logger: VigilLogger,
) {

    fun onEventAdded(event: SecurityEvent) {
        if (event.id.startsWith("seed-")) return
        if (!warningsEnabled()) return
        if (!SmsWarningNotifier.shouldWarn(event)) return
        logger.info(TAG, "Raising user warning for ${event.id} (${event.band.label})")
        notifier.notifyHighRisk(event)
    }

    /**
     * Observes an existing store so events added outside the pipeline
     * (imports, future sources) also raise warnings.
     */
    fun watchEventStore(eventStore: SecurityEventStore, scope: CoroutineScope) {
        eventStore.events
            .onEach { events ->
                events.firstOrNull()?.let(::onEventAdded)
            }
            .launchIn(scope)
    }

    private companion object {
        const val TAG = "EventAlertDispatcher"
    }
}
