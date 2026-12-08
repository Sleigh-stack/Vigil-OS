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
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.vigil.os.backend.VigilContainer
import dev.vigil.os.riskengine.UserLanguage
import dev.vigil.os.riskengine.event.SecurityEvent
import kotlinx.coroutines.launch

/**
 * User-triggered app & permission scan. Everything runs on-device via
 * PackageManager; results are scored by the deterministic engine and stored
 * as timeline events. System apps are excluded (managed by the platform).
 */
@Composable
fun AppSecurityScanScreen(
    container: VigilContainer,
    onOpenEvent: (String) -> Unit = {},
) {
    var busy by remember { mutableStateOf(false) }
    var scannedCount by remember { mutableStateOf<Int?>(null) }
    var results by remember { mutableStateOf<List<SecurityEvent>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Text(
            "App & permission scan",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            "Reviews user-installed apps for sensitive permissions, risky permission " +
                "combinations, install-source findings and old target SDKs. " +
                "Runs entirely on-device; the inventory is never transmitted.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(16.dp))

        Button(
            enabled = !busy,
            onClick = {
                busy = true
                error = null
                scope.launch {
                    try {
                        val inventory = container.inventorySource.snapshot()
                        val report = container.appSecurityAnalyzer.scanAll(inventory)
                        val events = container.appSecurityAnalyzer.toEvents(report)
                        container.eventStore.addAll(events)
                        results = events.sortedByDescending { it.score }
                        scannedCount = report.appsScanned
                    } catch (e: Exception) {
                        error = e.message ?: "Scan failed"
                    }
                    busy = false
                }
            },
        ) {
            Icon(Icons.Outlined.Security, contentDescription = null)
            Text(if (busy) "Scanning…" else "Run security scan", modifier = Modifier.padding(start = 8.dp))
        }

        error?.let {
            Text(
                "Scan failed: $it",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        scannedCount?.let { count ->
            Spacer(Modifier.height(16.dp))
            Text(
                if (results.isEmpty()) {
                    "$count apps reviewed — none need attention."
                } else {
                    "$count apps reviewed · ${results.size} need attention"
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                results.forEach { event ->
                    // Rows open the stored alert so the user gets the full
                    // explanation and its action center, not a dead-end label.
                    VigilCard(modifier = Modifier.fillMaxWidth().clickable { onOpenEvent(event.id) }) {
                        SimpleAlertCardContent(
                            title = UserLanguage.alertTitle(event),
                            level = UserLanguage.riskLabel(event.band),
                            when_ = formatEventTime(event.occurredAtEpochMs),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionHeader(icon = Icons.Outlined.AdminPanelSettings, title = "What the platform allows")
        VigilCard {
            Text(
                "Android exposes requested permissions, install source and target SDK — " +
                    "Vigil reasons only over those. App-internal behavior (network, memory, " +
                    "data access) is sandboxed and not observable; instead, Vigil compares each " +
                    "scan against the previous one and flags new findings per app.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}
