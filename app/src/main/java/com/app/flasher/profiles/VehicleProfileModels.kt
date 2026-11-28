package com.app.flasher.profiles

import com.app.flasher.parsers.TargetModule
import com.app.flasher.transport.bluetooth.VLinkerBusProtocol

enum class VehicleMake {
    FORD,
    MAZDA,
    FORD_MAZDA_SHARED
}

enum class EcuGeneration(val label: String) {
    EEC_V_PWM("EEC-V / SCP J1850 PWM (1996–2004)"),
    PCM150F_SIM28("PCM150F / SIM28 / SIM29 (2004–2011)"),
    EMS2204_MED17("EMS2204 / MED17 / SID807 (2011–2019)"),
    MAZDA_SKYACTIV_DENSO("Mazda Denso / Mitsubishi Skyactiv (2012–2023)"),
    MODERN_MG1_MD1("Bosch MG1 / MD1 / FNV2 (2020+)"),
    CHASSIS_BODY_MS_CAN("MS-CAN BCM / IPC / APIM (2005–2024)")
}

data class EcuMemoryMap(
    val bootloaderRange: LongRange,
    val strategyRange: LongRange,
    val calibrationRange: LongRange,
    val totalFlashSizeBytes: Long,
    val readChunkSize: Int = 128,
    val writeMaxBlockLength: Int = 256
) {
    val fullRange: LongRange
        get() = bootloaderRange.first..calibrationRange.last
}

data class EcuProfile(
    val id: String,
    val name: String,
    val make: VehicleMake,
    val generation: EcuGeneration,
    val yearRange: IntRange,
    val targetModule: TargetModule,
    val busProtocol: VLinkerBusProtocol,
    val txHeaderHex: String,
    val rxHeaderHex: String,
    val memoryMap: EcuMemoryMap,
    val seedKeyStrategyId: String,
    val securityLevel: Int = 0x01,
    val partNumberPrefixes: List<String> = emptyList(),
    val supportsReadMemoryByAddress: Boolean = true,
    val supportsRequestUpload: Boolean = false,
    val addressAndLengthFormatId: Int = 0x14,
    val eraseRoutineId: Int = 0xFF00
)
