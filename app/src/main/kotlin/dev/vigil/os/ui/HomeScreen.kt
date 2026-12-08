package dev.vigil.os.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.TipsAndUpdates
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.os.backend.VigilContainer
import dev.vigil.os.riskengine.HomeStatus
import dev.vigil.os.riskengine.Suggestions
import dev.vigil.os.riskengine.UserLanguage
import dev.vigil.os.ui.theme.RiskCritical
import dev.vigil.os.ui.theme.RiskElevated
import dev.vigil.os.ui.theme.RiskSecure

/**
 * The whole product in one screen: Am I protected? Did Vigil find anything?
 * Do I need to do anything? Three plain states, one-tap actions, zero
 * machinery. Technical detail lives behind "Why?" and Developer mode.
 */
@Composable
fun HomeScreen(
    container: VigilContainer,
    onOpenAlerts: () -> Unit,
    onOpenAlert: (String) -> Unit,
    onOpenAppScan: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val events by container.eventStore.events.collectAsStateWithLifecycle()
    val dismissed by container.settings.dismissedSuggestions.collectAsStateWithLifecycle()

    val status = HomeStatus.from(events)
    val liveEvents = HomeStatus.liveEvents(events)

    val cloudReady = container.cloudProvider.isConfigured
    // Notification protection is available on every Android version Vigil
    // supports; whether it is ACTIVE depends on the user's grant in settings.
    val notifAvailable = true
    val notifActive = container.settings.isNotificationProtectionActive(context)
    // Count distinct flagged APPS, not stored events: a rescan refreshes the
    // same app's event id, and counting rows would inflate the suggestion
    // ("2 apps" when one app was scanned twice). Rows stored before
    // sourcePackage existed keep the package name in `detail`.
    val appsFlagged = liveEvents
        .filter { it.id.startsWith("appsec-") && it.band != dev.vigil.os.riskengine.model.RiskBand.SECURE }
        .map { it.sourcePackage ?: it.detail.ifBlank { it.id } }
        .distinct()
        .size

    val suggestions = Suggestions.from(
        Suggestions.DeviceFacts(
            appsUnused90Days = 0, // usage stats need a special Android grant Vigil does not request
            appsWithUnusualAccess = appsFlagged,
            notificationProtectionAvailable = notifAvailable,
            notificationProtectionEnabled = notifActive,
            advancedAnalysisAvailable = cloudReady,
        ),
    ).filter { it.id !in dismissed }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(16.dp))
        Text(
            "Vigil",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
        )

        Spacer(Modifier.height(8.dp))
        StatusHero(status, onOpenAlerts)

        if (suggestions.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            SectionHeader(icon = Icons.Outlined.TipsAndUpdates, title = "Things you can improve")
            suggestions.take(3).forEach { suggestion ->
                SuggestionCard(
                    suggestion = suggestion,
                    onAction = {
                        when (suggestion.id) {
                            "enable-notification-protection" -> runCatching {
                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            }
                            "review-unusual-apps" -> onOpenAppScan()
                            "set-up-advanced-analysis" -> onOpenSettings()
                        }
                    },
                    onDismiss = { container.settings.dismissSuggestion(suggestion.id) },
                )
            }
        }

        Spacer(Modifier.height(20.dp))
        SectionHeader(icon = Icons.Outlined.Shield, title = "Recent alerts")
        if (liveEvents.isEmpty()) {
            VigilCard {
                Text(
                    "Nothing has happened yet. Vigil is quietly watching out for you.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                liveEvents.take(3).forEach { event ->
                    SimpleAlertCard(
                        title = UserLanguage.alertTitle(event),
                        level = UserLanguage.riskLabel(event.band),
                        onClick = { onOpenAlert(event.id) },
                    )
                }
            }
            TextButton(onClick = onOpenAlerts) { Text("See all alerts") }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun StatusHero(status: HomeStatus, onOpenAlerts: () -> Unit) {
    val (color, icon, headline, subline, actionLabel) = when (status) {
        is HomeStatus.AllClear -> HeroData(
            color = RiskSecure,
            icon = Icons.Outlined.CheckCircle,
            headline = "You're protected",
            subline = "Vigil hasn't found anything that needs your attention.",
            actionLabel = null,
        )
        is HomeStatus.NeedsAttention -> HeroData(
            color = RiskElevated,
            icon = Icons.Outlined.NotificationsActive,
            headline = status.headline,
            subline = status.items.joinToString(". ") { it.replaceFirstChar { c -> c.lowercaseChar() } } + ".",
            actionLabel = "Review",
        )
        is HomeStatus.Serious -> HeroData(
            color = RiskCritical,
            icon = Icons.Outlined.ErrorOutline,
            headline = status.headline,
            subline = status.summary,
            actionLabel = "See what happened",
        )
    }

    VigilCard {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(color.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(36.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text(
                headline,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                subline,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            actionLabel?.let { label ->
                Spacer(Modifier.height(14.dp))
                Button(onClick = onOpenAlerts) { Text(label) }
            }
        }
    }
}

private data class HeroData(
    val color: Color,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val headline: String,
    val subline: String,
    val actionLabel: String?,
)

@Composable
private fun SuggestionCard(
    suggestion: dev.vigil.os.riskengine.Suggestion,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
) {
    VigilCard(modifier = Modifier.padding(bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    suggestion.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    suggestion.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = onAction) { Text(suggestion.actionLabel) }
            TextButton(onClick = onDismiss) { Text("Not now") }
        }
    }
}

/** A calm alert row: what happened + how risky, nothing else. */
@Composable
fun SimpleAlertCard(
    title: String,
    level: String,
    onClick: () -> Unit,
) {
    VigilCard(modifier = Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                level,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
