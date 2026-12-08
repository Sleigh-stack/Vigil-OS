package dev.vigil.os.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.ListAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import dev.vigil.os.backend.cloud.userMessage
import dev.vigil.os.riskengine.AlertAction
import dev.vigil.os.riskengine.AlertActions
import dev.vigil.os.riskengine.UserLanguage
import dev.vigil.os.riskengine.event.SecurityEventStore
import dev.vigil.os.ui.theme.riskColor

/**
 * An alert, explained progressively. Level 1: what happened. Level 2: what
 * it means. Level 3 ("Why?"): the specific reasons. Level 4: technical
 * diagnostics, kept behind a final disclosure for the curious.
 */
@Composable
fun AlertDetailScreen(
    eventStore: SecurityEventStore,
    eventId: String?,
    onBack: () -> Unit,
    onAction: (dev.vigil.os.riskengine.AlertAction, dev.vigil.os.riskengine.event.SecurityEvent) -> Unit = { _, _ -> },
    secondOpinion: dev.vigil.os.backend.cloud.SecondOpinionService? = null,
    advancedAnalysisEnabled: Boolean = false,
    serviceConfigured: Boolean = false,
    onRequestSecondOpinion: suspend (dev.vigil.os.riskengine.event.SecurityEvent) -> dev.vigil.os.backend.cloud.SecondOpinionResult? = { null },
    onOpenSecondOpinionSetup: () -> Unit = {},
) {
    val events by eventStore.events.collectAsStateWithLifecycle()
    val event = events.firstOrNull { it.id == eventId }
    var showWhy by remember { mutableStateOf(false) }
    var showTechnical by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Second-opinion flow state: confirm sheet → request → result/error.
    var showSoConfirm by remember { mutableStateOf(false) }
    var soLoading by remember { mutableStateOf(false) }
    var soError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Outlined.ArrowBack, contentDescription = "Back")
            }
            Text(
                "Alert",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        Spacer(Modifier.height(8.dp))

        if (event == null) {
            Text(
                "This alert is no longer available.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        val color = riskColor(event.band.label)

        // Level 1 + 2: what happened, what it means.
        VigilCard {
            Text(
                UserLanguage.alertTitle(event),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                UserLanguage.riskWord(event.band),
                style = MaterialTheme.typography.labelLarge,
                color = color,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                UserLanguage.alertSummary(event),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                UserLanguage.actionAdvice(event.recommendedAction),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Level 3: why — only on request.
        if (UserLanguage.hasWhy(event)) {
            Spacer(Modifier.height(12.dp))
            if (!showWhy) {
                TextButton(onClick = { showWhy = true }) {
                    Icon(Icons.Outlined.HelpOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Why?", modifier = Modifier.padding(start = 6.dp))
                }
            } else {
                SectionHeader(icon = Icons.Outlined.HelpOutline, title = "Why Vigil thinks this")
                VigilCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        UserLanguage.whyBullets(event).forEach { reason ->
                            Row {
                                Text(
                                    "•  ",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    reason.replaceFirstChar { it.uppercaseChar() },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Second opinion: ask a connected service for a deeper check. The
        // result is stored on the event and re-scored by Vigil's own engine.
        if (secondOpinion != null && serviceConfigured && secondOpinion.isAvailableFor(event)) {
            val completed = event.secondOpinionStatus == dev.vigil.os.riskengine.event.SecondOpinionStatus.COMPLETED && event.secondOpinionVerdict != null
            val pending = event.secondOpinionStatus == dev.vigil.os.riskengine.event.SecondOpinionStatus.PENDING
            val failed = event.secondOpinionStatus == dev.vigil.os.riskengine.event.SecondOpinionStatus.FAILED
            Spacer(Modifier.height(12.dp))
            SectionHeader(icon = Icons.Outlined.Bolt, title = "Second opinion")
            VigilCard {
                when {
                    completed -> {
                        Text(
                            "Vigil asked for an additional security check.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            event.secondOpinionVerdict!!,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (event.secondOpinionReasons.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Why?",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            event.secondOpinionReasons.forEach { reason ->
                                Row(modifier = Modifier.padding(top = 4.dp)) {
                                    Text(
                                        "•  ",
                                        color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        reason,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                        event.secondOpinionAdvice?.takeIf { it.isNotBlank() }?.let { advice ->
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "What should I do?",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                advice,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                    pending || soLoading -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                "  Vigil is checking this more carefully…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    failed && !soLoading -> {
                        Text(
                            "Advanced analysis unavailable",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "Vigil used its on-device protection instead. You can try the additional check again.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                            androidx.compose.material3.OutlinedButton(onClick = {
                                soLoading = true
                                soError = null
                                scope.launch {
                                    soError = try {
                                        onRequestSecondOpinion(event)
                                        null
                                    } catch (e: dev.vigil.os.cloudai.CloudAiException) {
                                        e.userMessage()
                                    } catch (e: Exception) {
                                        "The second opinion could not be completed. Try again later."
                                    }
                                    soLoading = false
                                }
                            }) { Text("Try again") }
                        }
                        soError?.let { err ->
                            Text(
                                err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                    else -> {
                        // Not requested yet: manual entry point (or the policy
                        // decided a deeper check wasn't useful). Hidden while
                        // advanced analysis is off — Settings explains why.
                        if (!advancedAnalysisEnabled) {
                            Text(
                                "Advanced analysis is off. Vigil used its on-device protection for this alert.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (showSoConfirm) {
                            Text(
                                "Vigil will send a short excerpt of this one finding to your " +
                                    "connected service. The check happens outside your phone; " +
                                    "everything else stays on it.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
                                Button(onClick = {
                                    soLoading = true
                                    soError = null
                                    showSoConfirm = false
                                    scope.launch {
                                        soError = try {
                                            onRequestSecondOpinion(event)
                                            null
                                        } catch (e: dev.vigil.os.cloudai.CloudAiException) {
                                            e.userMessage()
                                        } catch (e: Exception) {
                                            "The second opinion could not be completed. Try again later."
                                        }
                                        soLoading = false
                                    }
                                }) { Text("Ask") }
                                androidx.compose.material3.OutlinedButton(onClick = { showSoConfirm = false }) {
                                    Text("Cancel")
                                }
                            }
                        } else {
                            TextButton(onClick = { showSoConfirm = true }) {
                                Icon(Icons.Outlined.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("Ask for a second opinion", modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                        soError?.let { err ->
                            Text(
                                err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }
            }
        } else if (secondOpinion != null && !serviceConfigured) {
            Spacer(Modifier.height(12.dp))
            VigilCard {
                Text(
                    "Advanced analysis isn't set up",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "Connect an AI service to get a second opinion on findings like this.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
                androidx.compose.material3.OutlinedButton(
                    onClick = onOpenSecondOpinionSetup,
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text("Set up") }
            }
        }

        // Action Center: concrete things the user can do, derived purely from
        // the event. Actions Android does not permit are never offered.
        val actions = remember(event.id, event.handled) { AlertActions.forEvent(event) }
        if (actions.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SectionHeader(icon = Icons.Outlined.Bolt, title = "What you can do")
            VigilCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions.forEach { action ->
                        when (action.kind) {
                            AlertAction.Kind.MARK_HANDLED -> TextButton(onClick = { onAction(action, event) }) {
                                Icon(Icons.Outlined.DoneAll, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(action.label, modifier = Modifier.padding(start = 6.dp))
                            }
                            else -> Button(onClick = { onAction(action, event) }) {
                                Text(action.label)
                            }
            }
                    }
                }
            }
        }

        // Level 4: technical diagnostics, always last and always opt-in.
        Spacer(Modifier.height(12.dp))
        if (!showTechnical) {
            TextButton(onClick = { showTechnical = true }) { Text("Technical details") }
        } else {
            SectionHeader(icon = Icons.Outlined.ListAlt, title = "Technical details")
            VigilCard {
                TechnicalLine("Check", event.decisionPath.lowercase().replace('_', ' '))
                TechnicalLine("When", formatEventTime(event.occurredAtEpochMs))
                TechnicalLine("Result", "${event.score}/100 · ${event.band.label}")
                event.contributions.sortedByDescending { it.points }.forEach { c ->
                    TechnicalLine(
                        "Reason: ${c.label}",
                        "+${"%.0f".format(c.points)} from ${UserLanguage.sourceName(c.source)} (${c.signalId})",
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun TechnicalLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
