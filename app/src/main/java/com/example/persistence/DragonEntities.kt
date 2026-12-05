package com.example.persistence

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "vm_instances")
data class VmInstanceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val variantId: String,
    val ramMb: Int,
    val cpuCores: Int,
    val diskPath: String,
    val logicalSizeBytes: Long,
    val allocatedHostBytes: Long,
    val lastBootState: String,
    val createdAtMs: Long,
    val snapshotCount: Int,
    val installedSlotSummary: String
)

@Entity(tableName = "firmware_packages")
data class FirmwarePackageEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val uriString: String,
    val sizeBytes: Long,
    val format: String,
    val sha256: String,
    val md5: String,
    val md5Verified: Boolean?,
    val detectedSlot: String,
    val mappedPartitionsCsv: String,
    val parseStatus: String,
    val compatibilitySummary: String,
    val isDiagnosticPackage: Boolean,
    val importedAtMs: Long
)

@Entity(tableName = "flash_operations")
data class FlashOperationEntity(
    @PrimaryKey val id: String,
    val vmId: String,
    val firmwarePackageId: String,
    val slot: String,
    val status: String,
    val bytesWritten: Long,
    val verifiedSha256: String,
    val summary: String,
    val startedAtMs: Long,
    val completedAtMs: Long
)

@Entity(tableName = "ai_proposals")
data class AiProposalEntity(
    @PrimaryKey val id: String,
    val provider: String,
    val model: String,
    val title: String,
    val targetComponent: String,
    val rationale: String,
    val proposedAction: String,
    val validationStatus: String,
    val applied: Boolean,
    val createdAtMs: Long
)
