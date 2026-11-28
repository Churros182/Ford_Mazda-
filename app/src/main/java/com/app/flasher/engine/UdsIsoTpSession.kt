package com.app.flasher.engine

import com.app.flasher.transport.bluetooth.VLinkerTransceiver
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.delay

class UdsNegativeResponseException(
    val serviceId: Int,
    val nrc: Int,
    val nrcDescription: String
) : IOException(
    "NRC 0x%02X en servicio 0x%02X: %s".format(nrc, serviceId, nrcDescription)
)

class UdsIsoTpSession(private val transceiver: VLinkerTransceiver) {

    companion object {
        private const val NRC_RESPONSE_PENDING = 0x78
        private const val MAX_PENDING_RETRIES = 25

        fun describeNrc(nrc: Int): String = when (nrc) {
            0x10 -> "General Reject"
            0x11 -> "Service Not Supported"
            0x12 -> "Sub-Function Not Supported"
            0x13 -> "Incorrect Message Length or Invalid Format"
            0x22 -> "Conditions Not Correct"
            0x24 -> "Request Sequence Error"
            0x31 -> "Request Out Of Range"
            0x33 -> "Security Access Denied"
            0x35 -> "Invalid Key"
            0x36 -> "Exceed Number Of Attempts"
            0x37 -> "Required Time Delay Not Expired"
            0x72 -> "General Programming Failure"
            0x73 -> "Wrong Block Sequence Counter"
            0x78 -> "Response Pending"
            0x7E -> "Sub-Function Not Supported In Active Session"
            0x7F -> "Service Not Supported In Active Session"
            else -> "Código negativo UDS 0x%02X".format(nrc)
        }
    }

    suspend fun request(
        payload: ByteArray,
        timeoutMs: Long = 5000L
    ): ByteArray {
        val requestedSid = payload.firstOrNull()?.toInt()?.and(0xFF) ?: 0
        val hexReq = payload.joinToString("") { "%02X".format(it.toInt() and 0xFF) }

        var rawResponse = transceiver.sendRawHexFrame(hexReq, timeoutMs)
        var retries = 0

        while (true) {
            val frames = parseIsoTpPayload(rawResponse)
            if (frames.isEmpty()) {
                throw IOException("Sin respuesta de la ECU para servicio 0x%02X".format(requestedSid))
            }

            // Filtrar posibles respuestas pendientes (0x7F <SID> 0x78) incluidas en la misma lectura
            if (frames.size >= 3 &&
                (frames[0].toInt() and 0xFF) == 0x7F &&
                (frames[1].toInt() and 0xFF) == requestedSid &&
                (frames[2].toInt() and 0xFF) == NRC_RESPONSE_PENDING
            ) {
                if (retries >= MAX_PENDING_RETRIES) {
                    throw UdsNegativeResponseException(requestedSid, NRC_RESPONSE_PENDING, "Tiempo de espera agotado tras múltiples 0x78 ResponsePending")
                }
                retries++
                delay(200)
                // Reenviar TesterPresent o leer respuesta pendiente del adaptador
                rawResponse = transceiver.sendRawHexFrame("3E00", timeoutMs)
                continue
            }

            if ((frames[0].toInt() and 0xFF) == 0x7F && frames.size >= 3) {
                val failedSid = frames[1].toInt() and 0xFF
                val nrc = frames[2].toInt() and 0xFF
                throw UdsNegativeResponseException(failedSid, nrc, describeNrc(nrc))
            }

            return frames
        }
    }

    fun parseIsoTpPayload(rawStnOutput: String): ByteArray {
        val lines = rawStnOutput
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot {
                it.equals("NO DATA", ignoreCase = true) ||
                    it.equals("OK", ignoreCase = true) ||
                    it.contains("ERROR", ignoreCase = true) ||
                    it.contains("STOPPED", ignoreCase = true) ||
                    it.contains("UNABLE TO CONNECT", ignoreCase = true)
            }

        if (lines.isEmpty()) return ByteArray(0)

        // Soportar tramas con espacios o compactas tras ATS0, con cabecera CAN (3 chars o 4 bytes) o J1850 (3 bytes)
        val nonPendingLines = mutableListOf<List<Int>>()
        for (line in lines) {
            val bytes = extractFrameDataBytes(line)
            if (bytes.isEmpty()) continue
            // Si una línea intermedia es 7F xx 78 y hay otra línea positiva después, ignorar el 78 intermedio
            val isPending = bytes.size >= 4 && bytes[0] in 0x01..0x07 && bytes[1] == 0x7F && bytes[3] == NRC_RESPONSE_PENDING
            if (isPending && lines.size > 1) {
                continue
            }
            nonPendingLines += bytes
        }

        if (nonPendingLines.isEmpty()) {
            val fallback = extractFrameDataBytes(lines.last())
            return stripIsoTpPci(listOf(fallback))
        }

        return stripIsoTpPci(nonPendingLines)
    }

    private fun extractFrameDataBytes(line: String): List<Int> {
        val compact = line.replace(" ", "").uppercase(Locale.ROOT)
        if (!compact.matches(Regex("^[0-9A-F]+$"))) return emptyList()

        // Detectar cabecera CAN de 11-bit (3 nibbles, ej. 7E8...) o 29-bit (8 nibbles) o J1850 (6 nibbles C4F110...)
        val payloadHex = when {
            compact.length >= 5 && compact.length % 2 == 1 -> compact.substring(3) // 11-bit header (3 hex chars)
            compact.length >= 10 && (compact.startsWith("C4") || compact.startsWith("48") || compact.startsWith("6C")) ->
                compact.substring(6) // J1850 PWM/VPW 3-byte header
            compact.length >= 12 && compact.startsWith("18DA") -> compact.substring(8) // 29-bit UDS header
            else -> compact
        }

        val tokens = payloadHex.chunked(2).mapNotNull { it.toIntOrNull(16) }
        return tokens
    }

    private fun stripIsoTpPci(frames: List<List<Int>>): ByteArray {
        if (frames.isEmpty()) return ByteArray(0)
        val first = frames.first()
        if (first.isEmpty()) return ByteArray(0)

        val pciType = (first[0] ushr 4) and 0x0F
        return when (pciType) {
            0x0 -> {
                // Single Frame (0x0L)
                val len = first[0] and 0x0F
                if (len in 1 until first.size) {
                    first.subList(1, minOf(1 + len, first.size)).map { it.toByte() }.toByteArray()
                } else {
                    // Trama legacy J1850 sin byte PCI ISO-TP (ej. 49 02 01 ...)
                    first.map { it.toByte() }.toByteArray()
                }
            }
            0x1 -> {
                // First Frame + Consecutive Frames
                val expectedLen = ((first[0] and 0x0F) shl 8) or first.getOrElse(1) { 0 }
                val out = ByteArrayOutputStream()
                first.drop(2).forEach { out.write(it) }
                for (cf in frames.drop(1)) {
                    if (cf.isNotEmpty() && ((cf[0] ushr 4) and 0x0F) == 0x2) {
                        cf.drop(1).forEach { out.write(it) }
                    }
                }
                val raw = out.toByteArray()
                if (expectedLen in 1..raw.size) raw.copyOf(expectedLen) else raw
            }
            else -> {
                // Trama directa sin PCI ISO-TP (J1850 PWM / K-Line)
                val out = ByteArrayOutputStream()
                frames.forEach { frame -> frame.forEach { out.write(it) } }
                out.toByteArray()
            }
        }
    }
}
