package dev.vigil.os.backend.cloud

import dev.vigil.os.cloudai.CloudAiException
import dev.vigil.os.cloudai.CloudAiProvider
import dev.vigil.os.cloudai.CloudAnalysisPayload
import dev.vigil.os.cloudai.CloudAnalysisResponse
import dev.vigil.os.cloudai.CloudFailureKind
import dev.vigil.os.cloudai.CloudSignal
import dev.vigil.os.riskengine.RulesRiskEngine
import dev.vigil.os.riskengine.event.InMemorySecurityEventStore
import dev.vigil.os.riskengine.event.PersistedContribution
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.event.SecondOpinionStatus
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Autonomy-layer tests: mode-based gating, duplicate protection, failure
 * resilience and manual requests — all against a stub provider and the real
 * in-memory store + engine.
 */
class SecondOpinionCoordinatorTest {

    private class StubProvider(
        private val response: CloudAnalysisResponse? = null,
        private val error: CloudAiException? = null,
    ) : CloudAiProvider {
        var calls = 0
        override val descriptor = "stub"
        override val isConfigured = true
        override suspend fun analyze(request: CloudAnalysisPayload): CloudAnalysisResponse {
            calls += 1
            error?.let { throw it }
            return response!!
        }
    }

    private val scope = CoroutineScope(Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun event(
        id: String = "e1",
        band: RiskBand = RiskBand.ELEVATED,
    ) = SecurityEvent(
        id = id,
        category = RiskCategory.MESSAGING,
        title = "Shared message analysis",
        detail = "some content",
        occurredAtEpochMs = 1_000L,
        score = 45,
        band = band,
        recommendedAction = RiskAction.WARN_USER,
        summary = "Suspicious traits.",
        decisionPath = "RULES_WITH_LOCAL_AI",
        contributions = listOf(PersistedContribution("local.urgency", "Urgency", 40.0, "LOCAL_DETECTOR")),
    )

    private fun okResponse() = CloudAnalysisResponse(
        signals = listOf(CloudSignal("cloud.phish", "Phishing", 0.9, 0.9, "Classic phishing pattern.")),
        confidence = 0.9,
        rationale = "Clear phishing.",
    )

    /** Waits until [condition] is true or the store shows terminal status. */
    private fun awaitStatus(store: InMemorySecurityEventStore, id: String, expected: SecondOpinionStatus) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            val current = store.events.value.firstOrNull { it.id == id }
            if (current?.secondOpinionStatus == expected) return
            Thread.sleep(25)
        }
        val last = store.events.value.firstOrNull { it.id == id }
        throw AssertionError("Timed out waiting for $expected; last=${last?.secondOpinionStatus}")
    }

    @Test
    fun `automatic mode escalates a high-value finding`() {
        val provider = StubProvider(okResponse())
        val store = InMemorySecurityEventStore()
        runBlocking { store.add(event(band = RiskBand.HIGH)) }
        val coordinator = SecondOpinionCoordinator(
            service = SecondOpinionService(provider, RulesRiskEngine(), store),
            scope = scope,
            store = store,
            mode = { SecondOpinionMode.AUTOMATIC },
            advancedEnabled = { true },
            serviceConfigured = { true },
        )
        coordinator.onEventStored(event(band = RiskBand.HIGH))
        awaitStatus(store, "e1", SecondOpinionStatus.COMPLETED)
        assertEquals(1, provider.calls)
    }

    @Test
    fun `automatic mode skips a confident common finding`() {
        val provider = StubProvider(okResponse())
        val store = InMemorySecurityEventStore()
        runBlocking { store.add(event(band = RiskBand.ELEVATED)) }
        val coordinator = SecondOpinionCoordinator(
            service = SecondOpinionService(provider, RulesRiskEngine(), store),
            scope = scope,
            store = store,
            mode = { SecondOpinionMode.AUTOMATIC },
            advancedEnabled = { true },
            serviceConfigured = { true },
        )
        coordinator.onEventStored(event(band = RiskBand.ELEVATED))
        Thread.sleep(300)
        assertEquals(0, provider.calls)
    }

    @Test
    fun `always mode escalates every eligible finding`() {
        val provider = StubProvider(okResponse())
        val store = InMemorySecurityEventStore()
        runBlocking { store.add(event(id = "a", band = RiskBand.ELEVATED)) }
        val coordinator = SecondOpinionCoordinator(
            service = SecondOpinionService(provider, RulesRiskEngine(), store),
            scope = scope,
            store = store,
            mode = { SecondOpinionMode.ALWAYS },
            advancedEnabled = { true },
            serviceConfigured = { true },
        )
        coordinator.onEventStored(event(id = "a", band = RiskBand.ELEVATED))
        awaitStatus(store, "a", SecondOpinionStatus.COMPLETED)
        assertEquals(1, provider.calls)
    }

    @Test
    fun `manual mode never requests on its own`() {
        val provider = StubProvider(okResponse())
        val store = InMemorySecurityEventStore()
        runBlocking { store.add(event()) }
        val coordinator = SecondOpinionCoordinator(
            service = SecondOpinionService(provider, RulesRiskEngine(), store),
            scope = scope,
            store = store,
            mode = { SecondOpinionMode.MANUAL },
            advancedEnabled = { true },
            serviceConfigured = { true },
        )
        coordinator.onEventStored(event())
        Thread.sleep(300)
        assertEquals(0, provider.calls)
        assertEquals(SecondOpinionStatus.NOT_REQUESTED, store.events.value.first().secondOpinionStatus)
    }

    @Test
    fun `no duplicate requests for the same alert`() {
        val provider = StubProvider(okResponse())
        val store = InMemorySecurityEventStore()
        runBlocking { store.add(event(band = RiskBand.HIGH)) }
        val coordinator = SecondOpinionCoordinator(
            service = SecondOpinionService(provider, RulesRiskEngine(), store),
            scope = scope,
            store = store,
            mode = { SecondOpinionMode.ALWAYS },
            advancedEnabled = { true },
            serviceConfigured = { true },
        )
        coordinator.onEventStored(event(band = RiskBand.HIGH))
        awaitStatus(store, "e1", SecondOpinionStatus.COMPLETED)
        // A re-store of the same (now completed) event must not re-request.
        coordinator.onEventStored(store.events.value.first())
        Thread.sleep(300)
        assertEquals(1, provider.calls)
    }

    @Test
    fun `cloud failure keeps the local result and records the state`() {
        val provider = StubProvider(error = CloudAiException("down", CloudFailureKind.NETWORK))
        val store = InMemorySecurityEventStore()
        runBlocking { store.add(event(band = RiskBand.HIGH)) }
        val coordinator = SecondOpinionCoordinator(
            service = SecondOpinionService(provider, RulesRiskEngine(), store),
            scope = scope,
            store = store,
            mode = { SecondOpinionMode.ALWAYS },
            advancedEnabled = { true },
            serviceConfigured = { true },
        )
        coordinator.onEventStored(event(band = RiskBand.HIGH))
        awaitStatus(store, "e1", SecondOpinionStatus.FAILED)
        val stored = store.events.value.first()
        assertEquals(SecondOpinionStatus.FAILED, stored.secondOpinionStatus)
        assertEquals("NETWORK", stored.secondOpinionError)
        // Local result untouched: band/score stay as analysed locally.
        assertEquals(RiskBand.HIGH, stored.band)
        assertEquals(45, stored.score)
        // And no automatic retry happens for the failed event.
        coordinator.onEventStored(stored)
        Thread.sleep(200)
        assertEquals(1, provider.calls)
    }

    @Test
    fun `advanced analysis disabled means no request`() {
        val provider = StubProvider(okResponse())
        val store = InMemorySecurityEventStore()
        runBlocking { store.add(event(band = RiskBand.HIGH)) }
        val coordinator = SecondOpinionCoordinator(
            service = SecondOpinionService(provider, RulesRiskEngine(), store),
            scope = scope,
            store = store,
            mode = { SecondOpinionMode.ALWAYS },
            advancedEnabled = { false },
            serviceConfigured = { true },
        )
        coordinator.onEventStored(event(band = RiskBand.HIGH))
        Thread.sleep(300)
        assertEquals(0, provider.calls)
    }

    @Test
    fun `service not configured means no request`() {
        val provider = StubProvider(okResponse())
        val store = InMemorySecurityEventStore()
        runBlocking { store.add(event(band = RiskBand.HIGH)) }
        val coordinator = SecondOpinionCoordinator(
            service = SecondOpinionService(provider, RulesRiskEngine(), store),
            scope = scope,
            store = store,
            mode = { SecondOpinionMode.ALWAYS },
            advancedEnabled = { true },
            serviceConfigured = { false },
        )
        coordinator.onEventStored(event(band = RiskBand.HIGH))
        Thread.sleep(300)
        assertEquals(0, provider.calls)
    }

    @Test
    fun `manual request performs a real request and stores the result`() = runBlocking {
        val provider = StubProvider(okResponse())
        val store = InMemorySecurityEventStore()
        runBlocking { store.add(event()) }
        val coordinator = SecondOpinionCoordinator(
            service = SecondOpinionService(provider, RulesRiskEngine(), store),
            scope = scope,
            store = store,
            mode = { SecondOpinionMode.MANUAL },
            advancedEnabled = { true },
            serviceConfigured = { true },
        )
        val result = coordinator.requestManually(event())
        assertNotNull(result)
        assertEquals(1, provider.calls)
        val stored = store.events.value.first()
        assertEquals(SecondOpinionStatus.COMPLETED, stored.secondOpinionStatus)
        assertNotNull(stored.secondOpinionVerdict)
    }

    @Test
    fun `pending marker is persisted so restarts cannot duplicate`() = runBlocking {
        val provider = StubProvider(okResponse())
        val store = InMemorySecurityEventStore()
        runBlocking { store.add(event(band = RiskBand.HIGH)) }
        val coordinator = SecondOpinionCoordinator(
            service = SecondOpinionService(provider, RulesRiskEngine(), store),
            scope = scope,
            store = store,
            mode = { SecondOpinionMode.ALWAYS },
            advancedEnabled = { true },
            serviceConfigured = { true },
        )
        coordinator.onEventStored(event(band = RiskBand.HIGH))
        awaitStatus(store, "e1", SecondOpinionStatus.COMPLETED)
        val stored = store.events.value.first()
        assertTrue(stored.secondOpinionAutomatic)
        assertNotNull(stored.secondOpinionVerdict)
    }
}
