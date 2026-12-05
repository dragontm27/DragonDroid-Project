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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.FormatUtils
import com.example.design_system.BadgeTone
import com.example.design_system.KeyValueRow
import com.example.design_system.LocalDragonColors
import com.example.design_system.SectionHeader
import com.example.design_system.SiliconPanel
import com.example.design_system.StatusBadge
import com.example.device_profiles.SamsungVariantProfile
import com.example.persistence.VmInstanceEntity
import com.example.virtual_storage.VirtualStorageStatus
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VmManagerScreen(
    vms: List<VmInstanceEntity>,
    selectedVmId: String,
    selectedVariant: SamsungVariantProfile,
    storageStatus: VirtualStorageStatus?,
    qemuCommandPreview: String,
    onSelectVm: (String) -> Unit,
    onCreateVm: (String, SamsungVariantProfile, Int, Int) -> Unit,
    onUpdateVmHardware: (VmInstanceEntity, Int, Int) -> Unit,
    onCreateSnapshot: (String, String) -> Unit,
    onRestoreSnapshot: (String, String) -> Unit,
    onVerifyStorage: (String) -> Unit,
    onDeleteVm: (String) -> Unit
) {
    val extended = LocalDragonColors.current
    var newVmName by remember(selectedVariant.id) {
        mutableStateOf("${selectedVariant.family} (${selectedVariant.modelNumber})")
    }
    var ramSlider by remember(selectedVariant.id) {
        mutableFloatStateOf(selectedVariant.defaultRamMb.toFloat().coerceIn(1024f, 6144f))
    }
    var cpuSlider by remember { mutableFloatStateOf(4f) }
    var snapshotLabel by remember { mutableStateOf("Manual Checkpoint") }
    var vmPendingDelete by remember { mutableStateOf<VmInstanceEntity?>(null) }

    if (vmPendingDelete != null) {
        val target = vmPendingDelete!!
        AlertDialog(
            onDismissRequest = { vmPendingDelete = null },
            title = { Text("Confirm Isolated Storage Cleanup") },
            text = {
                Text(
                    "Delete VM '${target.name}' and permanently erase its isolated virtual disk (${target.diskPath}) and snapshots? Host system partitions are never affected."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteVm(target.id)
                        vmPendingDelete = null
                    },
                    modifier = Modifier.testTag("confirm_delete_vm_button")
                ) {
                    Text("Delete VM & Disk")
                }
            },
            dismissButton = {
                TextButton(onClick = { vmPendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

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
                    title = "Create Virtual Samsung Smartphone",
                    subtitle = "Target profile: ${selectedVariant.family} ${selectedVariant.modelNumber} (${selectedVariant.codename})",
                    icon = Icons.Default.Add
                )
                OutlinedTextField(
                    value = newVmName,
                    onValueChange = { newVmName = it },
                    label = { Text("VM Instance Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Virtual RAM Allocation: ${ramSlider.roundToInt()} MB",
                    style = MaterialTheme.typography.labelLarge
                )
                Slider(
                    value = ramSlider,
                    onValueChange = { ramSlider = it },
                    valueRange = 1024f..6144f,
                    steps = 9
                )
                Text(
                    text = "Virtual CPU Cores: ${cpuSlider.roundToInt()} vCPUs",
                    style = MaterialTheme.typography.labelLarge
                )
                Slider(
                    value = cpuSlider,
                    onValueChange = { cpuSlider = it },
                    valueRange = 1f..8f,
                    steps = 6
                )
                Button(
                    onClick = {
                        onCreateVm(newVmName, selectedVariant, ramSlider.roundToInt(), cpuSlider.roundToInt())
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_vm_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Provision VM (64 GB Sparse Disk)")
                }
            }
        }

        if (storageStatus != null) {
            item {
                SiliconPanel {
                    SectionHeader(
                        title = "Active VM Sparse Storage & Snapshots",
                        subtitle = storageStatus.vmId,
                        icon = Icons.Default.SdStorage
                    )
                    KeyValueRow("Logical Disk Capacity", FormatUtils.formatBytes(storageStatus.logicalCapacityBytes), monoValue = true)
                    KeyValueRow("Actual Host Consumed", FormatUtils.formatBytes(storageStatus.allocatedHostBytes), monoValue = true)
                    KeyValueRow("Isolated Disk Path", storageStatus.diskFilePath, monoValue = true)
                    StatusBadge(
                        label = if (storageStatus.integrityOk) "Storage File Intact" else "Integrity Warning",
                        tone = if (storageStatus.integrityOk) BadgeTone.VERIFIED else BadgeTone.ERROR
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = snapshotLabel,
                            onValueChange = { snapshotLabel = it },
                            label = { Text("Snapshot Label") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onCreateSnapshot(storageStatus.vmId, snapshotLabel) },
                            modifier = Modifier.testTag("create_snapshot_button")
                        ) {
                            Icon(Icons.Default.CameraAlt, contentDescription = null)
                            Spacer(Modifier.padding(4.dp))
                            Text("Create Snapshot")
                        }
                        OutlinedButton(
                            onClick = { onVerifyStorage(storageStatus.vmId) },
                            modifier = Modifier.testTag("verify_storage_button")
                        ) {
                            Icon(Icons.Default.Verified, contentDescription = null)
                            Spacer(Modifier.padding(4.dp))
                            Text("Verify Integrity")
                        }
                    }

                    val flashed = storageStatus.partitions.filter { it.writtenBytes > 0 }
                    if (flashed.isNotEmpty()) {
                        Text("Flashed Virtual Partitions", style = MaterialTheme.typography.titleMedium)
                        flashed.forEach { p ->
                            KeyValueRow(
                                "${p.name} (${p.slot})",
                                "${FormatUtils.formatBytes(p.writtenBytes)} • ${p.sha256.take(12)}...",
                                monoValue = true,
                                valueColor = extended.verified
                            )
                        }
                    }

                    if (storageStatus.snapshots.isNotEmpty()) {
                        Text("Saved Snapshots (${storageStatus.snapshots.size})", style = MaterialTheme.typography.titleMedium)
                        storageStatus.snapshots.take(5).forEach { snap ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(snap.label, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "${snap.recordedPartitions} flashed partitions",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(onClick = { onRestoreSnapshot(storageStatus.vmId, snap.id) }) {
                                    Icon(Icons.Default.Restore, contentDescription = "Restore snapshot")
                                    Spacer(Modifier.padding(2.dp))
                                    Text("Restore")
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "QEMU Invocation Arguments",
                    subtitle = "Exact command line constructed for active VM",
                    icon = Icons.Default.Dns
                )
                Text(
                    text = qemuCommandPreview,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(vms, key = { it.id }) { vm ->
            val isSelected = vm.id == selectedVmId
            SiliconPanel(elevated = isSelected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(vm.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${vm.ramMb} MB RAM • ${vm.cpuCores} vCPU • ${vm.installedSlotSummary}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusBadge(
                        label = if (isSelected) "Active" else "Standby",
                        tone = if (isSelected) BadgeTone.VERIFIED else BadgeTone.NEUTRAL
                    )
                }
                KeyValueRow("Logical Disk", FormatUtils.formatBytes(vm.logicalSizeBytes), monoValue = true)
                KeyValueRow("Host Consumed", FormatUtils.formatBytes(vm.allocatedHostBytes), monoValue = true)

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onSelectVm(vm.id) },
                        enabled = !isSelected
                    ) {
                        Text(if (isSelected) "Selected VM" else "Select VM")
                    }
                    OutlinedButton(
                        onClick = { onUpdateVmHardware(vm, 4096, 4) }
                    ) {
                        Text("Reset 4GB/4vCPU")
                    }
                    OutlinedButton(
                        onClick = { vmPendingDelete = vm },
                        modifier = Modifier.testTag("delete_vm_${vm.id}")
                    ) {
                        Icon(Icons.Default.DeleteForever, contentDescription = "Delete VM")
                        Spacer(Modifier.padding(2.dp))
                        Text("Delete")
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
