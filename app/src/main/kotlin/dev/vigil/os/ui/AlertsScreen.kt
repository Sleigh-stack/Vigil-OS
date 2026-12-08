package dev.vigil.os.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.os.backend.VigilContainer
import dev.vigil.os.riskengine.UserLanguage

/**
 * The user's alert history: every check Vigil has run, in plain language.
 * Rows are one-tap into the progressive detail view.
 */
@Composable
fun AlertsScreen(
    container: VigilContainer,
    highlightedEventId: String?,
    onOpenEvent: (String) -> Unit,
) {
    val events by container.eventStore.events.collectAsStateWithLifecycle()
    var onlyAttention by remember { mutableStateOf(false) }

    // "Needs attention" excludes handled findings and clean verdicts — the
    // user's default view is the actionable one.
    val visible = if (onlyAttention) {
        events.filter { !it.handled && it.band != dev.vigil.os.riskengine.model.RiskBand.SECURE }
    } else {
        events
    }

    Column(modifier = Modifier.fillMaxSize().padding(top = 12.dp)) {
        Text(
            "Alerts",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Text(
            "Everything Vigil has checked for you.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = !onlyAttention,
                onClick = { onlyAttention = false },
                label = { Text("All") },
            )
            FilterChip(
                selected = onlyAttention,
                onClick = { onlyAttention = true },
                label = { Text("Needs attention") },
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(visible, key = { it.id }) { event ->
                val highlighted = event.id == highlightedEventId
                VigilCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (highlighted) {
                                Modifier.border(
                                    1.5.dp,
                                    MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(16.dp),
                                )
                            } else {
                                Modifier
                            },
                        )
                        .clickable { onOpenEvent(event.id) },
                ) {
                    SimpleAlertRow(event)
                }
            }
            if (visible.isEmpty()) {
                item {
                    Text(
                        if (onlyAttention && events.isNotEmpty()) {
                            "Nothing needs your attention right now."
                        } else {
                            "Nothing yet. Vigil is quietly watching out for you."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 32.dp),
                    )
                }
            }
            item { Spacer(Modifier.height(20.dp)) }
        }
    }
}

@Composable
private fun SimpleAlertRow(event: dev.vigil.os.riskengine.event.SecurityEvent) {
    SimpleAlertCardContent(
        title = UserLanguage.alertTitle(event),
        level = UserLanguage.riskLabel(event.band),
        when_ = formatEventTime(event.occurredAtEpochMs),
    )
}

@Composable
internal fun SimpleAlertCardContent(title: String, level: String, when_: String) {
    Column {
        Row {
            Text(
                level,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            )
            Text(
                "  ·  $when_",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
