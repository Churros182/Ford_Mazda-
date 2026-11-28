package com.app.flasher.engine

import com.app.flasher.parsers.TargetModule
import com.app.flasher.profiles.EcuProfile
import com.app.flasher.transport.bluetooth.VLinkerBusProtocol
import java.io.File

enum class FlashMode(val label: String, val description: String) {
    CALIBRATION_ONLY(
        label = "Calibration",
        description = "Escribe solo los bloques de calibración y mapas (más rápido y seguro)."
    ),
    FULL_FLASH(
        label = "Full Flash",
        description = "Borra y programa Bootloader/SBL, Estrategia completa y Calibración."
    )
}

data class VehicleDetectionResult(
    val vin: String,
    val modelYear: Int?,
    val makeName: String,
    val protocol: VLinkerBusProtocol,
    val activeModule: TargetModule,
    val swPartNumber: String,
    val hwPartNumber: String?,
    val bootSoftwareId: String?,
    val ecuProfile: EcuProfile
)

data class TransferProgress(
    val operationName: String,
    val stage: String,
    val bytesProcessed: Long,
    val totalBytes: Long,
    val speedKbps: Double,
    val isRunning: Boolean
) {
    val percentage: Int
        get() = if (totalBytes <= 0L) 0 else ((bytesProcessed * 100L) / totalBytes).toInt().coerceIn(0, 100)
}

data class BootloaderReadResult(
    val bootSoftwareId: String,
    val sectorBytes: ByteArray,
    val savedFile: File
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BootloaderReadResult) return false
        return bootSoftwareId == other.bootSoftwareId &&
            sectorBytes.contentEquals(other.sectorBytes) &&
            savedFile == other.savedFile
    }

    override fun hashCode(): Int {
        var result = bootSoftwareId.hashCode()
        result = 31 * result + sectorBytes.contentHashCode()
        result = 31 * result + savedFile.hashCode()
        return result
    }
}

data class BackupReadResult(
    val file: File,
    val totalBytes: Long,
    val crc32Hex: String,
    val averageSpeedKbps: Double
)

data class FlashWriteResult(
    val mode: FlashMode,
    val blocksWritten: Int,
    val totalBytesWritten: Long,
    val averageSpeedKbps: Double,
    val ecuResetConfirmed: Boolean
)
