package com.example.persistence

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface VmInstanceDao {
    @Query("SELECT * FROM vm_instances ORDER BY createdAtMs DESC")
    fun observeAllVms(): Flow<List<VmInstanceEntity>>

    @Query("SELECT * FROM vm_instances WHERE id = :id")
    suspend fun getVmById(id: String): VmInstanceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVm(vm: VmInstanceEntity)

    @Query("DELETE FROM vm_instances WHERE id = :id")
    suspend fun deleteVmById(id: String)
}

@Dao
interface FirmwarePackageDao {
    @Query("SELECT * FROM firmware_packages ORDER BY importedAtMs DESC")
    fun observeAllFirmware(): Flow<List<FirmwarePackageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFirmware(pkg: FirmwarePackageEntity)

    @Query("DELETE FROM firmware_packages WHERE id = :id")
    suspend fun deleteFirmwareById(id: String)
}

@Dao
interface FlashOperationDao {
    @Query("SELECT * FROM flash_operations ORDER BY startedAtMs DESC")
    fun observeFlashHistory(): Flow<List<FlashOperationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFlashOperation(op: FlashOperationEntity)
}

@Dao
interface AiProposalDao {
    @Query("SELECT * FROM ai_proposals ORDER BY createdAtMs DESC")
    fun observeProposals(): Flow<List<AiProposalEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProposal(proposal: AiProposalEntity)

    @Query("UPDATE ai_proposals SET validationStatus = :status, applied = :applied WHERE id = :id")
    suspend fun updateProposalValidation(id: String, status: String, applied: Boolean)
}
