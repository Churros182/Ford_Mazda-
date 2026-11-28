package com.example

import com.app.flasher.parsers.BlockRole
import com.app.flasher.parsers.PhfParser
import com.app.flasher.parsers.TargetModule
import com.app.flasher.parsers.VbfParser
import com.app.flasher.profiles.Extended12To16ByteSeedKeyStrategy
import com.app.flasher.profiles.FepsScpLegacySeedKeyStrategy
import com.app.flasher.profiles.FordMazda3ByteSeedKeyStrategy
import com.app.flasher.profiles.VehicleProfileRegistry
import com.app.flasher.transport.bluetooth.VLinkerBusProtocol
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlasherCoreUnitTest {

    @Test
    fun vbfParser_parsesHeaderAndBlocksWithValidCrc() {
        val payload = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55)
        val crc = crc16Ccitt(payload)
        val header = """
            vbf_version = 2.4;
            header {
                sw_part_number = "F1FA-14C204-ALB";
                sw_part_type = EXE;
                ecu_address = 0x7E0;
                data_format_identifier = 0x00;
                erase = { { 0x00020000, 0x00010000 } };
            }
        """.trimIndent().toByteArray(Charsets.ISO_8859_1)

        val buf = ByteBuffer.allocate(header.size + 8 + payload.size + 2).order(ByteOrder.BIG_ENDIAN)
        buf.put(header)
        buf.putInt(0x00020000)
        buf.putInt(payload.size)
        buf.put(payload)
        buf.putShort(crc.toShort())

        val temp = File.createTempFile("test_fw", ".vbf").apply {
            writeBytes(buf.array())
            deleteOnExit()
        }

        val parsed = VbfParser().parse(temp)
        assertEquals("F1FA-14C204-ALB", parsed.swPartNumber)
        assertEquals(TargetModule.PCM, parsed.targetModule)
        assertEquals(1, parsed.blocks.size)
        assertEquals(0x00020000L, parsed.startAddress)
        assertTrue(parsed.checksumValid)
    }

    @Test
    fun phfParser_parsesIntelHexWithFordHeader() {
        val phfText = """
            # PART=2R3A-12A650-GB
            # ECU=7E0
            :020000040002F8
            :0400000001020304F2
            :00000001FF
        """.trimIndent()
        val temp = File.createTempFile("test_legacy", ".phf").apply {
            writeText(phfText)
            deleteOnExit()
        }

        val parsed = PhfParser().parse(temp)
        assertEquals("2R3A-12A650-GB", parsed.swPartNumber)
        assertEquals(1, parsed.blocks.size)
        assertEquals(0x00020000L, parsed.startAddress)
        assertEquals(BlockRole.STRATEGY, parsed.blocks.first().role)
        assertTrue(parsed.checksumValid)
    }

    @Test
    fun seedKeyStrategies_produceExpectedLengths() {
        val threeByte = FordMazda3ByteSeedKeyStrategy().computeKey(byteArrayOf(0xA4.toByte(), 0x5B, 0x9C.toByte()))
        assertEquals(3, threeByte.size)

        val extended12 = Extended12To16ByteSeedKeyStrategy().computeKey(ByteArray(12) { it.toByte() })
        assertEquals(12, extended12.size)

        val feps2 = FepsScpLegacySeedKeyStrategy().computeKey(byteArrayOf(0x12, 0x34))
        assertEquals(2, feps2.size)
    }

    @Test
    fun registry_selectsAppropriateProfileAcrossGenerations() {
        val registry = VehicleProfileRegistry()
        val eecv = registry.findBestProfile(2002, "2R3A-12A650-GB", VLinkerBusProtocol.J1850_PWM, TargetModule.PCM)
        assertEquals("ford_eecv_pwm_pcm", eecv.id)

        val skyactiv = registry.findBestProfile(2017, "PYFA-188K2-C", VLinkerBusProtocol.HS_CAN, TargetModule.PCM)
        assertEquals("mazda_skyactiv_denso_mitsubishi", skyactiv.id)

        val mg1 = registry.findBestProfile(2022, "NL3A-14C204-AKD", VLinkerBusProtocol.CAN_FD, TargetModule.PCM)
        assertEquals("ford_mazda_modern_mg1_md1", mg1.id)
    }

    private fun crc16Ccitt(data: ByteArray): Int {
        var crc = 0xFFFF
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc and 0xFFFF
    }
}
