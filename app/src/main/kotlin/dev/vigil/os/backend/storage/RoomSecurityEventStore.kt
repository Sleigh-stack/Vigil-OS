package dev.vigil.os.backend.storage

import dev.vigil.os.backend.VigilLogger
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.event.SecurityEventStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Production [SecurityEventStore]: Room-backed, survives process death and
 * restarts. Keeps an in-memory mirror so the UI gets synchronous cold-start
 * data before the first database emission lands.
 *
 * The pure [InMemorySecurityEventStore] (risk-engine module) remains for unit
 * tests; it is no longer bound in production.
 */
class RoomSecurityEventStore(
    private val dao: SecurityEventDao,
    private val maxEvents: Int = 500,
) : SecurityEventStore {

    private val mutex = Mutex()
    private val mirror = MutableStateFlow<List<SecurityEvent>>(emptyList())

    override val events: StateFlow<List<SecurityEvent>> = mirror.asStateFlow()

    /** Emits the persisted newest-first list, mapped to domain objects. */
    fun observeAll(): Flow<List<SecurityEvent>> =
        dao.observeNewestFirst(maxEvents).map { rows -> rows.map(SecurityEventMapper::toDomain) }

    /**
     * Loads the persisted tail into the mirror. Called once at app start so
     * the timeline is populated immediately; later writes update both layers.
     */
    suspend fun warmUp() {
        val persisted = observeAll().first()
        mutex.withLock { mirror.value = persisted }
    }

    /**
     * Launches [warmUp] on the given scope. Unlike a bare `launch { warmUp() }`
     * this logs failures with a developer-facing reason instead of leaving a
     * silent empty timeline (the empty state must never lie about data loss).
     */
    fun initiateWarmUp(scope: CoroutineScope, logger: VigilLogger) {
        scope.launch {
            runCatching { warmUp() }
                .onFailure { logger.error("RoomSecurityEventStore", "History restore failed — timeline starts empty", it) }
        }
    }

    override suspend fun add(event: SecurityEvent) = addAll(listOf(event))

    override suspend fun addAll(events: List<SecurityEvent>) {
        if (events.isEmpty()) return
        mutex.withLock {
            dao.upsertAll(events.map(SecurityEventMapper::toEntity))
            dao.trimBeyond(maxEvents)
            val combined = (events + mirror.value)
                .distinctBy { it.id }
                .sortedByDescending { it.occurredAtEpochMs }
            mirror.value = if (combined.size > maxEvents) combined.take(maxEvents) else combined
        }
    }

    override suspend fun clear() {
        mutex.withLock {
            dao.clearAll()
            mirror.value = emptyList()
        }
    }

    /** Loads one event by id, or null when absent. */
    suspend fun byId(id: String): SecurityEvent? = mutex.withLock {
        dao.byId(id)?.let(SecurityEventMapper::toDomain)
    }

    /**
     * Marks an event handled ("Mark as handled" action). Handled events stay
     * in history but stop driving the home status and active alert counts.
     * Returns false when the event no longer exists.
     */
    override suspend fun setHandled(id: String, handled: Boolean): Boolean = mutex.withLock {
        if (dao.byId(id) == null) return@withLock false
        dao.setHandled(id, handled)
        mirror.value = mirror.value.map { if (it.id == id) it.copy(handled = handled) else it }
        true
    }
}
