package com.app.flasher.transport.bluetooth

import java.util.Locale
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

class MockVLinkerTransceiver(
    private val era: MockVehicleEra = MockVehicleEra.FORD_2015_EMS2204
) : VLinkerTransceiver {

    private val _isConnected = MutableStateFlow(true)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _activeProtocol = MutableStateFlow(VLinkerBusProtocol.HS_CAN)
    override val activeProtocol: StateFlow<VLinkerBusProtocol> = _activeProtocol.asStateFlow()

    private val _adapterFirmwareVersion = MutableStateFlow<String?>("STN2255 v4.3.2 (vLinker FD Sim)")
    override val adapterFirmwareVersion: StateFlow<String?> = _adapterFirmwareVersion.asStateFlow()

    private val _frameLogs = MutableSharedFlow<FrameLogEntry>(extraBufferCapacity = 512)
    override val frameLogs: SharedFlow<FrameLogEntry> = _frameLogs.asSharedFlow()

    private var currentTxHeader = era.txHeader
    private var simulatedBatteryVolts = 13.1f
    private var securityUnlocked = false
    private var activeSession = 0x01
    private var expectedBlockSeq = 1
    private val simulatedFlashMemory = ByteArray(era.memorySizeBytes) { idx ->
        ((idx * 31 + 0x5A) and 0xFF).toByte()
    }

    init {
        val partBytes = era.partNumber.toByteArray(Charsets.US_ASCII)
        partBytes.copyInto(simulatedFlashMemory, destinationOffset = min(0x100, simulatedFlashMemory.size - partBytes.size))
    }

    override suspend fun initialize(): String {
        _isConnected.value = true
        delay(120)
        log(FrameDirection.TX, "ATZ -> ATE0 -> ATL0 -> ATS0 -> ATH1 -> ATAL")
        log(FrameDirection.RX, "STN2255 v4.3.2 (vLinker FD Simulado: ${era.label})")
        return _adapterFirmwareVersion.value!!
    }

    override suspend fun selectProtocol(protocol: VLinkerBusProtocol): Boolean {
        delay(60)
        _activeProtocol.value = protocol
        log(FrameDirection.INFO, "Simulador bus -> ${protocol.displayName}")
        return true
    }

    override suspend fun setHeader(txHeaderHex: String, rxFilterHex: String?) {
        currentTxHeader = txHeaderHex.trim().uppercase(Locale.ROOT)
        log(FrameDirection.TX, "ATSH $currentTxHeader" + (rxFilterHex?.let { " / ATCRA $it" } ?: ""))
        log(FrameDirection.RX, "OK")
    }

    override suspend fun readVoltage(): Float {
        delay(30)
        val jitter = ((System.currentTimeMillis() % 3) - 1) * 0.05f
        return (simulatedBatteryVolts + jitter).coerceIn(12.5f, 14.2f)
    }

    override suspend fun sendCommand(command: String, timeoutMs: Long): String {
        val cmd = command.trim().uppercase(Locale.ROOT)
        log(FrameDirection.TX, cmd)
        delay(25)
        val resp = when {
            cmd == "ATRV" -> String.format(Locale.US, "%.1fV", readVoltage())
            cmd == "STI" -> "STN2255 v4.3.2"
            cmd == "ATZ" -> "ELM327 v2.3 / STN2255"
            cmd.startsWith("AT") || cmd.startsWith("ST") -> "OK"
            else -> "OK"
        }
        log(FrameDirection.RX, resp)
        return resp
    }

    override suspend fun sendRawHexFrame(hexPayload: String, timeoutMs: Long): String {
        val clean = hexPayload.replace(" ", "").uppercase(Locale.ROOT)
        log(FrameDirection.TX, "${era.txHeader} ${clean.chunked(2).joinToString(" ")}")
        delay(20)

        if (_activeProtocol.value != era.protocol &&
            !(_activeProtocol.value == VLinkerBusProtocol.HS_CAN && era.protocol == VLinkerBusProtocol.CAN_FD)
        ) {
            val noData = "NO DATA"
            log(FrameDirection.RX, noData)
            return noData
        }

        val bytes = clean.chunked(2).mapNotNull { it.toIntOrNull(16) }
        if (bytes.isEmpty()) return "NO DATA"

        val responseHex = handleDiagnosticService(bytes)
        val formatted = formatIsoTpFrames(era.rxHeader, responseHex)
        log(FrameDirection.RX, formatted)
        return formatted
    }

    private suspend fun handleDiagnosticService(req: List<Int>): String {
        val sid = req[0]
        return when (sid) {
            0x3E -> "7E00"
            0x10 -> {
                activeSession = req.getOrElse(1) { 0x01 }
                securityUnlocked = false
                "50%02X003201F4".format(activeSession)
            }
            0x11 -> {
                activeSession = 0x01
                securityUnlocked = false
                "51%02X".format(req.getOrElse(1) { 0x01 })
            }
            0x09 -> {
                val pid = req.getOrElse(1) { 0x02 }
                if (pid == 0x02) {
                    "490201" + asciiToHex(era.vin)
                } else {
                    "7F0912"
                }
            }
            0x22 -> {
                if (req.size < 3) return "7F2213"
                val did = (req[1] shl 8) or req[2]
                when (did) {
                    0xF190 -> "62F190" + asciiToHex(era.vin)
                    0xF188 -> "62F188" + asciiToHex(era.partNumber)
                    0xF191 -> "62F191" + asciiToHex(era.hardwareNumber)
                    0xF180 -> "62F180" + asciiToHex(era.bootVersion)
                    else -> "7F2231"
                }
            }
            0x27 -> {
                val sub = req.getOrElse(1) { 0x01 }
                if (sub % 2 == 1) {
                    if (era.protocol == VLinkerBusProtocol.CAN_FD) {
                        "67%02X112233445566778899AABBCC".format(sub)
                    } else {
                        "67%02XA45B9C".format(sub)
                    }
                } else {
                    securityUnlocked = true
                    "67%02X".format(sub)
                }
            }
            0x23 -> {
                if (!securityUnlocked && activeSession != 0x02) {
                    return "7F2333"
                }
                val addrLenFmt = req.getOrElse(1) { 0x14 }
                val lenBytes = (addrLenFmt shr 4) and 0x0F
                val addrBytes = addrLenFmt and 0x0F
                var addr = 0L
                for (i in 0 until addrBytes) {
                    addr = (addr shl 8) or (req.getOrElse(2 + i) { 0 }.toLong())
                }
                var size = 0
                for (i in 0 until lenBytes) {
                    size = (size shl 8) or req.getOrElse(2 + addrBytes + i) { 0 }
                }
                val offset = (addr % simulatedFlashMemory.size).toInt().coerceAtLeast(0)
                val count = size.coerceIn(1, 256)
                val slice = ByteArray(count) { i ->
                    simulatedFlashMemory[(offset + i) % simulatedFlashMemory.size]
                }
                "63" + slice.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
            }
            0x31 -> {
                delay(180)
                log(FrameDirection.RX, "${era.rxHeader} 03 7F 31 78")
                delay(220)
                "7101FF00"
            }
            0x34 -> {
                expectedBlockSeq = 1
                "74200100"
            }
            0x36 -> {
                val seq = req.getOrElse(1) { 1 }
                expectedBlockSeq = (seq + 1) and 0xFF
                "76%02X".format(seq)
            }
            0x37 -> {
                delay(90)
                "77"
            }
            else -> "7F%02X11".format(sid)
        }
    }

    private fun formatIsoTpFrames(rxHeader: String, payloadHex: String): String {
        val bytes = payloadHex.chunked(2)
        if (bytes.size <= 7) {
            val pci = "%02X".format(bytes.size)
            return "$rxHeader $pci ${bytes.joinToString(" ")}"
        }
        val lines = mutableListOf<String>()
        val totalLen = bytes.size
        val ffPci0 = "%02X".format(0x10 or ((totalLen shr 8) and 0x0F))
        val ffPci1 = "%02X".format(totalLen and 0xFF)
        lines += "$rxHeader $ffPci0 $ffPci1 ${bytes.take(6).joinToString(" ")}"

        var offset = 6
        var sn = 1
        while (offset < bytes.size) {
            val chunk = bytes.subList(offset, min(offset + 7, bytes.size))
            val cfPci = "%02X".format(0x20 or (sn and 0x0F))
            lines += "$rxHeader $cfPci ${chunk.joinToString(" ")}"
            offset += 7
            sn = (sn + 1) and 0x0F
        }
        return lines.joinToString("\n")
    }

    private fun asciiToHex(text: String): String {
        return text.toByteArray(Charsets.US_ASCII).joinToString("") { "%02X".format(it.toInt() and 0xFF) }
    }

    private fun log(direction: FrameDirection, message: String) {
        _frameLogs.tryEmit(FrameLogEntry(direction = direction, payload = message))
    }

    override fun close() {
        _isConnected.value = false
    }
}
