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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.design_system.BadgeTone
import com.example.design_system.KeyValueRow
import com.example.design_system.LocalDragonColors
import com.example.design_system.SectionHeader
import com.example.design_system.SiliconPanel
import com.example.design_system.StatusBadge
import com.example.device_profiles.SamsungDeviceCatalog
import com.example.device_profiles.SamsungVariantProfile
import com.example.device_profiles.SocVendor
import com.example.device_profiles.SupportLevel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeviceLibraryScreen(
    selectedVariantId: String,
    onSelectVariant: (SamsungVariantProfile) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var socFilter by remember { mutableStateOf<SocVendor?>(null) }
    val extended = LocalDragonColors.current

    val filtered = remember(searchQuery, socFilter) {
        SamsungDeviceCatalog.variants.filter { v ->
            val matchesSoc = socFilter == null || v.socVendor == socFilter
            val q = searchQuery.trim()
            val matchesQuery = q.isEmpty() ||
                v.family.contains(q, true) ||
                v.modelNumber.contains(q, true) ||
                v.codename.contains(q, true) ||
                v.socName.contains(q, true)
            matchesSoc && matchesQuery
        }
    }

    val activeVariant = SamsungDeviceCatalog.findById(selectedVariantId)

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
                    title = "Samsung Hardware Catalog (S2 – S10+)",
                    subtitle = "Non-interchangeable Exynos & Snapdragon variant profiles",
                    icon = Icons.Default.DeveloperBoard
                )
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Filter model, codename, or SoC (e.g. SM-G930F, herolte)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("device_search_input")
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = socFilter == null,
                        onClick = { socFilter = null },
                        label = { Text("All SoCs (${SamsungDeviceCatalog.variants.size})") }
                    )
                    FilterChip(
                        selected = socFilter == SocVendor.EXYNOS,
                        onClick = { socFilter = SocVendor.EXYNOS },
                        label = { Text("Exynos") }
                    )
                    FilterChip(
                        selected = socFilter == SocVendor.SNAPDRAGON,
                        onClick = { socFilter = SocVendor.SNAPDRAGON },
                        label = { Text("Snapdragon") }
                    )
                }
            }
        }

        if (activeVariant.compatibilityDeltas.isNotEmpty()) {
            item {
                SiliconPanel {
                    SectionHeader(
                        title = "Hardware Compatibility Audit: ${activeVariant.modelNumber}",
                        subtitle = "${activeVariant.socName} vs QEMU Generic ARM64 virt",
                        icon = Icons.Default.Warning
                    )
                    activeVariant.compatibilityDeltas.forEach { delta ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = delta.subsystem,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                StatusBadge(
                                    label = "Blocker: ${delta.blockerSeverity}",
                                    tone = if (delta.blockerSeverity == "Critical") BadgeTone.ERROR else BadgeTone.EXPERIMENTAL
                                )
                            }
                            KeyValueRow("Samsung Target", delta.targetDeviceSpec)
                            KeyValueRow("QEMU virt", delta.qemuVirtSpec)
                            Text(
                                text = "Adaptation: ${delta.adaptationRequired}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        items(filtered, key = { it.id }) { variant ->
            val isSelected = variant.id == selectedVariantId
            val tone = when {
                variant.supportLevel.tier >= 4 -> BadgeTone.VERIFIED
                variant.supportLevel.tier in 2..3 -> BadgeTone.EXPERIMENTAL
                else -> BadgeTone.NEUTRAL
            }
            SiliconPanel(elevated = isSelected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${variant.family} • ${variant.modelNumber}",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Codename: ${variant.codename} • ${variant.regionLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusBadge(label = variant.supportLevel.label, tone = tone)
                }

                KeyValueRow("SoC", "${variant.socName} (${variant.socVendor.name})")
                KeyValueRow("Architecture", variant.cpuArchitecture, monoValue = true)
                KeyValueRow("Target OS / Kernel", "${variant.initialAndroidVersion} / ${variant.kernelVersion}", monoValue = true)
                KeyValueRow("Bootloader / Storage", "${variant.bootloaderType} • ${variant.storageController}")
                KeyValueRow("Firmware Layout", variant.firmwarePackageLayout, monoValue = true)
                KeyValueRow("Device Tree", variant.deviceTreeNotes)

                Button(
                    onClick = { onSelectVariant(variant) },
                    enabled = !isSelected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("select_variant_${variant.id}")
                ) {
                    if (isSelected) {
                        androidx.compose.material3.Icon(Icons.Default.CheckCircle, contentDescription = null)
                        Spacer(Modifier.padding(4.dp))
                        Text("Active Target Profile")
                    } else {
                        Text("Set as Target Profile")
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
