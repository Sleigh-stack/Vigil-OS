package dev.vigil.os.backend.alert

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.vigil.os.MainActivity
import dev.vigil.os.R
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand

/**
 * Posts the user-facing warning when the risk engine flags a messaging event
 * as HIGH or CRITICAL. Honest by construction: the notification states what
 * Vigil observed (the explanation) and what it recommends — it never claims
 * a message was blocked or removed, because Android does not allow that.
 */
class SmsWarningNotifier(private val context: Context) {

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Security warnings",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Warnings for messages and links Vigil scored as high risk."
            }
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    /** True when we are actually allowed to post (runtime permission on 33+). */
    fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun notifyHighRisk(event: SecurityEvent) {
        if (!canNotify()) return
        ensureChannel()
        val tapIntent = PendingIntent.getActivity(
            context,
            event.id.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_EVENT_ID, event.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("High-risk message flagged")
            .setContentText(event.explanation.ifBlank { event.summary })
            .setStyle(NotificationCompat.BigTextStyle().bigText(event.explanation.ifBlank { event.summary }))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SYSTEM)
            .setContentIntent(tapIntent)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(event.id.hashCode(), notification) }
            .onFailure { /* notifications are best-effort; never crash the pipeline */ }
    }

    companion object {
        const val CHANNEL_ID = "vigil.warnings"
        const val EXTRA_EVENT_ID = "vigil.extra.event_id"

        /** Whether this event deserves a user warning. */
        fun shouldWarn(event: SecurityEvent): Boolean =
            event.decisionPath != "ERROR" &&
                event.category == dev.vigil.os.riskengine.model.RiskCategory.MESSAGING &&
                (event.band == RiskBand.HIGH || event.band == RiskBand.CRITICAL) &&
                event.recommendedAction in setOf(RiskAction.WARN_USER, RiskAction.BLOCK_INTERACTION, RiskAction.QUARANTINE)
    }
}
