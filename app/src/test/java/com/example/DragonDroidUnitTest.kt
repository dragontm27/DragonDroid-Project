package com.example

import com.example.ai_engine.ProviderIndependentAiClient
import com.example.device_profiles.SamsungDeviceCatalog
import com.example.device_profiles.SupportLevel
import com.example.firmware_engine.StreamingFirmwareParser
import com.example.logging.EngineeringLogger
import com.example.persistence.AiPermissionLevel
import com.example.security.KeystoreSecretManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DragonDroidUnitTest {

    @Test
    fun `device catalog covers all 16 Galaxy S2 through S10+ families and SM-G930F primary target`() {
        assertEquals(16, SamsungDeviceCatalog.families.size)
        val s7 = SamsungDeviceCatalog.findById("sm_g930f_herolte")
        assertEquals("SM-G930F", s7.modelNumber)
        assertEquals("herolte", s7.codename)
        assertEquals("Exynos 8890 Octa", s7.socName)
        assertTrue(s7.isPrimaryTarget)
        assertEquals(SupportLevel.VIRTUAL_FLASHING_VERIFIED, s7.supportLevel)
        assertTrue(s7.compatibilityDeltas.any { it.subsystem == "Display & GPU" })
        assertTrue(s7.partitions.any { it.name == "SYSTEM" })
    }

    @Test
    fun `streaming firmware parser decodes PIT, boot image, and sparse image headers`() {
        // 1. Samsung PIT header + 1 entry
        val pit = ByteBuffer.allocate(28 + 132).order(ByteOrder.LITTLE_ENDIAN)
        pit.putInt(0x12349876)
        pit.putInt(1)
        pit.put(ByteArray(20))
        val entry = ByteBuffer.allocate(132).order(ByteOrder.LITTLE_ENDIAN)
        entry.putInt(0)
        entry.putInt(2)
        entry.putInt(8)
        entry.putInt(0)
        entry.putInt(0)
        entry.putInt(512)
        entry.putInt(8388608)
        entry.putInt(0)
        entry.putInt(0)
        val nameBuf = ByteArray(32).also { "SYSTEM".toByteArray().copyInto(it) }
        val fileBuf = ByteArray(32).also { "system.img".toByteArray().copyInto(it) }
        entry.put(nameBuf)
        entry.put(fileBuf)
        entry.put(ByteArray(32))
        pit.put(entry.array())

        val parsedPit = StreamingFirmwareParser.parsePitBytes(pit.array())
        assertEquals(1, parsedPit.size)
        assertEquals("SYSTEM", parsedPit.first().partitionName)
        assertEquals("system.img", parsedPit.first().flashFileName)

        // 2. Android boot.img header v0 OS 6.0.1
        val boot = ByteArray(2048)
        val bbb = ByteBuffer.wrap(boot).order(ByteOrder.LITTLE_ENDIAN)
        bbb.put("ANDROID!".toByteArray(Charsets.US_ASCII))
        bbb.putInt(123456) // kernel_size
        bbb.putInt(0x10008000)
        bbb.putInt(65432) // ramdisk_size
        bbb.putInt(0x11000000)
        bbb.putInt(0)
        bbb.putInt(0)
        bbb.putInt(0)
        bbb.putInt(2048)
        bbb.putInt(0)
        bbb.putInt((6 shl 25) or (0 shl 18) or (1 shl 11))
        bbb.position(64)
        bbb.put("console=ttyAMA0".toByteArray(Charsets.US_ASCII))

        val bootInfo = StreamingFirmwareParser.parseBootImageHeader(boot)
        assertNotNull(bootInfo)
        assertEquals("6.0.1", bootInfo?.osVersion)
        assertEquals(123456, bootInfo?.kernelSize)

        // 3. Android sparse header
        val sp = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
        sp.putInt(0xED26FF3A.toInt())
        sp.putShort(1)
        sp.putShort(0)
        sp.putShort(28)
        sp.putShort(12)
        sp.putInt(4096)
        sp.putInt(1024)
        sp.putInt(1)
        sp.putInt(0)

        val spInfo = StreamingFirmwareParser.parseSparseHeader(sp.array())
        assertNotNull(spInfo)
        assertEquals(4096, spInfo?.blockSize)
        assertEquals(4194304L, spInfo?.logicalSizeBytes)
    }

    @Test
    fun `secret redaction strips OpenAI Gemini and Bearer tokens`() {
        val raw = "Error calling with sk-proj-abcdef123456 and AIzaSyDummyKey12345678 and Bearer tok_123456789"
        val redacted = KeystoreSecretManager.redactSecret(raw)
        assertFalse(redacted.contains("sk-proj-abcdef123456"))
        assertFalse(redacted.contains("AIzaSyDummyKey12345678"))
        assertFalse(redacted.contains("tok_123456789"))
    }

    @Test
    fun `deterministic AI proposal validator blocks physical block paths and analysis-only mode`() {
        val (blockedAnalysis, _) = ProviderIndependentAiClient.validateProposalDeterministically(
            "vm_config",
            "Set virtio-blk",
            AiPermissionLevel.ANALYSIS_ONLY
        )
        assertFalse(blockedAnalysis)

        val (blockedHostBlock, _) = ProviderIndependentAiClient.validateProposalDeterministically(
            "vm_config",
            "Write directly to /dev/block/mmcblk0",
            AiPermissionLevel.ASSISTED_MODIFICATIONS
        )
        assertFalse(blockedHostBlock)

        val (allowed, _) = ProviderIndependentAiClient.validateProposalDeterministically(
            "vm_config",
            "Update guest fstab.virtio mount point",
            AiPermissionLevel.ASSISTED_MODIFICATIONS
        )
        assertTrue(allowed)
    }
}
