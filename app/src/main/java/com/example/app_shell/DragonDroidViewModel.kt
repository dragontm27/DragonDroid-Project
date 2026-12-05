package com.example.app_shell

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai_engine.AiAnalysisTask
import com.example.ai_engine.AiExecutionResult
import com.example.ai_engine.ProviderIndependentAiClient
import com.example.boot_manager.BootManager
import com.example.boot_manager.BootState
import com.example.boot_manager.BootVerificationChecklist
import com.example.core.HostCapabilityProber
import com.example.core.HostCapabilityReport
import com.example.core.HostExecutionVerdict
import com.example.design_system.ThemePreference
import com.example.device_controls.VirtualDeviceController
import com.example.device_profiles.SamsungDeviceCatalog
import com.example.device_profiles.SamsungVariantProfile
import com.example.diagnostics.DiagnosticBundleExporter
import com.example.firmware_engine.DiagnosticPackageGenerator
import com.example.firmware_engine.FirmwareAnalysisResult
import com.example.firmware_engine.FirmwareSlot
import com.example.firmware_engine.StreamingFirmwareParser
import com.example.flashing_engine.DragonDroidVirtualFlashEngine
import com.example.flashing_engine.FlashExecutionResult
import com.example.flashing_engine.FlashProgress
import com.example.logging.EngineeringLogEntry
import com.example.logging.EngineeringLogger
import com.example.logging.LogCategory
import com.example.logging.LogLevel
import com.example.persistence.AiPermissionLevel
import com.example.persistence.AiProposalEntity
import com.example.persistence.AiProviderType
import com.example.persistence.AppSettings
import com.example.persistence.DragonDroidDatabase
import com.example.persistence.DragonRepository
import com.example.persistence.FirmwarePackageEntity
import com.example.persistence.FlashOperationEntity
import com.example.persistence.PreferencesRepository
import com.example.persistence.VmInstanceEntity
import com.example.qemu_backend.QemuExecutionBackend
import com.example.security.KeystoreSecretManager
import com.example.virtual_storage.VirtualStorageManager
import com.example.virtual_storage.VirtualStorageStatus
import com.example.virtualization_engine.EngineTelemetry
import com.example.virtualization_engine.GuestFramebuffer
import com.example.virtualization_engine.VmExecutionConfig
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DragonDroidViewModel(application: Application) : AndroidViewModel(application) {

    private val logger = EngineeringLogger()
    private val secretCipher = KeystoreSecretManager()
    private val prefsRepo = PreferencesRepository(application, secretCipher)
    private val db = DragonDroidDatabase.getInstance(application)
    private val repository = DragonRepository(db)

    private val hostProber = HostCapabilityProber(application)
    private val storageManager = VirtualStorageManager(application, logger)
    private val firmwareParser = StreamingFirmwareParser(application)
    private val diagnosticGen = DiagnosticPackageGenerator(application)
    private val flashEngine = DragonDroidVirtualFlashEngine(application, storageManager, logger)
    private val qemuBackend = QemuExecutionBackend(hostProber, logger, viewModelScope)
    private val bootManager = BootManager(qemuBackend, logger, viewModelScope)
    val deviceController = VirtualDeviceController(qemuBackend)
    private val aiClient = ProviderIndependentAiClient(prefsRepo, logger)
    private val diagnosticExporter = DiagnosticBundleExporter(application)

    val settings: StateFlow<AppSettings> = prefsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val vms: StateFlow<List<VmInstanceEntity>> = repository.vms
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val firmwarePackages: StateFlow<List<FirmwarePackageEntity>> = repository.firmwarePackages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val flashHistory: StateFlow<List<FlashOperationEntity>> = repository.flashHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val aiProposals: StateFlow<List<AiProposalEntity>> = repository.aiProposals
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val logs: StateFlow<List<EngineeringLogEntry>> = logger.logs
    val bootState: StateFlow<BootState> = bootManager.bootState
    val bootChecklist: StateFlow<BootVerificationChecklist> = bootManager.checklist
    val consoleOutput: StateFlow<List<String>> = qemuBackend.consoleOutput
    val framebuffer: StateFlow<GuestFramebuffer?> = qemuBackend.framebuffer
    val engineTelemetry: StateFlow<EngineTelemetry> = qemuBackend.telemetry

    private val _hostReport = MutableStateFlow(hostProber.probe())
    val hostReport: StateFlow<HostCapabilityReport> = _hostReport.asStateFlow()

    private val _activeStorageStatus = MutableStateFlow<VirtualStorageStatus?>(null)
    val activeStorageStatus: StateFlow<VirtualStorageStatus?> = _activeStorageStatus.asStateFlow()

    private val _firmwareAnalyses = MutableStateFlow<Map<String, FirmwareAnalysisResult>>(emptyMap())
    val firmwareAnalyses: StateFlow<Map<String, FirmwareAnalysisResult>> = _firmwareAnalyses.asStateFlow()

    private val _importProgress = MutableStateFlow<Pair<Float, String>?>(null)
    val importProgress: StateFlow<Pair<Float, String>?> = _importProgress.asStateFlow()

    private val _flashProgress = MutableStateFlow<FlashProgress?>(null)
    val flashProgress: StateFlow<FlashProgress?> = _flashProgress.asStateFlow()

    private val _lastFlashResult = MutableStateFlow<FlashExecutionResult?>(null)
    val lastFlashResult: StateFlow<FlashExecutionResult?> = _lastFlashResult.asStateFlow()

    private val _aiBusy = MutableStateFlow(false)
    val aiBusy: StateFlow<Boolean> = _aiBusy.asStateFlow()

    private val _lastAiResult = MutableStateFlow<AiExecutionResult?>(null)
    val lastAiResult: StateFlow<AiExecutionResult?> = _lastAiResult.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private var activeImportJob: Job? = null
    private var activeFlashJob: Job? = null

    init {
        viewModelScope.launch {
            logger.log(
                LogLevel.INFO,
                LogCategory.HOST_PROBE,
                "Host capability probe: ${_hostReport.value.executionVerdict.label}",
                _hostReport.value.verdictReason
            )
            ensureDefaultPrimaryVm()
        }
    }

    private suspend fun ensureDefaultPrimaryVm() {
        val currentVms = repository.vms.first()
        val s7 = SamsungDeviceCatalog.findById("sm_g930f_herolte")
        val primaryId = "vm_s7_herolte_primary"
        if (currentVms.none { it.id == primaryId }) {
            val st = storageManager.ensureSparseDiskInitialized(primaryId, s7, 64)
            repository.upsertVm(
                VmInstanceEntity(
                    id = primaryId,
                    name = "Galaxy S7 (SM-G930F herolte)",
                    variantId = s7.id,
                    ramMb = s7.defaultRamMb,
                    cpuCores = 4,
                    diskPath = st.diskFilePath,
                    logicalSizeBytes = st.logicalCapacityBytes,
                    allocatedHostBytes = st.allocatedHostBytes,
                    lastBootState = BootState.POWERED_OFF.name,
                    createdAtMs = System.currentTimeMillis(),
                    snapshotCount = st.snapshots.size,
                    installedSlotSummary = "Empty (no firmware flashed)"
                )
            )
            _activeStorageStatus.value = st
        } else {
            val selectedId = settings.value.selectedVmId
            _activeStorageStatus.value = storageManager.getStorageStatus(selectedId)
        }
    }

    fun refreshHostCapabilities() {
        val report = hostProber.probe()
        _hostReport.value = report
        logger.log(LogLevel.INFO, LogCategory.HOST_PROBE, "Re-probed host: ${report.executionVerdict.label}")
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun setTheme(theme: ThemePreference) {
        viewModelScope.launch { prefsRepo.setTheme(theme) }
    }

    fun selectVariant(variant: SamsungVariantProfile) {
        viewModelScope.launch {
            prefsRepo.setSelectedVariant(variant.id)
            logger.log(LogLevel.INFO, LogCategory.HOST_PROBE, "Selected target profile: ${variant.modelNumber} (${variant.codename})")
        }
    }

    fun selectVm(vmId: String) {
        viewModelScope.launch {
            prefsRepo.setSelectedVm(vmId)
            _activeStorageStatus.value = storageManager.getStorageStatus(vmId)
        }
    }

    fun createVm(name: String, variant: SamsungVariantProfile, ramMb: Int, cpuCores: Int) {
        viewModelScope.launch {
            val vmId = "vm_${variant.codename}_${UUID.randomUUID().toString().take(6)}"
            val st = storageManager.ensureSparseDiskInitialized(vmId, variant, 64)
            val entity = VmInstanceEntity(
                id = vmId,
                name = name.ifBlank { "${variant.family} (${variant.modelNumber})" },
                variantId = variant.id,
                ramMb = ramMb,
                cpuCores = cpuCores,
                diskPath = st.diskFilePath,
                logicalSizeBytes = st.logicalCapacityBytes,
                allocatedHostBytes = st.allocatedHostBytes,
                lastBootState = BootState.POWERED_OFF.name,
                createdAtMs = System.currentTimeMillis(),
                snapshotCount = st.snapshots.size,
                installedSlotSummary = "Empty (64 GB sparse initialized)"
            )
            repository.upsertVm(entity)
            prefsRepo.setSelectedVm(vmId)
            prefsRepo.setSelectedVariant(variant.id)
            _activeStorageStatus.value = st
            _statusBanner.value = "Created isolated VM '${entity.name}' with 64 GB sparse virtual storage."
        }
    }

    fun updateVmHardware(vm: VmInstanceEntity, ramMb: Int, cpuCores: Int) {
        viewModelScope.launch {
            repository.upsertVm(vm.copy(ramMb = ramMb, cpuCores = cpuCores))
            _statusBanner.value = "Updated ${vm.name}: ${ramMb} MB RAM, $cpuCores vCPUs."
        }
    }

    fun createVmSnapshot(vmId: String, label: String) {
        viewModelScope.launch {
            storageManager.createSnapshot(vmId, label)
            val st = storageManager.getStorageStatus(vmId)
            _activeStorageStatus.value = st
            repository.getVmById(vmId)?.let { vm ->
                repository.upsertVm(vm.copy(snapshotCount = st.snapshots.size, allocatedHostBytes = st.allocatedHostBytes))
            }
            _statusBanner.value = "Snapshot saved for $vmId."
        }
    }

    fun restoreVmSnapshot(vmId: String, snapshotId: String) {
        viewModelScope.launch {
            val ok = storageManager.restoreSnapshot(vmId, snapshotId)
            _activeStorageStatus.value = storageManager.getStorageStatus(vmId)
            _statusBanner.value = if (ok) "Restored snapshot metadata." else "Failed to restore snapshot."
        }
    }

    fun verifyVmStorageIntegrity(vmId: String) {
        viewModelScope.launch {
            val (ok, msg) = storageManager.verifyStorageIntegrity(vmId)
            _activeStorageStatus.value = storageManager.getStorageStatus(vmId)
            logger.log(if (ok) LogLevel.VERIFIED else LogLevel.ERROR, LogCategory.STORAGE, msg)
            _statusBanner.value = msg
        }
    }

    fun deleteVmWithStorage(vmId: String) {
        viewModelScope.launch {
            if (bootState.value != BootState.POWERED_OFF && bootState.value != BootState.BOOT_FAILED) {
                bootManager.powerOff()
            }
            storageManager.deleteVmStorage(vmId)
            repository.deleteVm(vmId)
            val remaining = repository.vms.first()
            if (remaining.isNotEmpty()) {
                selectVm(remaining.first().id)
            } else {
                ensureDefaultPrimaryVm()
            }
            _statusBanner.value = "Deleted VM and reclaimed isolated virtual storage."
        }
    }

    fun importFirmwareUri(uri: Uri) {
        activeImportJob?.cancel()
        activeImportJob = viewModelScope.launch {
            val targetVariant = SamsungDeviceCatalog.findById(settings.value.selectedVariantId)
            try {
                val result = firmwareParser.analyzeUri(
                    uri = uri,
                    targetVariant = targetVariant,
                    isDiagnosticPackage = false
                ) { pct, stage ->
                    _importProgress.value = pct to stage
                }
                persistFirmwareAnalysis(result)
                _statusBanner.value = "Analyzed ${result.fileName} (${result.detectedSlot.label})."
            } catch (t: Throwable) {
                logger.log(LogLevel.ERROR, LogCategory.FIRMWARE, "Firmware import error: ${t.message}")
                _statusBanner.value = "Firmware import cancelled or failed: ${t.message}"
            } finally {
                _importProgress.value = null
            }
        }
    }

    fun cancelImport() {
        activeImportJob?.cancel()
        _importProgress.value = null
    }

    fun generateAndAnalyzeDiagnosticPackage() {
        viewModelScope.launch {
            val targetVariant = SamsungDeviceCatalog.findById("sm_g930f_herolte")
            try {
                _importProgress.value = 0.2f to "Generating DragonDroid SM-G930F diagnostic TAR.MD5..."
                val file = diagnosticGen.generateGalaxyS7DiagnosticTarMd5()
                val uri = diagnosticGen.getUriForFile(file)
                val result = firmwareParser.analyzeUri(
                    uri = uri,
                    targetVariant = targetVariant,
                    isDiagnosticPackage = true
                ) { pct, stage ->
                    _importProgress.value = pct to stage
                }
                persistFirmwareAnalysis(result)
                _statusBanner.value = "Generated DragonDroid SM-G930F diagnostic test package (not stock Samsung firmware)."
            } catch (t: Throwable) {
                logger.log(LogLevel.ERROR, LogCategory.FIRMWARE, "Diagnostic package generation failed: ${t.message}")
                _statusBanner.value = "Diagnostic generation failed: ${t.message}"
            } finally {
                _importProgress.value = null
            }
        }
    }

    private suspend fun persistFirmwareAnalysis(result: FirmwareAnalysisResult) {
        _firmwareAnalyses.value = _firmwareAnalyses.value + (result.id to result)
        val mapped = result.entries.mapNotNull { it.detectedPartition }.distinct().joinToString(",")
        repository.upsertFirmware(
            FirmwarePackageEntity(
                id = result.id,
                fileName = result.fileName,
                uriString = result.uriString,
                sizeBytes = result.sizeBytes,
                format = result.format,
                sha256 = result.sha256,
                md5 = result.md5,
                md5Verified = result.md5Verified,
                detectedSlot = result.detectedSlot.name,
                mappedPartitionsCsv = mapped,
                parseStatus = result.parseStatus,
                compatibilitySummary = result.compatibilityFindings.joinToString(" | "),
                isDiagnosticPackage = result.isDiagnosticPackage,
                importedAtMs = System.currentTimeMillis()
            )
        )
        logger.log(
            LogLevel.VERIFIED,
            LogCategory.FIRMWARE,
            "Parsed ${result.fileName} (${result.format}, ${result.entries.size} entries)",
            "SHA256=${result.sha256.take(16)}..."
        )
    }

    fun deleteFirmwarePackage(id: String) {
        viewModelScope.launch {
            repository.deleteFirmware(id)
            _firmwareAnalyses.value = _firmwareAnalyses.value - id
        }
    }

    fun flashPackageToActiveVm(firmwareId: String, slot: FirmwareSlot) {
        val analysis = _firmwareAnalyses.value[firmwareId]
        if (analysis == null) {
            _statusBanner.value = "Re-analyze firmware package before flashing (session stream handle missing)."
            return
        }
        val activeVmId = settings.value.selectedVmId
        activeFlashJob?.cancel()
        activeFlashJob = viewModelScope.launch {
            val vm = repository.getVmById(activeVmId)
            if (vm == null) {
                _statusBanner.value = "No active VM selected."
                return@launch
            }
            val variant = SamsungDeviceCatalog.findById(vm.variantId)
            val result = flashEngine.executeVirtualFlash(
                vmId = vm.id,
                targetVariant = variant,
                firmware = analysis,
                requestedSlot = slot
            ) { prog ->
                _flashProgress.value = prog
            }
            _flashProgress.value = null
            _lastFlashResult.value = result
            repository.recordFlashOperation(result.operation)

            val st = storageManager.getStorageStatus(vm.id)
            _activeStorageStatus.value = st
            val flashedNames = st.partitions.filter { it.writtenBytes > 0 }.joinToString(", ") { it.name }
            repository.upsertVm(
                vm.copy(
                    allocatedHostBytes = st.allocatedHostBytes,
                    snapshotCount = st.snapshots.size,
                    installedSlotSummary = if (flashedNames.isBlank()) vm.installedSlotSummary else "Flashed: $flashedNames"
                )
            )
            _statusBanner.value = result.operation.summary
        }
    }

    fun cancelFlash() {
        activeFlashJob?.cancel()
        _flashProgress.value = null
        _statusBanner.value = "Flash operation cancelled safely."
    }

    fun bootActiveVm() {
        viewModelScope.launch {
            val vm = repository.getVmById(settings.value.selectedVmId) ?: return@launch
            val report = hostProber.probe()
            _hostReport.value = report
            val useKvm = report.executionVerdict == HostExecutionVerdict.HARDWARE_ACCELERATION_AVAILABLE
            val config = VmExecutionConfig(
                vmId = vm.id,
                machineType = "virt",
                cpuModel = if (useKvm) "host" else "cortex-a57",
                cpuCores = vm.cpuCores,
                ramMb = vm.ramMb,
                diskImagePath = vm.diskPath,
                kernelPath = null,
                initrdPath = null,
                dtbPath = null,
                useKvm = useKvm
            )
            bootManager.bootVm(config)
            repository.upsertVm(vm.copy(lastBootState = bootManager.bootState.value.name))
        }
    }

    fun powerOffActiveVm() {
        viewModelScope.launch {
            bootManager.powerOff()
            repository.getVmById(settings.value.selectedVmId)?.let { vm ->
                repository.upsertVm(vm.copy(lastBootState = BootState.POWERED_OFF.name))
            }
        }
    }

    fun triggerRecoveryMode() {
        val msg = bootManager.requestRecoveryMode()
        logger.log(LogLevel.WARN, LogCategory.BOOT_MANAGER, msg)
        _statusBanner.value = msg
    }

    fun triggerDownloadMode() {
        val msg = bootManager.requestDownloadMode()
        logger.log(LogLevel.WARN, LogCategory.BOOT_MANAGER, msg)
        _statusBanner.value = msg
    }

    fun tapPower() { viewModelScope.launch { deviceController.tapPower() } }
    fun tapVolumeUp() { viewModelScope.launch { deviceController.tapVolumeUp() } }
    fun tapVolumeDown() { viewModelScope.launch { deviceController.tapVolumeDown() } }
    fun sendTouch(xNorm: Float, yNorm: Float, pressed: Boolean) {
        viewModelScope.launch { deviceController.sendTouch(xNorm, yNorm, pressed) }
    }

    fun saveAiConfiguration(
        provider: AiProviderType,
        endpoint: String,
        plainApiKey: String?,
        modelId: String,
        temperature: Float,
        maxTokens: Int,
        timeoutSeconds: Int,
        consentGranted: Boolean,
        permissionLevel: AiPermissionLevel
    ) {
        viewModelScope.launch {
            prefsRepo.saveAiConfig(
                provider, endpoint, plainApiKey, modelId,
                temperature, maxTokens, timeoutSeconds, consentGranted, permissionLevel
            )
            logger.log(LogLevel.VERIFIED, LogCategory.SECURITY, "AI configuration saved (${provider.displayName}, Keystore-encrypted).")
            _statusBanner.value = "Saved ${provider.displayName} configuration."
        }
    }

    fun testAiConnection() {
        viewModelScope.launch {
            _aiBusy.value = true
            val res = aiClient.testConnection(settings.value.aiPreferences)
            _lastAiResult.value = res
            _aiBusy.value = false
            _statusBanner.value = if (res.success) {
                "AI connection verified in ${res.latencyMs}ms."
            } else {
                res.errorMessage ?: "Connection test failed."
            }
        }
    }

    fun runAiEngineeringTask(task: AiAnalysisTask) {
        viewModelScope.launch {
            _aiBusy.value = true
            val variant = SamsungDeviceCatalog.findById(settings.value.selectedVariantId)
            val storage = _activeStorageStatus.value
            val report = _hostReport.value
            val latestFw = firmwarePackages.value.firstOrNull()

            val contextPayload = buildString {
                appendLine("Host: ${report.deviceManufacturer} ${report.deviceModel} (${report.socHint})")
                appendLine("Host Verdict: ${report.executionVerdict.label} - ${report.verdictReason}")
                appendLine("Target Device: ${variant.family} ${variant.modelNumber} (${variant.codename}) - ${variant.socName} (${variant.cpuArchitecture})")
                appendLine("Support Level: ${variant.supportLevel.label}")
                appendLine("Current Boot State: ${bootState.value.name}")
                if (storage != null) {
                    appendLine("Virtual Disk: logical=${storage.logicalCapacityBytes} B, hostAllocated=${storage.allocatedHostBytes} B")
                }
                if (latestFw != null) {
                    appendLine("Latest Firmware: ${latestFw.fileName} (${latestFw.format}, slot=${latestFw.detectedSlot}, diagnostic=${latestFw.isDiagnosticPackage})")
                    appendLine("Findings: ${latestFw.compatibilitySummary}")
                }
            }

            val res = aiClient.runEngineeringAnalysis(settings.value.aiPreferences, task, contextPayload)
            _lastAiResult.value = res
            if (res.success && settings.value.aiPreferences.permissionLevel != AiPermissionLevel.ANALYSIS_ONLY) {
                val (valid, valMsg) = aiClient.validateProposalDeterministically(
                    targetComponent = task.targetComponent,
                    proposedAction = res.content.take(500),
                    permissionLevel = settings.value.aiPreferences.permissionLevel
                )
                repository.upsertAiProposal(
                    AiProposalEntity(
                        id = UUID.randomUUID().toString(),
                        provider = settings.value.aiPreferences.provider.displayName,
                        model = settings.value.aiPreferences.modelId,
                        title = task.title,
                        targetComponent = task.targetComponent,
                        rationale = "Generated for ${variant.modelNumber} under ${settings.value.aiPreferences.permissionLevel.displayName}",
                        proposedAction = res.content.take(1200),
                        validationStatus = if (valid) "DETERMINISTIC_CHECK_PASSED: $valMsg" else "REJECTED: $valMsg",
                        applied = false,
                        createdAtMs = System.currentTimeMillis()
                    )
                )
            }
            _aiBusy.value = false
        }
    }

    fun applyProposal(proposal: AiProposalEntity) {
        viewModelScope.launch {
            val (valid, msg) = aiClient.validateProposalDeterministically(
                proposal.targetComponent,
                proposal.proposedAction,
                settings.value.aiPreferences.permissionLevel
            )
            if (!valid) {
                _statusBanner.value = msg
                return@launch
            }
            repository.updateProposalStatus(proposal.id, "APPLIED_TO_VM_WORKSPACE", true)
            logger.log(LogLevel.VERIFIED, LogCategory.AI_ENGINE, "Recorded validated proposal '${proposal.title}' to VM workspace.")
            _statusBanner.value = "Applied validated proposal to VM workspace (original firmware untouched)."
        }
    }

    fun revertProposal(proposal: AiProposalEntity) {
        viewModelScope.launch {
            repository.updateProposalStatus(proposal.id, "REVERTED", false)
            _statusBanner.value = "Reverted proposal '${proposal.title}'."
        }
    }

    fun exportDiagnosticsReport() {
        viewModelScope.launch {
            val variant = SamsungDeviceCatalog.findById(settings.value.selectedVariantId)
            val file = diagnosticExporter.exportDiagnosticJson(
                hostReport = _hostReport.value,
                selectedVariant = variant,
                bootState = bootState.value,
                storageStatus = _activeStorageStatus.value,
                logs = logger.logs.value
            )
            logger.log(LogLevel.VERIFIED, LogCategory.HOST_PROBE, "Exported diagnostic JSON: ${file.name}")
            _statusBanner.value = "Exported diagnostic bundle to ${file.absolutePath}"
        }
    }

    fun buildQemuCommandPreview(): String {
        val vm = vms.value.firstOrNull { it.id == settings.value.selectedVmId }
        val useKvm = _hostReport.value.executionVerdict == HostExecutionVerdict.HARDWARE_ACCELERATION_AVAILABLE
        val cfg = VmExecutionConfig(
            vmId = vm?.id ?: "vm_s7_herolte_primary",
            machineType = "virt",
            cpuModel = if (useKvm) "host" else "cortex-a57",
            cpuCores = vm?.cpuCores ?: 4,
            ramMb = vm?.ramMb ?: 4096,
            diskImagePath = vm?.diskPath ?: "disk.img",
            kernelPath = null,
            initrdPath = null,
            dtbPath = null,
            useKvm = useKvm
        )
        return qemuBackend.buildCommandPreview(cfg).joinToString(" ")
    }
}
