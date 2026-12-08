package dev.vigil.os.ui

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
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vigil.os.backend.VigilContainer
import dev.vigil.os.cloudai.CloudRuntimeConfig
import kotlinx.coroutines.launch

/**
 * Setup for "Ask for a second opinion": the user connects their own
 * OpenAI-compatible security service. The API key is stored encrypted on the
 * device and is never compiled into Vigil or included in the APK.
 */
@Composable
fun SecondOpinionScreen(container: VigilContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val config by container.cloudCredentials.config.collectAsStateWithLifecycle()

    var url by remember { mutableStateOf("https://api.openai.com") }
    var model by remember { mutableStateOf("gpt-4o-mini") }
    var apiKey by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var testOutcome by remember { mutableStateOf<String?>(null) }
    var connected by remember { mutableStateOf<Boolean?>(null) }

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
                "Second opinion",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        Spacer(Modifier.height(12.dp))

        if (config == null) {
            VigilCard {
                Text(
                    "Connect an AI service",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Vigil analyses everything on your phone. If you also want a deeper " +
                        "check of a specific finding, connect a compatible AI service here. " +
                        "Vigil works fully without it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            VigilCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = {
                            url = it
                            connected = null
                        },
                        label = { Text("Service address") },
                        supportingText = { Text("The base address of an OpenAI-compatible service") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = model,
                        onValueChange = {
                            model = it
                            connected = null
                        },
                        label = { Text("Model") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = {
                            apiKey = it
                            connected = null
                        },
                        label = { Text("API key") },
                        supportingText = { Text("Stored encrypted on this phone only") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                testing = true
                                testOutcome = container.secondOpinion.testConnection(
                                    CloudRuntimeConfig(
                                        baseUrl = url.trim(),
                                        apiKey = apiKey.trim().takeIf { it.isNotEmpty() },
                                        model = model.trim(),
                                    ),
                                )
                                connected = testOutcome == null
                                testing = false
                            }
                        },
                        enabled = !testing && url.trim().isNotEmpty() && model.trim().isNotEmpty(),
                    ) {
                        if (testing) {
                            CircularProgressIndicator(modifier = Modifier.height(18.dp), strokeWidth = 2.dp)
                            Text("  Testing…")
                        } else {
                            Text("Test connection")
                        }
                    }
                    Button(
                        onClick = {
                            container.cloudCredentials.save(url, model, apiKey)
                            // Connecting a service enables advanced analysis;
                            // the mode (default: Automatic) controls autonomy.
                            container.settings.setAdvancedAnalysisEnabled(true)
                            if (!container.settings.secondOpinionMode.value.let { it == dev.vigil.os.backend.cloud.SecondOpinionMode.MANUAL }) {
                                container.settings.setSecondOpinionMode(dev.vigil.os.backend.cloud.SecondOpinionMode.AUTOMATIC)
                            }
                        },
                        enabled = url.trim().isNotEmpty() && model.trim().isNotEmpty(),
                    ) { Text("Save") }
                }
                when {
                    connected == true -> {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.CloudDone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.height(18.dp),
                            )
                            Text(
                                "  Connected",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    testOutcome != null -> {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.CloudOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.height(18.dp),
                            )
                            Text(
                                "  Couldn't connect",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            testOutcome!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        } else {
            VigilCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.CloudDone,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.padding(start = 10.dp)) {
                        Text(
                            "Connected",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            config!!.model,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "When you ask for a second opinion, Vigil sends a short excerpt of that " +
                        "one finding to this service. Everything else stays on your phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = {
                    container.cloudCredentials.clear()
                    container.settings.setAdvancedAnalysisEnabled(false)
                }) { Text("Disconnect") }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionHeader(icon = Icons.Outlined.PrivacyTip, title = "What happens when you ask")
        VigilCard {
            DataNote("Vigil sends only the information needed for that one check — a short excerpt plus its own findings.")
            DataNote("With \"Hide personal details\" on, numbers and email addresses are removed before anything is sent.")
            DataNote("The check happens outside your phone; the answer comes back and is judged by Vigil's own security rules.")
            DataNote("Local protection keeps working with or without this, and you can disconnect at any time.")
        }

        Spacer(Modifier.height(24.dp))
    }
}
