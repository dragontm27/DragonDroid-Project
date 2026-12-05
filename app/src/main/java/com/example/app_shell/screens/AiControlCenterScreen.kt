package com.example.app_shell.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.ai_engine.AiAnalysisTask
import com.example.ai_engine.AiExecutionResult
import com.example.design_system.BadgeTone
import com.example.design_system.LocalDragonColors
import com.example.design_system.SectionHeader
import com.example.design_system.SiliconPanel
import com.example.design_system.StatusBadge
import com.example.persistence.AiPermissionLevel
import com.example.persistence.AiPreferences
import com.example.persistence.AiProposalEntity
import com.example.persistence.AiProviderType
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiControlCenterScreen(
    aiPreferences: AiPreferences,
    aiBusy: Boolean,
    lastAiResult: AiExecutionResult?,
    proposals: List<AiProposalEntity>,
    onSaveConfig: (
        provider: AiProviderType,
        endpoint: String,
        plainApiKey: String?,
        modelId: String,
        temperature: Float,
        maxTokens: Int,
        timeoutSeconds: Int,
        consentGranted: Boolean,
        permissionLevel: AiPermissionLevel
    ) -> Unit,
    onTestConnection: () -> Unit,
    onRunTask: (AiAnalysisTask) -> Unit,
    onApplyProposal: (AiProposalEntity) -> Unit,
    onRevertProposal: (AiProposalEntity) -> Unit
) {
    val extended = LocalDragonColors.current
    var provider by remember(aiPreferences.provider) { mutableStateOf(aiPreferences.provider) }
    var endpoint by remember(aiPreferences.endpoint) { mutableStateOf(aiPreferences.endpoint) }
    var modelId by remember(aiPreferences.modelId) { mutableStateOf(aiPreferences.modelId) }
    var apiKeyInput by remember { mutableStateOf("") }
    var temperature by remember(aiPreferences.temperature) { mutableFloatStateOf(aiPreferences.temperature) }
    var maxTokens by remember(aiPreferences.maxTokens) { mutableFloatStateOf(aiPreferences.maxTokens.toFloat()) }
    var timeoutSec by remember(aiPreferences.timeoutSeconds) { mutableFloatStateOf(aiPreferences.timeoutSeconds.toFloat()) }
    var consent by remember(aiPreferences.privacyConsentGranted) { mutableStateOf(aiPreferences.privacyConsentGranted) }
    var permLevel by remember(aiPreferences.permissionLevel) { mutableStateOf(aiPreferences.permissionLevel) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            SiliconPanel(elevated = true) {
                SectionHeader(
                    title = "Provider-Independent AI Engine",
                    subtitle = "Credentials encrypted with Android Keystore AES-256-GCM",
                    icon = Icons.Default.Lock
                )

                Text("AI Provider", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiProviderType.entries.forEach { p ->
                        FilterChip(
                            selected = provider == p,
                            onClick = {
                                provider = p
                                endpoint = p.defaultEndpoint
                                modelId = p.defaultModel
                            },
                            label = { Text(p.displayName) },
                            modifier = Modifier.testTag("ai_provider_${p.name}")
                        )
                    }
                }

                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text("API Endpoint URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = modelId,
                    onValueChange = { modelId = it },
                    label = { Text("Model Identifier") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = {
                        Text(
                            if (aiPreferences.encryptedApiKey.isNotBlank()) {
                                "API Key (Encrypted key stored — enter new key to replace)"
                            } else if (provider == AiProviderType.OLLAMA) {
                                "API Key (Optional for Local Ollama)"
                            } else {
                                "API Key (Protected by Android Keystore)"
                            }
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_api_key_input")
                )

                Text("Temperature: ${"%.2f".format(temperature)} | Max Tokens: ${maxTokens.roundToInt()} | Timeout: ${timeoutSec.roundToInt()}s")
                Slider(value = temperature, onValueChange = { temperature = it }, valueRange = 0f..1.5f)
                Slider(value = maxTokens, onValueChange = { maxTokens = it }, valueRange = 256f..4096f)
                Slider(value = timeoutSec, onValueChange = { timeoutSec = it }, valueRange = 10f..120f)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Outbound AI Privacy Consent", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Allow sending sanitized firmware metadata and hardware telemetry (never API keys) to the configured endpoint.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = consent,
                        onCheckedChange = { consent = it },
                        modifier = Modifier.testTag("ai_consent_switch")
                    )
                }

                Text("AI Permission Level", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiPermissionLevel.entries.forEach { lvl ->
                        FilterChip(
                            selected = permLevel == lvl,
                            onClick = { permLevel = lvl },
                            label = { Text(lvl.displayName) }
                        )
                    }
                }
                Text(
                    text = permLevel.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onSaveConfig(
                                provider,
                                endpoint,
                                apiKeyInput.takeIf { it.isNotBlank() },
                                modelId,
                                temperature,
                                maxTokens.roundToInt(),
                                timeoutSec.roundToInt(),
                                consent,
                                permLevel
                            )
                            apiKeyInput = ""
                        },
                        modifier = Modifier.testTag("ai_save_config_button")
                    ) {
                        Text("Save Encrypted Config")
                    }
                    OutlinedButton(
                        onClick = onTestConnection,
                        enabled = !aiBusy,
                        modifier = Modifier.testTag("ai_test_connection_button")
                    ) {
                        Icon(Icons.Default.NetworkCheck, contentDescription = null)
                        Spacer(Modifier.padding(4.dp))
                        Text("Test Connection")
                    }
                }
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "Engineering Analysis Tasks",
                    subtitle = "Traceable compatibility, kernel, DTB, and fstab diagnostics",
                    icon = Icons.Default.AutoAwesome
                )
                if (aiBusy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AiAnalysisTask.entries.forEach { task ->
                        OutlinedButton(
                            onClick = { onRunTask(task) },
                            enabled = !aiBusy
                        ) {
                            Text(task.title)
                        }
                    }
                }

                if (lastAiResult != null) {
                    StatusBadge(
                        label = if (lastAiResult.success) "Response (${lastAiResult.latencyMs}ms)" else "Failed",
                        tone = if (lastAiResult.success) BadgeTone.VERIFIED else BadgeTone.ERROR
                    )
                    Text(
                        text = if (lastAiResult.success) lastAiResult.content else (lastAiResult.errorMessage ?: "Unknown error"),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (lastAiResult.success) MaterialTheme.colorScheme.onSurface else extended.error
                    )
                }
            }
        }

        if (proposals.isNotEmpty()) {
            item {
                Text(
                    text = "Traceable Patch & Modification Proposals",
                    style = MaterialTheme.typography.titleLarge
                )
            }
            items(proposals, key = { it.id }) { prop ->
                SiliconPanel {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(prop.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        StatusBadge(
                            label = if (prop.applied) "APPLIED" else "PROPOSED",
                            tone = if (prop.applied) BadgeTone.VERIFIED else BadgeTone.EXPERIMENTAL
                        )
                    }
                    Text("Target: ${prop.targetComponent} • ${prop.provider} (${prop.model})", style = MaterialTheme.typography.labelMedium)
                    Text(prop.validationStatus, style = MaterialTheme.typography.bodySmall, color = extended.verified)
                    Text(prop.proposedAction, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onApplyProposal(prop) }, enabled = !prop.applied) {
                            Text("Validate & Apply")
                        }
                        OutlinedButton(onClick = { onRevertProposal(prop) }, enabled = prop.applied) {
                            Text("Revert")
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
