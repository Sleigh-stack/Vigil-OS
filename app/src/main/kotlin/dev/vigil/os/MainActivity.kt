package dev.vigil.os

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.vigil.os.backend.ThemeMode
import dev.vigil.os.backend.alert.SmsWarningNotifier
import dev.vigil.os.localai.AnalysisRequest
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.ui.VigilApp
import dev.vigil.os.ui.theme.VigilTheme
import kotlinx.coroutines.launch

/** Single-activity Compose host for the Vigil console. */
class MainActivity : ComponentActivity() {

    /**
     * Alert to open once (notification-warning tap, shared-message result).
     * [pendingAlertSeq] increments per delivery so a repeat tap of the same
     * warning re-navigates instead of being swallowed by an unchanged key.
     */
    private var pendingAlertId: String? by mutableStateOf(null)
    private var pendingAlertSeq: Int by mutableIntStateOf(0)

    /** Developer console reveals after five taps on the version footer. */
    private var devTapCount: Int by mutableStateOf(0)
    private var devModeEnabled: Boolean by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        handleSendIntent(intent)
        handleOpenAlertIntent(intent)
        setContent {
            val container = (application as VigilApplication).container
            val themeMode by container.settings.themeMode.collectAsStateWithLifecycle()
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            VigilTheme(darkTheme = darkTheme) {
                VigilApp(
                    container = container,
                    highlightedEventId = pendingAlertId,
                    highlightSequence = pendingAlertSeq,
                    showDevMode = devModeEnabled,
                    onDevTap = {
                        devTapCount += 1
                        if (devTapCount >= 5) devModeEnabled = true
                    },
                    onHighlightConsumed = { pendingAlertId = null },
                )
            }
        }
    }

    /** API 33+ requires an explicit runtime grant to post security warnings. */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleSendIntent(intent)
        handleOpenAlertIntent(intent)
    }

    /**
     * Share-to-Vigil: the user forwards a suspect SMS/text from any app.
     * The full pipeline runs exactly as for other sources: local rules,
     * on-device model, URL analysis, gated cloud escalation, deterministic
     * engine, timeline, and a warning notification when the verdict is
     * high-risk. The resulting alert opens once.
     */
    private fun handleSendIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().takeUnless { it.isNullOrEmpty() } ?: return
        val container = (application as VigilApplication).container
        val id = "sms-shared-${System.currentTimeMillis()}"
        lifecycleScope.launch {
            val event = container.pipeline.analyzeText(
                AnalysisRequest(
                    id = id,
                    category = RiskCategory.MESSAGING,
                    title = "Shared message analysis",
                    content = text,
                    metadata = mapOf("source" to "user-forwarded"),
                ),
            )
            container.alertDispatcher.onEventAdded(event)
            openAlert(event.id)
        }
    }

    /** Tap on a high-risk warning notification opens the exact alert. */
    private fun handleOpenAlertIntent(intent: Intent?) {
        val id = intent?.getStringExtra(SmsWarningNotifier.EXTRA_EVENT_ID)?.takeUnless { it.isBlank() } ?: return
        openAlert(id)
    }

    private fun openAlert(eventId: String) {
        pendingAlertId = eventId
        pendingAlertSeq += 1
    }

    private companion object {
        const val REQUEST_POST_NOTIFICATIONS = 1001
    }
}