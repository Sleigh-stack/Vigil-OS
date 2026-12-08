package dev.vigil.os.backend.automate

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.vigil.os.VigilApplication
import dev.vigil.os.localai.AnalysisRequest
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskBand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Automatic notification protection.
 *
 * When the user grants notification access, every arriving notification is
 * analyzed **on-device only** (`localOnly = true` — content never leaves the
 * phone for this path). Only messages scored HIGH or CRITICAL interrupt the
 * user with a warning; everything else is stored quietly in the history.
 * Whether warnings are shown is decided by [EventAlertDispatcher] — the
 * listener always analyzes, so turning warnings off never silently disables
 * the protection itself.
 *
 * This service only runs when Android itself connects it (user grants the
 * access in system settings) — Vigil never claims this protection is active
 * when it is not.
 */
class VigilNotificationListenerService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onListenerConnected() {
        appContainer()?.let { it.logger.info(TAG, "Notification protection connected") }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val container = appContainer() ?: return

        val extras = sbn.notification?.extras ?: return
        // Many apps populate EXTRA_BIG_TEXT (BigTextStyle) and leave
        // EXTRA_TEXT empty or truncated — analyze whichever is richer.
        val text = listOfNotNull(
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim(),
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim(),
        ).maxByOrNull { it.length }.orEmpty()
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        if (text.length < MIN_TEXT_LENGTH) return

        // Skip Vigil's own notifications and user-forwarded alerts.
        if (sbn.packageName == packageName) return

        val id = "notif-${sbn.packageName}-${sbn.postTime}"
        scope.launch {
            // The pipeline stores the event and fires the warning through its
            // onEventStored hook — using the STORED event id. (An earlier build
            // dispatched a second warning here with a "-warn" id that was never
            // persisted, so tapping that notification hit a missing alert.)
            container.pipeline.analyzeText(
                AnalysisRequest(
                    id = id,
                    category = dev.vigil.os.riskengine.model.RiskCategory.MESSAGING,
                    title = "Notification from an app",
                    content = listOf(title, text).filter { it.isNotBlank() }.joinToString(". "),
                    metadata = mapOf(
                        "source" to "notification",
                        "package" to sbn.packageName,
                        dev.vigil.os.backend.MetadataKeys.SOURCE_PACKAGE to sbn.packageName,
                    ),
                ),
                localOnly = true,
            )
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun appContainer(): dev.vigil.os.backend.VigilContainer? =
        (applicationContext as? VigilApplication)?.container

    private companion object {
        const val TAG = "NotifListener"
        const val MIN_TEXT_LENGTH = 12
    }
}
