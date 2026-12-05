package com.example.virtual_storage

import android.content.Context
import android.system.Os
import com.example.device_profiles.PartitionSpec
import com.example.device_profiles.SamsungVariantProfile
import com.example.logging.EngineeringLogger
import com.example.logging.LogCategory
import com.example.logging.LogLevel
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class VirtualPartitionRecord(
    val name: String,
    val slot: String,
    val offsetBytes: Long,
    val maxSizeBytes: Long,
    val writtenBytes: Long,
    val sha256: String,
    val sourcePackageName: String,
    val flashedAtMs: Long
)

data class VmSnapshotInfo(
    val id: String,
    val label: String,
    val createdAtMs: Long,
    val metadataBackupPath: String,
    val recordedPartitions: Int
)

data class VirtualStorageStatus(
    val vmId: String,
    val diskFilePath: String,
    val diskExists: Boolean,
    val logicalCapacityBytes: Long,
    val allocatedHostBytes: Long,
    val partitions: List<VirtualPartitionRecord>,
    val snapshots: List<VmSnapshotInfo>,
    val integrityOk: Boolean
)

class VirtualStorageManager(
    private val context: Context,
    private val logger: EngineeringLogger
) {
    private val vmsRootDir: File
        get() = File(context.filesDir, "vms").apply { mkdirs() }

    private fun safeVmDir(vmId: String): File {
        val sanitized = vmId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val dir = File(vmsRootDir, sanitized)
        val canonicalBase = vmsRootDir.canonicalPath
        val canonicalTarget = dir.canonicalPath
        require(canonicalTarget.startsWith(canonicalBase + File.separator)) {
            "Invalid VM storage path traversal attempt"
        }
        return dir.apply { mkdirs() }
    }

    suspend fun ensureSparseDiskInitialized(
        vmId: String,
        variant: SamsungVariantProfile,
        logicalCapacityGb: Int = 64
    ): VirtualStorageStatus = withContext(Dispatchers.IO) {
        val dir = safeVmDir(vmId)
        val diskFile = File(dir, "disk.img")
        val logicalBytes = logicalCapacityGb.toLong() * 1024L * 1024L * 1024L

        if (!diskFile.exists() || diskFile.length() != logicalBytes) {
            RandomAccessFile(diskFile, "rw").use { raf ->
                raf.setLength(logicalBytes)
                raf.fd.sync()
            }
            logger.log(
                LogLevel.VERIFIED,
                LogCategory.STORAGE,
                "Initialized ${logicalCapacityGb} GB sparse virtual disk for $vmId",
                "Path=${diskFile.absolutePath}, HostAllocated=${measureActualHostBytes(diskFile)} B"
            )
        }

        val existingMeta = readMetadata(dir)
        if (existingMeta == null) {
            val initialPartitions = buildInitialPartitionLayout(variant.partitions)
            writeMetadataAtomic(dir, logicalBytes, initialPartitions, emptyList())
        }
        getStorageStatus(vmId)
    }

    suspend fun getStorageStatus(vmId: String): VirtualStorageStatus = withContext(Dispatchers.IO) {
        val dir = safeVmDir(vmId)
        val diskFile = File(dir, "disk.img")
        val meta = readMetadata(dir)
        val logical = meta?.first ?: diskFile.length()
        val partitions = meta?.second ?: emptyList()
        val snapshots = meta?.third ?: emptyList()
        val hostBytes = if (diskFile.exists()) measureActualHostBytes(diskFile) else 0L

        VirtualStorageStatus(
            vmId = vmId,
            diskFilePath = diskFile.absolutePath,
            diskExists = diskFile.exists(),
            logicalCapacityBytes = logical,
            allocatedHostBytes = hostBytes,
            partitions = partitions,
            snapshots = snapshots,
            integrityOk = diskFile.exists() && diskFile.length() >= logical
        )
    }

    suspend fun writePartitionFromStream(
        vmId: String,
        partitionName: String,
        slot: String,
        sourcePackageName: String,
        inputStream: InputStream,
        expectedBytes: Long,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): VirtualPartitionRecord = withContext(Dispatchers.IO) {
        val dir = safeVmDir(vmId)
        val diskFile = File(dir, "disk.img")
        require(diskFile.exists()) { "Virtual disk not initialized for $vmId" }

        val meta = readMetadata(dir)
            ?: throw IllegalStateException("Missing virtual storage metadata for $vmId")
        val partitions = meta.second.toMutableList()
        val targetIndex = partitions.indexOfFirst { it.name.equals(partitionName, ignoreCase = true) }
        val targetPartition = if (targetIndex >= 0) {
            partitions[targetIndex]
        } else {
            val nextOffset = (partitions.maxOfOrNull { it.offsetBytes + it.maxSizeBytes } ?: (1024L * 1024L))
            val mib = 1024L * 1024L
            val fallbackMax = ((maxOf(64L * mib, expectedBytes) + mib - 1) / mib) * mib
            VirtualPartitionRecord(
                name = partitionName.uppercase(),
                slot = slot,
                offsetBytes = nextOffset,
                maxSizeBytes = fallbackMax,
                writtenBytes = 0L,
                sha256 = "",
                sourcePackageName = sourcePackageName,
                flashedAtMs = 0L
            ).also { partitions.add(it) }
        }

        if (expectedBytes > targetPartition.maxSizeBytes) {
            throw IllegalArgumentException(
                "Payload (${expectedBytes} B) exceeds virtual partition ${targetPartition.name} limit (${targetPartition.maxSizeBytes} B)"
            )
        }

        // Check if payload begins with Android Sparse header (0xED26FF3A)
        val headBuf = ByteArray(28)
        val headRead = readExact(inputStream, headBuf)
        val writeDigest = MessageDigest.getInstance("SHA-256")
        var totalWritten = 0L

        RandomAccessFile(diskFile, "rw").use { raf ->
            raf.seek(targetPartition.offsetBytes)

            if (headRead == 28 && isSparseMagic(headBuf)) {
                totalWritten = unsparseToRandomAccess(
                    header = headBuf,
                    stream = inputStream,
                    raf = raf,
                    baseOffset = targetPartition.offsetBytes,
                    maxBytes = targetPartition.maxSizeBytes,
                    digest = writeDigest,
                    onProgress = { w -> onProgress(w, expectedBytes) }
                )
            } else {
                val buf = ByteArray(65536)
                if (headRead > 0) {
                    raf.write(headBuf, 0, headRead)
                    writeDigest.update(headBuf, 0, headRead)
                    totalWritten += headRead
                }
                while (totalWritten < expectedBytes) {
                    coroutineContext.ensureActive()
                    val toRead = minOf(buf.size.toLong(), expectedBytes - totalWritten).toInt()
                    val n = inputStream.read(buf, 0, toRead)
                    if (n <= 0) break
                    raf.write(buf, 0, n)
                    writeDigest.update(buf, 0, n)
                    totalWritten += n
                    onProgress(totalWritten, expectedBytes)
                }
            }
            raf.fd.sync()
        }

        val writtenSha = writeDigest.digest().toHex()
        // Read-back verification from disk.img
        val readBackDigest = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(diskFile, "r").use { raf ->
            raf.seek(targetPartition.offsetBytes)
            val buf = ByteArray(65536)
            var rem = totalWritten
            while (rem > 0L) {
                coroutineContext.ensureActive()
                val n = raf.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                if (n <= 0) break
                readBackDigest.update(buf, 0, n)
                rem -= n
            }
        }
        val readBackSha = readBackDigest.digest().toHex()
        if (writtenSha != readBackSha) {
            throw IllegalStateException("Read-back verification failed for partition ${targetPartition.name}")
        }

        val updated = targetPartition.copy(
            slot = slot,
            writtenBytes = totalWritten,
            sha256 = readBackSha,
            sourcePackageName = sourcePackageName,
            flashedAtMs = System.currentTimeMillis()
        )
        val idx = partitions.indexOfFirst { it.name == updated.name }
        if (idx >= 0) partitions[idx] = updated else partitions.add(updated)
        writeMetadataAtomic(dir, meta.first, partitions, meta.third)
        updated
    }

    suspend fun createSnapshot(vmId: String, label: String): VmSnapshotInfo = withContext(Dispatchers.IO) {
        val dir = safeVmDir(vmId)
        val metaFile = File(dir, "metadata.json")
        require(metaFile.exists()) { "No storage metadata found for $vmId" }
        val meta = readMetadata(dir)!!
        val snapId = "snap_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val snapDir = File(dir, "snapshots/$snapId").apply { mkdirs() }
        val backupMeta = File(snapDir, "metadata.json")
        metaFile.copyTo(backupMeta, overwrite = true)

        val snapInfo = VmSnapshotInfo(
            id = snapId,
            label = label.ifBlank { "Snapshot ${meta.third.size + 1}" },
            createdAtMs = System.currentTimeMillis(),
            metadataBackupPath = backupMeta.absolutePath,
            recordedPartitions = meta.second.count { it.writtenBytes > 0 }
        )
        val updatedSnaps = listOf(snapInfo) + meta.third
        writeMetadataAtomic(dir, meta.first, meta.second, updatedSnaps)
        logger.log(LogLevel.INFO, LogCategory.STORAGE, "Created snapshot ${snapInfo.label} for $vmId")
        snapInfo
    }

    suspend fun restoreSnapshot(vmId: String, snapshotId: String): Boolean = withContext(Dispatchers.IO) {
        val dir = safeVmDir(vmId)
        val meta = readMetadata(dir) ?: return@withContext false
        val snap = meta.third.firstOrNull { it.id == snapshotId } ?: return@withContext false
        val backupFile = File(snap.metadataBackupPath)
        if (!backupFile.exists()) return@withContext false

        val restored = parseMetadataJson(backupFile.readText()) ?: return@withContext false
        writeMetadataAtomic(dir, restored.first, restored.second, meta.third)
        logger.log(LogLevel.VERIFIED, LogCategory.STORAGE, "Restored metadata snapshot ${snap.label} on $vmId")
        true
    }

    suspend fun verifyStorageIntegrity(vmId: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val dir = safeVmDir(vmId)
        val diskFile = File(dir, "disk.img")
        if (!diskFile.exists()) return@withContext false to "Virtual disk image missing."
        val meta = readMetadata(dir) ?: return@withContext false to "Crash-safe metadata missing."
        val flashed = meta.second.filter { it.writtenBytes > 0 && it.sha256.isNotBlank() }
        if (flashed.isEmpty()) {
            return@withContext true to "Sparse disk file intact (${meta.first / (1024 * 1024 * 1024)} GB logical). No flashed partitions yet."
        }
        RandomAccessFile(diskFile, "r").use { raf ->
            val buf = ByteArray(65536)
            for (part in flashed) {
                coroutineContext.ensureActive()
                raf.seek(part.offsetBytes)
                val digest = MessageDigest.getInstance("SHA-256")
                var rem = part.writtenBytes
                while (rem > 0L) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                    rem -= n
                }
                val actual = digest.digest().toHex()
                if (actual != part.sha256) {
                    return@withContext false to "Checksum mismatch on partition ${part.name}."
                }
            }
        }
        true to "Verified ${flashed.size} flashed partition checksums against sparse virtual disk."
    }

    suspend fun deleteVmStorage(vmId: String): Boolean = withContext(Dispatchers.IO) {
        val dir = safeVmDir(vmId)
        val deleted = dir.deleteRecursively()
        logger.log(LogLevel.WARN, LogCategory.STORAGE, "Deleted isolated virtual storage for $vmId (result=$deleted)")
        deleted
    }

    private fun buildInitialPartitionLayout(specs: List<PartitionSpec>): List<VirtualPartitionRecord> {
        var cursor = 4L * 1024L * 1024L // 4 MB GPT/PIT reserve
        return specs.map { spec ->
            val sizeBytes = spec.sizeMb * 1024L * 1024L
            val rec = VirtualPartitionRecord(
                name = spec.name,
                slot = spec.slot,
                offsetBytes = cursor,
                maxSizeBytes = sizeBytes,
                writtenBytes = 0L,
                sha256 = "",
                sourcePackageName = "",
                flashedAtMs = 0L
            )
            cursor += sizeBytes
            rec
        }
    }

    private fun measureActualHostBytes(file: File): Long {
        return runCatching {
            val st = Os.stat(file.absolutePath)
            st.st_blocks * 512L
        }.getOrElse { file.length() }
    }

    private fun readMetadata(dir: File): Triple<Long, List<VirtualPartitionRecord>, List<VmSnapshotInfo>>? {
        val file = File(dir, "metadata.json")
        if (!file.exists()) return null
        return runCatching { parseMetadataJson(file.readText()) }.getOrNull()
    }

    private fun parseMetadataJson(raw: String): Triple<Long, List<VirtualPartitionRecord>, List<VmSnapshotInfo>>? {
        val root = JSONObject(raw)
        val logical = root.optLong("logicalCapacityBytes", 64L * 1024 * 1024 * 1024)
        val partsArr = root.optJSONArray("partitions") ?: JSONArray()
        val parts = (0 until partsArr.length()).map { i ->
            val o = partsArr.getJSONObject(i)
            VirtualPartitionRecord(
                name = o.getString("name"),
                slot = o.getString("slot"),
                offsetBytes = o.getLong("offsetBytes"),
                maxSizeBytes = o.getLong("maxSizeBytes"),
                writtenBytes = o.getLong("writtenBytes"),
                sha256 = o.optString("sha256", ""),
                sourcePackageName = o.optString("sourcePackageName", ""),
                flashedAtMs = o.optLong("flashedAtMs", 0L)
            )
        }
        val snapsArr = root.optJSONArray("snapshots") ?: JSONArray()
        val snaps = (0 until snapsArr.length()).map { i ->
            val o = snapsArr.getJSONObject(i)
            VmSnapshotInfo(
                id = o.getString("id"),
                label = o.getString("label"),
                createdAtMs = o.getLong("createdAtMs"),
                metadataBackupPath = o.getString("metadataBackupPath"),
                recordedPartitions = o.getInt("recordedPartitions")
            )
        }
        return Triple(logical, parts, snaps)
    }

    private fun writeMetadataAtomic(
        dir: File,
        logicalBytes: Long,
        partitions: List<VirtualPartitionRecord>,
        snapshots: List<VmSnapshotInfo>
    ) {
        runCatching { GptWriter.write(File(dir, "disk.img"), logicalBytes, partitions, dir.name) }
            .onFailure { android.util.Log.e("DragonDroid", "GPT write failed", it) }
        val root = JSONObject().apply {
            put("logicalCapacityBytes", logicalBytes)
            put("updatedAtMs", System.currentTimeMillis())
            put("partitions", JSONArray().apply {
                partitions.forEach { p ->
                    put(JSONObject().apply {
                        put("name", p.name)
                        put("slot", p.slot)
                        put("offsetBytes", p.offsetBytes)
                        put("maxSizeBytes", p.maxSizeBytes)
                        put("writtenBytes", p.writtenBytes)
                        put("sha256", p.sha256)
                        put("sourcePackageName", p.sourcePackageName)
                        put("flashedAtMs", p.flashedAtMs)
                    })
                }
            })
            put("snapshots", JSONArray().apply {
                snapshots.forEach { s ->
                    put(JSONObject().apply {
                        put("id", s.id)
                        put("label", s.label)
                        put("createdAtMs", s.createdAtMs)
                        put("metadataBackupPath", s.metadataBackupPath)
                        put("recordedPartitions", s.recordedPartitions)
                    })
                }
            })
        }
        val tmp = File(dir, "metadata.json.tmp")
        val target = File(dir, "metadata.json")
        FileOutputStream(tmp).use { fos ->
            fos.write(root.toString(2).toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private suspend fun unsparseToRandomAccess(
        header: ByteArray,
        stream: InputStream,
        raf: RandomAccessFile,
        baseOffset: Long,
        maxBytes: Long,
        digest: MessageDigest,
        onProgress: (Long) -> Unit
    ): Long {
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(8)
        val fileHdrSz = bb.short.toInt() and 0xFFFF
        val chunkHdrSz = bb.short.toInt() and 0xFFFF
        val blockSize = bb.int
        bb.int // total_blks
        val totalChunks = bb.int
        if (fileHdrSz > 28) {
            skipFully(stream, (fileHdrSz - 28).toLong())
        }

        var writtenOffset = 0L
        val chunkHdr = ByteArray(maxOf(12, chunkHdrSz))
        val buf = ByteArray(65536)

        for (c in 0 until totalChunks) {
            coroutineContext.ensureActive()
            val n = readExact(stream, chunkHdr)
            if (n < 12) break
            val cb = ByteBuffer.wrap(chunkHdr).order(ByteOrder.LITTLE_ENDIAN)
            val chunkType = cb.short.toInt() and 0xFFFF
            cb.short // reserved
            val chunkBlocks = cb.int.toLong() and 0xFFFFFFFFL
            val totalSz = cb.int.toLong() and 0xFFFFFFFFL
            val dataBytes = maxOf(0L, totalSz - chunkHdrSz)
            val outBytes = chunkBlocks * blockSize.toLong()

            if (writtenOffset + outBytes > maxBytes) {
                throw IllegalArgumentException("Unsparsed partition exceeds partition boundary")
            }

            when (chunkType) {
                0xCAC1 -> { // RAW
                    var rem = dataBytes
                    while (rem > 0L) {
                        val r = stream.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                        if (r <= 0) break
                        raf.write(buf, 0, r)
                        digest.update(buf, 0, r)
                        rem -= r
                        writtenOffset += r
                        onProgress(writtenOffset)
                    }
                }
                0xCAC2 -> { // FILL
                    val fillBytes = ByteArray(4)
                    readExact(stream, fillBytes)
                    if (dataBytes > 4) skipFully(stream, dataBytes - 4)
                    val pattern = ByteArray(minOf(65536L, outBytes).toInt())
                    for (i in pattern.indices) pattern[i] = fillBytes[i % 4]
                    var rem = outBytes
                    while (rem > 0L) {
                        val w = minOf(pattern.size.toLong(), rem).toInt()
                        raf.write(pattern, 0, w)
                        digest.update(pattern, 0, w)
                        rem -= w
                        writtenOffset += w
                    }
                    onProgress(writtenOffset)
                }
                0xCAC3 -> { // DONT_CARE - advance sparse pointer without allocating host blocks!
                    if (dataBytes > 0) skipFully(stream, dataBytes)
                    writtenOffset += outBytes
                    raf.seek(baseOffset + writtenOffset)
                    onProgress(writtenOffset)
                }
                else -> {
                    if (dataBytes > 0) skipFully(stream, dataBytes)
                    writtenOffset += outBytes
                }
            }
        }
        return writtenOffset
    }

    private fun readExact(stream: InputStream, dest: ByteArray): Int {
        var off = 0
        while (off < dest.size) {
            val n = stream.read(dest, off, dest.size - off)
            if (n <= 0) break
            off += n
        }
        return off
    }

    private fun skipFully(stream: InputStream, bytes: Long) {
        var rem = bytes
        val trash = ByteArray(8192)
        while (rem > 0L) {
            val n = stream.read(trash, 0, minOf(trash.size.toLong(), rem).toInt())
            if (n <= 0) break
            rem -= n
        }
    }

    private fun isSparseMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        return ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int == 0xED26FF3A.toInt()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
