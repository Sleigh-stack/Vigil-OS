package dev.vigil.os.appsecurity

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSecurityAnalyzerTest {

    private class FixedEngine : dev.vigil.os.riskengine.RiskEngine {
        override suspend fun evaluate(input: dev.vigil.os.riskengine.model.RiskEvaluationInput) =
            dev.vigil.os.riskengine.RulesRiskEngine(clock = { 1_700_000_000_000 }).evaluate(input)
    }

    private fun app(
        packageName: String,
        permissions: List<String>,
        source: InstallerSource = InstallerSource.PLAY_STORE,
    ) = InstalledApp(
        packageName = packageName,
        label = packageName,
        versionName = "1.0",
        isSystemApp = false,
        installerSource = source,
        requestedPermissions = permissions,
        targetSdk = 34,
        firstInstallAtEpochMs = 0,
        lastUpdateAtEpochMs = 0,
    )

    @Test
    fun `system apps are excluded from findings`() = runTest {
        val analyzer = AppSecurityAnalyzer(FixedEngine(), InMemoryBaselineStore())
        val system = app("com.oem.thing", listOf("android.permission.READ_SMS")).copy(isSystemApp = true)
        val report = analyzer.scanAll(listOf(system))
        assertTrue(report.findings.isEmpty())
        assertEquals(0, report.appsScanned)
    }

    @Test
    fun `apps without findings produce no events`() = runTest {
        val analyzer = AppSecurityAnalyzer(FixedEngine(), InMemoryBaselineStore())
        val report = analyzer.scanAll(listOf(app("clean.app", emptyList())))
        assertTrue(report.findings.isEmpty())
        assertTrue(analyzer.toEvents(report).isEmpty())
    }

    @Test
    fun `second scan with identical findings is not new behavior`() = runTest {
        val baseline = InMemoryBaselineStore()
        val analyzer = AppSecurityAnalyzer(FixedEngine(), baseline)
        val app = app("spy.wannabe", listOf("android.permission.READ_SMS", "android.permission.SYSTEM_ALERT_WINDOW"))

        val first = analyzer.scanAll(listOf(app))
        assertFalse(first.findings.single().isNewBehavior)

        val second = analyzer.scanAll(listOf(app))
        assertFalse(second.findings.single().isNewBehavior)
    }

    @Test
    fun `a new permission between scans is flagged as new behavior`() = runTest {
        val baseline = InMemoryBaselineStore()
        val analyzer = AppSecurityAnalyzer(FixedEngine(), baseline)
        val before = app("chat.app", listOf("android.permission.CAMERA"))
        val after = app("chat.app", listOf("android.permission.CAMERA", "android.permission.READ_SMS"))

        analyzer.scanAll(listOf(before))
        val rescan = analyzer.scanAll(listOf(after))
        assertTrue(rescan.findings.single().isNewBehavior)
        val events = analyzer.toEvents(rescan)
        assertTrue(events.single().summary.contains("New behavior"))
    }

    @Test
    fun `event ids are stable per finding set so rescans do not stack`() = runTest {
        val analyzer = AppSecurityAnalyzer(FixedEngine(), InMemoryBaselineStore())
        val app = app("sideload.ed", emptyList(), InstallerSource.SIDELOADED)
        val report1 = analyzer.scanAll(listOf(app))
        val report2 = analyzer.scanAll(listOf(app))
        assertEquals(
            analyzer.toEvents(report1).map { it.id },
            analyzer.toEvents(report2).map { it.id },
        )
    }

    @Test
    fun `baseline store round trip`() {
        val store = InMemoryBaselineStore()
        assertNull(store.fingerprintFor("x"))
        store.setFingerprint("x", "abc")
        assertEquals("abc", store.fingerprintFor("x"))
    }
}
