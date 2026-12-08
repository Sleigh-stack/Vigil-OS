package dev.vigil.os.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.os.backend.VigilContainer
import dev.vigil.os.backend.ml.OnnxTextClassifier
import dev.vigil.os.localai.AnalysisRequest
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.ui.theme.riskColor
import kotlinx.coroutines.launch

/**
 * Developer / diagnostics console. Everything technical lives here and only
 * here: raw events with full verdicts, the contribution ledger, pipeline
 * decisions, model descriptors and live logs. The normal UI never surfaces
 * any of this.
 */
@Composable
fun DeveloperScreen(container: VigilContainer) {
    val events by container.eventStore.events.collectAsStateWithLifecycle()
    val logs = container.logger.recentEntries().takeLast(50).reversed()
    var input by remember { mutableStateOf("") }
    var lastRun by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Spacer(Modifier.height(12.dp))
            Text("Developer mode", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Raw pipeline view. Not part of the user experience.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            SectionHeader(icon = Icons.Outlined.BugReport, title = "Pipeline test input")
            VigilCard {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    placeholder = { Text("Raw content to run through the pipeline") },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.Button(
                        enabled = input.isNotBlank(),
                        onClick = {
                            scope.launch {
                                val event = container.pipeline.analyzeText(
                                    AnalysisRequest(
                                        id = "dev-${System.currentTimeMillis()}",
                                        category = RiskCategory.MESSAGING,
                                        title = "Developer test",
                                        content = input,
                                    ),
                                )
                                lastRun = "score=${event.score} band=${event.band} path=${event.decisionPath} " +
                                    "confidence~verdict contributing=${event.contributions.size}"
                            }
                        },
                    ) { Text("Run") }
                }
                lastRun?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }

        item {
            SectionHeader(icon = Icons.Outlined.BugReport, title = "Detectors & providers")
            VigilCard {
                DevLine("Local detector", container.localDetector.descriptor)
                DevLine("Model provider", container.modelProvider.descriptor)
                DevLine("Model loaded", container.modelProvider.isAvailable.toString())
                val modelStatus by container.modelStatus.collectAsStateWithLifecycle()
                DevLine("Model status", modelStatus.javaClass.simpleName)
                val diag = remember(events.size) { (container.modelProvider as? OnnxTextClassifier)?.diagnostics() }
                diag?.let { d ->
                    DevLine("Model load time", d.loadTimeMs?.let { "$it ms" } ?: d.loadError ?: "n/a")
                    DevLine("Inferences", "${d.inferenceCount} total${d.lastInferenceMs?.let { ", last $it ms" } ?: ""}")
                }
                DevLine("Model fallbacks (rules-only)", container.localDetector.modelFallbackCount.toString())
                val stats by container.pipeline.stats.collectAsStateWithLifecycle()
                DevLine("Analyses (local)", stats.localAnalyses.toString())
                DevLine("Cloud escalations", stats.cloudEscalations.toString())
                DevLine("Cloud failures", stats.cloudFailures.toString())
                DevLine("Cloud provider", container.cloudProvider.descriptor)
                DevLine("Cloud configured", container.cloudProvider.isConfigured.toString())
                DevLine("Escalation", if (container.cloudProvider.isConfigured) "eligible" else "local-only")
                val so = container.secondOpinionStats.value
                DevLine("Second-opinion mode", container.settings.secondOpinionMode.value.name)
                DevLine("Second-opinion service", container.cloudCredentials.config.value?.model ?: "not configured")
                DevLine("Second-opinion requests", "${so.requests} total · ${so.successes} ok · ${so.failures} failed")
                DevLine("Second-opinion latency", "${so.lastLatencyMs} ms")
                DevLine("Second-opinion last request", if (so.lastRequestAtEpochMs > 0) (if (so.lastAutomatic) "automatic" else "manual") else "never")
                so.lastExcerpt?.let { DevLine("Second-opinion last payload (redacted)", it.take(120)) }
                so.lastFailureKind?.let { DevLine("Second-opinion last failure", it) }
                DevLine("Event store", "Room + SQLCipher (encrypted), ${events.size} events")
                val baselineCount = container.appSecurityBaseline.size()
                DevLine("App baselines", "$baselineCount apps")
            }
        }

        item {
            SectionHeader(icon = Icons.Outlined.BugReport, title = "Test data")
            VigilCard {
                Text(
                    "Generate sample alerts through the real pipeline. Normal installs never contain these.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                container.addSampleEvents()
                            }
                        },
                    ) { Text("Add sample events") }
                    OutlinedButton(onClick = { scope.launch { container.eventStore.clear() } }) {
                        Text("Clear all events")
                    }
                }
            }
        }

        item {
            SectionHeader(icon = Icons.Outlined.BugReport, title = "Raw events (${events.size})")
        }
        items(events, key = { it.id }) { event ->
            VigilCard {
                Text(
                    "${event.band.label} ${event.score}/100 · ${event.decisionPath}",
                    style = MaterialTheme.typography.labelLarge,
                    color = riskColor(event.band.label),
                )
                Text(event.title, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "id=${event.id} · ${event.category} · confidence-reasons=${event.contributions.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                event.contributions.forEach { c ->
                    Text(
                        "  +${"%.0f".format(c.points)} ${c.signalId} [${c.source}]",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            SectionHeader(icon = Icons.Outlined.BugReport, title = "Recent logs")
            VigilCard {
                Column {
                    logs.forEach { entry ->
                        Text(
                            "${entry.level} ${entry.tag}: ${entry.message}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun DevLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}
