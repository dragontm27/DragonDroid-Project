package com.example.boot_manager

import com.example.logging.EngineeringLogger
import com.example.logging.LogCategory
import com.example.logging.LogLevel
import com.example.virtualization_engine.BackendStartResult
import com.example.virtualization_engine.VirtualizationEngine
import com.example.virtualization_engine.VmExecutionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

enum class BootState(val label: String) {
    POWERED_OFF("POWERED_OFF"),
    VM_INITIALIZING("VM_INITIALIZING"),
    BOOTLOADER_RUNNING("BOOTLOADER_RUNNING"),
    KERNEL_LOADING("KERNEL_LOADING"),
    KERNEL_RUNNING("KERNEL_RUNNING"),
    ANDROID_INIT_RUNNING("ANDROID_INIT_RUNNING"),
    ANDROID_USERSPACE_STARTING("ANDROID_USERSPACE_STARTING"),
    ANDROID_BOOT_COMPLETED("ANDROID_BOOT_COMPLETED"),
    RECOVERY_RUNNING("RECOVERY_RUNNING"),
    DOWNLOAD_MODE_RUNNING("DOWNLOAD_MODE_RUNNING"),
    BOOT_FAILED("BOOT_FAILED")
}

data class BootVerificationChecklist(
    val vmProcessStarted: Boolean = false,
    val bootloaderExecuted: Boolean = false,
    val kernelExecuted: Boolean = false,
    val androidInitStarted: Boolean = false,
    val androidUserspaceStarted: Boolean = false,
    val sysBootCompletedVerified: Boolean = false,
    val guestUiRendered: Boolean = false,
    val recoverySupported: Boolean = false,
    val downloadModeSupported: Boolean = false,
    val failureReason: String? = null
)

class BootManager(
    private val engine: VirtualizationEngine,
    private val logger: EngineeringLogger,
    private val scope: CoroutineScope
) {
    private val _bootState = MutableStateFlow(BootState.POWERED_OFF)
    val bootState: StateFlow<BootState> = _bootState.asStateFlow()

    private val _checklist = MutableStateFlow(BootVerificationChecklist())
    val checklist: StateFlow<BootVerificationChecklist> = _checklist.asStateFlow()

    private var observerJob: Job? = null

    suspend fun bootVm(config: VmExecutionConfig) {
        _bootState.value = BootState.VM_INITIALIZING
        _checklist.value = BootVerificationChecklist()
        logger.log(LogLevel.INFO, LogCategory.BOOT_MANAGER, "Initializing VM ${config.vmId}")

        startObservingBackendSignals()

        when (val res = engine.startVm(config)) {
            is BackendStartResult.Running -> {
                _checklist.value = _checklist.value.copy(vmProcessStarted = true)
                logger.log(LogLevel.VERIFIED, LogCategory.BOOT_MANAGER, "VM process running: ${res.pidInfo}")
            }
            is BackendStartResult.Unavailable -> {
                _bootState.value = BootState.BOOT_FAILED
                _checklist.value = _checklist.value.copy(
                    vmProcessStarted = false,
                    failureReason = res.reason
                )
                logger.log(LogLevel.ERROR, LogCategory.BOOT_MANAGER, "Boot halted: ${res.reason}")
            }
            is BackendStartResult.Failed -> {
                _bootState.value = BootState.BOOT_FAILED
                _checklist.value = _checklist.value.copy(
                    vmProcessStarted = false,
                    failureReason = res.error
                )
                logger.log(LogLevel.ERROR, LogCategory.BOOT_MANAGER, "Boot failed: ${res.error}")
            }
        }
    }

    suspend fun powerOff() {
        observerJob?.cancel()
        engine.stopVm()
        _bootState.value = BootState.POWERED_OFF
        _checklist.value = BootVerificationChecklist()
        logger.log(LogLevel.INFO, LogCategory.BOOT_MANAGER, "VM powered off")
    }

    fun requestRecoveryMode(): String {
        return "Unavailable: Recovery requires a QEMU-adapted recovery kernel + DTB and an active virtualization binary."
    }

    fun requestDownloadMode(): String {
        return "Unavailable: Virtual S-Boot Loke/Download Mode protocol receiver is not present without Exynos SRAM/bootloader emulation."
    }

    private fun startObservingBackendSignals() {
        observerJob?.cancel()
        observerJob = scope.launch {
            combine(
                engine.consoleOutput,
                engine.framebuffer,
                engine.telemetry
            ) { lines, fb, tel ->
                Triple(lines, fb, tel)
            }.collect { (lines, fb, tel) ->
                if (_bootState.value == BootState.POWERED_OFF || _bootState.value == BootState.BOOT_FAILED) {
                    return@collect
                }

                val joined = lines.joinToString("\n")
                val bootLoaderSeen = joined.contains("UEFI", true) || joined.contains("U-Boot", true) || joined.contains("S-BOOT", true)
                val kernelLoadingSeen = joined.contains("Booting Linux", true) || joined.contains("Linux version ", true)
                val kernelRunningSeen = joined.contains("Freeing unused kernel memory", true) || joined.contains("Run /init as init process", true)
                val initSeen = joined.contains("init: init first stage", true) || joined.contains("init: Parsing file /init", true)
                val userspaceSeen = joined.contains("Zygote", true) || joined.contains("SystemServer", true)
                val bootPropSeen = joined.contains("sys.boot_completed=1", true)
                val uiRendered = fb != null && fb.frameNumber > 0

                val nextChecklist = _checklist.value.copy(
                    vmProcessStarted = tel.processAlive,
                    bootloaderExecuted = bootLoaderSeen,
                    kernelExecuted = kernelLoadingSeen || kernelRunningSeen,
                    androidInitStarted = initSeen,
                    androidUserspaceStarted = userspaceSeen,
                    sysBootCompletedVerified = bootPropSeen,
                    guestUiRendered = uiRendered
                )
                _checklist.value = nextChecklist

                _bootState.value = when {
                    !tel.processAlive && tel.lastExitCode != null -> BootState.BOOT_FAILED
                    bootPropSeen && uiRendered -> BootState.ANDROID_BOOT_COMPLETED
                    userspaceSeen -> BootState.ANDROID_USERSPACE_STARTING
                    initSeen -> BootState.ANDROID_INIT_RUNNING
                    kernelRunningSeen -> BootState.KERNEL_RUNNING
                    kernelLoadingSeen -> BootState.KERNEL_LOADING
                    bootLoaderSeen -> BootState.BOOTLOADER_RUNNING
                    else -> BootState.VM_INITIALIZING
                }
            }
        }
    }
}
