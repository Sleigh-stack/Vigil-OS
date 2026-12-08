package dev.vigil.os.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.os.backend.ThemeMode
import dev.vigil.os.backend.VigilContainer
import kotlinx.coroutines.launch

/** Settings & privacy: theme, cloud escalation policy, data handling. */
@Composable
fun SettingsScreen(
    container: VigilContainer,
    onVersionTap: () -> Unit = {},
    onOpenSecondOpinion: () -> Unit = {},
) {
    val settings = container.settings
    val scope = rememberCoroutineScope()
    val themeMode by settings.themeMode.collectAsStateWithLifecycle()
    val advanced by settings.advancedAnalysisEnabled.collectAsStateWithLifecycle()
    val soMode by settings.secondOpinionMode.collectAsStateWithLifecycle()
    val soStats by container.secondOpinionStats.collectAsStateWithLifecycle()
    val shareRedacted by settings.shareRedactedExcerpts.collectAsStateWithLifecycle()
    val cloudConfigured = container.cloudProvider.isConfigured
    val warnings by settings.securityWarningsEnabled.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Text(
            "Settings & privacy",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(16.dp))

        SectionHeader(icon = Icons.Outlined.Palette, title = "Appearance")
        VigilCard {
            Text(
                "Theme",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                listOf(
                    ThemeMode.SYSTEM to "System",
                    ThemeMode.LIGHT to "Light",
                    ThemeMode.DARK to "Dark",
                ).forEach { (mode, label) ->
                    val selected = themeMode == mode
                    androidx.compose.material3.FilterChip(
                        selected = selected,
                        onClick = { settings.setThemeMode(mode) },
                        label = { Text(label) },
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionHeader(icon = Icons.Outlined.CloudSync, title = "Second opinion")
        VigilCard {
            Text(
                "How should Vigil handle additional security checks?",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            ModeOption(
                title = "Automatic",
                description = "Vigil decides when another opinion could help.",
                selected = soMode == dev.vigil.os.backend.cloud.SecondOpinionMode.AUTOMATIC,
                onClick = { settings.setSecondOpinionMode(dev.vigil.os.backend.cloud.SecondOpinionMode.AUTOMATIC) },
            )
            ModeOption(
                title = "Always",
                description = "Vigil asks for another opinion on every eligible alert. May use more network.",
                selected = soMode == dev.vigil.os.backend.cloud.SecondOpinionMode.ALWAYS,
                onClick = { settings.setSecondOpinionMode(dev.vigil.os.backend.cloud.SecondOpinionMode.ALWAYS) },
            )
            ModeOption(
                title = "Manual",
                description = "Vigil only asks when you tap the button.",
                selected = soMode == dev.vigil.os.backend.cloud.SecondOpinionMode.MANUAL,
                onClick = { settings.setSecondOpinionMode(dev.vigil.os.backend.cloud.SecondOpinionMode.MANUAL) },
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Advanced analysis", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "Some alert information may be sent outside your phone for an additional security check.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Switch(
                    checked = advanced,
                    onCheckedChange = { settings.setAdvancedAnalysisEnabled(it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                TextButton(onClick = onOpenSecondOpinion) { Text("Learn more") }
                Button(onClick = onOpenSecondOpinion) { Text(if (cloudConfigured) "Manage" else "Set up") }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            SettingToggle(
                title = "Use redaction",
                subtitle = "Numbers and email addresses are removed before anything is sent. Strongly recommended.",
                checked = shareRedacted,
                onChecked = { settings.setShareRedactedExcerpts(it) },
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            Text(
                if (cloudConfigured) "Advanced analysis connected" else "Advanced analysis isn't set up",
                style = MaterialTheme.typography.titleSmall,
                color = if (cloudConfigured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                if (cloudConfigured) {
                    "Vigil will ask for a second opinion according to your chosen mode. Local protection always stays on."
                } else {
                    "Vigil can still protect you on your phone. Set up an AI service to enable additional security analysis."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            Text(
                "Advanced analysis activity",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "${soStats.weekRequests} second opinion${if (soStats.weekRequests == 1) "" else "s"} this week · " +
                    "${soStats.weekSuccesses} successful · ${soStats.weekFailures} failed",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (soStats.lastRequestAtEpochMs > 0) {
                Text(
                    "Last request: " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                        .format(java.util.Date(soStats.lastRequestAtEpochMs)) + " · " +
                        if (soStats.lastAutomatic) "automatic" else "requested by you",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionHeader(icon = Icons.Outlined.Notifications, title = "Alerts & warnings")
        VigilCard {
            SettingToggle(
                title = "Warn me about risky messages",
                subtitle = "Vigil notifies you when something looks genuinely dangerous. Quiet when everything is fine.",
                checked = warnings,
                onChecked = { settings.setSecurityWarningsEnabled(it) },
            )
        }

        Spacer(Modifier.height(16.dp))
        SectionHeader(icon = Icons.Outlined.PrivacyTip, title = "Your privacy, in plain words")
        VigilCard {
            DataNote("Your messages stay on your phone unless Vigil needs a second opinion — and then it sends only the information required for that check.")
            DataNote("Analysis of notifications and messages happens entirely on your phone.")
            DataNote("Your alert history is stored only on this device and never leaves it.")
            DataNote("Vigil has no access to your passwords, codes or payment details.")
        }

        Spacer(Modifier.height(16.dp))
        SectionHeader(icon = Icons.Outlined.Delete, title = "Your data")
        VigilCard {
            Text(
                "Clear alert history",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "Deletes every alert stored on this phone. This cannot be undone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                OutlinedButton(onClick = {
                    scope.launch { container.eventStore.clear() }
                }) { Text("Clear history") }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionHeader(icon = Icons.Outlined.Info, title = "About")
        VigilCard {
            Text(
                "Vigil",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "An on-device security layer for your messages, links, QR codes and apps. " +
                    "All checks run on this phone unless you turn on a second opinion.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            Text(
                "Permissions Vigil uses",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "Camera — only when you open the QR scanner; frames never leave the phone. " +
                    "Notifications — only to show security warnings. Notification access — optional, " +
                    "only to check incoming notifications for scams.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            Text(
                "Open technology",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "Built with Android, Jetpack Compose, ONNX Runtime and ML Kit. The on-device " +
                    "message classifier is a tiny BERT-family model (Apache-2.0) fine-tuned on an " +
                    "open phishing dataset (Apache-2.0). Full provenance in docs/model-card.json.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }

        Spacer(Modifier.height(24.dp))
        Text(
            "Vigil 0.1.0",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onVersionTap() }
                .padding(vertical = 8.dp),
        )
    }
}

@Composable
internal fun ModeOption(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.padding(start = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingToggle(title: String, subtitle: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onChecked,
            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
        )
    }
}

@Composable
internal fun DataNote(text: String) {
    Row(modifier = Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("•", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
