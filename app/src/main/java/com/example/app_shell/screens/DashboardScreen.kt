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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.app_shell.WorkstationSection
import com.example.boot_manager.BootState
import com.example.core.FormatUtils
import com.example.core.HostCapabilityReport
import com.example.core.HostExecutionVerdict
import com.example.design_system.BadgeTone
import com.example.design_system.KeyValueRow
import com.example.design_system.LocalDragonColors
import com.example.design_system.SectionHeader
import com.example.design_system.SiliconPanel
import com.example.design_system.StatusBadge
import com.example.device_profiles.SamsungVariantProfile
import com.example.logging.EngineeringLogEntry
import com.example.persistence.FirmwarePackageEntity
import com.example.persistence.FlashOperationEntity
import com.example.persistence.VmInstanceEntity
import com.example.virtual_storage.VirtualStorageStatus

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    hostReport: HostCapabilityReport,
    selectedVariant: SamsungVariantProfile,
    activeVm: VmInstanceEntity?,
    vmCount: Int,
    storageStatus: VirtualStorageStatus?,
    bootState: BootState,
    firmwarePackages: List<FirmwarePackageEntity>,
    flashHistory: List<FlashOperationEntity>,
    recentLogs: List<EngineeringLogEntry>,
    onRefreshHost: () -> Unit,
    onNavigate: (WorkstationSection) -> Unit
) {
    val extended = LocalDragonColors.current
    val verdictTone = when (hostReport.executionVerdict) {
        HostExecutionVerdict.HARDWARE_ACCELERATION_AVAILABLE -> BadgeTone.VERIFIED
        HostExecutionVerdict.SOFTWARE_EMULATION_AVAILABLE -> BadgeTone.EXPERIMENTAL
        HostExecutionVerdict.BACKEND_UNAVAILABLE,
        HostExecutionVerdict.GUEST_CONFIGURATION_UNSUPPORTED,
        HostExecutionVerdict.INSUFFICIENT_RESOURCES -> BadgeTone.ERROR
    }

    val bootTone = when (bootState) {
        BootState.ANDROID_BOOT_COMPLETED -> BadgeTone.VERIFIED
        BootState.POWERED_OFF -> BadgeTone.NEUTRAL
        BootState.BOOT_FAILED -> BadgeTone.ERROR
        else -> BadgeTone.EXPERIMENTAL
    }

    val nextStep = when {
        firmwarePackages.isEmpty() ->
            "Import a Samsung firmware package or generate the SM-G930F diagnostic TAR.MD5 in Firmware Center."
        flashHistory.none { it.status.contains("VERIFIED") } ->
            "Open Flash Center to flash and SHA-256 verify firmware into isolated VM virtual storage."
        hostReport.executionVerdict == HostExecutionVerdict.BACKEND_UNAVAILABLE ->
            "Virtual storage & firmware verification complete. Inspect Exynos 8890 compatibility or supply a compiled QEMU binary in Settings & Diagnostics."
        bootState != BootState.ANDROID_BOOT_COMPLETED ->
            "Attempt guest boot from Virtual Phone and inspect verifiable serial/QMP boot stages."
        else ->
            "Guest OS is active and verified."
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            SiliconPanel(elevated = true) {
                SectionHeader(
                    title = "Next Actionable Step",
                    subtitle = "Deterministic pipeline recommendation",
                    icon = Icons.Default.PlayArrow
                )
                Text(
                    text = nextStep,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onNavigate(WorkstationSection.FIRMWARE_CENTER) },
                        modifier = Modifier.testTag("dash_open_firmware")
                    ) {
                        Text("Firmware Center")
                    }
                    OutlinedButton(
                        onClick = { onNavigate(WorkstationSection.FLASH_CENTER) },
                        modifier = Modifier.testTag("dash_open_flash")
                    ) {
                        Text("Flash Center")
                    }
                    OutlinedButton(
                        onClick = { onNavigate(WorkstationSection.VIRTUAL_PHONE) },
                        modifier = Modifier.testTag("dash_open_phone")
                    ) {
                        Text("Virtual Phone")
                    }
                }
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "Host Capabilities",
                    subtitle = "${hostReport.deviceManufacturer} ${hostReport.deviceModel} • Android ${hostReport.androidVersion}",
                    icon = Icons.Default.Memory,
                    trailing = {
                        IconButton(
                            onClick = onRefreshHost,
                            modifier = Modifier.testTag("dash_refresh_host")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Re-probe host capabilities")
                        }
                    }
                )
                StatusBadge(label = hostReport.executionVerdict.label, tone = verdictTone)
                KeyValueRow("SoC / Board", hostReport.socHint, monoValue = true)
                KeyValueRow("Supported ABIs", hostReport.supportedAbis.joinToString(", "), monoValue = true)
                KeyValueRow(
                    "Host Memory",
                    "${FormatUtils.formatBytes(hostReport.availableRamBytes)} free / ${FormatUtils.formatBytes(hostReport.totalRamBytes)}",
                    monoValue = true
                )
                KeyValueRow(
                    "/dev/kvm Access",
                    if (hostReport.devKvmExists) "Exists (R=${hostReport.devKvmReadable}, W=${hostReport.devKvmWritable})" else "Not exposed",
                    monoValue = true,
                    valueColor = if (hostReport.devKvmReadable && hostReport.devKvmWritable) extended.verified else extended.experimental
                )
                KeyValueRow(
                    "QEMU Binary",
                    hostReport.qemuBinaryPath ?: "Not bundled in nativeLibraryDir",
                    monoValue = true,
                    valueColor = if (hostReport.qemuBinaryPresent) extended.verified else extended.error
                )
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "Selected Samsung Profile & VM",
                    subtitle = "Target hardware configuration",
                    icon = Icons.Default.PhoneAndroid
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusBadge(label = selectedVariant.modelNumber, tone = BadgeTone.INFO)
                    StatusBadge(label = selectedVariant.supportLevel.label, tone = BadgeTone.EXPERIMENTAL)
                }
                KeyValueRow("Model & Codename", "${selectedVariant.family} (${selectedVariant.codename})")
                KeyValueRow("Target SoC", "${selectedVariant.socName} • ${selectedVariant.cpuArchitecture}", monoValue = true)
                KeyValueRow("Configured VMs", "$vmCount isolated profile(s)")
                KeyValueRow("Active VM", activeVm?.name ?: "None selected")
                KeyValueRow("Guest Boot Status", bootState.label, monoValue = true)
                StatusBadge(label = "Boot: ${bootState.label}", tone = bootTone)
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "Virtual Storage & Firmware Activity",
                    subtitle = "Isolated disk allocation & flashing records",
                    icon = Icons.Default.SdStorage
                )
                KeyValueRow(
                    "Logical Capacity",
                    FormatUtils.formatBytes(storageStatus?.logicalCapacityBytes ?: 0L),
                    monoValue = true
                )
                KeyValueRow(
                    "Actual Host Consumed",
                    FormatUtils.formatBytes(storageStatus?.allocatedHostBytes ?: 0L),
                    monoValue = true
                )
                KeyValueRow(
                    "Flashed Partitions",
                    "${storageStatus?.partitions?.count { it.writtenBytes > 0 } ?: 0} active",
                    monoValue = true
                )
                KeyValueRow(
                    "Imported Firmware",
                    firmwarePackages.firstOrNull()?.let { "${it.fileName} (${it.parseStatus})" } ?: "No packages imported"
                )
                KeyValueRow(
                    "Latest Flash Op",
                    flashHistory.firstOrNull()?.let { "${it.slot}: ${it.status}" } ?: "No flash operations recorded"
                )
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "Recent Engineering Operations",
                    subtitle = "Deterministic subsystem log",
                    icon = Icons.Default.Dns,
                    trailing = {
                        OutlinedButton(onClick = { onNavigate(WorkstationSection.SETTINGS_DIAGNOSTICS) }) {
                            Text("All Logs")
                        }
                    }
                )
                if (recentLogs.isEmpty()) {
                    Text(
                        text = "No operations recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    recentLogs.take(6).forEach { entry ->
                        Text(
                            text = entry.formatLine(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
