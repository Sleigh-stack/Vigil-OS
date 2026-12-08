package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskVerdict
import dev.vigil.os.riskengine.model.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the Action Center. Every offered action must be
 * performable by Vigil, open the exact relevant Android screen, or mark the
 * finding handled. Actions Android does not permit are never offered.
 */
class AlertActionsTest {

    private fun event(
        category: RiskCategory,
        band: RiskBand = RiskBand.HIGH,
        detail: String = "https://example.test/login",
        sourcePackage: String? = null,
        handled: Boolean = false,
    ) = SecurityEvent.fromVerdict(
        id = "test-${category.name.lowercase()}",
        category = category,
        title = "Test finding",
        detail = detail,
        occurredAtEpochMs = 0L,
        verdict = RiskVerdict(
            score = if (band == RiskBand.SECURE) 0 else 80,
            band = band,
            recommendedAction = dev.vigil.os.riskengine.model.RiskAction.WARN_USER,
            contributions = emptyList(),
            summary = "summary",
            decisionPath = dev.vigil.os.riskengine.model.DecisionPath.RULES_ONLY,
            evaluatedAtEpochMs = 0L,
            confidence = 0.9,
            severity = Severity.HIGH,
        ),
        sourcePackage = sourcePackage,
    ).let { if (handled) it.copy(handled = true) else it }

    @Test
    fun `flagged link offers copy link and handled but never open-link`() {
        val actions = AlertActions.forEvent(event(RiskCategory.LINK, sourcePackage = "com.bad.app"))

        assertTrue(actions.any { it.kind == AlertAction.Kind.COPY_TEXT && it.label == "Copy link" })
        assertTrue(actions.any { it.kind == AlertAction.Kind.OPEN_SETTINGS && it.data!!.endsWith(":com.bad.app") })
        assertTrue(actions.any { it.kind == AlertAction.Kind.MARK_HANDLED })

        // Android gives a security app no safe "open this URL" action; the
        // action center must never tempt the user toward a flagged link.
        assertFalse(actions.any { it.label.contains("open", ignoreCase = true) && it.kind != AlertAction.Kind.OPEN_SETTINGS })
    }

    @Test
    fun `secure verdict offers no actions`() {
        val actions = AlertActions.forEvent(event(RiskCategory.LINK, band = RiskBand.SECURE))
        assertTrue(actions.none { it.kind == AlertAction.Kind.COPY_TEXT })
        assertTrue(actions.none { it.kind == AlertAction.Kind.MARK_HANDLED })
    }

    @Test
    fun `handled event does not offer mark-handled again`() {
        val actions = AlertActions.forEvent(event(RiskCategory.MESSAGING, handled = true))
        assertFalse(actions.any { it.kind == AlertAction.Kind.MARK_HANDLED })
    }

    @Test
    fun `messaging events from a known app offer notification settings`() {
        val actions = AlertActions.forEvent(event(RiskCategory.MESSAGING, sourcePackage = "com.evil.sms"))
        val notif = actions.first { it.id == "open-app-notifications" }
        assertEquals(AlertAction.Kind.OPEN_SETTINGS, notif.kind)
        assertTrue(notif.data!!.startsWith("android.settings.APP_NOTIFICATION_SETTINGS:"))
    }

    @Test
    fun `copy action carries the exact evidence text`() {
        val actions = AlertActions.forEvent(event(RiskCategory.QR_CODE, detail = "wifi://open-network"))
        val copy = actions.first { it.kind == AlertAction.Kind.COPY_TEXT }
        assertEquals("Copy destination", copy.label)
        assertEquals("wifi://open-network", copy.data)
    }
}
