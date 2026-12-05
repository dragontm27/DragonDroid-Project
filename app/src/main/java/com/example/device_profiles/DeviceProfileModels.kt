package com.example.device_profiles

enum class SupportLevel(val label: String, val tier: Int) {
    PROFILE_AVAILABLE("Profile Available", 1),
    FIRMWARE_ANALYSIS_AVAILABLE("Firmware Analysis Available", 2),
    COMPATIBILITY_EXPERIMENTAL("Compatibility Experimental", 3),
    VIRTUAL_FLASHING_VERIFIED("Virtual Flashing Verified", 4),
    BOOTLOADER_EXECUTION_VERIFIED("Bootloader Execution Verified", 5),
    KERNEL_BOOT_VERIFIED("Kernel Boot Verified", 6),
    ANDROID_USERSPACE_VERIFIED("Android Userspace Verified", 7),
    VIRTUAL_BOOT_VERIFIED("Virtual Boot Verified", 8)
}

enum class SocVendor {
    EXYNOS,
    SNAPDRAGON
}

data class PartitionSpec(
    val name: String,
    val slot: String,
    val sizeMb: Long,
    val purpose: String
)

data class HardwareCompatibilityDelta(
    val subsystem: String,
    val targetDeviceSpec: String,
    val qemuVirtSpec: String,
    val adaptationRequired: String,
    val blockerSeverity: String
)

data class SamsungVariantProfile(
    val id: String,
    val family: String,
    val modelNumber: String,
    val regionLabel: String,
    val codename: String,
    val socVendor: SocVendor,
    val socName: String,
    val cpuArchitecture: String,
    val is64Bit: Boolean,
    val defaultRamMb: Int,
    val defaultStorageGb: Int,
    val initialAndroidVersion: String,
    val kernelVersion: String,
    val bootloaderType: String,
    val storageController: String,
    val displaySpec: String,
    val deviceTreeNotes: String,
    val firmwarePackageLayout: String,
    val supportLevel: SupportLevel,
    val isPrimaryTarget: Boolean = false,
    val partitions: List<PartitionSpec> = emptyList(),
    val compatibilityDeltas: List<HardwareCompatibilityDelta> = emptyList()
)
