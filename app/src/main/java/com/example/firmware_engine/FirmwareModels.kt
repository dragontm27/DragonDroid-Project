package com.example.firmware_engine

enum class FirmwareSlot(val label: String) {
    BL("BL (Bootloader)"),
    AP("AP (System & Kernel)"),
    CP("CP (Baseband Modem)"),
    CSC("CSC (Region Wipe)"),
    HOME_CSC("HOME_CSC (Region Preserve)"),
    PIT("PIT (Partition Table)"),
    MULTI_PART("Multi-Partition Archive"),
    DIAGNOSTIC("DragonDroid Diagnostic"),
    UNKNOWN("Unclassified")
}

data class ParsedArchiveEntry(
    val entryName: String,
    val sizeBytes: Long,
    val detectedPartition: String?,
    val formatHint: String,
    val headerSummary: String
)

data class PitPartitionEntry(
    val partitionId: Int,
    val blockCount: Long,
    val blockSizeBytes: Int,
    val partitionName: String,
    val flashFileName: String
)

data class BootImageHeaderInfo(
    val headerVersion: Int,
    val kernelSize: Int,
    val ramdiskSize: Int,
    val pageSize: Int,
    val osVersion: String,
    val cmdline: String
)

data class SparseImageHeaderInfo(
    val blockSize: Int,
    val totalBlocks: Long,
    val totalChunks: Int,
    val logicalSizeBytes: Long
)

data class FirmwareAnalysisResult(
    val id: String,
    val fileName: String,
    val uriString: String,
    val sizeBytes: Long,
    val format: String,
    val sha256: String,
    val md5: String,
    val md5TrailerExpected: String?,
    val md5Verified: Boolean?,
    val detectedSlot: FirmwareSlot,
    val entries: List<ParsedArchiveEntry>,
    val pitEntries: List<PitPartitionEntry>,
    val bootImageInfo: BootImageHeaderInfo?,
    val sparseImageInfo: SparseImageHeaderInfo?,
    val compatibilityFindings: List<String>,
    val parseStatus: String,
    val isDiagnosticPackage: Boolean
)
