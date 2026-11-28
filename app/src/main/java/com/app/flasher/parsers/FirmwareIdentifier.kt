package com.app.flasher.parsers

import java.io.File
import java.util.Locale

class FirmwareIdentifier(
    private val vbfParser: VbfParser = VbfParser(),
    private val phfParser: PhfParser = PhfParser(),
    private val binParser: BinParser = BinParser()
) {

    fun identifyAndParse(file: File): ParsedFirmware {
        val format = detectFormat(file)
        return when (format) {
            FirmwareFormat.VBF -> vbfParser.parse(file)
            FirmwareFormat.PHF -> phfParser.parse(file)
            FirmwareFormat.BIN -> binParser.parse(file)
            FirmwareFormat.UNKNOWN -> throw IllegalArgumentException("Formato de firmware no soportado: ${file.name}")
        }
    }

    fun detectFormat(file: File): FirmwareFormat {
        val ext = file.extension.lowercase(Locale.ROOT)
        return when {
            ext == "vbf" || vbfParser.canParse(file) -> FirmwareFormat.VBF
            ext == "phf" || phfParser.canParse(file) -> FirmwareFormat.PHF
            ext == "bin" -> FirmwareFormat.BIN
            else -> FirmwareFormat.UNKNOWN
        }
    }

    companion object {
        fun inferModule(
            ecuAddressHex: String?,
            partNumber: String?,
            fileName: String?
        ): TargetModule {
            val normalizedAddr = ecuAddressHex
                ?.replace("0x", "", ignoreCase = true)
                ?.trim()
                ?.uppercase(Locale.ROOT)

            when (normalizedAddr) {
                "7E0", "10", "01" -> return TargetModule.PCM
                "7E1", "18" -> return TargetModule.TCM
                "726", "40" -> return TargetModule.BCM
                "720", "60" -> return TargetModule.IC
                "760", "28" -> return TargetModule.ABS
                "737" -> return TargetModule.RCM
                "730" -> return TargetModule.PSCM
                "7D0" -> return TargetModule.APIM
            }

            val hint = "${partNumber.orEmpty()} ${fileName.orEmpty()}".uppercase(Locale.ROOT)
            return when {
                hint.contains("TCM") || hint.contains("7E1") || hint.contains("-14C247-") || hint.contains("-7Z369-") -> TargetModule.TCM
                hint.contains("BCM") || hint.contains("GEM") || hint.contains("726") || hint.contains("-14C184-") -> TargetModule.BCM
                hint.contains("IPC") || hint.contains("CLUSTER") || hint.contains("720") || hint.contains("-14C026-") -> TargetModule.IC
                hint.contains("ABS") || hint.contains("ESP") || hint.contains("760") || hint.contains("-14C036-") -> TargetModule.ABS
                hint.contains("RCM") || hint.contains("AIRBAG") || hint.contains("737") -> TargetModule.RCM
                hint.contains("PSCM") || hint.contains("EPAS") || hint.contains("730") -> TargetModule.PSCM
                hint.contains("APIM") || hint.contains("SYNC") || hint.contains("7D0") -> TargetModule.APIM
                hint.contains("PCM") || hint.contains("ECM") || hint.contains("7E0") ||
                    hint.contains("-14C204-") || hint.contains("-12A650-") || hint.contains("PE01") || hint.contains("PY01") -> TargetModule.PCM
                else -> TargetModule.PCM
            }
        }
    }
}
