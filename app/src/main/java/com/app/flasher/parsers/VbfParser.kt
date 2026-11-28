package com.app.flasher.parsers

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

class VbfParser {

    fun canParse(file: File): Boolean {
        if (file.extension.equals("vbf", ignoreCase = true)) return true
        val preview = file.inputStream().use { stream ->
            val buf = ByteArray(256)
            val count = stream.read(buf)
            if (count > 0) String(buf, 0, count, Charsets.ISO_8859_1) else ""
        }
        return preview.contains("vbf_version", ignoreCase = true)
    }

    fun parse(file: File): ParsedFirmware {
        val raw = file.readBytes()
        val headerEndOffset = findHeaderEndOffset(raw)
        val headerText = String(raw, 0, headerEndOffset, Charsets.ISO_8859_1)
        val cleanedHeader = stripComments(headerText)

        val vbfVersion = extractScalar(cleanedHeader, "vbf_version") ?: "2.x"
        val swPartNumber = extractScalar(cleanedHeader, "sw_part_number")
            ?: file.nameWithoutExtension
        val swPartType = extractScalar(cleanedHeader, "sw_part_type") ?: "EXE"
        val ecuAddressRaw = extractScalar(cleanedHeader, "ecu_address")
        val dataFormatId = extractHexOrInt(cleanedHeader, "data_format_identifier") ?: 0x00
        val fileChecksum = extractHexOrLong(cleanedHeader, "file_checksum")
        val callAddress = extractHexOrLong(cleanedHeader, "call")
        val eraseRegions = extractEraseRegions(cleanedHeader)

        val metadata = mutableMapOf<String, String>()
        metadata["vbf_version"] = vbfVersion
        metadata["sw_part_type"] = swPartType
        ecuAddressRaw?.let { metadata["ecu_address"] = it }
        callAddress?.let { metadata["call_address"] = "0x${it.toString(16).uppercase(Locale.ROOT)}" }
        extractScalar(cleanedHeader, "network")?.let { metadata["network"] = it }
        extractScalar(cleanedHeader, "description")?.let { metadata["description"] = it }

        val targetModule = FirmwareIdentifier.inferModule(
            ecuAddressHex = ecuAddressRaw,
            partNumber = swPartNumber,
            fileName = file.name
        )

        val blocks = parseBinaryBlocks(
            raw = raw,
            startOffset = headerEndOffset,
            vbfVersion = vbfVersion,
            swPartType = swPartType,
            eraseRegions = eraseRegions
        )

        val minAddr = blocks.minOfOrNull { it.startAddress } ?: 0L
        val maxAddr = blocks.maxOfOrNull { it.endAddress } ?: 0L
        val computedFileCrc32 = ChecksumUtils.crc32(blocks.map { it.data })
        val allBlockCrcsValid = blocks.all { block ->
            block.crc16 == null || block.crc16 == ChecksumUtils.crc16Ccitt(block.data)
        }
        val fileCrcMatches = fileChecksum == null || fileChecksum == computedFileCrc32

        return ParsedFirmware(
            fileName = file.name,
            filePath = file.absolutePath,
            format = FirmwareFormat.VBF,
            headerVersion = "VBF $vbfVersion",
            swPartNumber = swPartNumber,
            swPartType = swPartType,
            ecuAddressHex = ecuAddressRaw,
            targetModule = targetModule,
            dataFormatIdentifier = dataFormatId,
            eraseRegions = eraseRegions,
            blocks = blocks,
            startAddress = minAddr,
            endAddress = maxAddr,
            fileChecksum = fileChecksum ?: computedFileCrc32,
            checksumValid = allBlockCrcsValid && fileCrcMatches,
            metadata = metadata
        )
    }

    private fun findHeaderEndOffset(raw: ByteArray): Int {
        var inLineComment = false
        var inBlockComment = false
        var inString = false
        var braceDepth = 0
        var seenHeaderBlock = false
        var i = 0

        while (i < raw.size) {
            val c = raw[i].toInt() and 0xFF
            val next = if (i + 1 < raw.size) raw[i + 1].toInt() and 0xFF else -1

            if (inLineComment) {
                if (c == '\n'.code) inLineComment = false
                i++
                continue
            }
            if (inBlockComment) {
                if (c == '*'.code && next == '/'.code) {
                    inBlockComment = false
                    i += 2
                } else {
                    i++
                }
                continue
            }
            if (inString) {
                if (c == '\\'.code) {
                    i += 2
                    continue
                }
                if (c == '"'.code) inString = false
                i++
                continue
            }

            if (c == '/'.code && next == '/'.code) {
                inLineComment = true
                i += 2
                continue
            }
            if (c == '/'.code && next == '*'.code) {
                inBlockComment = true
                i += 2
                continue
            }
            if (c == '"'.code) {
                inString = true
                i++
                continue
            }
            if (c == '{'.code) {
                braceDepth++
                seenHeaderBlock = true
            } else if (c == '}'.code) {
                braceDepth--
                if (seenHeaderBlock && braceDepth == 0) {
                    var end = i + 1
                    while (end < raw.size && (raw[end] == ';'.code.toByte() || raw[end] == '\r'.code.toByte() || raw[end] == '\n'.code.toByte() || raw[end] == ' '.code.toByte())) {
                        // VBF binary data starts immediately after optional whitespace/semicolon following '}'
                        // Stop skipping once we hit non-whitespace/semicolon
                        if (raw[end] != ';'.code.toByte() && raw[end] != '\r'.code.toByte() && raw[end] != '\n'.code.toByte() && raw[end] != ' '.code.toByte()) {
                            break
                        }
                        end++
                    }
                    return end
                }
            }
            i++
        }
        throw IllegalArgumentException("Cabecera VBF inválida: no se encontró el cierre '}'")
    }

    private fun parseBinaryBlocks(
        raw: ByteArray,
        startOffset: Int,
        vbfVersion: String,
        swPartType: String,
        eraseRegions: List<LongRange>
    ): List<FirmwareBlock> {
        val blocks = mutableListOf<FirmwareBlock>()
        var offset = startOffset
        var index = 0
        val expectsCrc16 = !vbfVersion.startsWith("1.")

        while (offset + 8 <= raw.size) {
            val headerBuf = ByteBuffer.wrap(raw, offset, 8).order(ByteOrder.BIG_ENDIAN)
            val startAddr = headerBuf.int.toLong() and 0xFFFFFFFFL
            val length = headerBuf.int.toLong() and 0xFFFFFFFFL
            offset += 8

            if (length <= 0 || offset + length > raw.size) {
                break
            }

            val payload = raw.copyOfRange(offset, offset + length.toInt())
            offset += length.toInt()

            var crc16: Int? = null
            if (expectsCrc16 && offset + 2 <= raw.size) {
                crc16 = ((raw[offset].toInt() and 0xFF) shl 8) or (raw[offset + 1].toInt() and 0xFF)
                offset += 2
            }

            val role = classifyVbfBlockRole(
                swPartType = swPartType,
                startAddress = startAddr,
                eraseRegions = eraseRegions,
                blockIndex = index
            )
            val label = when (role) {
                BlockRole.BOOTLOADER -> "SBL / Bootloader #$index"
                BlockRole.STRATEGY -> "Estrategia / Programa #$index"
                BlockRole.CALIBRATION -> "Calibración / Tablas #$index"
                else -> "Bloque VBF #$index"
            }

            blocks += FirmwareBlock(
                index = index,
                startAddress = startAddr,
                length = length,
                data = payload,
                crc16 = crc16,
                crc32 = ChecksumUtils.crc32(payload),
                role = role,
                label = label
            )
            index++
        }

        if (blocks.isEmpty()) {
            throw IllegalArgumentException("El archivo VBF no contiene bloques binarios válidos.")
        }
        return blocks
    }

    private fun classifyVbfBlockRole(
        swPartType: String,
        startAddress: Long,
        eraseRegions: List<LongRange>,
        blockIndex: Int
    ): BlockRole {
        val upperType = swPartType.uppercase(Locale.ROOT)
        return when {
            upperType.contains("SBL") || upperType.contains("BOOT") -> BlockRole.BOOTLOADER
            upperType.contains("CAL") || upperType == "DATA" -> BlockRole.CALIBRATION
            upperType == "EXE" || upperType == "SIGCFG" -> {
                if (eraseRegions.size > 1 && blockIndex > 0 && startAddress >= 0x00100000L) {
                    BlockRole.CALIBRATION
                } else {
                    BlockRole.STRATEGY
                }
            }
            startAddress < 0x00020000L -> BlockRole.BOOTLOADER
            else -> BlockRole.STRATEGY
        }
    }

    private fun stripComments(input: String): String {
        val out = StringBuilder(input.length)
        var i = 0
        var inString = false
        while (i < input.length) {
            val c = input[i]
            val next = if (i + 1 < input.length) input[i + 1] else '\u0000'
            if (inString) {
                out.append(c)
                if (c == '\\' && i + 1 < input.length) {
                    out.append(next)
                    i += 2
                    continue
                }
                if (c == '"') inString = false
                i++
                continue
            }
            if (c == '"') {
                inString = true
                out.append(c)
                i++
                continue
            }
            if (c == '/' && next == '/') {
                while (i < input.length && input[i] != '\n') i++
                continue
            }
            if (c == '/' && next == '*') {
                i += 2
                while (i + 1 < input.length && !(input[i] == '*' && input[i + 1] == '/')) i++
                i += 2
                continue
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun extractScalar(header: String, key: String): String? {
        val regex = Regex("""\b$key\s*=\s*"?([^";\r\n{}]+)"?\s*;?""", RegexOption.IGNORE_CASE)
        return regex.find(header)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun extractHexOrInt(header: String, key: String): Int? {
        val raw = extractScalar(header, key) ?: return null
        return parseNumeric(raw)?.toInt()
    }

    private fun extractHexOrLong(header: String, key: String): Long? {
        val raw = extractScalar(header, key) ?: return null
        return parseNumeric(raw)
    }

    private fun extractEraseRegions(header: String): List<LongRange> {
        val eraseMatch = Regex("""\berase\s*=\s*\{(.*?)\}\s*;""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(header) ?: return emptyList()
        val body = eraseMatch.groupValues[1]
        val pairRegex = Regex("""\{\s*(0x[0-9a-fA-F]+|\d+)\s*,\s*(0x[0-9a-fA-F]+|\d+)\s*\}""")
        return pairRegex.findAll(body).mapNotNull { match ->
            val start = parseNumeric(match.groupValues[1]) ?: return@mapNotNull null
            val size = parseNumeric(match.groupValues[2]) ?: return@mapNotNull null
            if (size > 0) start..(start + size - 1L) else null
        }.toList()
    }

    private fun parseNumeric(value: String): Long? {
        val trimmed = value.trim()
        return if (trimmed.startsWith("0x", ignoreCase = true)) {
            trimmed.substring(2).toLongOrNull(16)
        } else {
            trimmed.toLongOrNull(10)
        }
    }
}
