package com.example.diagnostics

import android.content.Context
import com.example.boot_manager.BootState
import com.example.core.HostCapabilityReport
import com.example.device_profiles.SamsungVariantProfile
import com.example.logging.EngineeringLogEntry
import com.example.virtual_storage.VirtualStorageStatus
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

class DiagnosticBundleExporter(private val context: Context) {

    fun exportDiagnosticJson(
        hostReport: HostCapabilityReport,
        selectedVariant: SamsungVariantProfile,
        bootState: BootState,
        storageStatus: VirtualStorageStatus?,
        logs: List<EngineeringLogEntry>
    ): File {
        val outDir = File(context.filesDir, "diagnostics").apply { mkdirs() }
        val file = File(outDir, "dragondroid_diagnostic_${System.currentTimeMillis()}.json")

        val json = JSONObject().apply {
            put("app", "DragonDroid")
            put("exportedAtMs", System.currentTimeMillis())
            put("hostCapabilities", JSONObject().apply {
                put("device", "${hostReport.deviceManufacturer} ${hostReport.deviceModel}")
                put("socHint", hostReport.socHint)
                put("abis", JSONArray(hostReport.supportedAbis))
                put("totalRamBytes", hostReport.totalRamBytes)
                put("availableRamBytes", hostReport.availableRamBytes)
                put("storageAvailableBytes", hostReport.appStorageAvailableBytes)
                put("devKvmExists", hostReport.devKvmExists)
                put("devKvmAccessible", hostReport.devKvmReadable && hostReport.devKvmWritable)
                put("selinuxStatus", hostReport.selinuxStatus)
                put("qemuBinaryPresent", hostReport.qemuBinaryPresent)
                put("verdict", hostReport.executionVerdict.name)
                put("verdictReason", hostReport.verdictReason)
            })
            put("targetProfile", JSONObject().apply {
                put("id", selectedVariant.id)
                put("model", selectedVariant.modelNumber)
                put("codename", selectedVariant.codename)
                put("soc", selectedVariant.socName)
                put("supportLevel", selectedVariant.supportLevel.name)
            })
            put("bootState", bootState.name)
            if (storageStatus != null) {
                put("virtualStorage", JSONObject().apply {
                    put("vmId", storageStatus.vmId)
                    put("logicalBytes", storageStatus.logicalCapacityBytes)
                    put("allocatedHostBytes", storageStatus.allocatedHostBytes)
                    put("integrityOk", storageStatus.integrityOk)
                    put("flashedPartitions", storageStatus.partitions.count { it.writtenBytes > 0 })
                })
            }
            put("recentLogs", JSONArray(logs.take(100).map { it.formatLine() }))
        }
        file.writeText(json.toString(2))
        return file
    }
}
