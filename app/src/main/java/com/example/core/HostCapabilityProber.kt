package com.example.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import java.io.File
import java.util.Locale

enum class HostExecutionVerdict(val label: String) {
    HARDWARE_ACCELERATION_AVAILABLE("Hardware Acceleration Available (KVM)"),
    SOFTWARE_EMULATION_AVAILABLE("Software Emulation Available (QEMU TCG)"),
    BACKEND_UNAVAILABLE("Execution Backend Unavailable"),
    GUEST_CONFIGURATION_UNSUPPORTED("Guest Configuration Unsupported"),
    INSUFFICIENT_RESOURCES("Insufficient Host Resources")
}

data class HostCapabilityReport(
    val deviceManufacturer: String,
    val deviceModel: String,
    val hardwareBoard: String,
    val socHint: String,
    val androidVersion: String,
    val sdkInt: Int,
    val supportedAbis: List<String>,
    val isArm64Host: Boolean,
    val cpuCoresDetected: Int,
    val cpuFeaturesSummary: String,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val lowMemoryState: Boolean,
    val appStorageTotalBytes: Long,
    val appStorageAvailableBytes: Long,
    val devKvmExists: Boolean,
    val devKvmReadable: Boolean,
    val devKvmWritable: Boolean,
    val selinuxStatus: String,
    val nativeLibraryDir: String,
    val qemuBinaryPresent: Boolean,
    val qemuBinaryPath: String?,
    val qemuBinaryExecutable: Boolean,
    val executionVerdict: HostExecutionVerdict,
    val verdictReason: String,
    val kvmVsTcgExplanation: String,
    val probedAtMs: Long,
    val avfStatus: String = "Not probed"
)

object FormatUtils {
    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.1f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}

class HostCapabilityProber(private val context: Context) {

    fun probe(): HostCapabilityReport {
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        val isArm64 = abis.any { it.equals("arm64-v8a", ignoreCase = true) }

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val statFs = StatFs(context.filesDir.absolutePath)
        val availStorage = statFs.availableBytes
        val totalStorage = statFs.totalBytes

        val cpuInfo = readCpuInfo()
        val kvmFile = File("/dev/kvm")
        val kvmExists = runCatching { kvmFile.exists() }.getOrDefault(false)
        val kvmRead = runCatching { kvmFile.canRead() }.getOrDefault(false)
        val kvmWrite = runCatching { kvmFile.canWrite() }.getOrDefault(false)

        val selinuxStatus = probeSelinux()
        val nativeLibDir = context.applicationInfo.nativeLibraryDir ?: ""

        val candidateNames = listOf(
            "libqemu-system-aarch64.so",
            "libqemu_system_aarch64.so",
            "qemu-system-aarch64"
        )
        val foundBinary = candidateNames
            .flatMap { name ->
                listOfNotNull(
                    nativeLibDir.takeIf { it.isNotBlank() }?.let { File(it, name) },
                    File(context.filesDir, "bin/$name")
                )
            }
            .firstOrNull { it.exists() && it.isFile }

        val qemuPresent = foundBinary != null
        val qemuExecutable = foundBinary?.canExecute() == true

        val minRamRequired = 1024L * 1024L * 1024L // 1 GB available RAM recommended
        val minStorageRequired = 256L * 1024L * 1024L // 256 MB minimum host headroom for metadata + sparse blocks

        val (verdict, reason) = when {
            !isArm64 -> HostExecutionVerdict.GUEST_CONFIGURATION_UNSUPPORTED to
                "Host ABI (${abis.joinToString()}) does not expose arm64-v8a; ARM64 Exynos 8890 guest requires ARM64 host or cross-arch TCG."
            memInfo.totalMem > 0 && memInfo.availMem < minRamRequired && availStorage < minStorageRequired ->
                HostExecutionVerdict.INSUFFICIENT_RESOURCES to
                    "Available host RAM (${FormatUtils.formatBytes(memInfo.availMem)}) or storage (${FormatUtils.formatBytes(availStorage)}) is below safe VM allocation headroom."
            !qemuPresent -> HostExecutionVerdict.BACKEND_UNAVAILABLE to
                "No packaged QEMU aarch64 binary found in nativeLibraryDir ($nativeLibDir) or app bin/. Host capabilities, storage allocation, and firmware inspection remain operational, while live guest CPU execution requires a compiled QEMU binary."
            !qemuExecutable -> HostExecutionVerdict.BACKEND_UNAVAILABLE to
                "QEMU binary found at ${foundBinary?.absolutePath}, but execute permission is blocked by Android SELinux / W^X policy."
            kvmExists && kvmRead && kvmWrite -> HostExecutionVerdict.HARDWARE_ACCELERATION_AVAILABLE to
                "/dev/kvm is accessible and native QEMU binary is executable."
            else -> HostExecutionVerdict.SOFTWARE_EMULATION_AVAILABLE to
                "QEMU binary is executable via TCG software emulation. /dev/kvm is ${if (kvmExists) "present but inaccessible without root/SELinux grant" else "not exposed by host kernel"}."
        }

        val socHint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOfNotNull(
                Build.SOC_MANUFACTURER.takeIf { it.isNotBlank() && it != "unknown" },
                Build.SOC_MODEL.takeIf { it.isNotBlank() && it != "unknown" },
                Build.HARDWARE
            ).distinct().joinToString(" / ")
        } else {
            Build.HARDWARE
        }

        val explanation = buildString {
            append("Hardware Acceleration (KVM) executes guest ARM64 instructions directly on host CPU cores via /dev/kvm ioctls, achieving near-native speed but requiring kernel KVM support and device-node access (typically restricted on unrooted Android phones by SELinux). ")
            append("Software Emulation (QEMU TCG) dynamically translates guest instructions into host instructions inside an unprivileged user-space process without /dev/kvm, allowing execution on unrooted hosts at the cost of higher CPU overhead and W^X JIT memory constraints.")
        }

        return HostCapabilityReport(
            deviceManufacturer = Build.MANUFACTURER,
            deviceModel = Build.MODEL,
            hardwareBoard = Build.BOARD,
            socHint = socHint,
            androidVersion = Build.VERSION.RELEASE ?: "Unknown",
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = abis,
            isArm64Host = isArm64,
            cpuCoresDetected = Runtime.getRuntime().availableProcessors(),
            cpuFeaturesSummary = cpuInfo,
            totalRamBytes = memInfo.totalMem,
            availableRamBytes = memInfo.availMem,
            lowMemoryState = memInfo.lowMemory,
            appStorageTotalBytes = totalStorage,
            appStorageAvailableBytes = availStorage,
            devKvmExists = kvmExists,
            devKvmReadable = kvmRead,
            devKvmWritable = kvmWrite,
            selinuxStatus = selinuxStatus,
            nativeLibraryDir = nativeLibDir,
            qemuBinaryPresent = qemuPresent,
            qemuBinaryPath = foundBinary?.absolutePath,
            qemuBinaryExecutable = qemuExecutable,
            executionVerdict = verdict,
            verdictReason = reason,
            kvmVsTcgExplanation = explanation,
            probedAtMs = System.currentTimeMillis(),
            avfStatus = AvfProbe.describe(context)
        )
    }

    private fun readCpuInfo(): String {
        return runCatching {
            val file = File("/proc/cpuinfo")
            if (!file.exists() || !file.canRead()) return "Restricted by /proc permissions"
            val lines = file.readLines()
            val features = lines.firstOrNull { it.startsWith("Features", ignoreCase = true) }
                ?.substringAfter(":")?.trim()
            val implementer = lines.firstOrNull { it.startsWith("CPU implementer", ignoreCase = true) }
                ?.substringAfter(":")?.trim()
            val part = lines.firstOrNull { it.startsWith("CPU part", ignoreCase = true) }
                ?.substringAfter(":")?.trim()
            listOfNotNull(
                implementer?.let { "Impl $it" },
                part?.let { "Part $it" },
                features?.take(96)?.let { "ISA: $it" }
            ).joinToString(" | ").ifBlank { "Readable (${lines.size} lines)" }
        }.getOrElse { "Unavailable (${it.javaClass.simpleName})" }
    }

    private fun probeSelinux(): String {
        val enforceFile = File("/sys/fs/selinux/enforce")
        return runCatching {
            when {
                !enforceFile.exists() -> "Status file not visible"
                !enforceFile.canRead() -> "Enforcing (read restricted by SELinux policy)"
                enforceFile.readText().trim() == "1" -> "Enforcing (1)"
                else -> "Permissive (0)"
            }
        }.getOrElse { "Restricted (${it.javaClass.simpleName})" }
    }
}
