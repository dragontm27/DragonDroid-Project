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
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.FormatUtils
import com.example.design_system.BadgeTone
import com.example.design_system.KeyValueRow
import com.example.design_system.MonospaceTerminalBox
import com.example.design_system.SectionHeader
import com.example.design_system.SiliconPanel
import com.example.design_system.StatusBadge
import com.example.firmware_engine.FirmwareAnalysisResult
import com.example.firmware_engine.FirmwareSlot
import com.example.flashing_engine.FlashExecutionResult
import com.example.flashing_engine.FlashProgress
import com.example.persistence.FirmwarePackageEntity
import com.example.persistence.FlashOperationEntity
import com.example.persistence.VmInstanceEntity

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlashCenterScreen(
    activeVm: VmInstanceEntity?,
    packages: List<FirmwarePackageEntity>,
    liveAnalyses: Map<String, FirmwareAnalysisResult>,
    flashProgress: FlashProgress?,
    lastFlashResult: FlashExecutionResult?,
    flashHistory: List<FlashOperationEntity>,
    onExecuteFlash: (String, FirmwareSlot) -> Unit,
    onCancelFlash: () -> Unit
) {
    val flashableSlots = listOf(
        FirmwareSlot.BL,
        FirmwareSlot.AP,
        FirmwareSlot.CP,
        FirmwareSlot.CSC,
        FirmwareSlot.HOME_CSC,
        FirmwareSlot.PIT
    )
    var selectedSlot by remember { mutableStateOf(FirmwareSlot.AP) }
    var selectedPkgId by remember(packages) { mutableStateOf(packages.firstOrNull()?.id ?: "") }

    val selectedAnalysis = liveAnalyses[selectedPkgId]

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
                    title = "DragonDroid Virtual Flash Engine",
                    subtitle = "Odin-inspired workflow targeting isolated VM sparse storage (never host partitions)",
                    icon = Icons.Default.FlashOn
                )
                StatusBadge(
                    label = "Target VM: ${activeVm?.name ?: "None"}",
                    tone = if (activeVm != null) BadgeTone.INFO else BadgeTone.ERROR
                )
                Text(
                    text = "Note: Uses DragonDroid Virtual Flash Engine with block-level SHA-256 read-back verification and snapshot rollback; does not claim physical Samsung USB Odin protocol certification.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text("1. Select Target Slot", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    flashableSlots.forEach { slot ->
                        FilterChip(
                            selected = selectedSlot == slot,
                            onClick = { selectedSlot = slot },
                            label = { Text(slot.name) },
                            modifier = Modifier.testTag("flash_slot_${slot.name}")
                        )
                    }
                }

                Text("2. Select Analyzed Firmware Package", style = MaterialTheme.typography.titleMedium)
                if (packages.isEmpty()) {
                    Text(
                        text = "No analyzed packages available. Import or generate a diagnostic package in Firmware Center first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        packages.forEach { pkg ->
                            FilterChip(
                                selected = selectedPkgId == pkg.id,
                                onClick = { selectedPkgId = pkg.id },
                                label = { Text(pkg.fileName) }
                            )
                        }
                    }
                }

                if (flashProgress != null) {
                    LinearProgressIndicator(
                        progress = { flashProgress.fraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${flashProgress.stage} (${flashProgress.activeEntry})",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = onCancelFlash) {
                            Text("Abort")
                        }
                    }
                }

                Button(
                    onClick = { onExecuteFlash(selectedPkgId, selectedSlot) },
                    enabled = activeVm != null && selectedAnalysis != null && flashProgress == null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("execute_virtual_flash_button")
                ) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Flash & Verify Into Virtual Storage")
                }
            }
        }

        if (lastFlashResult != null) {
            item {
                SiliconPanel {
                    SectionHeader(
                        title = "Latest Flash Verification Log",
                        subtitle = lastFlashResult.operation.status,
                        icon = Icons.Default.VerifiedUser
                    )
                    StatusBadge(
                        label = if (lastFlashResult.success) "VERIFIED WRITE" else "FLASH FAILED",
                        tone = if (lastFlashResult.success) BadgeTone.VERIFIED else BadgeTone.ERROR
                    )
                    KeyValueRow("Bytes Written", FormatUtils.formatBytes(lastFlashResult.operation.bytesWritten), monoValue = true)
                    KeyValueRow("Rollback Triggered", lastFlashResult.rollbackPerformed.toString(), monoValue = true)
                    MonospaceTerminalBox(
                        lines = lastFlashResult.logs,
                        emptyMessage = "No flash logs captured."
                    )
                }
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "Virtual Flash Audit History",
                    subtitle = "Persisted in local Room metadata",
                    icon = Icons.Default.History
                )
                if (flashHistory.isEmpty()) {
                    Text(
                        text = "No virtual flash operations recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        items(flashHistory, key = { it.id }) { op ->
            SiliconPanel {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Slot ${op.slot}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    StatusBadge(
                        label = op.status,
                        tone = if (op.status.contains("VERIFIED")) BadgeTone.VERIFIED else BadgeTone.ERROR
                    )
                }
                KeyValueRow("Target VM", op.vmId, monoValue = true)
                KeyValueRow("Verified Bytes", FormatUtils.formatBytes(op.bytesWritten), monoValue = true)
                if (op.verifiedSha256.isNotBlank()) {
                    KeyValueRow("Partition Digests", op.verifiedSha256, monoValue = true)
                }
                Text(
                    text = op.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
