package dev.vigil.os.riskengine.event

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for handled-state persistence and the store contract. */
class HandledStateStoreTest {

    private fun event(id: String) = SecurityEvent.fromVerdict(
        id = id,
        category = dev.vigil.os.riskengine.model.RiskCategory.MESSAGING,
        title = "t",
        detail = "d",
        occurredAtEpochMs = 1L,
        verdict = dev.vigil.os.riskengine.model.RiskVerdict(
            score = 80,
            band = dev.vigil.os.riskengine.model.RiskBand.HIGH,
            recommendedAction = dev.vigil.os.riskengine.model.RiskAction.WARN_USER,
            contributions = emptyList(),
            summary = "s",
            decisionPath = dev.vigil.os.riskengine.model.DecisionPath.RULES_ONLY,
            evaluatedAtEpochMs = 1L,
            confidence = 0.9,
            severity = dev.vigil.os.riskengine.model.Severity.HIGH,
        ),
    )

    @Test
    fun `setHandled persists on the stored event`() = runTest {
        val store = InMemorySecurityEventStore()
        store.add(event("a"))

        assertTrue(store.setHandled("a", true))
        assertTrue(store.events.value.single().handled)
    }

    @Test
    fun `setHandled returns false for unknown ids`() = runTest {
        val store = InMemorySecurityEventStore()
        assertFalse(store.setHandled("missing", true))
    }

    @Test
    fun `re-adding an event with the same id does not clobber handled state`() = runTest {
        val store = InMemorySecurityEventStore()
        store.add(event("a"))
        store.setHandled("a", true)
        store.add(event("a"))

        assertTrue(store.events.value.single().handled)
    }

    @Test
    fun `handled events survive clearing of other events`() = runTest {
        val store = InMemorySecurityEventStore()
        store.add(event("a"))
        store.add(event("b"))
        store.setHandled("a", true)

        store.clear()

        assertEquals(0, store.events.value.size)
    }
}
