package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskVerdict
import dev.vigil.os.riskengine.model.SignalContribution
import dev.vigil.os.riskengine.model.SignalSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserLanguageTest {

    private fun event(
        band: RiskBand,
        category: RiskCategory = RiskCategory.MESSAGING,
        signalIds: List<String> = listOf("local.urgency.pressure"),
        id: String = "e1",
        decisionPath: String = "RULES_WITH_LOCAL_AI",
    ): SecurityEvent {
        val verdict = RiskVerdict(
            score = when (band) {
                RiskBand.CRITICAL -> 90
                RiskBand.HIGH -> 70
                RiskBand.ELEVATED -> 50
                RiskBand.LOW -> 30
                RiskBand.SECURE -> 5
            },
            band = band,
            recommendedAction = RiskAction.WARN_USER,
            contributions = signalIds.mapIndexed { i, sid ->
                SignalContribution(sid, sid, 30.0 - i, SignalSource.LOCAL_DETECTOR)
            },
            summary = "s",
            decisionPath = dev.vigil.os.riskengine.model.DecisionPath.RULES_ONLY,
            evaluatedAtEpochMs = 0,
        )
        val base = SecurityEvent.fromVerdict(
            id = id,
            category = category,
            title = "t",
            detail = "d",
            occurredAtEpochMs = 0,
            verdict = verdict,
        )
        return if (decisionPath == "ERROR") base.copy(decisionPath = "ERROR") else base
    }

    @Test
    fun `no machinery words appear in user-facing strings`() {
        val e = event(RiskBand.HIGH, signalIds = listOf("local.credential.ask", "url.brand-impersonation"))
        val text = listOf(
            UserLanguage.alertTitle(e),
            UserLanguage.alertSummary(e),
            UserLanguage.whyBullets(e).joinToString(" "),
            UserLanguage.actionAdvice(e.recommendedAction),
        ).joinToString(" ")
        for (banned in listOf("score", "confidence", "escalat", "engine", "provider", "band", "verdict", "LEDGER", "signal")) {
            assertTrue("found banned term '$banned' in: $text", banned !in text.lowercase())
        }
    }

    @Test
    fun `titles are plain and category specific`() {
        assertEquals("Suspicious message", UserLanguage.alertTitle(event(RiskBand.HIGH)))
        assertEquals("Suspicious link", UserLanguage.alertTitle(event(RiskBand.HIGH, RiskCategory.LINK)))
        assertEquals("App with unusual access", UserLanguage.alertTitle(event(RiskBand.ELEVATED, RiskCategory.APPLICATION)))
        assertEquals("Message looked fine", UserLanguage.alertTitle(event(RiskBand.SECURE)))
    }

    @Test
    fun `why bullets translate known signal ids`() {
        val bullets = UserLanguage.whyBullets(
            event(RiskBand.HIGH, signalIds = listOf("local.otp.manipulation", "local.threat.intimidation")),
        )
        assertEquals(
            listOf("it tries to get a security code from you", "it uses threats or scare tactics"),
            bullets,
        )
    }

    @Test
    fun `summary grammar never duplicates the subject`() {
        // "it …" bullets must become "This app can use …", not "This app it can use …".
        val summary = UserLanguage.alertSummary(
            event(RiskBand.HIGH, RiskCategory.APPLICATION, signalIds = listOf("app.sensitive.read-sms")),
        )
        assertTrue(summary.startsWith("This app "))
        assertFalse(summary.contains("This app it"))
    }

    @Test
    fun `app permission reasons read naturally`() {
        val reason = UserLanguage.plainReason("app.sensitive.read-sms", "Read SMS permission held")
        assertEquals("it can use your read sms", reason)
    }

    @Test
    fun `source names hide the machinery`() {
        assertEquals("Vigil's advanced security system", UserLanguage.sourceName("CLOUD_AI"))
        assertEquals("Vigil's on-device check", UserLanguage.sourceName("LOCAL_DETECTOR"))
    }

    @Test
    fun `home status is all clear with no live events`() {
        val seeds = listOf(event(RiskBand.CRITICAL, id = "seed-1"))
        assertEquals(HomeStatus.AllClear, HomeStatus.from(seeds))
    }

    @Test
    fun `home status goes serious on high or critical live events`() {
        val status = HomeStatus.from(listOf(event(RiskBand.CRITICAL, id = "live-1")))
        assertTrue(status is HomeStatus.Serious)
        assertTrue((status as HomeStatus.Serious).summary.isNotBlank())
    }

    @Test
    fun `home status counts elevated live events as attention`() {
        val status = HomeStatus.from(
            listOf(event(RiskBand.ELEVATED, RiskCategory.LINK, id = "l1"), event(RiskBand.ELEVATED, RiskCategory.QR_CODE, id = "l2")),
        )
        assertTrue(status is HomeStatus.NeedsAttention)
        assertEquals("2 things need your attention", (status as HomeStatus.NeedsAttention).headline)
    }

    @Test
    fun `error fallback events never drive the home state`() {
        val status = HomeStatus.from(listOf(event(RiskBand.CRITICAL, id = "e-err", decisionPath = "ERROR")))
        assertEquals(HomeStatus.AllClear, status)
    }

    @Test
    fun `suggestions derive from real device facts only`() {
        val suggestions = Suggestions.from(
            Suggestions.DeviceFacts(
                appsUnused90Days = 3,
                appsWithUnusualAccess = 1,
                notificationProtectionAvailable = true,
                notificationProtectionEnabled = false,
                advancedAnalysisAvailable = false,
            ),
        )
        assertEquals(setOf("enable-notification-protection", "review-unusual-apps", "remove-unused-apps", "set-up-advanced-analysis"), suggestions.map { it.id }.toSet())
    }

    @Test
    fun `no suggestions when protection is complete`() {
        val suggestions = Suggestions.from(
            Suggestions.DeviceFacts(
                notificationProtectionAvailable = true,
                notificationProtectionEnabled = true,
                advancedAnalysisAvailable = true,
            ),
        )
        assertTrue(suggestions.isEmpty())
    }

    @Test
    fun `suggestion text stays in plain language`() {
        val s = Suggestions.from(Suggestions.DeviceFacts(appsWithUnusualAccess = 2)).first()
        assertFalse(s.title.lowercase().contains("permission"))
        assertFalse(s.body.contains("PackageManager"))
    }
}
