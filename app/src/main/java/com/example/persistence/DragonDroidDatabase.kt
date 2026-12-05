package com.example.persistence

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Database(
    entities = [
        VmInstanceEntity::class,
        FirmwarePackageEntity::class,
        FlashOperationEntity::class,
        AiProposalEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class DragonDroidDatabase : RoomDatabase() {
    abstract fun vmDao(): VmInstanceDao
    abstract fun firmwareDao(): FirmwarePackageDao
    abstract fun flashDao(): FlashOperationDao
    abstract fun aiProposalDao(): AiProposalDao

    companion object {
        @Volatile
        private var instance: DragonDroidDatabase? = null

        fun getInstance(context: Context): DragonDroidDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    DragonDroidDatabase::class.java,
                    "dragondroid_metadata.db"
                ).build().also { instance = it }
            }
        }
    }
}

class DragonRepository(private val db: DragonDroidDatabase) {
    val vms: Flow<List<VmInstanceEntity>> = db.vmDao().observeAllVms()
    val firmwarePackages: Flow<List<FirmwarePackageEntity>> = db.firmwareDao().observeAllFirmware()
    val flashHistory: Flow<List<FlashOperationEntity>> = db.flashDao().observeFlashHistory()
    val aiProposals: Flow<List<AiProposalEntity>> = db.aiProposalDao().observeProposals()

    suspend fun getVmById(id: String): VmInstanceEntity? = db.vmDao().getVmById(id)
    suspend fun upsertVm(vm: VmInstanceEntity) = db.vmDao().upsertVm(vm)
    suspend fun deleteVm(id: String) = db.vmDao().deleteVmById(id)

    suspend fun upsertFirmware(pkg: FirmwarePackageEntity) = db.firmwareDao().upsertFirmware(pkg)
    suspend fun deleteFirmware(id: String) = db.firmwareDao().deleteFirmwareById(id)

    suspend fun recordFlashOperation(op: FlashOperationEntity) = db.flashDao().insertFlashOperation(op)

    suspend fun upsertAiProposal(proposal: AiProposalEntity) = db.aiProposalDao().upsertProposal(proposal)
    suspend fun updateProposalStatus(id: String, status: String, applied: Boolean) =
        db.aiProposalDao().updateProposalValidation(id, status, applied)
}
