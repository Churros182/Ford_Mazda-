package com.app.flasher.parsers

enum class FirmwareFormat {
    VBF,
    PHF,
    BIN,
    UNKNOWN
}

enum class BlockRole {
    BOOTLOADER,
    STRATEGY,
    CALIBRATION,
    DATA,
    UNKNOWN
}

enum class TargetModule(val displayName: String, val defaultTxId: Int?, val defaultRxId: Int?) {
    PCM("PCM (Powertrain Control Module)", 0x7E0, 0x7E8),
    TCM("TCM (Transmission Control Module)", 0x7E1, 0x7E9),
    BCM("BCM / GEM (Body Control Module)", 0x726, 0x72E),
    IC("IPC / IC (Instrument Cluster)", 0x720, 0x728),
    ABS("ABS / ESP (Anti-Lock Brake)", 0x760, 0x768),
    RCM("RCM (Restraints Control)", 0x737, 0x73F),
    PSCM("PSCM (Power Steering)", 0x730, 0x738),
    APIM("APIM (SYNC Infotainment)", 0x7D0, 0x7D8),
    UNKNOWN("Módulo Desconocido", null, null)
}

data class FirmwareBlock(
    val index: Int,
    val startAddress: Long,
    val length: Long,
    val data: ByteArray,
    val crc16: Int?,
    val crc32: Long?,
    val role: BlockRole,
    val label: String
) {
    val endAddress: Long
        get() = if (length > 0) startAddress + length - 1L else startAddress

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FirmwareBlock) return false
        return index == other.index &&
            startAddress == other.startAddress &&
            length == other.length &&
            data.contentEquals(other.data) &&
            crc16 == other.crc16 &&
            crc32 == other.crc32 &&
            role == other.role &&
            label == other.label
    }

    override fun hashCode(): Int {
        var result = index
        result = 31 * result + startAddress.hashCode()
        result = 31 * result + length.hashCode()
        result = 31 * result + data.contentHashCode()
        result = 31 * result + (crc16 ?: 0)
        result = 31 * result + (crc32?.hashCode() ?: 0)
        result = 31 * result + role.hashCode()
        result = 31 * result + label.hashCode()
        return result
    }
}

data class ParsedFirmware(
    val fileName: String,
    val filePath: String,
    val format: FirmwareFormat,
    val headerVersion: String,
    val swPartNumber: String,
    val swPartType: String,
    val ecuAddressHex: String?,
    val targetModule: TargetModule,
    val dataFormatIdentifier: Int,
    val eraseRegions: List<LongRange>,
    val blocks: List<FirmwareBlock>,
    val startAddress: Long,
    val endAddress: Long,
    val fileChecksum: Long?,
    val checksumValid: Boolean,
    val metadata: Map<String, String> = emptyMap()
) {
    val totalPayloadBytes: Long
        get() = blocks.sumOf { it.length }

    val bootloaderBlocks: List<FirmwareBlock>
        get() = blocks.filter { it.role == BlockRole.BOOTLOADER }

    val strategyBlocks: List<FirmwareBlock>
        get() = blocks.filter { it.role == BlockRole.STRATEGY }

    val calibrationBlocks: List<FirmwareBlock>
        get() = blocks.filter { it.role == BlockRole.CALIBRATION || it.role == BlockRole.DATA }
}

internal object ChecksumUtils {
    fun crc16Ccitt(data: ByteArray, initial: Int = 0xFFFF): Int {
        var crc = initial
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc and 0xFFFF
    }

    fun crc32(data: ByteArray): Long {
        val crc = java.util.zip.CRC32()
        crc.update(data)
        return crc.value
    }

    fun crc32(chunks: List<ByteArray>): Long {
        val crc = java.util.zip.CRC32()
        for (chunk in chunks) {
            crc.update(chunk)
        }
        return crc.value
    }
}
