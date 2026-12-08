package dev.vigil.os.appsecurity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSecurityRulesTest {

    private fun app(
        permissions: List<String> = emptyList(),
        source: InstallerSource = InstallerSource.PLAY_STORE,
        targetSdk: Int? = 34,
        isSystem: Boolean = false,
    ) = InstalledApp(
        packageName = "com.example.app",
        label = "Example",
        versionName = "1.0",
        isSystemApp = isSystem,
        installerSource = source,
        requestedPermissions = permissions,
        targetSdk = targetSdk,
        firstInstallAtEpochMs = 0,
        lastUpdateAtEpochMs = 0,
    )

    private val now = 1_700_000_000_000

    @Test
    fun `clean play store app yields no findings`() {
        val findings = AppSecurityRules.analyze(app(), now)
        assertTrue(findings.isEmpty())
    }

    @Test
    fun `sensitive permission produces a finding with honest detail`() {
        val findings = AppSecurityRules.analyze(app(listOf("android.permission.READ_SMS")), now)
        assertEquals(listOf("app.sensitive.read-sms"), findings.map { it.id })
        assertTrue(findings.single().weight > 0.4)
    }

    @Test
    fun `sms plus overlay combination is flagged`() {
        val findings = AppSecurityRules.analyze(
            app(
                listOf(
                    "android.permission.READ_SMS",
                    "android.permission.RECEIVE_SMS",
                    "android.permission.SYSTEM_ALERT_WINDOW",
                ),
            ),
            now,
        )
        assertTrue("app.combo.sms-interception" in findings.map { it.id })
    }

    @Test
    fun `sms alone does not trigger the interception combination`() {
        val findings = AppSecurityRules.analyze(
            app(listOf("android.permission.READ_SMS", "android.permission.RECEIVE_SMS")),
            now,
        )
        assertTrue(findings.none { it.id == "app.combo.sms-interception" })
    }

    @Test
    fun `surveillance triad is flagged`() {
        val findings = AppSecurityRules.analyze(
            app(
                listOf(
                    "android.permission.RECORD_AUDIO",
                    "android.permission.CAMERA",
                    "android.permission.ACCESS_FINE_LOCATION",
                ),
            ),
            now,
        )
        assertTrue("app.combo.remote-surveillance" in findings.map { it.id })
    }

    @Test
    fun `sideloaded provenance is flagged`() {
        val findings = AppSecurityRules.analyze(app(source = InstallerSource.SIDELOADED), now)
        assertTrue("app.sideloaded" in findings.map { it.id })
    }

    @Test
    fun `old target sdk is flagged`() {
        val findings = AppSecurityRules.analyze(app(targetSdk = 26), now)
        assertTrue("app.legacy-targetsdk" in findings.map { it.id })
    }

    @Test
    fun `findings are deterministic`() {
        val app = app(listOf("android.permission.CAMERA"), InstallerSource.OTHER_STORE, 27)
        assertEquals(
            AppSecurityRules.analyze(app, now).map { it.id },
            AppSecurityRules.analyze(app, now).map { it.id },
        )
    }
}
