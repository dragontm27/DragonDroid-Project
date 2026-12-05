package com.example.virtualization_engine

import android.graphics.Bitmap
import kotlinx.coroutines.flow.StateFlow

data class GuestFramebuffer(
    val width: Int,
    val height: Int,
    val bitmap: Bitmap,
    val frameNumber: Long,
    val updatedAtMs: Long
)

data class VmExecutionConfig(
    val vmId: String,
    val machineType: String,
    val cpuModel: String,
    val cpuCores: Int,
    val ramMb: Int,
    val diskImagePath: String,
    val kernelPath: String?,
    val initrdPath: String?,
    val dtbPath: String?,
    val useKvm: Boolean,
    val vncPort: Int = 5901,
    val qmpPort: Int = 4444
)

sealed class BackendStartResult {
    data class Running(val pidInfo: String, val commandLine: String) : BackendStartResult()
    data class Unavailable(val reason: String, val commandLine: String) : BackendStartResult()
    data class Failed(val error: String, val commandLine: String) : BackendStartResult()
}

data class EngineTelemetry(
    val processAlive: Boolean = false,
    val backendName: String = "QEMU System AArch64",
    val accelerationMode: String = "None",
    val qmpConnected: Boolean = false,
    val vncConnected: Boolean = false,
    val guestResolution: String = "Unavailable (no active framebuffer)",
    val lastExitCode: Int? = null
)

interface VirtualizationEngine {
    val consoleOutput: StateFlow<List<String>>
    val framebuffer: StateFlow<GuestFramebuffer?>
    val telemetry: StateFlow<EngineTelemetry>

    suspend fun startVm(config: VmExecutionConfig): BackendStartResult
    suspend fun stopVm()
    suspend fun sendHardwareKey(keyCode: Int, pressed: Boolean)
    suspend fun sendTouchEvent(xNorm: Float, yNorm: Float, pressed: Boolean)
    fun buildCommandPreview(config: VmExecutionConfig): List<String>
}
