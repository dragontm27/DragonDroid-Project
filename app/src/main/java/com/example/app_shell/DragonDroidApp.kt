package com.example.app_shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.app_shell.screens.AiControlCenterScreen
import com.example.app_shell.screens.DashboardScreen
import com.example.app_shell.screens.DeviceLibraryScreen
import com.example.app_shell.screens.FirmwareCenterScreen
import com.example.app_shell.screens.FlashCenterScreen
import com.example.app_shell.screens.SettingsDiagnosticsScreen
import com.example.app_shell.screens.VirtualPhoneScreen
import com.example.app_shell.screens.VmManagerScreen
import com.example.design_system.BadgeTone
import com.example.design_system.DragonDroidTheme
import com.example.design_system.StatusBadge
import com.example.device_profiles.SamsungDeviceCatalog
import kotlinx.coroutines.launch

enum class WorkstationSection(
    val title: String,
    val shortLabel: String,
    val icon: ImageVector
) {
    DASHBOARD("Dashboard", "Home", Icons.Default.Dashboard),
    DEVICE_LIBRARY("Device Library", "Devices", Icons.Default.DeveloperBoard),
    FIRMWARE_CENTER("Firmware Center", "Firmware", Icons.Default.FolderOpen),
    FLASH_CENTER("Flash Center", "Flash", Icons.Default.FlashOn),
    VM_MANAGER("VM Manager", "VMs", Icons.Default.Dns),
    VIRTUAL_PHONE("Virtual Phone", "Phone", Icons.Default.PhoneAndroid),
    AI_CONTROL_CENTER("AI Control Center", "AI", Icons.Default.AutoAwesome),
    SETTINGS_DIAGNOSTICS("Settings & Diagnostics", "Diag", Icons.Default.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DragonDroidApp(viewModel: DragonDroidViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val hostReport by viewModel.hostReport.collectAsStateWithLifecycle()
    val vms by viewModel.vms.collectAsStateWithLifecycle()
    val firmwarePackages by viewModel.firmwarePackages.collectAsStateWithLifecycle()
    val liveAnalyses by viewModel.firmwareAnalyses.collectAsStateWithLifecycle()
    val flashHistory by viewModel.flashHistory.collectAsStateWithLifecycle()
    val storageStatus by viewModel.activeStorageStatus.collectAsStateWithLifecycle()
    val bootState by viewModel.bootState.collectAsStateWithLifecycle()
    val bootChecklist by viewModel.bootChecklist.collectAsStateWithLifecycle()
    val consoleOutput by viewModel.consoleOutput.collectAsStateWithLifecycle()
    val framebuffer by viewModel.framebuffer.collectAsStateWithLifecycle()
    val telemetry by viewModel.engineTelemetry.collectAsStateWithLifecycle()
    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
    val flashProgress by viewModel.flashProgress.collectAsStateWithLifecycle()
    val lastFlashResult by viewModel.lastFlashResult.collectAsStateWithLifecycle()
    val aiBusy by viewModel.aiBusy.collectAsStateWithLifecycle()
    val lastAiResult by viewModel.lastAiResult.collectAsStateWithLifecycle()
    val aiProposals by viewModel.aiProposals.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val banner by viewModel.statusBanner.collectAsStateWithLifecycle()

    var currentSection by remember { mutableStateOf(WorkstationSection.DASHBOARD) }
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val selectedVariant = remember(settings.selectedVariantId) {
        SamsungDeviceCatalog.findById(settings.selectedVariantId)
    }
    val activeVm = remember(vms, settings.selectedVmId) {
        vms.firstOrNull { it.id == settings.selectedVmId } ?: vms.firstOrNull()
    }

    LaunchedEffect(banner) {
        banner?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearBanner()
        }
    }

    if (currentSection != WorkstationSection.DASHBOARD) {
        BackHandler {
            currentSection = WorkstationSection.DASHBOARD
        }
    }

    DragonDroidTheme(themePreference = settings.themePreference) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            val contentScaffold: @Composable () -> Unit = {
                Scaffold(
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        TopAppBar(
                            title = {
                                Column {
                                    Text(
                                        text = currentSection.title,
                                        style = MaterialTheme.typography.titleLarge
                                    )
                                    Text(
                                        text = "Target: ${selectedVariant.modelNumber} (${selectedVariant.codename})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            navigationIcon = {
                                if (!useNavigationRail) {
                                    IconButton(
                                        onClick = { scope.launch { drawerState.open() } },
                                        modifier = Modifier.testTag("nav_drawer_button")
                                    ) {
                                        Icon(Icons.Default.Menu, contentDescription = "Open workstation navigation")
                                    }
                                }
                            },
                            actions = {
                                StatusBadge(
                                    label = bootState.label,
                                    tone = if (bootState.name == "ANDROID_BOOT_COMPLETED") BadgeTone.VERIFIED else BadgeTone.NEUTRAL,
                                    modifier = Modifier.padding(end = 12.dp)
                                )
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            )
                        )
                    }
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (useNavigationRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surface,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState())
                            ) {
                                WorkstationSection.entries.forEach { section ->
                                    NavigationRailItem(
                                        selected = currentSection == section,
                                        onClick = { currentSection = section },
                                        icon = { Icon(section.icon, contentDescription = section.title) },
                                        label = { Text(section.shortLabel) },
                                        modifier = Modifier.testTag("rail_${section.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 960.dp)
                            ) {
                                when (currentSection) {
                                    WorkstationSection.DASHBOARD -> DashboardScreen(
                                        hostReport = hostReport,
                                        selectedVariant = selectedVariant,
                                        activeVm = activeVm,
                                        vmCount = vms.size,
                                        storageStatus = storageStatus,
                                        bootState = bootState,
                                        firmwarePackages = firmwarePackages,
                                        flashHistory = flashHistory,
                                        recentLogs = logs,
                                        onRefreshHost = viewModel::refreshHostCapabilities,
                                        onNavigate = { currentSection = it }
                                    )
                                    WorkstationSection.DEVICE_LIBRARY -> DeviceLibraryScreen(
                                        selectedVariantId = settings.selectedVariantId,
                                        onSelectVariant = viewModel::selectVariant
                                    )
                                    WorkstationSection.FIRMWARE_CENTER -> FirmwareCenterScreen(
                                        packages = firmwarePackages,
                                        liveAnalyses = liveAnalyses,
                                        importProgress = importProgress,
                                        onImportUri = viewModel::importFirmwareUri,
                                        onCancelImport = viewModel::cancelImport,
                                        onGenerateDiagnostic = viewModel::generateAndAnalyzeDiagnosticPackage,
                                        onDeletePackage = viewModel::deleteFirmwarePackage
                                    )
                                    WorkstationSection.FLASH_CENTER -> FlashCenterScreen(
                                        activeVm = activeVm,
                                        packages = firmwarePackages,
                                        liveAnalyses = liveAnalyses,
                                        flashProgress = flashProgress,
                                        lastFlashResult = lastFlashResult,
                                        flashHistory = flashHistory,
                                        onExecuteFlash = viewModel::flashPackageToActiveVm,
                                        onCancelFlash = viewModel::cancelFlash
                                    )
                                    WorkstationSection.VM_MANAGER -> VmManagerScreen(
                                        vms = vms,
                                        selectedVmId = settings.selectedVmId,
                                        selectedVariant = selectedVariant,
                                        storageStatus = storageStatus,
                                        qemuCommandPreview = viewModel.buildQemuCommandPreview(),
                                        onSelectVm = viewModel::selectVm,
                                        onCreateVm = viewModel::createVm,
                                        onUpdateVmHardware = viewModel::updateVmHardware,
                                        onCreateSnapshot = viewModel::createVmSnapshot,
                                        onRestoreSnapshot = viewModel::restoreVmSnapshot,
                                        onVerifyStorage = viewModel::verifyVmStorageIntegrity,
                                        onDeleteVm = viewModel::deleteVmWithStorage
                                    )
                                    WorkstationSection.VIRTUAL_PHONE -> VirtualPhoneScreen(
                                        selectedVariant = selectedVariant,
                                        hostReport = hostReport,
                                        bootState = bootState,
                                        checklist = bootChecklist,
                                        telemetry = telemetry,
                                        framebuffer = framebuffer,
                                        consoleLines = consoleOutput,
                                        onBootVm = viewModel::bootActiveVm,
                                        onPowerOff = viewModel::powerOffActiveVm,
                                        onRecoveryMode = viewModel::triggerRecoveryMode,
                                        onDownloadMode = viewModel::triggerDownloadMode,
                                        onTapPower = viewModel::tapPower,
                                        onTapVolUp = viewModel::tapVolumeUp,
                                        onTapVolDown = viewModel::tapVolumeDown,
                                        onTouchViewport = viewModel::sendTouch
                                    )
                                    WorkstationSection.AI_CONTROL_CENTER -> AiControlCenterScreen(
                                        aiPreferences = settings.aiPreferences,
                                        aiBusy = aiBusy,
                                        lastAiResult = lastAiResult,
                                        proposals = aiProposals,
                                        onSaveConfig = viewModel::saveAiConfiguration,
                                        onTestConnection = viewModel::testAiConnection,
                                        onRunTask = viewModel::runAiEngineeringTask,
                                        onApplyProposal = viewModel::applyProposal,
                                        onRevertProposal = viewModel::revertProposal
                                    )
                                    WorkstationSection.SETTINGS_DIAGNOSTICS -> SettingsDiagnosticsScreen(
                                        themePreference = settings.themePreference,
                                        hostReport = hostReport,
                                        logs = logs,
                                        onThemeSelected = viewModel::setTheme,
                                        onRefreshHostProbe = viewModel::refreshHostCapabilities,
                                        onExportDiagnostics = viewModel::exportDiagnosticsReport
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (useNavigationRail) {
                contentScaffold()
            } else {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        ModalDrawerSheet(
                            drawerContainerColor = MaterialTheme.colorScheme.surface
                        ) {
                            Column(
                                modifier = Modifier
                                    .padding(16.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = "DragonDroid",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Precision Silicon Workstation",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.padding(8.dp))
                                HorizontalDivider()
                                Spacer(Modifier.padding(6.dp))
                                WorkstationSection.entries.forEach { section ->
                                    NavigationDrawerItem(
                                        label = { Text(section.title) },
                                        selected = currentSection == section,
                                        onClick = {
                                            currentSection = section
                                            scope.launch { drawerState.close() }
                                        },
                                        icon = { Icon(section.icon, contentDescription = null) },
                                        modifier = Modifier
                                            .padding(vertical = 2.dp)
                                            .testTag("drawer_${section.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    },
                    content = contentScaffold
                )
            }
        }
    }
}
