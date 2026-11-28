package com.app.flasher.parsers

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

class PhfParser {

    private data class AddressChunk(val address: Long, val bytes: ByteArray)

    fun canParse(file: File): Boolean {
        if (file.extension.equals("phf", ignoreCase = true)) return true
        val lines = file.bufferedReader().useLines { seq -> seq.take(15).toList() }
        return lines.any { line ->
            val trimmed = line.trim()
            trimmed.startsWith(":") ||
                trimmed.startsWith("S0") ||
                trimmed.startsWith("S1") ||
                trimmed.startsWith("S2") ||
                trimmed.startsWith("S3") ||
                trimmed.contains("PHF", ignoreCase = true)
        }
    }

    fun parse(file: File): ParsedFirmware {
        val lines = file.readLines(Charsets.ISO_8859_1)
        val metadata = mutableMapOf<String, String>()
        val chunks = mutableListOf<AddressChunk>()

        var headerVersion = "PHF Legacy"
        var swPartNumber = file.nameWithoutExtension
        var ecuAddressHex: String? = null
        var swPartType = "PHF"
        var extendedLinearAddress = 0L
        var extendedSegmentAddress = 0L
        var checksumOk = true

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith(":") -> {
                    val parsed = parseIntelHexRecord(
                        line = line,
                        extLinear = extendedLinearAddress,
                        extSegment = extendedSegmentAddress
                    )
                    if (!parsed.checksumValid) checksumOk = false
                    when (parsed.recordType) {
                        0x00 -> chunks += AddressChunk(parsed.fullAddress, parsed.data)
                        0x02 -> extendedSegmentAddress = parsed.extensionValue shl 4
                        0x04 -> extendedLinearAddress = parsed.extensionValue shl 16
                    }
                }
                line.startsWith("S") && line.length >= 4 && line[1].isDigit() -> {
                    val parsed = parseSRecordLine(line)
                    if (!parsed.checksumValid) checksumOk = false
                    if (parsed.recordType == 0 && parsed.data.isNotEmpty()) {
                        val s0Text = String(parsed.data, Charsets.ISO_8859_1).trim { it <= ' ' || it == '\u0000' }
                        if (s0Text.isNotBlank()) metadata["s0_header"] = s0Text
                    } else if (parsed.recordType in 1..3 && parsed.data.isNotEmpty()) {
                        chunks += AddressChunk(parsed.address, parsed.data)
                    }
                }
                else -> {
                    parseHeaderMetadataLine(line, metadata)?.let { (k, v) ->
                        when (k.uppercase(Locale.ROOT)) {
                            "PART", "PART_NUMBER", "SW_PART", "FILENAME" -> swPartNumber = v
                            "VERSION", "HEADER_VER", "PHF_VERSION" -> headerVersion = "PHF $v"
                            "ECU", "ECU_ADDR", "MODULE_ID" -> ecuAddressHex = v
                            "TYPE", "PART_TYPE" -> swPartType = v
                        }
                    }
                    val inlinePart = Regex("""([A-Z0-9]{4}-[A-Z0-9]{5,7}-[A-Z]{1,3})""").find(line)?.value
                    if (inlinePart != null && swPartNumber == file.nameWithoutExtension) {
                        swPartNumber = inlinePart
                    }
                }
            }
        }

        if (chunks.isEmpty()) {
            throw IllegalArgumentException("El archivo PHF no contiene registros Intel-HEX ni S-Record válidos.")
        }

        val mergedBlocks = mergeContiguousChunks(chunks)
        val minAddr = mergedBlocks.minOf { it.startAddress }
        val maxAddr = mergedBlocks.maxOf { it.endAddress }
        val fileCrc = ChecksumUtils.crc32(mergedBlocks.map { it.data })
        val targetModule = FirmwareIdentifier.inferModule(
            ecuAddressHex = ecuAddressHex,
            partNumber = swPartNumber,
            fileName = file.name
        )

        return ParsedFirmware(
            fileName = file.name,
            filePath = file.absolutePath,
            format = FirmwareFormat.PHF,
            headerVersion = headerVersion,
            swPartNumber = swPartNumber,
            swPartType = swPartType,
            ecuAddressHex = ecuAddressHex,
            targetModule = targetModule,
            dataFormatIdentifier = 0x00,
            eraseRegions = mergedBlocks.map { it.startAddress..it.endAddress },
            blocks = mergedBlocks,
            startAddress = minAddr,
            endAddress = maxAddr,
            fileChecksum = fileCrc,
            checksumValid = checksumOk,
            metadata = metadata
        )
    }

    private data class IntelHexResult(
        val recordType: Int,
        val fullAddress: Long,
        val data: ByteArray,
        val extensionValue: Long,
        val checksumValid: Boolean
    )

    private fun parseIntelHexRecord(
        line: String,
        extLinear: Long,
        extSegment: Long
    ): IntelHexResult {
        val hex = line.substring(1).trim()
        val raw = hexToBytes(hex)
        if (raw.size < 5) throw IllegalArgumentException("Registro Intel-HEX truncado: $line")

        val count = raw[0].toInt() and 0xFF
        val addr16 = ((raw[1].toInt() and 0xFF) shl 8) or (raw[2].toInt() and 0xFF)
        val type = raw[3].toInt() and 0xFF
        val data = if (count > 0 && raw.size >= 4 + count) raw.copyOfRange(4, 4 + count) else ByteArray(0)

        var sum = 0
        for (i in 0 until raw.size - 1) {
            sum = (sum + (raw[i].toInt() and 0xFF)) and 0xFF
        }
        val expectedChecksum = ((0x100 - sum) and 0xFF)
        val actualChecksum = raw.last().toInt() and 0xFF

        val extensionValue = if ((type == 0x02 || type == 0x04) && data.size >= 2) {
            (((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)).toLong()
        } else 0L

        val base = if (extLinear != 0L) extLinear else extSegment
        return IntelHexResult(
            recordType = type,
            fullAddress = base + addr16.toLong(),
            data = data,
            extensionValue = extensionValue,
            checksumValid = expectedChecksum == actualChecksum
        )
    }

    private data class SRecordResult(
        val recordType: Int,
        val address: Long,
        val data: ByteArray,
        val checksumValid: Boolean
    )

    private fun parseSRecordLine(line: String): SRecordResult {
        val type = line[1].digitToInt()
        val raw = hexToBytes(line.substring(2).trim())
        if (raw.size < 3) throw IllegalArgumentException("S-Record inválido: $line")

        val addrBytes = when (type) {
            0, 1, 9 -> 2
            2, 8 -> 3
            3, 7 -> 4
            else -> 2
        }

        var addr = 0L
        for (i in 1..addrBytes) {
            addr = (addr shl 8) or (raw[i].toInt() and 0xFF).toLong()
        }

        val dataStart = 1 + addrBytes
        val dataEnd = raw.size - 1
        val data = if (dataEnd > dataStart) raw.copyOfRange(dataStart, dataEnd) else ByteArray(0)

        var sum = 0
        for (i in 0 until raw.size - 1) {
            sum = (sum + (raw[i].toInt() and 0xFF)) and 0xFF
        }
        val expectedChecksum = sum.inv() and 0xFF
        val actualChecksum = raw.last().toInt() and 0xFF

        return SRecordResult(
            recordType = type,
            address = addr,
            data = data,
            checksumValid = expectedChecksum == actualChecksum
        )
    }

    private fun mergeContiguousChunks(chunks: List<AddressChunk>): List<FirmwareBlock> {
        val sorted = chunks.sortedBy { it.address }
        val blocks = mutableListOf<FirmwareBlock>()
        var currentStart = sorted.first().address
        var currentBuffer = ByteArrayOutputStream()
        var expectedNext = currentStart

        fun flush(index: Int) {
            val bytes = currentBuffer.toByteArray()
            if (bytes.isEmpty()) return
            val role = classifyPhfAddress(currentStart, index)
            val label = when (role) {
                BlockRole.BOOTLOADER -> "Bootloader / Vector #$index"
                BlockRole.STRATEGY -> "Estrategia PHF #$index"
                BlockRole.CALIBRATION -> "Calibración PHF #$index"
                else -> "Segmento PHF #$index"
            }
            blocks += FirmwareBlock(
                index = index,
                startAddress = currentStart,
                length = bytes.size.toLong(),
                data = bytes,
                crc16 = ChecksumUtils.crc16Ccitt(bytes),
                crc32 = ChecksumUtils.crc32(bytes),
                role = role,
                label = label
            )
        }

        var blockIdx = 0
        for (chunk in sorted) {
            if (chunk.address == expectedNext && currentBuffer.size() > 0) {
                currentBuffer.write(chunk.bytes)
                expectedNext += chunk.bytes.size
            } else {
                if (currentBuffer.size() > 0) {
                    flush(blockIdx++)
                }
                currentStart = chunk.address
                currentBuffer = ByteArrayOutputStream()
                currentBuffer.write(chunk.bytes)
                expectedNext = chunk.address + chunk.bytes.size
            }
        }
        flush(blockIdx)
        return blocks
    }

    private fun classifyPhfAddress(startAddress: Long, index: Int): BlockRole {
        return when {
            startAddress < 0x00010000L -> BlockRole.BOOTLOADER
            startAddress in 0x00010000L..0x0007FFFFL -> BlockRole.STRATEGY
            startAddress >= 0x00080000L -> BlockRole.CALIBRATION
            index == 0 -> BlockRole.STRATEGY
            else -> BlockRole.CALIBRATION
        }
    }

    private fun parseHeaderMetadataLine(
        line: String,
        metadata: MutableMap<String, String>
    ): Pair<String, String>? {
        val cleaned = line.removePrefix("$").removePrefix(";").removePrefix("#").trim()
        val sepIndex = cleaned.indexOfAny(charArrayOf('=', ':'))
        if (sepIndex <= 0) return null
        val key = cleaned.substring(0, sepIndex).trim()
        val value = cleaned.substring(sepIndex + 1).trim().trim('"')
        if (key.isNotBlank() && value.isNotBlank()) {
            metadata[key] = value
            return key to value
        }
        return null
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "")
        val out = ByteArray(clean.length / 2)
        var i = 0
        while (i + 1 < clean.length) {
            out[i / 2] = clean.substring(i, i + 2).toInt(16).toByte()
            i += 2
        }
        return out
    }
}
