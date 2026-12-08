package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory

/**
 * One concrete action the user can take from an alert.
 *
 * Every action here is either performed by Vigil itself ([Kind.COPY_TEXT],
 * [Kind.MARK_HANDLED]), opens the exact relevant Android system screen
 * ([Kind.OPEN_SETTINGS]), or reviews content Vigil produced. Actions Android
 * does not permit (blocking messages, uninstalling on the user's behalf,
 * revoking permissions directly) are never offered — the UI layer renders
 * exactly what this model contains, no more.
 */
data class AlertAction(
    val id: String,
    val label: String,
    val kind: Kind,
    /** Clipboard payload for [Kind.COPY_TEXT]; deep-link extra for [Kind.OPEN_SETTINGS]. */
    val data: String? = null,
) {
    enum class Kind { COPY_TEXT, OPEN_SETTINGS, MARK_HANDLED }
}

/**
 * Pure derivation of the Action Center from a stored event. Kept in the
 * risk-engine module so it is unit-testable and so the UI cannot invent
 * actions that were not vetted here.
 */
object AlertActions {

    /** Android settings deep links, expressed as the exact system action + extras. */
    object SettingsTargets {
        const val APP_DETAILS = "android.settings.APPLICATION_DETAILS_SETTINGS"
        const val APP_NOTIFICATIONS = "android.settings.APP_NOTIFICATION_SETTINGS"
    }

    fun forEvent(event: SecurityEvent): List<AlertAction> {
        val actions = mutableListOf<AlertAction>()

        // Copy the exact evidence the user may need to act (link, destination,
        // message excerpt). Never offered for clean verdicts — nothing to act on.
        val flagged = event.band != RiskBand.SECURE
        if (flagged && event.detail.isNotBlank()) {
            actions.add(
                AlertAction(
                    id = "copy-content",
                    label = when (event.category) {
                        RiskCategory.LINK -> "Copy link"
                        RiskCategory.QR_CODE -> "Copy destination"
                        else -> "Copy text"
                    },
                    kind = AlertAction.Kind.COPY_TEXT,
                    data = event.detail,
                ),
            )
        }

        // App-scoped settings deep links: exact screens, no guessing.
        event.sourcePackage?.let { pkg ->
            if (flagged) {
                actions.add(
                    AlertAction(
                        id = "open-app-settings",
                        label = "Open app settings",
                        kind = AlertAction.Kind.OPEN_SETTINGS,
                        data = "${SettingsTargets.APP_DETAILS}:$pkg",
                    ),
                )
            }
            if (event.category == RiskCategory.MESSAGING) {
                actions.add(
                    AlertAction(
                        id = "open-app-notifications",
                        label = "Notification settings",
                        kind = AlertAction.Kind.OPEN_SETTINGS,
                        data = "${SettingsTargets.APP_NOTIFICATIONS}:$pkg",
                    ),
                )
            }
        }

        // Close the loop: acknowledge the finding so it stops driving the
        // home screen. Stays in history under "Handled".
        if (flagged && !event.handled) {
            actions.add(
                AlertAction(
                    id = "mark-handled",
                    label = "Mark as handled",
                    kind = AlertAction.Kind.MARK_HANDLED,
                ),
            )
        }

        return actions
    }
}
