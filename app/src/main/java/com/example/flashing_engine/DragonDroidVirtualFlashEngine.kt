package com.example.flashing_engine

import android.content.Context
import android.net.Uri
import com.example.device_profiles.SamsungVariantProfile
import com.example.firmware_engine.FirmwareAnalysisResult
import com.example.firmware_engine.FirmwareSlot
import com.example.firmware_engine.StreamingFirmwareParser
import com.example.logging.EngineeringLogger
import com.example.logging.LogCategory
import com.example.logging.LogLevel
import com.example.persistence.FlashOperationEntity
import com.example.virtual_storage.VirtualPartitionRecord
import com.example.virtual_storage.VirtualStorageManager
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import net.jpountz.lz4.LZ4FrameInputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class FlashProgress(
    val fraction: Float,
    val stage: String,
    val activeEntry: String
)

data class FlashExecutionResult(
    val operation: FlashOperationEntity,
    val success: Boolean,
    val flashedPartitions: List<VirtualPartitionRecord>,
    val rollbackPerformed: Boolean,
    val logs: List<String>
)

class DragonDroidVirtualFlashEngine(
    private val context: Context,
    private val storageManager: VirtualStorageManager,
    private val logger: EngineeringLogger
) {
    /**
     * DragonDroid Virtual Flash Engine writes validated firmware components strictly
     * into isolated VM sparse storage. It intentionally does NOT claim official Samsung
     * USB Odin protocol certification because physical Odin targets hardware USB bulk endpoints.
     */
    suspend fun executeVirtualFlash(
        vmId: String,
        targetVariant: SamsungVariantProfile,
        firmware: FirmwareAnalysisResult,
        requestedSlot: FirmwareSlot,
        onProgress: (FlashProgress) -> Unit
    ): FlashExecutionResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val opLogs = mutableListOf<String>()
        fun record(msg: String, level: LogLevel = LogLevel.INFO) {
            opLogs.add(msg)
            logger.log(level, LogCategory.FLASH, msg)
        }

        record("DragonDroid Virtual Flash Engine initialized for VM=$vmId (${targetVariant.modelNumber} / ${targetVariant.codename})")
        onProgress(FlashProgress(0.05f, "Validating target variant & package", firmware.fileName))

        // Step 1: Compatibility gate
        if (firmware.fileName.contains("G930U", true) && targetVariant.modelNumber == "SM-G930F") {
            val err = "Aborted: Package appears to target Snapdragon SM-G930U, incompatible with Exynos 8890 SM-G930F."
            record(err, LogLevel.ERROR)
            return@withContext failResult(vmId, firmware, requestedSlot, startedAt, err, false, opLogs)
        }
        if (firmware.md5Verified == false) {
            val err = "Aborted: TAR.MD5 checksum verification failed. Refusing to flash corrupted archive."
            record(err, LogLevel.ERROR)
            return@withContext failResult(vmId, firmware, requestedSlot, startedAt, err, false, opLogs)
        }

        // Step 2: Prepare isolated VM storage and pre-flash rollback snapshot
        onProgress(FlashProgress(0.12f, "Preparing isolated 64 GB sparse virtual storage", "disk.img"))
        storageManager.ensureSparseDiskInitialized(vmId, targetVariant)
        val preFlashSnapshot = storageManager.createSnapshot(vmId, "Pre-Flash Rollback (${requestedSlot.name})")
        record("Created rollback checkpoint ${preFlashSnapshot.id}")

        // Step 3: Stream entries into isolated virtual disk
        val uri = Uri.parse(firmware.uriString)
        val flashedRecords = mutableListOf<VirtualPartitionRecord>()
        var rollbackTriggered = false

        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when (firmware.format) {
                    "TAR", "TAR.MD5" -> {
                        flashTarStream(
                            stream = stream,
                            vmId = vmId,
                            slot = requestedSlot,
                            packageName = firmware.fileName,
                            totalSize = firmware.sizeBytes,
                            onProgress = onProgress,
                            onRecord = { rec ->
                                flashedRecords.add(rec)
                                record("Verified write: ${rec.name} (${rec.writtenBytes} B) SHA-256=${rec.sha256.take(16)}...", LogLevel.VERIFIED)
                            }
                        )
                    }
                    "ZIP" -> {
                        // Samsung firmware .zip = BL_/AP_/CP_/CSC_ .tar.md5 files. A VM only needs AP_ and CSC_.
                        var flashedAny = false
                        ZipInputStream(stream).use { zis ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val ze = zis.nextEntry ?: break
                                val base = ze.name.substringAfterLast('/')
                                val isTar = base.endsWith(".tar.md5", true) || base.endsWith(".tar", true)
                                val wanted = base.startsWith("AP_", true) ||
                                    base.startsWith("CSC_", true) || base.startsWith("HOME_CSC_", true)
                                if (ze.isDirectory || !isTar || !wanted) {
                                    record("Skipping ${ze.name} (not needed by a virtual phone)")
                                    continue
                                }
                                record("Flashing package ${ze.name}")
                                flashTarStream(
                                    stream = zis,
                                    vmId = vmId,
                                    slot = requestedSlot,
                                    packageName = base,
                                    totalSize = if (ze.size > 0) ze.size else firmware.sizeBytes,
                                    onProgress = onProgress,
                                    onRecord = { rec ->
                                        flashedRecords.add(rec)
                                        record("Verified write: ${rec.name} (${rec.writtenBytes} B) SHA-256=${rec.sha256.take(16)}...", LogLevel.VERIFIED)
                                    }
                                )
                                flashedAny = true
                            }
                        }
                        if (!flashedAny) throw IllegalStateException("No AP_/CSC_ .tar.md5 found inside the zip")
                    }
                    "PIT" -> {
                        val rec = storageManager.writePartitionFromStream(
                            vmId = vmId,
                            partitionName = "PIT",
                            slot = "PIT",
                            sourcePackageName = firmware.fileName,
                            inputStream = stream,
                            expectedBytes = firmware.sizeBytes
                        )
                        flashedRecords.add(rec)
                        record("Verified PIT table write (${rec.writtenBytes} B)", LogLevel.VERIFIED)
                    }
                    else -> {
                        val partName = StreamingFirmwareParser.mapEntryToPartition(firmware.fileName) ?: "USER_IMAGE"
                        val rec = storageManager.writePartitionFromStream(
                            vmId = vmId,
                            partitionName = partName,
                            slot = requestedSlot.name,
                            sourcePackageName = firmware.fileName,
                            inputStream = stream,
                            expectedBytes = firmware.sizeBytes
                        ) { written, total ->
                            val frac = if (total > 0) 0.15f + 0.75f * (written.toFloat() / total) else 0.5f
                            onProgress(FlashProgress(frac, "Writing $partName", firmware.fileName))
                        }
                        flashedRecords.add(rec)
                        record("Verified raw/sparse image write to $partName (${rec.writtenBytes} B)", LogLevel.VERIFIED)
                    }
                }
            } ?: throw IllegalStateException("Cannot reopen SAF URI for flashing: ${firmware.uriString}")

            if (flashedRecords.isEmpty()) {
                throw IllegalStateException("No flashable partition images were matched inside ${firmware.fileName}")
            }

            onProgress(FlashProgress(0.95f, "Running post-flash storage integrity audit", "disk.img"))
            val (integrityOk, integrityMsg) = storageManager.verifyStorageIntegrity(vmId)
            if (!integrityOk) {
                throw IllegalStateException("Post-flash verification failed: $integrityMsg")
            }
            record("Post-flash verification passed: $integrityMsg", LogLevel.VERIFIED)
            onProgress(FlashProgress(1f, "Virtual flash complete", firmware.fileName))

            val combinedSha = flashedRecords.joinToString(",") { "${it.name}:${it.sha256.take(12)}" }
            val totalWritten = flashedRecords.sumOf { it.writtenBytes }
            val op = FlashOperationEntity(
                id = UUID.randomUUID().toString(),
                vmId = vmId,
                firmwarePackageId = firmware.id,
                slot = requestedSlot.name,
                status = if (firmware.isDiagnosticPackage) "DIAGNOSTIC_FLASH_VERIFIED" else "VIRTUAL_FLASH_VERIFIED",
                bytesWritten = totalWritten,
                verifiedSha256 = combinedSha,
                summary = "Flashed ${flashedRecords.size} partition(s) into isolated VM disk (${totalWritten} B verified).",
                startedAtMs = startedAt,
                completedAtMs = System.currentTimeMillis()
            )
            return@withContext FlashExecutionResult(op, true, flashedRecords, false, opLogs)
        } catch (t: Throwable) {
            record("Flash error: ${t.message}. Executing metadata rollback...", LogLevel.ERROR)
            rollbackTriggered = storageManager.restoreSnapshot(vmId, preFlashSnapshot.id)
            record("Rollback status: $rollbackTriggered", LogLevel.WARN)
            return@withContext failResult(
                vmId, firmware, requestedSlot, startedAt, t.message ?: "Flash failed", rollbackTriggered, opLogs
            )
        }
    }

    private suspend fun flashTarStream(
        stream: InputStream,
        vmId: String,
        slot: FirmwareSlot,
        packageName: String,
        totalSize: Long,
        onProgress: (FlashProgress) -> Unit,
        onRecord: (VirtualPartitionRecord) -> Unit
    ) {
        val header = ByteArray(512)
        var zeroBlocks = 0
        var processedBytes = 0L

        while (true) {
            coroutineContext.ensureActive()
            val n = readFully(stream, header)
            if (n < 512) break
            processedBytes += n
            if (header.all { it == 0.toByte() }) {
                zeroBlocks++
                if (zeroBlocks >= 2) break
                continue
            }
            zeroBlocks = 0
            val rawName = extractString(header, 0, 100).substringAfterLast('/')
            val entrySize = extractOctal(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()
            val padded = ((entrySize + 511L) / 512L) * 512L
            val padTrail = padded - entrySize

            if ((typeFlag == '0' || typeFlag == '\u0000') && entrySize > 0) {
                val mappedPartition = StreamingFirmwareParser.mapEntryToPartition(rawName)
                if (mappedPartition != null) {
                    val bounded = BoundedEntryInputStream(stream, entrySize)
                    val isLz4 = rawName.endsWith(".lz4", ignoreCase = true)
                    var tmpFile: File? = null
                    val source: InputStream
                    val expected: Long
                    if (isLz4) {
                        // Samsung (Android 7+) ships partitions as LZ4 frames. Decompress to a temp file first
                        // so the writer knows the real size and can still detect sparse images.
                        val tmp = File.createTempFile("dd_lz4_", ".img", context.cacheDir)
                        tmpFile = tmp
                        onProgress(FlashProgress(0.15f, "Decompressing $rawName (LZ4)", rawName))
                        LZ4FrameInputStream(bounded).use { src ->
                            tmp.outputStream().buffered(1 shl 20).use { out ->
                                val buf = ByteArray(1 shl 20)
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val n = src.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                        skipBytes(stream, bounded.remainingBytes())
                        source = tmp.inputStream().buffered(1 shl 20)
                        expected = tmp.length()
                    } else {
                        source = bounded
                        expected = entrySize
                    }
                    try {
                        val rec = storageManager.writePartitionFromStream(
                            vmId = vmId,
                            partitionName = mappedPartition,
                            slot = slot.name,
                            sourcePackageName = packageName,
                            inputStream = source,
                            expectedBytes = expected
                        ) { w, total ->
                            val overall = if (totalSize > 0) (processedBytes + w).toFloat() / totalSize else 0.5f
                            onProgress(FlashProgress(overall.coerceIn(0.15f, 0.92f), "Flashing $mappedPartition", rawName))
                        }
                        onRecord(rec)
                    } finally {
                        if (isLz4) source.close()
                        tmpFile?.delete()
                    }
                    if (padTrail > 0) skipBytes(stream, padTrail)
                } else {
                    skipBytes(stream, padded)
                }
            } else {
                skipBytes(stream, padded)
            }
            processedBytes += padded
        }
    }

    private fun failResult(
        vmId: String,
        firmware: FirmwareAnalysisResult,
        slot: FirmwareSlot,
        startedAt: Long,
        errorMsg: String,
        rollback: Boolean,
        logs: List<String>
    ): FlashExecutionResult {
        val op = FlashOperationEntity(
            id = UUID.randomUUID().toString(),
            vmId = vmId,
            firmwarePackageId = firmware.id,
            slot = slot.name,
            status = "FAILED",
            bytesWritten = 0L,
            verifiedSha256 = "",
            summary = errorMsg,
            startedAtMs = startedAt,
            completedAtMs = System.currentTimeMillis()
        )
        return FlashExecutionResult(op, false, emptyList(), rollback, logs)
    }

    private class BoundedEntryInputStream(
        private val delegate: InputStream,
        private var remaining: Long
    ) : InputStream() {
        fun remainingBytes(): Long = remaining

        override fun read(): Int {
            if (remaining <= 0) return -1
            val b = delegate.read()
            if (b >= 0) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val toRead = minOf(len.toLong(), remaining).toInt()
            val n = delegate.read(b, off, toRead)
            if (n > 0) remaining -= n
            return n
        }
    }

    private fun readFully(stream: InputStream, buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) {
            val n = stream.read(buf, off, buf.size - off)
            if (n <= 0) break
            off += n
        }
        return off
    }

    private fun skipBytes(stream: InputStream, count: Long) {
        var rem = count
        val buf = ByteArray(8192)
        while (rem > 0L) {
            val n = stream.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
            if (n <= 0) break
            rem -= n
        }
    }

    private fun extractString(buf: ByteArray, off: Int, len: Int): String {
        val end = (off until off + len).firstOrNull { buf[it] == 0.toByte() } ?: (off + len)
        return String(buf, off, end - off, Charsets.UTF_8).trim()
    }

    private fun extractOctal(buf: ByteArray, off: Int, len: Int): Long {
        return extractString(buf, off, len).toLongOrNull(8) ?: 0L
    }
}
