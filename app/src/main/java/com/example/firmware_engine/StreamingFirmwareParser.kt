package com.example.firmware_engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.device_profiles.SamsungVariantProfile
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class StreamingFirmwareParser(private val context: Context) {

    suspend fun analyzeUri(
        uri: Uri,
        targetVariant: SamsungVariantProfile,
        isDiagnosticPackage: Boolean = false,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): FirmwareAnalysisResult = withContext(Dispatchers.IO) {
        val (fileName, reportedSize) = queryDisplayNameAndSize(uri)
        val lower = fileName.lowercase(Locale.US)
        val format = when {
            lower.endsWith(".tar.md5") -> "TAR.MD5"
            lower.endsWith(".tar") -> "TAR"
            lower.endsWith(".zip") -> "ZIP"
            lower.endsWith(".pit") -> "PIT"
            lower.endsWith(".img") -> "IMG"
            lower.endsWith(".bin") -> "BIN"
            else -> "BINARY"
        }

        onProgress(0.05f, "Opening stream for $fileName")

        context.contentResolver.openInputStream(uri)?.use { rawStream ->
            when (format) {
                "TAR.MD5", "TAR" -> parseTarStream(
                    rawStream, fileName, uri.toString(), reportedSize, format, targetVariant, isDiagnosticPackage, onProgress
                )
                "ZIP" -> parseZipStream(
                    rawStream, fileName, uri.toString(), reportedSize, targetVariant, isDiagnosticPackage, onProgress
                )
                "PIT" -> parseSinglePitStream(
                    rawStream, fileName, uri.toString(), reportedSize, targetVariant, isDiagnosticPackage, onProgress
                )
                else -> parseRawOrSparseImageStream(
                    rawStream, fileName, uri.toString(), reportedSize, format, targetVariant, isDiagnosticPackage, onProgress
                )
            }
        } ?: throw IllegalStateException("Unable to open input stream for $uri")
    }

    private suspend fun parseTarStream(
        stream: InputStream,
        fileName: String,
        uriString: String,
        reportedSize: Long,
        format: String,
        targetVariant: SamsungVariantProfile,
        isDiagnosticPackage: Boolean,
        onProgress: (Float, String) -> Unit
    ): FirmwareAnalysisResult {
        val shaDigest = MessageDigest.getInstance("SHA-256")
        val md5Digest = MessageDigest.getInstance("MD5")
        val tarOnlyMd5Digest = MessageDigest.getInstance("MD5")

        val entries = mutableListOf<ParsedArchiveEntry>()
        val pitEntries = mutableListOf<PitPartitionEntry>()
        var bootInfo: BootImageHeaderInfo? = null
        var sparseInfo: SparseImageHeaderInfo? = null

        var totalBytesRead = 0L
        val header = ByteArray(512)
        val copyBuffer = ByteArray(BUFFER_SIZE)
        var trailerBytes = ByteArray(0)
        var zeroBlocks = 0

        while (true) {
            coroutineContext.ensureActive()
            val read = readFully(stream, header)
            if (read <= 0) break

            shaDigest.update(header, 0, read)
            md5Digest.update(header, 0, read)
            totalBytesRead += read

            if (read < 512) {
                trailerBytes += header.copyOf(read)
                break
            }

            if (header.all { it == 0.toByte() }) {
                tarOnlyMd5Digest.update(header, 0, 512)
                zeroBlocks++
                if (zeroBlocks >= 2) {
                    // Remaining bytes after EOF blocks may contain Samsung .tar.md5 trailer
                    val rem = ByteArray(4096)
                    val remBuilder = mutableListOf<Byte>()
                    while (true) {
                        val n = stream.read(rem)
                        if (n <= 0) break
                        shaDigest.update(rem, 0, n)
                        md5Digest.update(rem, 0, n)
                        totalBytesRead += n
                        for (i in 0 until n) remBuilder.add(rem[i])
                    }
                    trailerBytes = remBuilder.toByteArray()
                    break
                }
                continue
            }

            zeroBlocks = 0
            tarOnlyMd5Digest.update(header, 0, 512)

            val entryName = extractTarString(header, 0, 100)
                .ifBlank { "unnamed_entry" }
                .substringAfterLast('/')
            val entrySize = parseTarOctal(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()

            val paddedSize = ((entrySize + 511L) / 512L) * 512L
            var remaining = paddedSize
            var entryBytesProcessed = 0L
            val headerProbe = ByteArray(minOf(4096L, entrySize).toInt())
            var probeCaptured = 0

            while (remaining > 0L) {
                coroutineContext.ensureActive()
                val chunk = minOf(BUFFER_SIZE.toLong(), remaining).toInt()
                val n = readFully(stream, copyBuffer, chunk)
                if (n <= 0) break
                shaDigest.update(copyBuffer, 0, n)
                md5Digest.update(copyBuffer, 0, n)
                tarOnlyMd5Digest.update(copyBuffer, 0, n)
                totalBytesRead += n

                val payloadAvail = minOf(n.toLong(), maxOf(0L, entrySize - entryBytesProcessed)).toInt()
                if (probeCaptured < headerProbe.size && payloadAvail > 0) {
                    val toCopy = minOf(headerProbe.size - probeCaptured, payloadAvail)
                    System.arraycopy(copyBuffer, 0, headerProbe, probeCaptured, toCopy)
                    probeCaptured += toCopy
                }
                entryBytesProcessed += n
                remaining -= n

                if (reportedSize > 0) {
                    val pct = (totalBytesRead.toFloat() / reportedSize.toFloat()).coerceIn(0.05f, 0.95f)
                    onProgress(pct, "Streaming $entryName")
                }
            }

            if (typeFlag == '0' || typeFlag == '\u0000') {
                val lowerEntry = entryName.lowercase(Locale.US)
                val probeSlice = headerProbe.copyOf(probeCaptured)
                var hint = "Raw Binary"
                var summary = "${entrySize} bytes"

                if (lowerEntry.endsWith(".pit") || isPitMagic(probeSlice)) {
                    val parsedPit = parsePitBytes(probeSlice)
                    if (parsedPit.isNotEmpty()) {
                        pitEntries.addAll(parsedPit)
                        hint = "Samsung PIT"
                        summary = "${parsedPit.size} partition entries"
                    }
                } else if (isAndroidBootMagic(probeSlice)) {
                    bootInfo = parseBootImageHeader(probeSlice)
                    hint = "Android Boot Image"
                    summary = bootInfo?.let { "OS ${it.osVersion}, header v${it.headerVersion}" } ?: "ANDROID! header"
                } else if (isSparseMagic(probeSlice)) {
                    sparseInfo = parseSparseHeader(probeSlice)
                    hint = "Android Sparse Image"
                    summary = sparseInfo?.let { "${it.totalChunks} chunks (${it.logicalSizeBytes / (1024 * 1024)} MB logical)" } ?: "Sparse image"
                }

                entries.add(
                    ParsedArchiveEntry(
                        entryName = entryName,
                        sizeBytes = entrySize,
                        detectedPartition = mapEntryToPartition(entryName),
                        formatHint = hint,
                        headerSummary = summary
                    )
                )
            }
        }

        val shaHex = shaDigest.digest().toHex()
        val md5Hex = md5Digest.digest().toHex()
        val tarMd5Hex = tarOnlyMd5Digest.digest().toHex()

        val expectedMd5 = if (format == "TAR.MD5" && trailerBytes.isNotEmpty()) {
            val trailerText = String(trailerBytes, Charsets.UTF_8).trim()
            Regex("^[0-9a-fA-F]{32}").find(trailerText)?.value?.lowercase(Locale.US)
        } else null

        val md5Verified = expectedMd5?.let { it == tarMd5Hex }
        val slot = detectSlotFromFilenameAndEntries(fileName, entries, isDiagnosticPackage)
        val findings = buildCompatibilityFindings(
            fileName = fileName,
            slot = slot,
            entries = entries,
            pitEntries = pitEntries,
            bootInfo = bootInfo,
            targetVariant = targetVariant,
            md5Verified = md5Verified,
            isDiagnosticPackage = isDiagnosticPackage
        )

        onProgress(1f, "Analysis complete")
        return FirmwareAnalysisResult(
            id = UUID.randomUUID().toString(),
            fileName = fileName,
            uriString = uriString,
            sizeBytes = totalBytesRead,
            format = format,
            sha256 = shaHex,
            md5 = md5Hex,
            md5TrailerExpected = expectedMd5,
            md5Verified = md5Verified,
            detectedSlot = slot,
            entries = entries,
            pitEntries = pitEntries,
            bootImageInfo = bootInfo,
            sparseImageInfo = sparseInfo,
            compatibilityFindings = findings,
            parseStatus = if (entries.isNotEmpty()) "VERIFIED_PARSE" else "EMPTY_OR_UNRECOGNIZED",
            isDiagnosticPackage = isDiagnosticPackage
        )
    }

    private suspend fun parseZipStream(
        stream: InputStream,
        fileName: String,
        uriString: String,
        reportedSize: Long,
        targetVariant: SamsungVariantProfile,
        isDiagnosticPackage: Boolean,
        onProgress: (Float, String) -> Unit
    ): FirmwareAnalysisResult {
        val shaDigest = MessageDigest.getInstance("SHA-256")
        val md5Digest = MessageDigest.getInstance("MD5")
        val entries = mutableListOf<ParsedArchiveEntry>()
        val pitEntries = mutableListOf<PitPartitionEntry>()
        var totalSize = 0L

        val countingStream = object : InputStream() {
            override fun read(): Int {
                val b = stream.read()
                if (b >= 0) {
                    shaDigest.update(b.toByte())
                    md5Digest.update(b.toByte())
                    totalSize++
                }
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = stream.read(b, off, len)
                if (n > 0) {
                    shaDigest.update(b, off, n)
                    md5Digest.update(b, off, n)
                    totalSize += n
                }
                return n
            }
        }

        ZipInputStream(countingStream).use { zis ->
            val buf = ByteArray(BUFFER_SIZE)
            while (true) {
                coroutineContext.ensureActive()
                val ze = zis.nextEntry ?: break
                val safeName = ze.name.substringAfterLast('/').ifBlank { ze.name }
                if (ze.name.contains("..")) {
                    zis.closeEntry()
                    continue
                }
                var entryBytes = 0L
                val probe = ByteArray(4096)
                var probeLen = 0
                while (true) {
                    val n = zis.read(buf)
                    if (n <= 0) break
                    if (probeLen < probe.size) {
                        val c = minOf(n, probe.size - probeLen)
                        System.arraycopy(buf, 0, probe, probeLen, c)
                        probeLen += c
                    }
                    entryBytes += n
                }
                val slice = probe.copyOf(probeLen)
                if (safeName.endsWith(".pit", true) || isPitMagic(slice)) {
                    pitEntries.addAll(parsePitBytes(slice))
                }
                entries.add(
                    ParsedArchiveEntry(
                        entryName = safeName,
                        sizeBytes = if (ze.size >= 0) ze.size else entryBytes,
                        detectedPartition = mapEntryToPartition(safeName),
                        formatHint = "ZIP Entry",
                        headerSummary = "$entryBytes bytes"
                    )
                )
                onProgress(if (reportedSize > 0) (totalSize.toFloat() / reportedSize).coerceIn(0.1f, 0.9f) else 0.5f, "Inspecting $safeName")
                zis.closeEntry()
            }
        }

        val slot = detectSlotFromFilenameAndEntries(fileName, entries, isDiagnosticPackage)
        onProgress(1f, "ZIP inspection complete")
        return FirmwareAnalysisResult(
            id = UUID.randomUUID().toString(),
            fileName = fileName,
            uriString = uriString,
            sizeBytes = maxOf(totalSize, reportedSize),
            format = "ZIP",
            sha256 = shaDigest.digest().toHex(),
            md5 = md5Digest.digest().toHex(),
            md5TrailerExpected = null,
            md5Verified = null,
            detectedSlot = slot,
            entries = entries,
            pitEntries = pitEntries,
            bootImageInfo = null,
            sparseImageInfo = null,
            compatibilityFindings = buildCompatibilityFindings(
                fileName, slot, entries, pitEntries, null, targetVariant, null, isDiagnosticPackage
            ),
            parseStatus = "VERIFIED_PARSE",
            isDiagnosticPackage = isDiagnosticPackage
        )
    }

    private suspend fun parseSinglePitStream(
        stream: InputStream,
        fileName: String,
        uriString: String,
        reportedSize: Long,
        targetVariant: SamsungVariantProfile,
        isDiagnosticPackage: Boolean,
        onProgress: (Float, String) -> Unit
    ): FirmwareAnalysisResult {
        val bytes = stream.readBytesBounded(MAX_PIT_BYTES)
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
        val md5 = MessageDigest.getInstance("MD5").digest(bytes).toHex()
        val pit = parsePitBytes(bytes)
        onProgress(1f, "PIT table parsed (${pit.size} entries)")
        return FirmwareAnalysisResult(
            id = UUID.randomUUID().toString(),
            fileName = fileName,
            uriString = uriString,
            sizeBytes = maxOf(bytes.size.toLong(), reportedSize),
            format = "PIT",
            sha256 = sha,
            md5 = md5,
            md5TrailerExpected = null,
            md5Verified = null,
            detectedSlot = FirmwareSlot.PIT,
            entries = listOf(
                ParsedArchiveEntry(
                    entryName = fileName,
                    sizeBytes = bytes.size.toLong(),
                    detectedPartition = "PIT",
                    formatHint = "Samsung PIT",
                    headerSummary = "${pit.size} partition definitions"
                )
            ),
            pitEntries = pit,
            bootImageInfo = null,
            sparseImageInfo = null,
            compatibilityFindings = buildCompatibilityFindings(
                fileName, FirmwareSlot.PIT, emptyList(), pit, null, targetVariant, null, isDiagnosticPackage
            ),
            parseStatus = if (pit.isNotEmpty()) "VERIFIED_PARSE" else "INVALID_PIT_MAGIC",
            isDiagnosticPackage = isDiagnosticPackage
        )
    }

    private suspend fun parseRawOrSparseImageStream(
        stream: InputStream,
        fileName: String,
        uriString: String,
        reportedSize: Long,
        format: String,
        targetVariant: SamsungVariantProfile,
        isDiagnosticPackage: Boolean,
        onProgress: (Float, String) -> Unit
    ): FirmwareAnalysisResult {
        val shaDigest = MessageDigest.getInstance("SHA-256")
        val md5Digest = MessageDigest.getInstance("MD5")
        val buf = ByteArray(BUFFER_SIZE)
        val header = ByteArray(4096)
        var headerLen = 0
        var total = 0L

        while (true) {
            coroutineContext.ensureActive()
            val n = stream.read(buf)
            if (n <= 0) break
            shaDigest.update(buf, 0, n)
            md5Digest.update(buf, 0, n)
            if (headerLen < header.size) {
                val c = minOf(n, header.size - headerLen)
                System.arraycopy(buf, 0, header, headerLen, c)
                headerLen += c
            }
            total += n
            if (reportedSize > 0) {
                onProgress((total.toFloat() / reportedSize).coerceIn(0.05f, 0.95f), "Hashing $fileName")
            }
        }

        val slice = header.copyOf(headerLen)
        val boot = if (isAndroidBootMagic(slice)) parseBootImageHeader(slice) else null
        val sparse = if (isSparseMagic(slice)) parseSparseHeader(slice) else null
        val part = mapEntryToPartition(fileName)
        val slot = detectSlotFromFilenameAndEntries(fileName, emptyList(), isDiagnosticPackage)
        val entry = ParsedArchiveEntry(
            entryName = fileName,
            sizeBytes = total,
            detectedPartition = part,
            formatHint = when {
                boot != null -> "Android Boot Image"
                sparse != null -> "Android Sparse Image"
                else -> "Raw Partition Image"
            },
            headerSummary = when {
                boot != null -> "OS ${boot.osVersion}, header v${boot.headerVersion}"
                sparse != null -> "${sparse.totalChunks} chunks"
                else -> "${total} bytes"
            }
        )
        onProgress(1f, "Image analysis complete")
        return FirmwareAnalysisResult(
            id = UUID.randomUUID().toString(),
            fileName = fileName,
            uriString = uriString,
            sizeBytes = total,
            format = format,
            sha256 = shaDigest.digest().toHex(),
            md5 = md5Digest.digest().toHex(),
            md5TrailerExpected = null,
            md5Verified = null,
            detectedSlot = slot,
            entries = listOf(entry),
            pitEntries = emptyList(),
            bootImageInfo = boot,
            sparseImageInfo = sparse,
            compatibilityFindings = buildCompatibilityFindings(
                fileName, slot, listOf(entry), emptyList(), boot, targetVariant, null, isDiagnosticPackage
            ),
            parseStatus = "VERIFIED_PARSE",
            isDiagnosticPackage = isDiagnosticPackage
        )
    }

    private fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "firmware.bin"
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                    if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return name to size
    }

    private fun readFully(stream: InputStream, buffer: ByteArray, limit: Int = buffer.size): Int {
        var offset = 0
        while (offset < limit) {
            val n = stream.read(buffer, offset, limit - offset)
            if (n <= 0) break
            offset += n
        }
        return offset
    }

    private fun InputStream.readBytesBounded(maxBytes: Int): ByteArray {
        val out = ArrayList<Byte>()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val n = read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            for (i in 0 until n) out.add(buf[i])
            total += n
        }
        return out.toByteArray()
    }

    private fun extractTarString(header: ByteArray, offset: Int, len: Int): String {
        val end = (offset until minOf(header.size, offset + len)).firstOrNull { header[it] == 0.toByte() }
            ?: minOf(header.size, offset + len)
        return String(header, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun parseTarOctal(header: ByteArray, offset: Int, len: Int): Long {
        val str = extractTarString(header, offset, len).trim()
        if (str.isEmpty()) return 0L
        return str.toLongOrNull(8) ?: 0L
    }

    companion object {
        private const val BUFFER_SIZE = 65536
        private const val MAX_PIT_BYTES = 2 * 1024 * 1024

        fun isPitMagic(bytes: ByteArray): Boolean {
            if (bytes.size < 8) return false
            val magic = ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
            return magic == 0x12349876
        }

        fun parsePitBytes(bytes: ByteArray): List<PitPartitionEntry> {
            if (!isPitMagic(bytes) || bytes.size < 28) return emptyList()
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(4)
            val count = bb.int.coerceIn(0, 128)
            val result = mutableListOf<PitPartitionEntry>()
            val headerSize = 28
            val entrySize = 132
            for (i in 0 until count) {
                val start = headerSize + i * entrySize
                if (start + entrySize > bytes.size) break
                bb.position(start)
                bb.int // binary type
                bb.int // device type
                val id = bb.int
                bb.int // attributes
                bb.int // update attributes
                val blockSize = bb.int
                val blockCount = bb.int.toLong() and 0xFFFFFFFFL
                bb.int // file offset
                bb.int // file size
                val nameBytes = ByteArray(32)
                bb.get(nameBytes)
                val fileBytes = ByteArray(32)
                bb.get(fileBytes)
                val name = nameBytes.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8).trim()
                val flashFile = fileBytes.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8).trim()
                if (name.isNotBlank()) {
                    result.add(
                        PitPartitionEntry(
                            partitionId = id,
                            blockCount = blockCount,
                            blockSizeBytes = if (blockSize > 0) blockSize else 512,
                            partitionName = name,
                            flashFileName = flashFile
                        )
                    )
                }
            }
            return result
        }

        fun isAndroidBootMagic(bytes: ByteArray): Boolean {
            if (bytes.size < 8) return false
            return String(bytes, 0, 8, Charsets.US_ASCII) == "ANDROID!"
        }

        fun parseBootImageHeader(bytes: ByteArray): BootImageHeaderInfo? {
            if (!isAndroidBootMagic(bytes) || bytes.size < 576) return null
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(8)
            val kernelSize = bb.int
            bb.int // kernelAddr
            val ramdiskSize = bb.int
            bb.int // ramdiskAddr
            bb.int // secondSize
            bb.int // secondAddr
            bb.int // tagsAddr
            val pageSize = bb.int
            val headerVersion = bb.int
            val osVerRaw = bb.int
            val a = (osVerRaw shr 25) and 0x7F
            val b = (osVerRaw shr 18) and 0x7F
            val c = (osVerRaw shr 11) and 0x7F
            val osVersion = "$a.$b.$c"
            val cmdlineBytes = ByteArray(512)
            bb.position(64)
            bb.get(cmdlineBytes)
            val cmdline = cmdlineBytes.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8).trim()
            return BootImageHeaderInfo(
                headerVersion = headerVersion,
                kernelSize = kernelSize,
                ramdiskSize = ramdiskSize,
                pageSize = pageSize,
                osVersion = osVersion,
                cmdline = cmdline
            )
        }

        fun isSparseMagic(bytes: ByteArray): Boolean {
            if (bytes.size < 28) return false
            val magic = ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
            return magic == 0xED26FF3A.toInt()
        }

        fun parseSparseHeader(bytes: ByteArray): SparseImageHeaderInfo? {
            if (!isSparseMagic(bytes) || bytes.size < 28) return null
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(12)
            val blockSize = bb.int
            val totalBlocks = bb.int.toLong() and 0xFFFFFFFFL
            val totalChunks = bb.int
            return SparseImageHeaderInfo(
                blockSize = blockSize,
                totalBlocks = totalBlocks,
                totalChunks = totalChunks,
                logicalSizeBytes = totalBlocks * blockSize.toLong()
            )
        }

        fun mapEntryToPartition(entryName: String): String? {
            val l = entryName.lowercase(Locale.US)
            return when {
                l.contains("sboot") -> "BOTA0/BOTA1"
                l.contains("param") -> "PARAM"
                l.contains("boot.img") -> "BOOT"
                l.contains("recovery.img") -> "RECOVERY"
                l.contains("system.img") -> "SYSTEM"
                l.contains("vendor.img") -> "VENDOR"
                l.contains("odm.img") -> "ODM"
                l.contains("product.img") -> "PRODUCT"
                l.contains("cache.img") -> "CACHE"
                l.contains("hidden.img") -> "HIDDEN"
                l.contains("userdata") -> "USERDATA"
                l.contains("modem") || l.contains("radio") -> "RADIO"
                l.endsWith(".pit") -> "PIT"
                else -> null
            }
        }

        fun detectSlotFromFilenameAndEntries(
            fileName: String,
            entries: List<ParsedArchiveEntry>,
            isDiagnostic: Boolean
        ): FirmwareSlot {
            if (isDiagnostic) return FirmwareSlot.DIAGNOSTIC
            val upper = fileName.uppercase(Locale.US)
            return when {
                upper.startsWith("BL_") || upper.contains("_BL_") -> FirmwareSlot.BL
                upper.startsWith("AP_") || upper.contains("_AP_") -> FirmwareSlot.AP
                upper.startsWith("CP_") || upper.contains("_CP_") -> FirmwareSlot.CP
                upper.startsWith("HOME_CSC_") -> FirmwareSlot.HOME_CSC
                upper.startsWith("CSC_") || upper.contains("_CSC_") -> FirmwareSlot.CSC
                upper.endsWith(".PIT") -> FirmwareSlot.PIT
                entries.any { it.entryName.contains("system.img", true) } -> FirmwareSlot.AP
                entries.any { it.entryName.contains("sboot", true) } -> FirmwareSlot.BL
                entries.any { it.entryName.contains("modem", true) } -> FirmwareSlot.CP
                else -> FirmwareSlot.MULTI_PART
            }
        }

        fun buildCompatibilityFindings(
            fileName: String,
            slot: FirmwareSlot,
            entries: List<ParsedArchiveEntry>,
            pitEntries: List<PitPartitionEntry>,
            bootInfo: BootImageHeaderInfo?,
            targetVariant: SamsungVariantProfile,
            md5Verified: Boolean?,
            isDiagnosticPackage: Boolean
        ): List<String> {
            val findings = mutableListOf<String>()
            if (isDiagnosticPackage) {
                findings.add("DragonDroid-generated diagnostic test package for ${targetVariant.modelNumber}. Not authentic Samsung stock firmware.")
            }
            when (md5Verified) {
                true -> findings.add("TAR.MD5 trailing checksum verified against archive payload.")
                false -> findings.add("WARNING: TAR.MD5 checksum mismatch! Package may be corrupted or truncated.")
                null -> Unit
            }
            if (fileName.contains("G930U", true) && targetVariant.modelNumber == "SM-G930F") {
                findings.add("CRITICAL: Package appears targeted at Qualcomm SM-G930U, incompatible with Exynos 8890 SM-G930F.")
            }
            if (bootInfo != null) {
                findings.add("Detected Android boot.img (OS ${bootInfo.osVersion}, header v${bootInfo.headerVersion}). Stock Exynos kernels require QEMU virt DTB/driver adaptation before booting under generic QEMU.")
            }
            if (pitEntries.isNotEmpty()) {
                findings.add("Parsed ${pitEntries.size} Samsung PIT partition definitions (${pitEntries.take(4).joinToString { it.partitionName }}...).")
            }
            if (entries.isEmpty() && slot != FirmwareSlot.PIT) {
                findings.add("No inner partition entries found; file will be treated as single raw/sparse image.")
            }
            return findings
        }

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
