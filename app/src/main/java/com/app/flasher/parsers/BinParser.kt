package com.app.flasher.parsers

import java.io.File
import java.util.Locale

data class BinMemoryLayoutProfile(
    val familyName: String,
    val baseAddress: Long,
    val bootloaderSize: Long,
    val calibrationOffset: Long,
    val defaultModule: TargetModule
)

class BinParser {

    companion object {
        private val PROFILES = mapOf(
            "EEC_V" to BinMemoryLayoutProfile(
                familyName = "Ford EEC-V / J1850 PWM",
                baseAddress = 0x00000000L,
                bootloaderSize = 0x00004000L,
                calibrationOffset = 0x00020000L,
                defaultModule = TargetModule.PCM
            ),
            "SIM28_PCM150" to BinMemoryLayoutProfile(
                familyName = "Ford SIM28 / PCM150F",
                baseAddress = 0x00000000L,
                bootloaderSize = 0x00010000L,
                calibrationOffset = 0x00080000L,
                defaultModule = TargetModule.PCM
            ),
            "EMS2204_MED17" to BinMemoryLayoutProfile(
                familyName = "Ford EMS2204 / MED17",
                baseAddress = 0x00000000L,
                bootloaderSize = 0x00020000L,
                calibrationOffset = 0x00100000L,
                defaultModule = TargetModule.PCM
            ),
            "MAZDA_SKYACTIV" to BinMemoryLayoutProfile(
                familyName = "Mazda Denso / Mitsubishi Skyactiv",
                baseAddress = 0x00000000L,
                bootloaderSize = 0x00020000L,
                calibrationOffset = 0x00180000L,
                defaultModule = TargetModule.PCM
            ),
            "MODERN_MG1_MD1" to BinMemoryLayoutProfile(
                familyName = "Ford/Mazda Bosch MG1 / MD1",
                baseAddress = 0x80000000L,
                bootloaderSize = 0x00040000L,
                calibrationOffset = 0x00300000L,
                defaultModule = TargetModule.PCM
            )
        )
    }

    fun parse(file: File): ParsedFirmware {
        val raw = file.readBytes()
        if (raw.isEmpty()) {
            throw IllegalArgumentException("El archivo BIN está vacío: ${file.name}")
        }

        val detectedPartNumber = extractEmbeddedPartNumber(raw) ?: file.nameWithoutExtension
        val layout = inferBinLayout(raw.size, file.name, detectedPartNumber)
        val inferredModule = FirmwareIdentifier.inferModule(
            ecuAddressHex = null,
            partNumber = detectedPartNumber,
            fileName = file.name
        ).let { if (it == TargetModule.UNKNOWN) layout.defaultModule else it }

        val blocks = splitIntoLogicalBlocks(raw, layout)
        val minAddr = blocks.minOf { it.startAddress }
        val maxAddr = blocks.maxOf { it.endAddress }
        val fileCrc32 = ChecksumUtils.crc32(raw)

        return ParsedFirmware(
            fileName = file.name,
            filePath = file.absolutePath,
            format = FirmwareFormat.BIN,
            headerVersion = "BIN Raw (${layout.familyName})",
            swPartNumber = detectedPartNumber,
            swPartType = "BIN_FULL",
            ecuAddressHex = inferredModule.defaultTxId?.let { "0x${it.toString(16).uppercase(Locale.ROOT)}" },
            targetModule = inferredModule,
            dataFormatIdentifier = 0x00,
            eraseRegions = listOf(minAddr..maxAddr),
            blocks = blocks,
            startAddress = minAddr,
            endAddress = maxAddr,
            fileChecksum = fileCrc32,
            checksumValid = true,
            metadata = mapOf(
                "ecu_family" to layout.familyName,
                "size_bytes" to raw.size.toString(),
                "base_address" to "0x${layout.baseAddress.toString(16).uppercase(Locale.ROOT)}"
            )
        )
    }

    private fun splitIntoLogicalBlocks(
        raw: ByteArray,
        layout: BinMemoryLayoutProfile
    ): List<FirmwareBlock> {
        val size = raw.size.toLong()
        val blocks = mutableListOf<FirmwareBlock>()
        val bootEnd = minOf(layout.bootloaderSize, size).toInt()
        val calStart = minOf(layout.calibrationOffset, size).toInt()

        var idx = 0
        if (bootEnd > 0) {
            val bootBytes = raw.copyOfRange(0, bootEnd)
            blocks += FirmwareBlock(
                index = idx++,
                startAddress = layout.baseAddress,
                length = bootBytes.size.toLong(),
                data = bootBytes,
                crc16 = ChecksumUtils.crc16Ccitt(bootBytes),
                crc32 = ChecksumUtils.crc32(bootBytes),
                role = BlockRole.BOOTLOADER,
                label = "Bootloader / Vector (${layout.familyName})"
            )
        }

        if (calStart > bootEnd) {
            val strategyBytes = raw.copyOfRange(bootEnd, calStart)
            blocks += FirmwareBlock(
                index = idx++,
                startAddress = layout.baseAddress + bootEnd,
                length = strategyBytes.size.toLong(),
                data = strategyBytes,
                crc16 = ChecksumUtils.crc16Ccitt(strategyBytes),
                crc32 = ChecksumUtils.crc32(strategyBytes),
                role = BlockRole.STRATEGY,
                label = "Estrategia Principal"
            )
        }

        if (calStart < raw.size) {
            val calBytes = raw.copyOfRange(calStart, raw.size)
            blocks += FirmwareBlock(
                index = idx,
                startAddress = layout.baseAddress + calStart,
                length = calBytes.size.toLong(),
                data = calBytes,
                crc16 = ChecksumUtils.crc16Ccitt(calBytes),
                crc32 = ChecksumUtils.crc32(calBytes),
                role = BlockRole.CALIBRATION,
                label = "Calibración / Mapas"
            )
        }

        return blocks
    }

    private fun inferBinLayout(
        sizeBytes: Int,
        fileName: String,
        partNumber: String
    ): BinMemoryLayoutProfile {
        val combined = "$fileName $partNumber".uppercase(Locale.ROOT)
        return when {
            combined.contains("MG1") || combined.contains("MD1") || sizeBytes >= 6 * 1024 * 1024 ->
                PROFILES.getValue("MODERN_MG1_MD1")
            combined.contains("PE01") || combined.contains("PY01") || combined.contains("SH01") ||
                combined.contains("SKYACTIV") || combined.contains("DENSO") || sizeBytes in (2 * 1024 * 1024)..(4 * 1024 * 1024) ->
                PROFILES.getValue("MAZDA_SKYACTIV")
            combined.contains("EMS") || combined.contains("MED17") || sizeBytes in (1280 * 1024)..(2 * 1024 * 1024) ->
                PROFILES.getValue("EMS2204_MED17")
            combined.contains("SIM28") || combined.contains("PCM150") || sizeBytes in (512 * 1024)..(1024 * 1024) ->
                PROFILES.getValue("SIM28_PCM150")
            else ->
                PROFILES.getValue("EEC_V")
        }
    }

    private fun extractEmbeddedPartNumber(raw: ByteArray): String? {
        val sampleSize = minOf(raw.size, 256 * 1024)
        val ascii = String(raw, 0, sampleSize, Charsets.ISO_8859_1)
        val fordPattern = Regex("""\b([A-Z0-9]{4}-[A-Z0-9]{5,7}-[A-Z]{1,3})\b""")
        val mazdaPattern = Regex("""\b(P[EYF][0-9A-Z]{2}-[0-9]{2}[A-Z0-9]{3,5}|SH[0-9A-Z]{2}-[0-9]{2}[A-Z0-9]{3,5}|L[358][0-9A-Z]{2}-[0-9]{2}[A-Z0-9]{3,5})\b""")
        return fordPattern.find(ascii)?.value ?: mazdaPattern.find(ascii)?.value
    }
}
