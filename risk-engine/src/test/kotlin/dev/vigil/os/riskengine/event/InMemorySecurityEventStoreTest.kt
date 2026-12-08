package dev.vigil.os.riskengine.event

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class InMemorySecurityEventStoreTest {

    private fun event(id: String, at: Long) = SecurityEvent(
        id = id,
        category = dev.vigil.os.riskengine.model.RiskCategory.SYSTEM,
        title = "Event $id",
        detail = "detail",
        occurredAtEpochMs = at,
        score = 10,
        band = dev.vigil.os.riskengine.model.RiskBand.LOW,
        recommendedAction = dev.vigil.os.riskengine.model.RiskAction.MONITOR,
        summary = "summary",
        decisionPath = "LOCAL",
    )

    @Test
    fun `events are returned newest first`() = runTest {
        val store = InMemorySecurityEventStore()
        store.addAll(listOf(event("a", 100), event("b", 300), event("c", 200)))
        assertEquals(listOf("b", "c", "a"), store.events.value.map { it.id })
    }

    @Test
    fun `re-adding an id does not duplicate`() = runTest {
        val store = InMemorySecurityEventStore()
        store.add(event("a", 100))
        store.add(event("a", 100))
        assertEquals(1, store.events.value.size)
    }

    @Test
    fun `store respects its capacity bound`() = runTest {
        val store = InMemorySecurityEventStore(maxEvents = 3)
        store.addAll((1..10).map { event("e$it", it.toLong()) })
        assertEquals(3, store.events.value.size)
        assertEquals(listOf("e10", "e9", "e8"), store.events.value.map { it.id })
    }

    @Test
    fun `clear empties the store`() = runTest {
        val store = InMemorySecurityEventStore()
        store.add(event("a", 100))
        store.clear()
        assertEquals(0, store.events.value.size)
    }
}
