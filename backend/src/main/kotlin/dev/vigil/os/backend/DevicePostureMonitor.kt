package dev.vigil.os.backend

import dev.vigil.os.riskengine.PostureScorer
import dev.vigil.os.riskengine.event.SecurityEventStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Exposes the device-level posture score shown on the dashboard as a
 * reactive stream derived from the event store. Recomputes whenever the
 * timeline changes; the computation itself is pure [PostureScorer] math.
 */
class DevicePostureMonitor(
    eventStore: SecurityEventStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    val posture: StateFlow<PostureScorer.PostureBreakdown> = eventStore.events
        .map { events ->
            PostureScorer.aggregate(
                events = events.map {
                    PostureScorer.EventImpact(
                        id = it.id,
                        label = it.title,
                        severityPoints = it.severityPoints,
                        occurredAtEpochMs = it.occurredAtEpochMs,
                    )
                },
                nowEpochMs = clock(),
            )
        }
        .stateIn(
            scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Default),
            started = SharingStarted.Eagerly,
            initialValue = PostureScorer.PostureBreakdown(100, dev.vigil.os.riskengine.model.RiskBand.SECURE, emptyList()),
        )
}
