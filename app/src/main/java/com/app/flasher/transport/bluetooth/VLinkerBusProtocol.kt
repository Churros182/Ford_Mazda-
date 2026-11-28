package com.app.flasher.transport.bluetooth

enum class VLinkerBusProtocol(
    val displayName: String,
    val stnSelectCommands: List<String>,
    val supportsIsoTpHardware: Boolean,
    val eraDescription: String
) {
    J1850_PWM(
        displayName = "J1850 PWM (SCP 41.6 kbps)",
        stnSelectCommands = listOf("ATSP 1", "STP 11", "ATH1", "ATAL"),
        supportsIsoTpHardware = false,
        eraDescription = "Ford/Mazda 1996–2004 (EEC-V)"
    ),
    ISO_9141(
        displayName = "ISO 9141-2 (K-Line)",
        stnSelectCommands = listOf("ATSP 3", "ATH1", "ATAL"),
        supportsIsoTpHardware = false,
        eraDescription = "Ford/Mazda Legacy K-Line"
    ),
    HS_CAN(
        displayName = "HS-CAN (500 kbps)",
        stnSelectCommands = listOf("STP 33", "ATCAF 1", "ATH1", "ATAL"),
        supportsIsoTpHardware = true,
        eraDescription = "Ford/Mazda 2004–2020+"
    ),
    MS_CAN(
        displayName = "MS-CAN (125 kbps)",
        stnSelectCommands = listOf("STP 53", "ATCAF 1", "ATH1", "ATAL"),
        supportsIsoTpHardware = true,
        eraDescription = "Ford/Mazda BCM / IPC / APIM"
    ),
    CAN_FD(
        displayName = "CAN-FD (500k / 2M ISO-TP)",
        stnSelectCommands = listOf("STP 36", "STCFCPC", "ATCAF 1", "ATH1", "ATAL"),
        supportsIsoTpHardware = true,
        eraDescription = "Ford/Mazda 2020+ (MG1 / MD1 / FNV2)"
    )
}

enum class FrameDirection {
    TX,
    RX,
    INFO,
    ERROR
}

data class FrameLogEntry(
    val timestampMs: Long = System.currentTimeMillis(),
    val direction: FrameDirection,
    val payload: String
)

data class BluetoothAdapterDevice(
    val name: String,
    val address: String,
    val isVLinker: Boolean,
    val isMock: Boolean = false,
    val mockEraPreset: MockVehicleEra? = null
)

enum class MockVehicleEra(
    val label: String,
    val vin: String,
    val modelYear: Int,
    val protocol: VLinkerBusProtocol,
    val partNumber: String,
    val hardwareNumber: String,
    val bootVersion: String,
    val txHeader: String,
    val rxHeader: String,
    val memorySizeBytes: Int
) {
    FORD_2002_EEC_V(
        label = "Simulador: 2002 Ford Mustang GT (EEC-V / J1850 PWM)",
        vin = "1FAFP42X82F145821",
        modelYear = 2002,
        protocol = VLinkerBusProtocol.J1850_PWM,
        partNumber = "2R3A-12A650-GB",
        hardwareNumber = "2R3A-12B684-AA",
        bootVersion = "EECV-BOOT-02A",
        txHeader = "C410F1",
        rxHeader = "C4F110",
        memorySizeBytes = 256 * 1024
    ),
    FORD_2008_SIM28(
        label = "Simulador: 2008 Ford Focus 2.0 (SIM28 / HS-CAN)",
        vin = "1FAHP35N78W219403",
        modelYear = 2008,
        protocol = VLinkerBusProtocol.HS_CAN,
        partNumber = "8S4A-12A650-VC",
        hardwareNumber = "7M51-12B684-AB",
        bootVersion = "SIM28-SBL-V1.4",
        txHeader = "7E0",
        rxHeader = "7E8",
        memorySizeBytes = 512 * 1024
    ),
    FORD_2015_EMS2204(
        label = "Simulador: 2015 Ford Fiesta/Focus (EMS2204 / HS-CAN)",
        vin = "3FADP4BJ6FM184920",
        modelYear = 2015,
        protocol = VLinkerBusProtocol.HS_CAN,
        partNumber = "F1FA-14C204-ALB",
        hardwareNumber = "F1FA-12B684-AA",
        bootVersion = "EMS2204-BOOT-3.1",
        txHeader = "7E0",
        rxHeader = "7E8",
        memorySizeBytes = 1024 * 1024
    ),
    MAZDA_2017_SKYACTIV(
        label = "Simulador: 2017 Mazda3 2.5 Skyactiv (Denso / HS-CAN)",
        vin = "3MZBN1V34HM128455",
        modelYear = 2017,
        protocol = VLinkerBusProtocol.HS_CAN,
        partNumber = "PYFA-188K2-C",
        hardwareNumber = "PY01-18881-A",
        bootVersion = "DENSO-SH72543-B02",
        txHeader = "7E0",
        rxHeader = "7E8",
        memorySizeBytes = 1024 * 1024
    ),
    FORD_2022_MG1_CANFD(
        label = "Simulador: 2022 Ford F-150 / Bronco (MG1 / CAN-FD)",
        vin = "1FTFW1E84NFA47219",
        modelYear = 2022,
        protocol = VLinkerBusProtocol.CAN_FD,
        partNumber = "NL3A-14C204-AKD",
        hardwareNumber = "ML3A-12B684-BA",
        bootVersion = "BOSCH-MG1-SBL-4.8",
        txHeader = "7E0",
        rxHeader = "7E8",
        memorySizeBytes = 2048 * 1024
    )
}
