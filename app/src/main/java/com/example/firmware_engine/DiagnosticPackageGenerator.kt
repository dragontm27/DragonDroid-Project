package com.example.firmware_engine

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class DiagnosticPackageGenerator(private val context: Context) {

    fun generateGalaxyS7DiagnosticTarMd5(): File {
        val diagDir = File(context.filesDir, "diagnostics").apply { mkdirs() }
        val outFile = File(diagDir, "dragondroid_diag_sm_g930f_herolte.tar.md5")

        val pitBytes = buildHeroLtePitBytes()
        val bootImgBytes = buildDiagnosticBootImgBytes()
        val sparseSystemBytes = buildDiagnosticSparseSystemBytes()

        val tarStream = ByteArrayOutputStream()
        writeTarEntry(tarStream, "HERO_EUR_OPEN_DIAG.pit", pitBytes)
        writeTarEntry(tarStream, "boot.img", bootImgBytes)
        writeTarEntry(tarStream, "system.img", sparseSystemBytes)
        // Two 512-byte zero blocks marking TAR EOF
        tarStream.write(ByteArray(1024))

        val tarBytes = tarStream.toByteArray()
        val md5 = MessageDigest.getInstance("MD5").digest(tarBytes).joinToString("") { "%02x".format(it) }
        val trailer = "$md5  dragondroid_diag_sm_g930f_herolte.tar\n".toByteArray(Charsets.UTF_8)

        outFile.outputStream().use { fos ->
            fos.write(tarBytes)
            fos.write(trailer)
        }
        return outFile
    }

    fun getUriForFile(file: File): Uri = Uri.fromFile(file)

    private fun writeTarEntry(out: ByteArrayOutputStream, name: String, data: ByteArray) {
        val header = ByteArray(512)
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, minOf(nameBytes.size, 100))
        writeOctal(header, 100, 8, 0b110100100L) // 0644
        writeOctal(header, 108, 8, 0L)
        writeOctal(header, 116, 8, 0L)
        writeOctal(header, 124, 12, data.size.toLong())
        writeOctal(header, 136, 12, System.currentTimeMillis() / 1000L)
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        header[156] = '0'.code.toByte()
        System.arraycopy("ustar\u0000".toByteArray(Charsets.US_ASCII), 0, header, 257, 6)
        header[263] = '0'.code.toByte()
        header[264] = '0'.code.toByte()

        val checksum = header.sumOf { it.toInt() and 0xFF }
        val chkStr = String.format("%06o\u0000 ", checksum)
        System.arraycopy(chkStr.toByteArray(Charsets.US_ASCII), 0, header, 148, 8)

        out.write(header)
        out.write(data)
        val rem = data.size % 512
        if (rem != 0) {
            out.write(ByteArray(512 - rem))
        }
    }

    private fun writeOctal(buf: ByteArray, offset: Int, len: Int, value: Long) {
        val fmt = String.format("%0${len - 1}o", value)
        val bytes = fmt.toByteArray(Charsets.US_ASCII)
        System.arraycopy(bytes, 0, buf, offset, minOf(bytes.size, len - 1))
        buf[offset + len - 1] = 0
    }

    private fun buildHeroLtePitBytes(): ByteArray {
        val specs = listOf(
            Triple(1, "BOTA0", "sboot.bin") to 8192,
            Triple(2, "BOTA1", "cm.bin") to 8192,
            Triple(3, "EFS", "efs.img") to 40960,
            Triple(4, "PARAM", "param.bin") to 16384,
            Triple(5, "BOOT", "boot.img") to 65536,
            Triple(6, "RECOVERY", "recovery.img") to 77824,
            Triple(7, "RADIO", "modem.bin") to 98304,
            Triple(8, "SYSTEM", "system.img") to 8388608,
            Triple(9, "CACHE", "cache.img") to 819200,
            Triple(10, "HIDDEN", "hidden.img") to 262144,
            Triple(11, "USERDATA", "userdata.img") to 50331648
        )
        val totalSize = 28 + specs.size * 132
        val bb = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0x12349876)
        bb.putInt(specs.size)
        bb.put(ByteArray(20)) // rest of header
        specs.forEach { (meta, blocks) ->
            val (id, name, file) = meta
            val entry = ByteBuffer.allocate(132).order(ByteOrder.LITTLE_ENDIAN)
            entry.putInt(0)
            entry.putInt(2)
            entry.putInt(id)
            entry.putInt(0)
            entry.putInt(0)
            entry.putInt(512)
            entry.putInt(blocks)
            entry.putInt(0)
            entry.putInt(0)
            val nameBuf = ByteArray(32)
            name.toByteArray().let { System.arraycopy(it, 0, nameBuf, 0, minOf(it.size, 31)) }
            entry.put(nameBuf)
            val fileBuf = ByteArray(32)
            file.toByteArray().let { System.arraycopy(it, 0, fileBuf, 0, minOf(it.size, 31)) }
            entry.put(fileBuf)
            entry.put(ByteArray(32)) // fota name
            bb.put(entry.array())
        }
        return bb.array()
    }

    private fun buildDiagnosticBootImgBytes(): ByteArray {
        val page = ByteArray(2048)
        val bb = ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("ANDROID!".toByteArray(Charsets.US_ASCII))
        bb.putInt(0) // kernel_size = 0 (diagnostic header only)
        bb.putInt(0x10008000)
        bb.putInt(0) // ramdisk_size = 0
        bb.putInt(0x11000000)
        bb.putInt(0)
        bb.putInt(0x10F00000)
        bb.putInt(0x10000100)
        bb.putInt(2048)
        bb.putInt(0) // header version 0
        // Android 6.0.1 encoded: (6 << 25) | (0 << 18) | (1 << 11)
        val osVer = (6 shl 25) or (0 shl 18) or (1 shl 11)
        bb.putInt(osVer)
        bb.position(64)
        val cmdline = "console=ttyAMA0 dragondroid.diagnostic=true target=herolte".toByteArray(Charsets.US_ASCII)
        bb.put(cmdline)
        return page
    }

    private fun buildDiagnosticSparseSystemBytes(): ByteArray {
        // 28-byte sparse header + 12-byte DONT_CARE chunk header (1024 blocks of 4096 = 4MB logical)
        val bb = ByteBuffer.allocate(28 + 12).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0xED26FF3A.toInt())
        bb.putShort(1) // major
        bb.putShort(0) // minor
        bb.putShort(28) // file_hdr_sz
        bb.putShort(12) // chunk_hdr_sz
        bb.putInt(4096) // blk_sz
        bb.putInt(1024) // total_blks
        bb.putInt(1) // total_chunks
        bb.putInt(0) // checksum
        // Chunk: CHUNK_TYPE_DONT_CARE (0xCAC3)
        bb.putShort(0xCAC3.toShort())
        bb.putShort(0)
        bb.putInt(1024) // chunk_sz in blocks
        bb.putInt(12) // total_sz = header only
        return bb.array()
    }
}
