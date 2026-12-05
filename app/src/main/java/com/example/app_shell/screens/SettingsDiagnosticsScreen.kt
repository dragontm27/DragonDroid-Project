package com.example.app_shell.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.FormatUtils
import com.example.core.HostCapabilityReport
import com.example.core.HostExecutionVerdict
import com.example.design_system.BadgeTone
import com.example.design_system.KeyValueRow
import com.example.design_system.MonospaceTerminalBox
import com.example.design_system.SectionHeader
import com.example.design_system.SiliconPanel
import com.example.design_system.StatusBadge
import com.example.design_system.ThemePreference
import com.example.logging.EngineeringLogEntry

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDiagnosticsScreen(
    themePreference: ThemePreference,
    hostReport: HostCapabilityReport,
    logs: List<EngineeringLogEntry>,
    onThemeSelected: (ThemePreference) -> Unit,
    onRefreshHostProbe: () -> Unit,
    onExportDiagnostics: () -> Unit
) {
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
                    title = "Workstation Appearance",
                    subtitle = "Precision Silicon Workstation theme",
                    icon = Icons.Default.Palette
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemePreference.entries.forEach { pref ->
                        FilterChip(
                            selected = themePreference == pref,
                            onClick = { onThemeSelected(pref) },
                            label = { Text(pref.label) },
                            modifier = Modifier.testTag("theme_chip_${pref.name}")
                        )
                    }
                }
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "Host Capability & Runtime Probe",
                    subtitle = "Live non-fabricated hardware & kernel inspection",
                    icon = Icons.Default.Security,
                    trailing = {
                        OutlinedButton(onClick = onRefreshHostProbe) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(Modifier.padding(3.dp))
                            Text("Probe")
                        }
                    }
                )
                StatusBadge(
                    label = hostReport.executionVerdict.label,
                    tone = when (hostReport.executionVerdict) {
                        HostExecutionVerdict.HARDWARE_ACCELERATION_AVAILABLE -> BadgeTone.VERIFIED
                        HostExecutionVerdict.SOFTWARE_EMULATION_AVAILABLE -> BadgeTone.EXPERIMENTAL
                        else -> BadgeTone.ERROR
                    }
                )
                Text(hostReport.verdictReason, style = MaterialTheme.typography.bodySmall)
                KeyValueRow("Host Device", "${hostReport.deviceManufacturer} ${hostReport.deviceModel}")
                KeyValueRow("SoC / Hardware", hostReport.socHint, monoValue = true)
                KeyValueRow("Android OS", "${hostReport.androidVersion} (API ${hostReport.sdkInt})", monoValue = true)
                KeyValueRow("Supported ABIs", hostReport.supportedAbis.joinToString(", "), monoValue = true)
                KeyValueRow("CPU Cores & ISA", "${hostReport.cpuCoresDetected} cores | ${hostReport.cpuFeaturesSummary}", monoValue = true)
                KeyValueRow("Total / Free RAM", "${FormatUtils.formatBytes(hostReport.totalRamBytes)} / ${FormatUtils.formatBytes(hostReport.availableRamBytes)}", monoValue = true)
                KeyValueRow("App Storage Free", FormatUtils.formatBytes(hostReport.appStorageAvailableBytes), monoValue = true)
                KeyValueRow("/dev/kvm Node", "exists=${hostReport.devKvmExists}, R=${hostReport.devKvmReadable}, W=${hostReport.devKvmWritable}", monoValue = true)
                KeyValueRow("AVF (Android Virtualization)", hostReport.avfStatus, monoValue = true)
                KeyValueRow("SELinux", hostReport.selinuxStatus, monoValue = true)
                KeyValueRow("nativeLibraryDir", hostReport.nativeLibraryDir, monoValue = true)
                KeyValueRow("QEMU Binary", hostReport.qemuBinaryPath ?: "Not found", monoValue = true)

                Text(
                    text = "KVM vs QEMU TCG Software Emulation",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = hostReport.kvmVsTcgExplanation,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = onExportDiagnostics,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_diagnostics_button")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null)
                    Spacer(Modifier.padding(4.dp))
                    Text("Export Diagnostic Report (JSON)")
                }
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "Engineering Event Logs",
                    subtitle = "${logs.size} recent entries (API credentials redacted)",
                    icon = Icons.Default.BugReport
                )
                MonospaceTerminalBox(
                    lines = logs.take(40).map { it.formatLine() },
                    emptyMessage = "No engineering logs captured."
                )
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
