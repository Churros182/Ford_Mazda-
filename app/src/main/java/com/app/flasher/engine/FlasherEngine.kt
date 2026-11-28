package com.app.flasher.engine

import android.content.Context
import com.app.flasher.parsers.BlockRole
import com.app.flasher.parsers.ChecksumUtils
import com.app.flasher.parsers.FirmwareBlock
import com.app.flasher.parsers.ParsedFirmware
import com.app.flasher.parsers.TargetModule
import com.app.flasher.profiles.EcuProfile
import com.app.flasher.profiles.VehicleProfileRegistry
import com.app.flasher.transport.bluetooth.VLinkerBusProtocol
import com.app.flasher.transport.bluetooth.VLinkerTransceiver
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class FlasherEngine(
    private val context: Context,
    private val profileRegistry: VehicleProfileRegistry = VehicleProfileRegistry()
) {

    companion object {
        const val MIN_FLASH_BATTERY_VOLTAGE = 12.4f
    }

    private val _progress = MutableStateFlow(
        TransferProgress(
            operationName = "Listo",
            stage = "En espera",
            bytesProcessed = 0L,
            totalBytes = 0L,
            speedKbps = 0.0,
            isRunning = false
        )
    )
    val progress: StateFlow<TransferProgress> = _progress.asStateFlow()

    suspend fun detectVehicle(transceiver: VLinkerTransceiver): VehicleDetectionResult =
        withContext(Dispatchers.IO) {
            ensureConnected(transceiver)
            val session = UdsIsoTpSession(transceiver)
            val scanOrder = listOf(
                VLinkerBusProtocol.CAN_FD,
                VLinkerBusProtocol.HS_CAN,
                VLinkerBusProtocol.MS_CAN,
                VLinkerBusProtocol.J1850_PWM,
                VLinkerBusProtocol.ISO_9141
            )

            var detectedVin: String? = null
            var detectedProtocol: VLinkerBusProtocol = VLinkerBusProtocol.HS_CAN
            var detectedModule = TargetModule.PCM
            var swPart = "DESCONOCIDO"
            var hwPart: String? = null
            var bootId: String? = null

            for (bus in scanOrder) {
                updateProgress("Auto-VIN", "Escaneando ${bus.displayName}...", 0, 100, 0.0, true)
                val selected = transceiver.selectProtocol(bus)
                if (!selected) continue

                val headersToProbe = when (bus) {
                    VLinkerBusProtocol.J1850_PWM, VLinkerBusProtocol.ISO_9141 -> listOf(
                        Triple(TargetModule.PCM, "C410F1", "C4F110"),
                        Triple(TargetModule.PCM, "686AF1", null)
                    )
                    VLinkerBusProtocol.MS_CAN -> listOf(
                        Triple(TargetModule.BCM, "726", "72E"),
                        Triple(TargetModule.IC, "720", "728")
                    )
                    else -> listOf(
                        Triple(TargetModule.PCM, "7E0", "7E8"),
                        Triple(TargetModule.TCM, "7E1", "7E9")
                    )
                }

                for ((module, txHeader, rxHeader) in headersToProbe) {
                    transceiver.setHeader(txHeader, rxHeader)
                    val vinCandidate = if (bus == VLinkerBusProtocol.J1850_PWM || bus == VLinkerBusProtocol.ISO_9141) {
                        readVinLegacyOrUds(session)
                    } else {
                        readDidAscii(session, 0xF190) ?: readVinMode09(session)
                    }

                    if (!vinCandidate.isNullOrBlank() && vinCandidate.length >= 11) {
                        detectedVin = sanitizeVin(vinCandidate)
                        detectedProtocol = bus
                        detectedModule = module
                        swPart = readDidAscii(session, 0xF188)
                            ?: readDidAscii(session, 0xF191)
                            ?: "OEM-${detectedVin.takeLast(6)}"
                        hwPart = readDidAscii(session, 0xF191)
                        bootId = readDidAscii(session, 0xF180)
                        break
                    }
                }
                if (detectedVin != null) break
            }

            if (detectedVin == null) {
                resetProgress("Vehículo no detectado")
                throw IOException("No se detectó respuesta VIN en HS-CAN, MS-CAN, CAN-FD ni J1850 PWM. Verifica el encendido (IGN ON).")
            }

            val modelYear = decodeVinModelYear(detectedVin)
            val makeName = inferMakeFromVin(detectedVin)
            val profile = profileRegistry.findBestProfile(
                modelYear = modelYear,
                partNumber = swPart,
                protocol = detectedProtocol,
                targetModule = detectedModule
            )

            resetProgress("Vehículo detectado ($detectedVin)")
            VehicleDetectionResult(
                vin = detectedVin,
                modelYear = modelYear,
                makeName = makeName,
                protocol = detectedProtocol,
                activeModule = detectedModule,
                swPartNumber = swPart,
                hwPartNumber = hwPart,
                bootSoftwareId = bootId,
                ecuProfile = profile
            )
        }

    suspend fun readBootloader(
        transceiver: VLinkerTransceiver,
        profile: EcuProfile,
        vin: String
    ): BootloaderReadResult = withContext(Dispatchers.IO) {
        ensureConnected(transceiver)
        transceiver.selectProtocol(profile.busProtocol)
        transceiver.setHeader(profile.txHeaderHex, profile.rxHeaderHex)
        val session = UdsIsoTpSession(transceiver)

        updateProgress("Read Bootloader", "Leyendo DID 0xF180 (BootSoftwareIdentification)...", 0, 1, 0.0, true)
        val bootId = readDidAscii(session, 0xF180) ?: "BOOT-ID-N/A"

        enterExtendedAndUnlock(session, profile, sessionSubFunction = 0x03)

        val bootRange = profile.memoryMap.bootloaderRange
        val sampleMax = minOf(bootRange.last - bootRange.first + 1L, 16L * 1024L)
        val sectorBytes = readMemoryRegion(
            session = session,
            profile = profile,
            startAddress = bootRange.first,
            totalLength = sampleMax,
            opName = "Read Bootloader"
        )

        val fileName = "${sanitizeFileToken(vin)}_${profile.targetModule.name}_BOOTLOADER_${timestampTag()}.bin"
        val outFile = File(getBackupDir(), fileName).apply { writeBytes(sectorBytes) }

        resetProgress("Bootloader leído (${sectorBytes.size} bytes)")
        BootloaderReadResult(
            bootSoftwareId = bootId,
            sectorBytes = sectorBytes,
            savedFile = outFile
        )
    }

    suspend fun performBackup(
        transceiver: VLinkerTransceiver,
        profile: EcuProfile,
        vin: String,
        partNumber: String
    ): BackupReadResult = withContext(Dispatchers.IO) {
        ensureConnected(transceiver)
        transceiver.selectProtocol(profile.busProtocol)
        transceiver.setHeader(profile.txHeaderHex, profile.rxHeaderHex)
        val session = UdsIsoTpSession(transceiver)

        enterExtendedAndUnlock(session, profile, sessionSubFunction = 0x03)

        val fullRange = profile.memoryMap.fullRange
        val requestedTotal = minOf(profile.memoryMap.totalFlashSizeBytes, fullRange.last - fullRange.first + 1L)
        val startTime = System.currentTimeMillis()
        val flashBytes = readMemoryRegion(
            session = session,
            profile = profile,
            startAddress = fullRange.first,
            totalLength = requestedTotal,
            opName = "Backup ECU"
        )

        val elapsedSec = ((System.currentTimeMillis() - startTime).coerceAtLeast(1L)) / 1000.0
        val avgSpeed = (flashBytes.size / 1024.0) / elapsedSec

        val fileName = "${sanitizeFileToken(vin)}_${profile.targetModule.name}_${sanitizeFileToken(partNumber)}_${timestampTag()}.bin"
        val outFile = File(getBackupDir(), fileName).apply { writeBytes(flashBytes) }
        val crcHex = "%08X".format(ChecksumUtils.crc32(flashBytes))

        resetProgress("Backup guardado: $fileName")
        BackupReadResult(
            file = outFile,
            totalBytes = flashBytes.size.toLong(),
            crc32Hex = crcHex,
            averageSpeedKbps = avgSpeed
        )
    }

    suspend fun writeFirmware(
        transceiver: VLinkerTransceiver,
        profile: EcuProfile,
        firmware: ParsedFirmware,
        mode: FlashMode
    ): FlashWriteResult = withContext(Dispatchers.IO) {
        ensureConnected(transceiver)

        updateProgress("Pre-Check", "Verificando voltaje de batería (ATRV)...", 0, 1, 0.0, true)
        val voltage = transceiver.readVoltage()
            ?: throw IOException("No se pudo leer el voltaje del vehículo mediante ATRV.")
        if (voltage <= MIN_FLASH_BATTERY_VOLTAGE) {
            resetProgress("Voltaje insuficiente (${voltage}V)")
            throw IllegalStateException(
                String.format(
                    Locale.US,
                    "Voltaje insuficiente (%.2fV). Se requiere > %.1fV con cargador/estabilizador antes de flashear.",
                    voltage,
                    MIN_FLASH_BATTERY_VOLTAGE
                )
            )
        }

        val blocksToWrite = selectBlocksForMode(firmware, mode)
        if (blocksToWrite.isEmpty()) {
            throw IllegalArgumentException("El firmware seleccionado no contiene bloques aplicables para el modo ${mode.label}.")
        }

        transceiver.selectProtocol(profile.busProtocol)
        transceiver.setHeader(profile.txHeaderHex, profile.rxHeaderHex)
        val session = UdsIsoTpSession(transceiver)

        val totalBytes = blocksToWrite.sumOf { it.length }
        var writtenBytes = 0L
        val startTime = System.currentTimeMillis()

        // 1. 0x10 0x02 Programming Session
        updateProgress("Flash (${mode.label})", "Iniciando Sesión de Programación (0x10 0x02)...", 0, totalBytes, 0.0, true)
        session.request(byteArrayOf(0x10, 0x02))

        // 2. 0x27 Seed-Key Security Access
        updateProgress("Flash (${mode.label})", "Desbloqueando Seguridad ECU (0x27)...", 0, totalBytes, 0.0, true)
        unlockSecurity(session, profile)

        // 3. Por cada bloque: 0x31 Erase -> 0x34 RequestDownload -> 0x36 TransferData -> 0x37 RequestTransferExit
        for (block in blocksToWrite) {
            ensureConnected(transceiver)

            updateProgress(
                "Flash (${mode.label})",
                "Borrando memoria 0x${block.startAddress.toString(16).uppercase(Locale.ROOT)} (0x31)...",
                writtenBytes,
                totalBytes,
                computeSpeedKbps(writtenBytes, startTime),
                true
            )
            val eraseReq = buildEraseRoutineRequest(profile.eraseRoutineId, block.startAddress, block.length)
            session.request(eraseReq, timeoutMs = 12000L)

            updateProgress(
                "Flash (${mode.label})",
                "Solicitando descarga ${block.label} (0x34)...",
                writtenBytes,
                totalBytes,
                computeSpeedKbps(writtenBytes, startTime),
                true
            )
            val reqDownload = buildRequestDownload(
                dataFormatId = firmware.dataFormatIdentifier,
                addressAndLengthFormat = profile.addressAndLengthFormatId,
                startAddress = block.startAddress,
                length = block.length
            )
            val dlResp = session.request(reqDownload, timeoutMs = 6000L)
            val ecuMaxBlock = parseMaxNumberOfBlockLength(dlResp, profile.memoryMap.writeMaxBlockLength)
            val chunkPayloadSize = (ecuMaxBlock - 2).coerceIn(32, profile.memoryMap.writeMaxBlockLength)

            var offset = 0
            var seqCounter = 1
            while (offset < block.data.size) {
                ensureConnected(transceiver)
                val end = min(offset + chunkPayloadSize, block.data.size)
                val slice = block.data.copyOfRange(offset, end)
                val transferFrame = ByteArray(2 + slice.size)
                transferFrame[0] = 0x36
                transferFrame[1] = (seqCounter and 0xFF).toByte()
                slice.copyInto(transferFrame, destinationOffset = 2)

                session.request(transferFrame, timeoutMs = 8000L)
                offset = end
                writtenBytes += slice.size
                seqCounter = (seqCounter + 1) and 0xFF
                if (seqCounter == 0) seqCounter = 0

                updateProgress(
                    "Flash (${mode.label})",
                    "Escribiendo ${block.label}...",
                    writtenBytes,
                    totalBytes,
                    computeSpeedKbps(writtenBytes, startTime),
                    true
                )
            }

            updateProgress(
                "Flash (${mode.label})",
                "Finalizando bloque ${block.label} (0x37)...",
                writtenBytes,
                totalBytes,
                computeSpeedKbps(writtenBytes, startTime),
                true
            )
            session.request(byteArrayOf(0x37), timeoutMs = 8000L)
        }

        // 4. 0x11 0x01 Hard ECU Reset
        updateProgress("Flash (${mode.label})", "Reiniciando ECU (0x11 0x01)...", totalBytes, totalBytes, computeSpeedKbps(writtenBytes, startTime), true)
        val resetConfirmed = runCatching {
            val resp = session.request(byteArrayOf(0x11, 0x01), timeoutMs = 5000L)
            resp.isNotEmpty() && (resp[0].toInt() and 0xFF) == 0x51
        }.getOrDefault(false)

        val avgSpeed = computeSpeedKbps(writtenBytes, startTime)
        resetProgress("Flasheo completado (${blocksToWrite.size} bloques)")

        FlashWriteResult(
            mode = mode,
            blocksWritten = blocksToWrite.size,
            totalBytesWritten = writtenBytes,
            averageSpeedKbps = avgSpeed,
            ecuResetConfirmed = resetConfirmed
        )
    }

    private suspend fun enterExtendedAndUnlock(
        session: UdsIsoTpSession,
        profile: EcuProfile,
        sessionSubFunction: Int
    ) {
        runCatching { session.request(byteArrayOf(0x10, sessionSubFunction.toByte())) }
        unlockSecurity(session, profile)
    }

    private suspend fun unlockSecurity(session: UdsIsoTpSession, profile: EcuProfile) {
        val level = profile.securityLevel
        val seedResp = session.request(byteArrayOf(0x27, level.toByte()))
        if (seedResp.size < 4 || (seedResp[0].toInt() and 0xFF) != 0x67) {
            throw IOException("Respuesta inesperada al solicitar semilla 0x27.")
        }
        val seed = seedResp.copyOfRange(2, seedResp.size)
        if (seed.all { it.toInt() == 0 }) return // Ya desbloqueada

        val strategy = profileRegistry.getStrategy(profile.seedKeyStrategyId)
        val key = strategy.computeKey(seed, level)
        val sendKeyReq = ByteArray(2 + key.size)
        sendKeyReq[0] = 0x27
        sendKeyReq[1] = ((level + 1) and 0xFF).toByte()
        key.copyInto(sendKeyReq, destinationOffset = 2)

        val keyResp = session.request(sendKeyReq)
        if (keyResp.isEmpty() || (keyResp[0].toInt() and 0xFF) != 0x67) {
            throw IOException("Fallo en verificación Seed-Key (0x27).")
        }
    }

    private suspend fun readMemoryRegion(
        session: UdsIsoTpSession,
        profile: EcuProfile,
        startAddress: Long,
        totalLength: Long,
        opName: String
    ): ByteArray {
        val out = ByteArrayOutputStream(totalLength.toInt())
        val chunkSize = profile.memoryMap.readChunkSize
        var offset = 0L
        val startTime = System.currentTimeMillis()

        while (offset < totalLength) {
            val toRead = min(chunkSize.toLong(), totalLength - offset).toInt()
            val addr = startAddress + offset
            val chunk = if (profile.supportsReadMemoryByAddress) {
                readMemoryChunk0x23(session, addr, toRead)
            } else {
                readMemoryViaUpload0x35(session, profile, addr, toRead)
            }
            out.write(chunk)
            offset += chunk.size
            updateProgress(
                opName = opName,
                stage = "Leyendo 0x${addr.toString(16).uppercase(Locale.ROOT)}...",
                bytes = offset,
                total = totalLength,
                speedKbps = computeSpeedKbps(offset, startTime),
                running = true
            )
        }
        return out.toByteArray()
    }

    private suspend fun readMemoryChunk0x23(
        session: UdsIsoTpSession,
        address: Long,
        size: Int
    ): ByteArray {
        val req = byteArrayOf(
            0x23,
            0x14, // 1 byte length, 4 bytes address
            ((address ushr 24) and 0xFF).toByte(),
            ((address ushr 16) and 0xFF).toByte(),
            ((address ushr 8) and 0xFF).toByte(),
            (address and 0xFF).toByte(),
            (size and 0xFF).toByte()
        )
        val resp = session.request(req, timeoutMs = 5000L)
        if (resp.isEmpty() || (resp[0].toInt() and 0xFF) != 0x63) {
            throw IOException("Respuesta inválida de ReadMemoryByAddress (0x23)")
        }
        return resp.copyOfRange(1, resp.size)
    }

    private suspend fun readMemoryViaUpload0x35(
        session: UdsIsoTpSession,
        profile: EcuProfile,
        address: Long,
        size: Int
    ): ByteArray {
        val reqUpload = buildRequestDownload(
            dataFormatId = 0x00,
            addressAndLengthFormat = profile.addressAndLengthFormatId,
            startAddress = address,
            length = size.toLong()
        ).apply { this[0] = 0x35 }
        session.request(reqUpload, timeoutMs = 5000L)

        val collected = ByteArrayOutputStream()
        var seq = 1
        while (collected.size() < size) {
            val resp = session.request(byteArrayOf(0x36, (seq and 0xFF).toByte()), timeoutMs = 5000L)
            if (resp.size <= 2 || (resp[0].toInt() and 0xFF) != 0x76) break
            collected.write(resp, 2, resp.size - 2)
            seq = (seq + 1) and 0xFF
        }
        runCatching { session.request(byteArrayOf(0x37)) }
        return collected.toByteArray()
    }

    private fun selectBlocksForMode(firmware: ParsedFirmware, mode: FlashMode): List<FirmwareBlock> {
        return when (mode) {
            FlashMode.FULL_FLASH -> {
                val ordered = firmware.bootloaderBlocks + firmware.strategyBlocks + firmware.calibrationBlocks
                ordered.ifEmpty { firmware.blocks }
            }
            FlashMode.CALIBRATION_ONLY -> {
                firmware.calibrationBlocks.ifEmpty {
                    val nonBoot = firmware.blocks.filter { it.role != BlockRole.BOOTLOADER }
                    nonBoot.ifEmpty { listOfNotNull(firmware.blocks.lastOrNull()) }
                }
            }
        }
    }

    private fun buildEraseRoutineRequest(routineId: Int, startAddress: Long, length: Long): ByteArray {
        return byteArrayOf(
            0x31,
            0x01,
            ((routineId ushr 8) and 0xFF).toByte(),
            (routineId and 0xFF).toByte(),
            ((startAddress ushr 24) and 0xFF).toByte(),
            ((startAddress ushr 16) and 0xFF).toByte(),
            ((startAddress ushr 8) and 0xFF).toByte(),
            (startAddress and 0xFF).toByte(),
            ((length ushr 24) and 0xFF).toByte(),
            ((length ushr 16) and 0xFF).toByte(),
            ((length ushr 8) and 0xFF).toByte(),
            (length and 0xFF).toByte()
        )
    }

    private fun buildRequestDownload(
        dataFormatId: Int,
        addressAndLengthFormat: Int,
        startAddress: Long,
        length: Long
    ): ByteArray {
        return byteArrayOf(
            0x34,
            (dataFormatId and 0xFF).toByte(),
            (addressAndLengthFormat and 0xFF).toByte(),
            ((startAddress ushr 24) and 0xFF).toByte(),
            ((startAddress ushr 16) and 0xFF).toByte(),
            ((startAddress ushr 8) and 0xFF).toByte(),
            (startAddress and 0xFF).toByte(),
            ((length ushr 24) and 0xFF).toByte(),
            ((length ushr 16) and 0xFF).toByte(),
            ((length ushr 8) and 0xFF).toByte(),
            (length and 0xFF).toByte()
        )
    }

    private fun parseMaxNumberOfBlockLength(response: ByteArray, defaultMax: Int): Int {
        if (response.size < 3 || (response[0].toInt() and 0xFF) != 0x74) return defaultMax
        val lenFormat = (response[1].toInt() ushr 4) and 0x0F
        if (lenFormat <= 0 || 2 + lenFormat > response.size) return defaultMax
        var value = 0
        for (i in 0 until lenFormat) {
            value = (value shl 8) or (response[2 + i].toInt() and 0xFF)
        }
        return if (value in 64..4096) value else defaultMax
    }

    private suspend fun readVinLegacyOrUds(session: UdsIsoTpSession): String? {
        return readVinMode09(session) ?: readDidAscii(session, 0xF190)
    }

    private suspend fun readVinMode09(session: UdsIsoTpSession): String? {
        val resp = runCatching { session.request(byteArrayOf(0x09, 0x02), timeoutMs = 2500L) }.getOrNull()
            ?: return null
        if (resp.size < 5 || (resp[0].toInt() and 0xFF) != 0x49) return null
        val startIdx = if ((resp[2].toInt() and 0xFF) == 0x01) 3 else 2
        val rawText = String(resp, startIdx, resp.size - startIdx, Charsets.US_ASCII)
        val cleaned = sanitizeVin(rawText)
        return cleaned.takeIf { it.length >= 11 }
    }

    private suspend fun readDidAscii(session: UdsIsoTpSession, did: Int): String? {
        val hi = ((did ushr 8) and 0xFF).toByte()
        val lo = (did and 0xFF).toByte()
        val resp = runCatching { session.request(byteArrayOf(0x22, hi, lo), timeoutMs = 2500L) }.getOrNull()
            ?: return null
        if (resp.size <= 3 || (resp[0].toInt() and 0xFF) != 0x62) return null
        val ascii = String(resp, 3, resp.size - 3, Charsets.US_ASCII)
            .replace(Regex("[^A-Za-z0-9\\-_.]"), "")
            .trim()
        return ascii.takeIf { it.isNotBlank() }
    }

    fun decodeVinModelYear(vin: String): Int? {
        if (vin.length < 10) return null
        val yearCode = vin[9].uppercaseChar()
        val seventhChar = vin[6]
        val isPost2010 = seventhChar.isLetter()

        val yearOffset = when (yearCode) {
            'A' -> 0; 'B' -> 1; 'C' -> 2; 'D' -> 3; 'E' -> 4; 'F' -> 5
            'G' -> 6; 'H' -> 7; 'J' -> 8; 'K' -> 9; 'L' -> 10; 'M' -> 11
            'N' -> 12; 'P' -> 13; 'R' -> 14; 'S' -> 15; 'T' -> 16; 'V' -> 17
            'W' -> 18; 'X' -> 19; 'Y' -> 20
            '1' -> 21; '2' -> 22; '3' -> 23; '4' -> 24; '5' -> 25
            '6' -> 26; '7' -> 27; '8' -> 28; '9' -> 29
            else -> return null
        }

        return if (yearCode.isDigit()) {
            2001 + (yearOffset - 21)
        } else {
            val candidate = if (isPost2010) 2010 + yearOffset else 1980 + yearOffset
            if (candidate < 1996) 2010 + yearOffset else candidate
        }
    }

    private fun inferMakeFromVin(vin: String): String {
        val wmi = vin.take(3).uppercase(Locale.ROOT)
        return when {
            wmi.startsWith("JM") || wmi.startsWith("3MZ") || wmi.startsWith("1YV") || wmi.startsWith("4F") -> "Mazda"
            wmi.startsWith("1F") || wmi.startsWith("2F") || wmi.startsWith("3F") ||
                wmi.startsWith("WF0") || wmi.startsWith("6FP") || wmi.startsWith("MAJ") -> "Ford"
            else -> "Ford / Mazda"
        }
    }

    private fun sanitizeVin(raw: String): String {
        return raw.uppercase(Locale.ROOT).replace(Regex("[^A-HJ-NPR-Z0-9]"), "").take(17)
    }

    private fun ensureConnected(transceiver: VLinkerTransceiver) {
        if (!transceiver.isConnected.value) {
            throw IOException("El adaptador vLinker Bluetooth no está conectado.")
        }
    }

    private fun getBackupDir(): File {
        return File(context.filesDir, "ecu_backups").apply { mkdirs() }
    }

    private fun timestampTag(): String {
        return SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    }

    private fun sanitizeFileToken(token: String): String {
        return token.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "UNKNOWN" }
    }

    private fun computeSpeedKbps(bytes: Long, startTimeMs: Long): Double {
        val elapsedSec = ((System.currentTimeMillis() - startTimeMs).coerceAtLeast(100L)) / 1000.0
        return (bytes / 1024.0) / elapsedSec
    }

    private fun updateProgress(
        opName: String,
        stage: String,
        bytes: Long,
        total: Long,
        speedKbps: Double,
        running: Boolean
    ) {
        _progress.value = TransferProgress(
            operationName = opName,
            stage = stage,
            bytesProcessed = bytes,
            totalBytes = total,
            speedKbps = speedKbps,
            isRunning = running
        )
    }

    private fun resetProgress(finalStage: String) {
        val prev = _progress.value
        _progress.value = prev.copy(
            stage = finalStage,
            isRunning = false
        )
    }
}
