package com.example.qemu_backend

import android.graphics.Bitmap
import android.graphics.Color
import com.example.core.HostCapabilityProber
import com.example.core.HostExecutionVerdict
import com.example.logging.EngineeringLogger
import com.example.logging.LogCategory
import com.example.logging.LogLevel
import com.example.virtualization_engine.BackendStartResult
import com.example.virtualization_engine.EngineTelemetry
import com.example.virtualization_engine.GuestFramebuffer
import com.example.virtualization_engine.VirtualizationEngine
import com.example.virtualization_engine.VmExecutionConfig
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class QemuExecutionBackend(
    private val hostProber: HostCapabilityProber,
    private val logger: EngineeringLogger,
    private val scope: CoroutineScope
) : VirtualizationEngine {

    private val _consoleOutput = MutableStateFlow<List<String>>(emptyList())
    override val consoleOutput: StateFlow<List<String>> = _consoleOutput.asStateFlow()

    private val _framebuffer = MutableStateFlow<GuestFramebuffer?>(null)
    override val framebuffer: StateFlow<GuestFramebuffer?> = _framebuffer.asStateFlow()

    private val _telemetry = MutableStateFlow(EngineTelemetry())
    override val telemetry: StateFlow<EngineTelemetry> = _telemetry.asStateFlow()

    private var activeProcess: Process? = null
    private var monitorJob: Job? = null
    private var vncJob: Job? = null
    private var vncOut: DataOutputStream? = null
    private var currentFrameWidth = 0
    private var currentFrameHeight = 0

    override fun buildCommandPreview(config: VmExecutionConfig): List<String> {
        val binary = hostProber.probe().qemuBinaryPath ?: "libqemu-system-aarch64.so"
        val args = mutableListOf(
            binary,
            "-machine", "${config.machineType},accel=${if (config.useKvm) "kvm" else "tcg"}",
            "-cpu", config.cpuModel,
            "-smp", config.cpuCores.toString(),
            "-m", "${config.ramMb}M",
            "-nographic",
            "-serial", "stdio",
            "-drive", "if=none,id=hd0,file=${config.diskImagePath},format=raw",
            "-device", "virtio-blk-device,drive=hd0",
            "-device", "virtio-gpu-pci",
            "-vnc", "127.0.0.1:${config.vncPort - 5900}",
            "-qmp", "tcp:127.0.0.1:${config.qmpPort},server,nowait"
        )
        config.kernelPath?.takeIf { it.isNotBlank() }?.let {
            args.addAll(listOf("-kernel", it))
        }
        config.initrdPath?.takeIf { it.isNotBlank() }?.let {
            args.addAll(listOf("-initrd", it))
        }
        config.dtbPath?.takeIf { it.isNotBlank() }?.let {
            args.addAll(listOf("-dtb", it))
        }
        return args
    }

    override suspend fun startVm(config: VmExecutionConfig): BackendStartResult = withContext(Dispatchers.IO) {
        stopVm()
        _consoleOutput.value = emptyList()
        _framebuffer.value = null

        val report = hostProber.probe()
        val cmd = buildCommandPreview(config)
        val cmdString = cmd.joinToString(" ")
        appendConsole("[DragonDroid QemuBackend] Probing execution readiness...")
        appendConsole("[DragonDroid QemuBackend] Host Verdict: ${report.executionVerdict.label}")
        appendConsole("[DragonDroid QemuBackend] Planned argv: $cmdString")

        if (report.executionVerdict == HostExecutionVerdict.BACKEND_UNAVAILABLE ||
            report.executionVerdict == HostExecutionVerdict.GUEST_CONFIGURATION_UNSUPPORTED ||
            report.executionVerdict == HostExecutionVerdict.INSUFFICIENT_RESOURCES ||
            report.qemuBinaryPath == null
        ) {
            appendConsole("[DragonDroid QemuBackend] HALTED: ${report.verdictReason}")
            logger.log(LogLevel.ERROR, LogCategory.VM_ENGINE, "Cannot start QEMU: ${report.verdictReason}")
            _telemetry.value = EngineTelemetry(
                processAlive = false,
                accelerationMode = "Unavailable",
                guestResolution = "Unavailable (no execution binary)"
            )
            return@withContext BackendStartResult.Unavailable(report.verdictReason, cmdString)
        }

        val diskFile = File(config.diskImagePath)
        if (!diskFile.exists()) {
            val err = "Virtual disk file missing at ${config.diskImagePath}"
            appendConsole("[DragonDroid QemuBackend] ERROR: $err")
            return@withContext BackendStartResult.Failed(err, cmdString)
        }

        return@withContext try {
            val pb = ProcessBuilder(cmd)
            pb.redirectErrorStream(true)
            val proc = pb.start()
            activeProcess = proc

            _telemetry.value = EngineTelemetry(
                processAlive = true,
                accelerationMode = if (config.useKvm) "KVM" else "QEMU TCG",
                qmpConnected = false,
                vncConnected = false,
                guestResolution = "Awaiting RFB framebuffer"
            )
            appendConsole("[DragonDroid QemuBackend] Native process spawned successfully.")
            logger.log(LogLevel.VERIFIED, LogCategory.VM_ENGINE, "QEMU process started for ${config.vmId}")

            startStreamCollectors(proc, config)
            BackendStartResult.Running("QEMU (${if (config.useKvm) "KVM" else "TCG"})", cmdString)
        } catch (t: Throwable) {
            val msg = "ProcessBuilder failed: ${t.javaClass.simpleName}: ${t.message}"
            appendConsole("[DragonDroid QemuBackend] EXEC FAILURE: $msg")
            logger.log(LogLevel.ERROR, LogCategory.VM_ENGINE, msg)
            _telemetry.value = EngineTelemetry(processAlive = false)
            BackendStartResult.Failed(msg, cmdString)
        }
    }

    private fun startStreamCollectors(proc: Process, config: VmExecutionConfig) {
        monitorJob = scope.launch(Dispatchers.IO) {
            try {
                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    var line: String?
                    while (isActive) {
                        line = reader.readLine() ?: break
                        appendConsole(line)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                val exit = runCatching { proc.waitFor() }.getOrNull()
                appendConsole("[DragonDroid QemuBackend] Process exited with code $exit")
                _telemetry.update { it.copy(processAlive = false, lastExitCode = exit, qmpConnected = false, vncConnected = false) }
            }
        }

        // Probe QMP control socket
        scope.launch(Dispatchers.IO) {
            delay(500)
            runCatching {
                Socket("127.0.0.1", config.qmpPort).use { sock ->
                    _telemetry.update { it.copy(qmpConnected = true) }
                    val out = sock.getOutputStream()
                    out.write("{\"execute\":\"qmp_capabilities\"}\n".toByteArray())
                    out.flush()
                }
            }
        }

        // Connect RFB/VNC framebuffer stream if QEMU exposes port
        vncJob = scope.launch(Dispatchers.IO) {
            delay(700)
            connectRfbClient(config.vncPort)
        }
    }

    private suspend fun connectRfbClient(port: Int) {
        try {
            Socket("127.0.0.1", port).use { sock ->
                val input = DataInputStream(sock.getInputStream())
                val out = DataOutputStream(sock.getOutputStream())
                vncOut = out

                val version = ByteArray(12)
                input.readFully(version)
                out.write("RFB 003.008\n".toByteArray(Charsets.US_ASCII))
                out.flush()

                val secCount = input.readUnsignedByte()
                if (secCount > 0) {
                    val types = ByteArray(secCount)
                    input.readFully(types)
                    out.writeByte(1) // SecurityType None
                    out.flush()
                    val secResult = input.readInt()
                    if (secResult != 0) return
                }

                out.writeByte(1) // ClientInit shared=1
                out.flush()

                val width = input.readUnsignedShort()
                val height = input.readUnsignedShort()
                currentFrameWidth = width
                currentFrameHeight = height
                val pixelFormat = ByteArray(16)
                input.readFully(pixelFormat)
                val nameLen = input.readInt().coerceIn(0, 4096)
                val nameBytes = ByteArray(nameLen)
                input.readFully(nameBytes)

                _telemetry.update {
                    it.copy(vncConnected = true, guestResolution = "${width}x${height}")
                }

                // Request 32bpp Raw encoding frames
                out.writeByte(2) // SetEncodings
                out.writeByte(0)
                out.writeShort(1)
                out.writeInt(0) // Raw encoding
                out.flush()

                var frameCounter = 0L
                val pixels = IntArray(width * height)
                while (scope.isActive && activeProcess != null) {
                    out.writeByte(3) // FramebufferUpdateRequest
                    out.writeByte(1) // incremental
                    out.writeShort(0)
                    out.writeShort(0)
                    out.writeShort(width)
                    out.writeShort(height)
                    out.flush()

                    val msgType = input.readUnsignedByte()
                    if (msgType == 0) { // FramebufferUpdate
                        input.readUnsignedByte()
                        val numRects = input.readUnsignedShort()
                        for (r in 0 until numRects) {
                            val rx = input.readUnsignedShort()
                            val ry = input.readUnsignedShort()
                            val rw = input.readUnsignedShort()
                            val rh = input.readUnsignedShort()
                            val enc = input.readInt()
                            if (enc == 0 && rw > 0 && rh > 0) {
                                val raw = ByteArray(rw * rh * 4)
                                input.readFully(raw)
                                val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                                for (py in 0 until rh) {
                                    for (px in 0 until rw) {
                                        val bgrx = bb.int
                                        val rVal = (bgrx shr 16) and 0xFF
                                        val gVal = (bgrx shr 8) and 0xFF
                                        val bVal = bgrx and 0xFF
                                        val dstX = rx + px
                                        val dstY = ry + py
                                        if (dstX < width && dstY < height) {
                                            pixels[dstY * width + dstX] = Color.rgb(rVal, gVal, bVal)
                                        }
                                    }
                                }
                            }
                        }
                        val bmp = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
                        _framebuffer.value = GuestFramebuffer(
                            width = width,
                            height = height,
                            bitmap = bmp,
                            frameNumber = ++frameCounter,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    }
                    delay(33)
                }
            }
        } catch (_: Throwable) {
            _telemetry.update { it.copy(vncConnected = false) }
        } finally {
            vncOut = null
        }
    }

    override suspend fun stopVm() = withContext(Dispatchers.IO) {
        monitorJob?.cancel()
        vncJob?.cancel()
        runCatching { activeProcess?.destroy() }
        activeProcess = null
        vncOut = null
        _framebuffer.value = null
        _telemetry.update { it.copy(processAlive = false, qmpConnected = false, vncConnected = false) }
    }

    override suspend fun sendHardwareKey(keyCode: Int, pressed: Boolean) {
        withContext(Dispatchers.IO) {
            val out = vncOut ?: return@withContext
            runCatching {
                synchronized(out) {
                    out.writeByte(4) // RFB KeyEvent
                    out.writeByte(if (pressed) 1 else 0)
                    out.writeShort(0)
                    out.writeInt(keyCode)
                    out.flush()
                }
            }
        }
    }

    override suspend fun sendTouchEvent(xNorm: Float, yNorm: Float, pressed: Boolean) {
        withContext(Dispatchers.IO) {
            val out = vncOut ?: return@withContext
            if (currentFrameWidth <= 0 || currentFrameHeight <= 0) return@withContext
            val x = (xNorm.coerceIn(0f, 1f) * currentFrameWidth).toInt()
            val y = (yNorm.coerceIn(0f, 1f) * currentFrameHeight).toInt()
            runCatching {
                synchronized(out) {
                    out.writeByte(5) // RFB PointerEvent
                    out.writeByte(if (pressed) 1 else 0)
                    out.writeShort(x)
                    out.writeShort(y)
                    out.flush()
                }
            }
        }
    }

    private fun appendConsole(line: String) {
        _consoleOutput.update { current -> (current + line).takeLast(300) }
    }
}
