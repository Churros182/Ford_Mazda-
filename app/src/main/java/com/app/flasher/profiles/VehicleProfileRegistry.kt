package com.app.flasher.profiles

import com.app.flasher.parsers.TargetModule
import com.app.flasher.transport.bluetooth.VLinkerBusProtocol
import java.util.Locale

class VehicleProfileRegistry {

    private val strategies: Map<String, SeedKeyStrategy> = listOf(
        FordMazda3ByteSeedKeyStrategy(),
        Extended12To16ByteSeedKeyStrategy(),
        FepsScpLegacySeedKeyStrategy()
    ).associateBy { it.id }

    val profiles: List<EcuProfile> = listOf(
        EcuProfile(
            id = "ford_eecv_pwm_pcm",
            name = "Ford / Mazda EEC-V PCM (J1850 PWM)",
            make = VehicleMake.FORD_MAZDA_SHARED,
            generation = EcuGeneration.EEC_V_PWM,
            yearRange = 1996..2004,
            targetModule = TargetModule.PCM,
            busProtocol = VLinkerBusProtocol.J1850_PWM,
            txHeaderHex = "C410F1",
            rxHeaderHex = "C4F110",
            memoryMap = EcuMemoryMap(
                bootloaderRange = 0x00000000L..0x00003FFFL,
                strategyRange = 0x00004000L..0x0001FFFFL,
                calibrationRange = 0x00020000L..0x0003FFFFL,
                totalFlashSizeBytes = 256L * 1024L,
                readChunkSize = 64,
                writeMaxBlockLength = 128
            ),
            seedKeyStrategyId = FepsScpLegacySeedKeyStrategy.STRATEGY_ID,
            securityLevel = 0x01,
            partNumberPrefixes = listOf("F6", "F7", "F8", "XS", "YS", "1R", "2R", "3R"),
            supportsReadMemoryByAddress = true,
            supportsRequestUpload = false,
            addressAndLengthFormatId = 0x14
        ),
        EcuProfile(
            id = "ford_pcm150f_sim28",
            name = "Ford PCM150F / SIM28 / SIM29 (HS-CAN)",
            make = VehicleMake.FORD,
            generation = EcuGeneration.PCM150F_SIM28,
            yearRange = 2004..2011,
            targetModule = TargetModule.PCM,
            busProtocol = VLinkerBusProtocol.HS_CAN,
            txHeaderHex = "7E0",
            rxHeaderHex = "7E8",
            memoryMap = EcuMemoryMap(
                bootloaderRange = 0x00000000L..0x0000FFFFL,
                strategyRange = 0x00010000L..0x0005FFFFL,
                calibrationRange = 0x00060000L..0x0007FFFFL,
                totalFlashSizeBytes = 512L * 1024L,
                readChunkSize = 128,
                writeMaxBlockLength = 256
            ),
            seedKeyStrategyId = FordMazda3ByteSeedKeyStrategy.STRATEGY_ID,
            securityLevel = 0x01,
            partNumberPrefixes = listOf("4S", "5S", "6S", "7M", "8S", "9M", "PCM150"),
            supportsReadMemoryByAddress = true,
            supportsRequestUpload = false
        ),
        EcuProfile(
            id = "ford_ems2204_med17",
            name = "Ford EMS2204 / MED17 / SID807 (HS-CAN)",
            make = VehicleMake.FORD,
            generation = EcuGeneration.EMS2204_MED17,
            yearRange = 2011..2019,
            targetModule = TargetModule.PCM,
            busProtocol = VLinkerBusProtocol.HS_CAN,
            txHeaderHex = "7E0",
            rxHeaderHex = "7E8",
            memoryMap = EcuMemoryMap(
                bootloaderRange = 0x00000000L..0x0001FFFFL,
                strategyRange = 0x00020000L..0x000BFFFFL,
                calibrationRange = 0x000C0000L..0x000FFFFFL,
                totalFlashSizeBytes = 1024L * 1024L,
                readChunkSize = 256,
                writeMaxBlockLength = 512
            ),
            seedKeyStrategyId = FordMazda3ByteSeedKeyStrategy.STRATEGY_ID,
            securityLevel = 0x01,
            partNumberPrefixes = listOf("AV", "BV", "CV", "DV", "EM", "F1", "G1", "H1", "J1", "K1"),
            supportsReadMemoryByAddress = true,
            supportsRequestUpload = true
        ),
        EcuProfile(
            id = "mazda_skyactiv_denso_mitsubishi",
            name = "Mazda Denso / Mitsubishi Skyactiv PCM (HS-CAN)",
            make = VehicleMake.MAZDA,
            generation = EcuGeneration.MAZDA_SKYACTIV_DENSO,
            yearRange = 2012..2023,
            targetModule = TargetModule.PCM,
            busProtocol = VLinkerBusProtocol.HS_CAN,
            txHeaderHex = "7E0",
            rxHeaderHex = "7E8",
            memoryMap = EcuMemoryMap(
                bootloaderRange = 0x00000000L..0x0001FFFFL,
                strategyRange = 0x00020000L..0x000BFFFFL,
                calibrationRange = 0x000C0000L..0x000FFFFFL,
                totalFlashSizeBytes = 1024L * 1024L,
                readChunkSize = 256,
                writeMaxBlockLength = 512
            ),
            seedKeyStrategyId = FordMazda3ByteSeedKeyStrategy.STRATEGY_ID,
            securityLevel = 0x01,
            partNumberPrefixes = listOf("PE", "PY", "SH", "S5", "P5", "PX"),
            supportsReadMemoryByAddress = true,
            supportsRequestUpload = true
        ),
        EcuProfile(
            id = "ford_mazda_modern_mg1_md1",
            name = "Ford / Mazda Bosch MG1 / MD1 (CAN-FD)",
            make = VehicleMake.FORD_MAZDA_SHARED,
            generation = EcuGeneration.MODERN_MG1_MD1,
            yearRange = 2020..2027,
            targetModule = TargetModule.PCM,
            busProtocol = VLinkerBusProtocol.CAN_FD,
            txHeaderHex = "7E0",
            rxHeaderHex = "7E8",
            memoryMap = EcuMemoryMap(
                bootloaderRange = 0x80000000L..0x8003FFFFL,
                strategyRange = 0x80040000L..0x8017FFFFL,
                calibrationRange = 0x80180000L..0x801FFFFFL,
                totalFlashSizeBytes = 2048L * 1024L,
                readChunkSize = 256,
                writeMaxBlockLength = 1024
            ),
            seedKeyStrategyId = Extended12To16ByteSeedKeyStrategy.STRATEGY_ID,
            securityLevel = 0x01,
            partNumberPrefixes = listOf("LX", "ML", "NL", "PL", "RL", "SL", "MG1", "MD1"),
            supportsReadMemoryByAddress = true,
            supportsRequestUpload = true
        ),
        EcuProfile(
            id = "ford_mazda_tcm_hscan",
            name = "Ford / Mazda TCM (6F35 / 6R80 / 10R80 / Skyactiv-Drive)",
            make = VehicleMake.FORD_MAZDA_SHARED,
            generation = EcuGeneration.EMS2204_MED17,
            yearRange = 2006..2026,
            targetModule = TargetModule.TCM,
            busProtocol = VLinkerBusProtocol.HS_CAN,
            txHeaderHex = "7E1",
            rxHeaderHex = "7E9",
            memoryMap = EcuMemoryMap(
                bootloaderRange = 0x00000000L..0x0000FFFFL,
                strategyRange = 0x00010000L..0x0005FFFFL,
                calibrationRange = 0x00060000L..0x0007FFFFL,
                totalFlashSizeBytes = 512L * 1024L,
                readChunkSize = 128,
                writeMaxBlockLength = 256
            ),
            seedKeyStrategyId = FordMazda3ByteSeedKeyStrategy.STRATEGY_ID
        ),
        EcuProfile(
            id = "ford_mazda_bcm_mscan",
            name = "Ford / Mazda BCM / GEM (MS-CAN)",
            make = VehicleMake.FORD_MAZDA_SHARED,
            generation = EcuGeneration.CHASSIS_BODY_MS_CAN,
            yearRange = 2005..2025,
            targetModule = TargetModule.BCM,
            busProtocol = VLinkerBusProtocol.MS_CAN,
            txHeaderHex = "726",
            rxHeaderHex = "72E",
            memoryMap = EcuMemoryMap(
                bootloaderRange = 0x00000000L..0x0000FFFFL,
                strategyRange = 0x00010000L..0x0003FFFFL,
                calibrationRange = 0x00040000L..0x0005FFFFL,
                totalFlashSizeBytes = 384L * 1024L,
                readChunkSize = 128,
                writeMaxBlockLength = 256
            ),
            seedKeyStrategyId = FordMazda3ByteSeedKeyStrategy.STRATEGY_ID
        ),
        EcuProfile(
            id = "ford_mazda_ic_mscan",
            name = "Ford / Mazda IPC / IC (MS-CAN)",
            make = VehicleMake.FORD_MAZDA_SHARED,
            generation = EcuGeneration.CHASSIS_BODY_MS_CAN,
            yearRange = 2005..2025,
            targetModule = TargetModule.IC,
            busProtocol = VLinkerBusProtocol.MS_CAN,
            txHeaderHex = "720",
            rxHeaderHex = "728",
            memoryMap = EcuMemoryMap(
                bootloaderRange = 0x00000000L..0x0000FFFFL,
                strategyRange = 0x00010000L..0x0003FFFFL,
                calibrationRange = 0x00040000L..0x0005FFFFL,
                totalFlashSizeBytes = 384L * 1024L,
                readChunkSize = 128,
                writeMaxBlockLength = 256
            ),
            seedKeyStrategyId = FordMazda3ByteSeedKeyStrategy.STRATEGY_ID
        ),
        EcuProfile(
            id = "ford_mazda_abs_hscan",
            name = "Ford / Mazda ABS / ESP (HS-CAN)",
            make = VehicleMake.FORD_MAZDA_SHARED,
            generation = EcuGeneration.EMS2204_MED17,
            yearRange = 2005..2026,
            targetModule = TargetModule.ABS,
            busProtocol = VLinkerBusProtocol.HS_CAN,
            txHeaderHex = "760",
            rxHeaderHex = "768",
            memoryMap = EcuMemoryMap(
                bootloaderRange = 0x00000000L..0x0000FFFFL,
                strategyRange = 0x00010000L..0x0003FFFFL,
                calibrationRange = 0x00040000L..0x0005FFFFL,
                totalFlashSizeBytes = 384L * 1024L,
                readChunkSize = 128,
                writeMaxBlockLength = 256
            ),
            seedKeyStrategyId = FordMazda3ByteSeedKeyStrategy.STRATEGY_ID
        )
    )

    fun getStrategy(strategyId: String): SeedKeyStrategy {
        return strategies[strategyId] ?: strategies.getValue(FordMazda3ByteSeedKeyStrategy.STRATEGY_ID)
    }

    fun getById(id: String): EcuProfile? = profiles.firstOrNull { it.id == id }

    fun findBestProfile(
        modelYear: Int?,
        partNumber: String?,
        protocol: VLinkerBusProtocol?,
        targetModule: TargetModule = TargetModule.PCM
    ): EcuProfile {
        val upperPart = partNumber.orEmpty().uppercase(Locale.ROOT)
        val moduleCandidates = profiles.filter { it.targetModule == targetModule }
            .ifEmpty { profiles.filter { it.targetModule == TargetModule.PCM } }

        val prefixMatch = moduleCandidates.firstOrNull { profile ->
            profile.partNumberPrefixes.any { prefix -> upperPart.startsWith(prefix) }
        }
        if (prefixMatch != null) return prefixMatch

        if (protocol == VLinkerBusProtocol.J1850_PWM || protocol == VLinkerBusProtocol.ISO_9141) {
            return profiles.first { it.id == "ford_eecv_pwm_pcm" }
        }
        if (protocol == VLinkerBusProtocol.CAN_FD && targetModule == TargetModule.PCM) {
            return profiles.first { it.id == "ford_mazda_modern_mg1_md1" }
        }

        if (modelYear != null) {
            val yearMatch = moduleCandidates.firstOrNull { modelYear in it.yearRange }
            if (yearMatch != null) return yearMatch
        }

        return moduleCandidates.firstOrNull { it.busProtocol == protocol } ?: profiles.first { it.id == "ford_ems2204_med17" }
    }
}
