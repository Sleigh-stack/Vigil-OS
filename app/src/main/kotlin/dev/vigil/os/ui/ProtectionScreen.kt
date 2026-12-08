package dev.vigil.os.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.os.backend.VigilContainer
import dev.vigil.os.ui.theme.RiskElevated
import dev.vigil.os.ui.theme.RiskLow
import dev.vigil.os.ui.theme.RiskSecure

/**
 * The protection control center. Every card reflects the real, current state
 * of a protection area — never a wished-for one — and offers the simplest
 * useful action, deep-linking into the exact Android settings screen when a
 * permission is needed.
 */
@Composable
fun ProtectionScreen(
    container: VigilContainer,
    onOpenAppScan: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val settings = container.settings
    val warningsEnabled by settings.securityWarningsEnabled.collectAsStateWithLifecycle()
    val advancedConfigured = container.cloudProvider.isConfigured
    val notificationsActive = settings.isNotificationProtectionActive(context)
    val modelActive = container.modelProvider.isAvailable

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Text(
            "Protection",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            "What Vigil is doing for you right now.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(16.dp))

        // ---- Notification protection: requires an explicit Android grant. ----
        VigilCard(modifier = Modifier.padding(bottom = 10.dp)) {
            ProtectionHead(
                title = "Notification protection",
                status = if (notificationsActive) "On" else "Off",
                statusColor = if (notificationsActive) RiskSecure else RiskLow,
            )
            Text(
                if (notificationsActive) {
                    "Vigil checks your notifications for scams and phishing, entirely on your phone."
                } else {
                    "Vigil needs notification access to check notifications for suspicious activity. " +
                        "The contents are analyzed on your phone and never sent anywhere."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (!notificationsActive) {
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    },
                    modifier = Modifier.padding(top = 12.dp),
                ) {
                    Text("Turn on protection")
                }
            }
        }

        // ---- On-device analysis: rules + the bundled classifier. ----
        VigilCard(modifier = Modifier.padding(bottom = 10.dp)) {
            ProtectionHead(
                title = "Message & link analysis",
                status = "On",
                statusColor = RiskSecure,
            )
            Text(
                "Messages you share with Vigil and links you scan are analyzed on your phone, offline, " +
                    "by Vigil's security rules and its built-in on-device checks.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (!modelActive) {
                Text(
                    "Vigil's enhanced message checking couldn't start on this device; its standard checks are still protecting you.",
                    style = MaterialTheme.typography.bodySmall,
                    color = RiskElevated,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        // ---- App protection: legitimate PackageManager APIs, user-triggered. ----
        VigilCard(modifier = Modifier.padding(bottom = 10.dp)) {
            ProtectionHead(
                title = "App protection",
                status = "Ready",
                statusColor = RiskSecure,
            )
            Text(
                "Vigil can review your installed apps for access that isn't typical for what they do, " +
                    "risky permission combinations, and unusual install sources.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            OutlinedButton(onClick = onOpenAppScan, modifier = Modifier.padding(top = 12.dp)) {
                Text("Review apps")
            }
        }

        // ---- Warning notifications: user preference, real effect. ----
        VigilCard(modifier = Modifier.padding(bottom = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Warn me about dangers",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "When Vigil finds something genuinely dangerous, it sends you a warning. Quiet when everything is fine.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Switch(
                    checked = warningsEnabled,
                    onCheckedChange = { settings.setSecurityWarningsEnabled(it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                )
            }
        }

        // ---- Advanced analysis: optional, honest about being unconfigured. ----
        VigilCard(modifier = Modifier.padding(bottom = 10.dp)) {
            ProtectionHead(
                title = "Advanced analysis",
                status = if (advancedConfigured) "Available" else "Not set up",
                statusColor = if (advancedConfigured) RiskSecure else RiskLow,
            )
            Text(
                if (advancedConfigured) {
                    "When Vigil is unsure about something, it can ask its advanced security system for a second opinion. " +
                        "Only a short, redacted excerpt is ever sent."
                } else {
                    "Optional. Vigil is fully protective without it — everything important already happens on your phone."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (!advancedConfigured) {
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.padding(top = 12.dp)) {
                    Text("Learn more")
                }
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
        )
        Text(
            "Not possible on Android — and what Vigil does instead",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        PlatformNote(
            "Reading your text messages automatically. Android only allows the default SMS app to do that. " +
                "Instead, share any suspicious message with Vigil and it will check it instantly.",
        )
        PlatformNote(
            "Blocking messages or calls. Android gives security apps no power to block. " +
                "When Vigil finds something dangerous, it warns you and tells you what to avoid.",
        )
        PlatformNote(
            "Watching what apps do in the background. Android only exposes app permissions and install sources. " +
                "Vigil reviews exactly that, and nothing more.",
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ProtectionHead(title: String, status: String, statusColor: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        StatusPill(status.uppercase(), statusColor)
    }
}

@Composable
private fun PlatformNote(text: String) {
    Row(
        modifier = Modifier.padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("•", color = MaterialTheme.colorScheme.primary)
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
