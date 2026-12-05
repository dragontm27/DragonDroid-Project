package com.example.app_shell.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.example.firmware_engine.FirmwareAnalysisResult
import com.example.persistence.FirmwarePackageEntity

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FirmwareCenterScreen(
    packages: List<FirmwarePackageEntity>,
    liveAnalyses: Map<String, FirmwareAnalysisResult>,
    importProgress: Pair<Float, String>?,
    onImportUri: (Uri) -> Unit,
    onCancelImport: () -> Unit,
    onGenerateDiagnostic: () -> Unit,
    onDeletePackage: (String) -> Unit
) {
    val extended = LocalDragonColors.current
    val safLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportUri(uri)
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
                    title = "Streaming Firmware Import & Analysis",
                    subtitle = "SAF bounded-buffer parser (.tar, .tar.md5, .zip, .img, .bin, .pit)",
                    icon = Icons.Default.FolderOpen
                )
                Text(
                    text = "Original firmware files are read via Storage Access Framework streams with 64 KB bounded buffers and are never modified in-place.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { safLauncher.launch(arrayOf("*/*")) },
                        enabled = importProgress == null,
                        modifier = Modifier.testTag("firmware_import_saf_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null)
                        Spacer(Modifier.padding(4.dp))
                        Text("Import Firmware (SAF)")
                    }
                    OutlinedButton(
                        onClick = onGenerateDiagnostic,
                        enabled = importProgress == null,
                        modifier = Modifier.testTag("firmware_generate_diag_button")
                    ) {
                        Icon(Icons.Default.Science, contentDescription = null)
                        Spacer(Modifier.padding(4.dp))
                        Text("Generate SM-G930F Diagnostic")
                    }
                }

                if (importProgress != null) {
                    LinearProgressIndicator(
                        progress = { importProgress.first },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = importProgress.second,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = onCancelImport) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }

        if (packages.isEmpty()) {
            item {
                SiliconPanel {
                    Text(
                        text = "No firmware packages imported yet. Import a Samsung .tar.md5 / .pit / .img file or generate the DragonDroid SM-G930F diagnostic package to test streaming parsing and virtual flashing.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        items(packages, key = { it.id }) { pkg ->
            val detail = liveAnalyses[pkg.id]
            SiliconPanel {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = pkg.fileName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusBadge(
                                label = pkg.detectedSlot,
                                tone = if (pkg.isDiagnosticPackage) BadgeTone.EXPERIMENTAL else BadgeTone.INFO
                            )
                            StatusBadge(
                                label = pkg.parseStatus,
                                tone = if (pkg.parseStatus == "VERIFIED_PARSE") BadgeTone.VERIFIED else BadgeTone.ERROR
                            )
                        }
                    }
                    IconButton(
                        onClick = { onDeletePackage(pkg.id) },
                        modifier = Modifier.testTag("delete_fw_${pkg.id}")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Remove firmware record")
                    }
                }

                if (pkg.isDiagnosticPackage) {
                    Text(
                        text = "LABEL: DragonDroid-generated SM-G930F diagnostic test package. Not authentic Samsung stock firmware and not proof of OS boot.",
                        style = MaterialTheme.typography.labelMedium,
                        color = extended.experimental
                    )
                }

                KeyValueRow("Format & Size", "${pkg.format} • ${FormatUtils.formatBytes(pkg.sizeBytes)}", monoValue = true)
                KeyValueRow("SHA-256", pkg.sha256, monoValue = true)
                KeyValueRow("MD5", pkg.md5, monoValue = true)
                pkg.md5Verified?.let { verified ->
                    KeyValueRow(
                        "TAR.MD5 Verification",
                        if (verified) "PASSED (Trailer matches TAR stream)" else "FAILED (Checksum mismatch)",
                        valueColor = if (verified) extended.verified else extended.error
                    )
                }
                if (pkg.mappedPartitionsCsv.isNotBlank()) {
                    KeyValueRow("Mapped Partitions", pkg.mappedPartitionsCsv, monoValue = true)
                }
                if (pkg.compatibilitySummary.isNotBlank()) {
                    Text(
                        text = "Findings: ${pkg.compatibilitySummary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (detail != null && detail.entries.isNotEmpty()) {
                    Text(
                        text = "Archive Entries (${detail.entries.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    detail.entries.forEach { entry ->
                        KeyValueRow(
                            entry.entryName,
                            "${entry.formatHint} • ${FormatUtils.formatBytes(entry.sizeBytes)} -> ${entry.detectedPartition ?: "Unmapped"}",
                            monoValue = true
                        )
                    }
                }
                if (detail != null && detail.pitEntries.isNotEmpty()) {
                    Text(
                        text = "Parsed PIT Partition Table (${detail.pitEntries.size} entries)",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    detail.pitEntries.take(8).forEach { pit ->
                        KeyValueRow(
                            "ID ${pit.partitionId}: ${pit.partitionName}",
                            "${pit.flashFileName.ifBlank { "-" }} (${pit.blockCount} blks)",
                            monoValue = true
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
