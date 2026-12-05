package com.example.app_shell.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.boot_manager.BootState
import com.example.boot_manager.BootVerificationChecklist
import com.example.core.HostCapabilityReport
import com.example.design_system.BadgeTone
import com.example.design_system.KeyValueRow
import com.example.design_system.LocalDragonColors
import com.example.design_system.MonospaceTerminalBox
import com.example.design_system.SectionHeader
import com.example.design_system.SiliconPanel
import com.example.design_system.StatusBadge
import com.example.device_profiles.SamsungVariantProfile
import com.example.virtualization_engine.EngineTelemetry
import com.example.virtualization_engine.GuestFramebuffer

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VirtualPhoneScreen(
    selectedVariant: SamsungVariantProfile,
    hostReport: HostCapabilityReport,
    bootState: BootState,
    checklist: BootVerificationChecklist,
    telemetry: EngineTelemetry,
    framebuffer: GuestFramebuffer?,
    consoleLines: List<String>,
    onBootVm: () -> Unit,
    onPowerOff: () -> Unit,
    onRecoveryMode: () -> Unit,
    onDownloadMode: () -> Unit,
    onTapPower: () -> Unit,
    onTapVolUp: () -> Unit,
    onTapVolDown: () -> Unit,
    onTouchViewport: (Float, Float, Boolean) -> Unit
) {
    val extended = LocalDragonColors.current
    var landscape by remember { mutableStateOf(false) }
    var fitScale by remember { mutableStateOf(true) }
    var fullscreen by remember { mutableStateOf(false) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    val aspect = if (landscape) 16f / 9f else 9f / 16f

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = if (fullscreen) 4.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            SiliconPanel(elevated = true) {
                SectionHeader(
                    title = "Virtual Phone Framebuffer & Hardware Bus",
                    subtitle = "${selectedVariant.family} (${selectedVariant.modelNumber}) • ${bootState.label}",
                    icon = Icons.Default.PhoneAndroid,
                    trailing = {
                        Row {
                            IconButton(onClick = { landscape = !landscape }) {
                                Icon(Icons.Default.ScreenRotation, contentDescription = "Toggle display orientation")
                            }
                            IconButton(onClick = { fullscreen = !fullscreen }) {
                                Icon(
                                    if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                    contentDescription = "Toggle fullscreen viewport"
                                )
                            }
                        }
                    }
                )

                // Real Framebuffer Viewport (never a fake Samsung phone UI!)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(if (fullscreen) 1f else if (landscape) 1f else 0.78f)
                        .align(Alignment.CenterHorizontally)
                        .aspectRatio(aspect)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF05070B))
                        .border(2.dp, extended.border, RoundedCornerShape(16.dp))
                        .onSizeChanged { viewportSize = it }
                        .pointerInput(framebuffer) {
                            detectTapGestures(
                                onPress = { offset ->
                                    if (viewportSize.width > 0 && viewportSize.height > 0) {
                                        val xn = offset.x / viewportSize.width.toFloat()
                                        val yn = offset.y / viewportSize.height.toFloat()
                                        onTouchViewport(xn, yn, true)
                                        tryAwaitRelease()
                                        onTouchViewport(xn, yn, false)
                                    }
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (framebuffer != null) {
                        Image(
                            bitmap = framebuffer.bitmap.asImageBitmap(),
                            contentDescription = "Live Guest Android Framebuffer",
                            contentScale = if (fitScale) ContentScale.Fit else ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatusBadge(
                                label = bootState.label,
                                tone = if (bootState == BootState.BOOT_FAILED) BadgeTone.ERROR else BadgeTone.NEUTRAL
                            )
                            Text(
                                text = "NO GUEST FRAMEBUFFER SIGNAL",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color(0xFFE2E8F0)
                            )
                            Text(
                                text = checklist.failureReason
                                    ?: if (!hostReport.qemuBinaryPresent) {
                                        "Live QEMU execution binary (libqemu-system-aarch64.so) is not packaged in this APK. DragonDroid does not render fake Android screens when no guest OS is executing."
                                    } else {
                                        "Power on the VM to initialize QEMU, kernel, and RFB framebuffer output."
                                    },
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }
                }

                // Hardware Controls (sent directly to VirtualDeviceController / RFB)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = onBootVm,
                        enabled = !telemetry.processAlive,
                        modifier = Modifier.testTag("vm_power_on_button")
                    ) {
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = null)
                        Spacer(Modifier.padding(4.dp))
                        Text("Boot Guest VM")
                    }
                    OutlinedButton(
                        onClick = onPowerOff,
                        enabled = telemetry.processAlive || bootState != BootState.POWERED_OFF,
                        modifier = Modifier.testTag("vm_power_off_button")
                    ) {
                        Text("Power Off")
                    }
                    OutlinedButton(
                        onClick = onTapPower,
                        modifier = Modifier.testTag("hw_power_button")
                    ) {
                        Text("HW Power")
                    }
                    OutlinedButton(
                        onClick = onTapVolUp,
                        modifier = Modifier.testTag("hw_vol_up_button")
                    ) {
                        Icon(Icons.Default.VolumeUp, contentDescription = "Volume Up")
                        Text("Vol +")
                    }
                    OutlinedButton(
                        onClick = onTapVolDown,
                        modifier = Modifier.testTag("hw_vol_down_button")
                    ) {
                        Icon(Icons.Default.VolumeDown, contentDescription = "Volume Down")
                        Text("Vol -")
                    }
                    OutlinedButton(onClick = { fitScale = !fitScale }) {
                        Text(if (fitScale) "Scale: Fit" else "Scale: Fill")
                    }
                    OutlinedButton(onClick = onRecoveryMode) {
                        Text("Recovery")
                    }
                    OutlinedButton(onClick = onDownloadMode) {
                        Text("Download Mode")
                    }
                }
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "Verifiable Boot Execution Chain",
                    subtitle = "Objective signals required before marking Android booted",
                    icon = Icons.Default.CheckCircle
                )
                BootCheckRow("1. VM Process Started", checklist.vmProcessStarted)
                BootCheckRow("2. Bootloader Executed", checklist.bootloaderExecuted)
                BootCheckRow("3. Guest Kernel Executed", checklist.kernelExecuted)
                BootCheckRow("4. Android init Started", checklist.androidInitStarted)
                BootCheckRow("5. Android Userspace / Zygote", checklist.androidUserspaceStarted)
                BootCheckRow("6. sys.boot_completed=1 Verified", checklist.sysBootCompletedVerified)
                BootCheckRow("7. Guest Framebuffer Rendered", checklist.guestUiRendered)
                KeyValueRow("Guest Resolution", telemetry.guestResolution, monoValue = true)
                KeyValueRow("Acceleration Mode", telemetry.accelerationMode, monoValue = true)
                KeyValueRow("QMP / RFB Sockets", "QMP=${telemetry.qmpConnected} • VNC=${telemetry.vncConnected}", monoValue = true)
            }
        }

        item {
            SiliconPanel {
                SectionHeader(
                    title = "Guest Serial Console (ttyAMA0)",
                    subtitle = "Live backend & kernel stdout/stderr output",
                    icon = Icons.Default.Terminal
                )
                MonospaceTerminalBox(
                    lines = consoleLines,
                    emptyMessage = "Serial console idle. Start Boot Guest VM to inspect QEMU initialization output."
                )
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun BootCheckRow(label: String, passed: Boolean) {
    val extended = LocalDragonColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (passed) Icons.Default.CheckCircle else Icons.Default.Close,
                contentDescription = null,
                tint = if (passed) extended.verified else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.padding(3.dp))
            Text(
                text = if (passed) "VERIFIED" else "NOT MET",
                style = MaterialTheme.typography.labelMedium,
                color = if (passed) extended.verified else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
