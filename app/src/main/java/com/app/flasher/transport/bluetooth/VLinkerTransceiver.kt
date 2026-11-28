package com.app.flasher.transport.bluetooth

import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

interface VLinkerTransceiver {
    val isConnected: StateFlow<Boolean>
    val activeProtocol: StateFlow<VLinkerBusProtocol>
    val adapterFirmwareVersion: StateFlow<String?>
    val frameLogs: SharedFlow<FrameLogEntry>

    suspend fun initialize(): String
    suspend fun selectProtocol(protocol: VLinkerBusProtocol): Boolean
    suspend fun setHeader(txHeaderHex: String, rxFilterHex: String? = null)
    suspend fun readVoltage(): Float?
    suspend fun sendCommand(command: String, timeoutMs: Long = 3500L): String
    suspend fun sendRawHexFrame(hexPayload: String, timeoutMs: Long = 5000L): String
    fun close()
}

class SerialVLinkerTransceiver(
    private val socket: BluetoothSocket
) : VLinkerTransceiver {

    private val inputStream: InputStream = socket.inputStream
    private val outputStream: OutputStream = socket.outputStream
    private val ioMutex = Mutex()

    private val _isConnected = MutableStateFlow(socket.isConnected)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _activeProtocol = MutableStateFlow(VLinkerBusProtocol.HS_CAN)
    override val activeProtocol: StateFlow<VLinkerBusProtocol> = _activeProtocol.asStateFlow()

    private val _adapterFirmwareVersion = MutableStateFlow<String?>(null)
    override val adapterFirmwareVersion: StateFlow<String?> = _adapterFirmwareVersion.asStateFlow()

    private val _frameLogs = MutableSharedFlow<FrameLogEntry>(extraBufferCapacity = 256)
    override val frameLogs: SharedFlow<FrameLogEntry> = _frameLogs.asSharedFlow()

    private val rxCarryBuffer = StringBuilder()

    override suspend fun initialize(): String {
        val idResponse = sendCommand("ATZ", timeoutMs = 4500L)
        val initSequence = listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATAL")
        for (cmd in initSequence) {
            sendCommand(cmd, timeoutMs = 2000L)
        }
        val stnVersion = runCatching { sendCommand("STI", timeoutMs = 1500L) }.getOrNull()
        val versionString = stnVersion?.takeIf { !it.contains("?") } ?: idResponse
        _adapterFirmwareVersion.value = versionString.trim()
        log(FrameDirection.INFO, "vLinker inicializado: ${versionString.trim()}")
        return versionString.trim()
    }

    override suspend fun selectProtocol(protocol: VLinkerBusProtocol): Boolean {
        for (cmd in protocol.stnSelectCommands) {
            val resp = sendCommand(cmd, timeoutMs = 2500L)
            if (resp.contains("ERROR", ignoreCase = true)) {
                log(FrameDirection.ERROR, "Fallo seleccionando $protocol con $cmd -> $resp")
                return false
            }
        }
        _activeProtocol.value = protocol
        log(FrameDirection.INFO, "Bus activo: ${protocol.displayName}")
        return true
    }

    override suspend fun setHeader(txHeaderHex: String, rxFilterHex: String?) {
        val cleanTx = txHeaderHex.trim().uppercase(Locale.ROOT)
        sendCommand("ATSH $cleanTx", timeoutMs = 1500L)
        if (!rxFilterHex.isNullOrBlank()) {
            val cleanRx = rxFilterHex.trim().uppercase(Locale.ROOT)
            sendCommand("ATCRA $cleanRx", timeoutMs = 1500L)
        } else {
            sendCommand("ATAR", timeoutMs = 1500L)
        }
    }

    override suspend fun readVoltage(): Float? {
        val resp = runCatching { sendCommand("ATRV", timeoutMs = 1500L) }.getOrNull() ?: return null
        val match = Regex("""(\d+(?:\.\d+)?)""").find(resp)
        return match?.groupValues?.getOrNull(1)?.toFloatOrNull()
    }

    override suspend fun sendCommand(command: String, timeoutMs: Long): String {
        return transmitAndAwaitPrompt(command.trim(), timeoutMs, logAsHexFrame = false)
    }

    override suspend fun sendRawHexFrame(hexPayload: String, timeoutMs: Long): String {
        val sanitized = hexPayload.replace(" ", "").uppercase(Locale.ROOT)
        return transmitAndAwaitPrompt(sanitized, timeoutMs, logAsHexFrame = true)
    }

    private suspend fun transmitAndAwaitPrompt(
        line: String,
        timeoutMs: Long,
        logAsHexFrame: Boolean
    ): String = ioMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!socket.isConnected) {
                _isConnected.value = false
                throw IOException("El socket Bluetooth vLinker está desconectado.")
            }
            try {
                drainAvailableBytes()
                val payload = (line + "\r").toByteArray(Charsets.US_ASCII)
                outputStream.write(payload)
                outputStream.flush()
                log(FrameDirection.TX, if (logAsHexFrame) formatSpacedHex(line) else line)

                val rawResponse = withTimeout(timeoutMs) {
                    readUntilPrompt()
                }
                val cleaned = cleanStnResponse(rawResponse, line)
                log(FrameDirection.RX, cleaned.ifBlank { "<OK>" })
                cleaned
            } catch (ex: Exception) {
                if (ex is IOException) {
                    _isConnected.value = false
                }
                log(FrameDirection.ERROR, "TX/RX error ($line): ${ex.message}")
                throw ex
            }
        }
    }

    private fun drainAvailableBytes() {
        rxCarryBuffer.clear()
        val available = inputStream.available()
        if (available > 0) {
            val discard = ByteArray(available)
            inputStream.read(discard)
        }
    }

    private fun readUntilPrompt(): String {
        val buffer = ByteArray(512)
        val collected = StringBuilder()
        if (rxCarryBuffer.isNotEmpty()) {
            collected.append(rxCarryBuffer)
            rxCarryBuffer.clear()
            val promptIdx = collected.indexOf('>')
            if (promptIdx >= 0) {
                val complete = collected.substring(0, promptIdx)
                if (promptIdx + 1 < collected.length) {
                    rxCarryBuffer.append(collected.substring(promptIdx + 1))
                }
                return complete
            }
        }

        while (true) {
            val bytesRead = inputStream.read(buffer)
            if (bytesRead < 0) {
                _isConnected.value = false
                throw IOException("Flujo de entrada Bluetooth cerrado por el adaptador vLinker.")
            }
            if (bytesRead > 0) {
                val chunk = String(buffer, 0, bytesRead, Charsets.US_ASCII)
                val promptPos = chunk.indexOf('>')
                if (promptPos >= 0) {
                    collected.append(chunk, 0, promptPos)
                    if (promptPos + 1 < chunk.length) {
                        rxCarryBuffer.append(chunk.substring(promptPos + 1))
                    }
                    return collected.toString()
                } else {
                    collected.append(chunk)
                }
            }
        }
    }

    private fun cleanStnResponse(raw: String, sentCommand: String): String {
        return raw
            .replace("\r", "\n")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(sentCommand, ignoreCase = true) }
            .filterNot { it.equals("SEARCHING...", ignoreCase = true) }
            .joinToString("\n")
    }

    private fun formatSpacedHex(hex: String): String {
        return hex.chunked(2).joinToString(" ")
    }

    private fun log(direction: FrameDirection, message: String) {
        _frameLogs.tryEmit(FrameLogEntry(direction = direction, payload = message))
    }

    override fun close() {
        _isConnected.value = false
        runCatching { inputStream.close() }
        runCatching { outputStream.close() }
        runCatching { socket.close() }
    }
}
