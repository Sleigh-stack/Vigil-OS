package dev.vigil.os.riskengine.event

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Persistence-agnostic contract for event storage. The MVP ships an
 * in-memory implementation; an encrypted on-disk store can replace it
 * without touching detectors or UI.
 */
interface SecurityEventStore {
    /** Newest first. */
    val events: StateFlow<List<SecurityEvent>>

    suspend fun add(event: SecurityEvent)

    suspend fun addAll(events: List<SecurityEvent>)

    suspend fun clear()

    /**
     * Marks an event handled (user acknowledged the finding). Handled events
     * stay in history but stop driving the home screen's attention state.
     * Returns false when the id is unknown.
     */
    suspend fun setHandled(id: String, handled: Boolean): Boolean
}

/**
 * Thread-safe in-memory event store ordered newest-first. Sufficient for the
 * MVP; swap for an encrypted on-disk store later without touching any consumer.
 */
class InMemorySecurityEventStore(
    private val maxEvents: Int = 500,
) : SecurityEventStore {

    private val mutex = Mutex()
    private val _events = MutableStateFlow<List<SecurityEvent>>(emptyList())
    override val events: StateFlow<List<SecurityEvent>> = _events.asStateFlow()

    override suspend fun add(event: SecurityEvent) = addAll(listOf(event))

    override suspend fun addAll(events: List<SecurityEvent>) = mutex.withLock {
        if (events.isEmpty()) return@withLock
        // Preserve the handled state of an existing event with the same id:
        // re-running an app scan must not resurrect findings the user closed.
        val handledIds = _events.value.filter { it.handled }.map { it.id }.toHashSet()
        val combined = (events + _events.value)
            .map { if (it.id in handledIds) it.copy(handled = true) else it }
            .distinctBy { it.id }
            .sortedByDescending { it.occurredAtEpochMs }
        _events.value = if (combined.size > maxEvents) combined.take(maxEvents) else combined
    }

    override suspend fun clear() = mutex.withLock {
        _events.value = emptyList()
    }

    override suspend fun setHandled(id: String, handled: Boolean): Boolean = mutex.withLock {
        val exists = _events.value.any { it.id == id }
        if (exists) {
            _events.value = _events.value.map { if (it.id == id) it.copy(handled = handled) else it }
        }
        exists
    }
}
