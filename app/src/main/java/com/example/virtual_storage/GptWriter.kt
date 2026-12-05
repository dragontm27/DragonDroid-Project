package com.example.virtual_storage

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.CRC32

/**
 * Writes a real GUID Partition Table (protective MBR + primary/backup GPT) into the virtual disk,
 * so a guest kernel can enumerate /dev/vdaN and resolve partitions by name.
 * The JSON metadata alone is invisible to a guest.
 */
object GptWriter {
    private const val SECTOR = 512
    private const val ENTRIES = 128
    private const val ENTRY_SIZE = 128
    private const val ENTRY_SECTORS = ENTRIES * ENTRY_SIZE / SECTOR // 32

    // Linux filesystem data GUID 0FC63DAF-8483-4772-8E79-3D69D8477DE4 (mixed-endian on disk)
    private val LINUX_DATA = byteArrayOf(
        0xAF.toByte(), 0x3D, 0xC6.toByte(), 0x0F, 0x83.toByte(), 0x84.toByte(), 0x72, 0x47,
        0x8E.toByte(), 0x79, 0x3D, 0x69, 0xD8.toByte(), 0x47, 0x7D, 0xE4.toByte()
    )

    fun write(disk: File, diskBytes: Long, parts: List<VirtualPartitionRecord>, seed: String) {
        if (!disk.exists() || parts.isEmpty()) return
        require(disk.length() >= diskBytes) { "Disk file is smaller than its logical size" }
        require(parts.size <= ENTRIES) { "Too many partitions for a GPT" }

        val lastLba = diskBytes / SECTOR - 1
        val firstUsable = 2L + ENTRY_SECTORS
        val lastUsable = lastLba - ENTRY_SECTORS - 1
        val diskGuid = guidBytes(UUID.nameUUIDFromBytes("disk:$seed".toByteArray()))

        val table = ByteBuffer.allocate(ENTRIES * ENTRY_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        parts.forEachIndexed { i, p ->
            require(p.offsetBytes % SECTOR == 0L && p.maxSizeBytes % SECTOR == 0L && p.maxSizeBytes > 0) {
                "Partition ${p.name} is not sector aligned"
            }
            val first = p.offsetBytes / SECTOR
            val last = (p.offsetBytes + p.maxSizeBytes) / SECTOR - 1
            require(first >= firstUsable && last <= lastUsable) { "Partition ${p.name} does not fit on the virtual disk" }
            table.position(i * ENTRY_SIZE)
            table.put(LINUX_DATA)
            table.put(guidBytes(UUID.nameUUIDFromBytes("part:$seed:${p.name}:${p.slot}".toByteArray())))
            table.putLong(first)
            table.putLong(last)
            table.putLong(0L) // attributes
            table.put(gptName(p.name).toByteArray(Charsets.UTF_16LE)) // max 36 chars = 72 bytes
        }
        val tableBytes = table.array()
        val tableCrc = crc(tableBytes)

        fun header(current: Long, backup: Long, entriesLba: Long): ByteArray {
            val h = ByteBuffer.allocate(SECTOR).order(ByteOrder.LITTLE_ENDIAN)
            h.put("EFI PART".toByteArray(Charsets.US_ASCII))
            h.putInt(0x00010000) // revision 1.0
            h.putInt(92)         // header size
            h.putInt(0)          // header CRC (filled below)
            h.putInt(0)          // reserved
            h.putLong(current)
            h.putLong(backup)
            h.putLong(firstUsable)
            h.putLong(lastUsable)
            h.put(diskGuid)
            h.putLong(entriesLba)
            h.putInt(ENTRIES)
            h.putInt(ENTRY_SIZE)
            h.putInt(tableCrc.toInt())
            val arr = h.array()
            ByteBuffer.wrap(arr).order(ByteOrder.LITTLE_ENDIAN).putInt(16, crc(arr.copyOf(92)).toInt())
            return arr
        }

        val mbr = ByteArray(SECTOR)
        mbr[447] = 0x00; mbr[448] = 0x02; mbr[449] = 0x00 // start CHS
        mbr[450] = 0xEE.toByte()                          // protective GPT
        mbr[451] = 0xFF.toByte(); mbr[452] = 0xFF.toByte(); mbr[453] = 0xFF.toByte() // end CHS
        ByteBuffer.wrap(mbr).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(454, 1)
            putInt(458, minOf(lastLba, 0xFFFFFFFFL).toInt())
        }
        mbr[510] = 0x55; mbr[511] = 0xAA.toByte()

        RandomAccessFile(disk, "rw").use { raf ->
            raf.seek(0); raf.write(mbr)
            raf.seek(SECTOR.toLong()); raf.write(header(1, lastLba, 2))
            raf.seek(2L * SECTOR); raf.write(tableBytes)
            raf.seek((lastLba - ENTRY_SECTORS) * SECTOR); raf.write(tableBytes)
            raf.seek(lastLba * SECTOR); raf.write(header(lastLba, 1, lastLba - ENTRY_SECTORS))
            raf.fd.sync()
        }
    }

    private fun gptName(n: String) = n.lowercase().replace(Regex("[^a-z0-9_.-]"), "_").take(36)

    private fun crc(b: ByteArray): Long = CRC32().apply { update(b) }.value

    private fun guidBytes(u: UUID): ByteArray {
        val hi = u.mostSignificantBits
        val lo = u.leastSignificantBits
        val b = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt((hi ushr 32).toInt())          // data1 LE
        b.putShort(((hi ushr 16) and 0xFFFF).toShort()) // data2 LE
        b.putShort((hi and 0xFFFF).toShort())   // data3 LE
        b.order(ByteOrder.BIG_ENDIAN).putLong(lo) // data4 as-is
        return b.array()
    }
}
