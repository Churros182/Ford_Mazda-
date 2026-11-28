package com.app.flasher.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.app.flasher.engine.FlashMode
import com.app.flasher.engine.FlasherEngine
import com.app.flasher.engine.TransferProgress
import com.app.flasher.engine.VehicleDetectionResult
import com.app.flasher.parsers.ArchiveExtractor
import com.app.flasher.parsers.FirmwareIdentifier
import com.app.flasher.parsers.ParsedFirmware
import com.app.flasher.profiles.EcuProfile
import com.app.flasher.profiles.VehicleProfileRegistry
import com.app.flasher.transport.bluetooth.BluetoothAdapterDevice
import com.app.flasher.transport.bluetooth.BluetoothVLinkerManager
import com.app.flasher.transport.bluetooth.FrameDirection
import com.app.flasher.transport.bluetooth.FrameLogEntry
import com.app.flasher.transport.bluetooth.VLinkerBusProtocol
import com.app.flasher.transport.bluetooth.VLinkerTransceiver
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class FlasherUiState(
    val hasBluetoothPermissions: Boolean = false,
    val availableDevices: List<BluetoothAdapterDevice> = emptyList(),
    val selectedDevice: BluetoothAdapterDevice? = null,
    val isConnecting: Boolean = false,
    val isConnected: Boolean = false,
    val adapterInfo: String? = null,
    val batteryVoltage: Float? = null,
    val activeProtocol: VLinkerBusProtocol = VLinkerBusProtocol.HS_CAN,
    val detectedVehicle: VehicleDetectionResult? = null,
    val availableProfiles: List<EcuProfile> = emptyList(),
    val selectedProfile: EcuProfile? = null,
    val loadedPackageName: String? = null,
    val extractedFirmwares: List<ParsedFirmware> = emptyList(),
    val selectedFirmwareIndex: Int = 0,
    val flashMode: FlashMode = FlashMode.CALIBRATION_ONLY,
    val progress: TransferProgress = TransferProgress("Listo", "En espera", 0L, 0L, 0.0, false),
    val consoleLogs: List<FrameLogEntry> = emptyList(),
    val showWriteConfirmation: Boolean = false,
    val statusBannerMessage: String? = null,
    val isErrorBanner: Boolean = false
) {
    val selectedFirmware: ParsedFirmware?
        get() = extractedFirmwares.getOrNull(selectedFirmwareIndex)
}

class FlasherViewModel(application: Application) : AndroidViewModel(application) {

    private val bluetoothManager = BluetoothVLinkerManager(application)
    private val archiveExtractor = ArchiveExtractor(application)
    private val firmwareIdentifier = FirmwareIdentifier()
    private val profileRegistry = VehicleProfileRegistry()
    private val engine = FlasherEngine(application, profileRegistry)

    private var activeTransceiver: VLinkerTransceiver? = null
    private var logCollectorJob: Job? = null
    private var voltagePollJob: Job? = null
    private var operationJob: Job? = null

    private val _uiState = MutableStateFlow(
        FlasherUiState(
            hasBluetoothPermissions = bluetoothManager.hasRequiredBluetoothPermissions(),
            availableProfiles = profileRegistry.profiles,
            selectedProfile = profileRegistry.profiles.firstOrNull { it.id == "ford_ems2204_med17" }
        )
    )
    val uiState: StateFlow<FlasherUiState> = _uiState.asStateFlow()

    init {
        refreshDevices()
        viewModelScope.launch {
            engine.progress.collect { transferProgress ->
                _uiState.update { it.copy(progress = transferProgress) }
            }
        }
    }

    fun onPermissionsUpdated(granted: Boolean) {
        val currentPermissionState = bluetoothManager.hasRequiredBluetoothPermissions() || granted
        _uiState.update { it.copy(hasBluetoothPermissions = currentPermissionState) }
        refreshDevices()
    }

    fun refreshDevices() {
        val devices = bluetoothManager.listAvailableDevices(includeMockPresets = true)
        _uiState.update { state ->
            val currentSelected = state.selectedDevice?.let { prev ->
                devices.firstOrNull { it.address == prev.address }
            } ?: devices.firstOrNull()
            state.copy(
                hasBluetoothPermissions = bluetoothManager.hasRequiredBluetoothPermissions(),
                availableDevices = devices,
                selectedDevice = currentSelected
            )
        }
    }

    fun selectDevice(device: BluetoothAdapterDevice) {
        _uiState.update { it.copy(selectedDevice = device) }
    }

    fun selectProfile(profile: EcuProfile) {
        _uiState.update { it.copy(selectedProfile = profile) }
        appendLocalLog(FrameDirection.INFO, "Perfil ECU activo: ${profile.name} (${profile.busProtocol.displayName})")
    }

    fun toggleConnection() {
        if (_uiState.value.isConnected) {
            disconnect()
        } else {
            connectSelected()
        }
    }

    private fun connectSelected() {
        val device = _uiState.value.selectedDevice ?: run {
            showBanner("Selecciona un adaptador vLinker o Simulador primero.", isError = true)
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isConnecting = true, statusBannerMessage = null) }
            try {
                val transceiver = bluetoothManager.connect(device)
                activeTransceiver = transceiver
                startTransceiverObservers(transceiver)
                val initialVoltage = transceiver.readVoltage()
                _uiState.update {
                    it.copy(
                        isConnecting = false,
                        isConnected = true,
                        adapterInfo = transceiver.adapterFirmwareVersion.value ?: device.name,
                        batteryVoltage = initialVoltage,
                        activeProtocol = transceiver.activeProtocol.value
                    )
                }
                showBanner("Conectado a ${device.name}", isError = false)
            } catch (ex: Exception) {
                _uiState.update { it.copy(isConnecting = false, isConnected = false) }
                appendLocalLog(FrameDirection.ERROR, "Error de conexión: ${ex.message}")
                showBanner(ex.message ?: "Error al conectar con vLinker.", isError = true)
            }
        }
    }

    fun disconnect() {
        operationJob?.cancel()
        voltagePollJob?.cancel()
        logCollectorJob?.cancel()
        activeTransceiver?.close()
        activeTransceiver = null
        _uiState.update {
            it.copy(
                isConnected = false,
                isConnecting = false,
                batteryVoltage = null,
                adapterInfo = null
            )
        }
        appendLocalLog(FrameDirection.INFO, "Canal Bluetooth vLinker cerrado.")
    }

    fun runAutomaticVin() {
        val transceiver = activeTransceiver ?: run {
            showBanner("Conecta el vLinker antes de ejecutar Automatic VIN.", isError = true)
            return
        }
        if (_uiState.value.progress.isRunning) return

        operationJob = viewModelScope.launch {
            try {
                val result = engine.detectVehicle(transceiver)
                _uiState.update {
                    it.copy(
                        detectedVehicle = result,
                        selectedProfile = result.ecuProfile,
                        activeProtocol = result.protocol
                    )
                }
                showBanner(
                    "VIN ${result.vin} (${result.modelYear ?: "?"}) • ${result.ecuProfile.name}",
                    isError = false
                )
            } catch (ex: Exception) {
                appendLocalLog(FrameDirection.ERROR, "Auto-VIN falló: ${ex.message}")
                showBanner(ex.message ?: "Fallo en Automatic VIN.", isError = true)
            }
        }
    }

    fun loadFirmwarePackage(uri: Uri) {
        viewModelScope.launch {
            try {
                appendLocalLog(FrameDirection.INFO, "Extrayendo paquete de firmware...")
                val extraction = archiveExtractor.extractFromUri(uri)
                if (extraction.firmwareFiles.isEmpty()) {
                    showBanner("No se encontraron archivos .VBF, .BIN o .PHF en ${extraction.sourceName}.", isError = true)
                    return@launch
                }

                val parsedList = extraction.firmwareFiles.mapNotNull { file ->
                    runCatching { firmwareIdentifier.identifyAndParse(file) }
                        .onFailure { err ->
                            appendLocalLog(FrameDirection.ERROR, "Error parseando ${file.name}: ${err.message}")
                        }
                        .getOrNull()
                }

                if (parsedList.isEmpty()) {
                    showBanner("Ninguno de los archivos pudo ser parseado correctamente.", isError = true)
                    return@launch
                }

                val primary = parsedList.first()
                val matchingProfile = profileRegistry.findBestProfile(
                    modelYear = _uiState.value.detectedVehicle?.modelYear,
                    partNumber = primary.swPartNumber,
                    protocol = _uiState.value.detectedVehicle?.protocol ?: _uiState.value.selectedProfile?.busProtocol,
                    targetModule = primary.targetModule
                )

                _uiState.update {
                    it.copy(
                        loadedPackageName = extraction.sourceName,
                        extractedFirmwares = parsedList,
                        selectedFirmwareIndex = 0,
                        selectedProfile = if (_uiState.value.detectedVehicle == null) matchingProfile else it.selectedProfile
                    )
                }
                appendLocalLog(
                    FrameDirection.INFO,
                    "Cargado ${extraction.sourceName}: ${parsedList.size} archivo(s) detectado(s). Principal: ${primary.swPartNumber} (${primary.blocks.size} bloques)."
                )
                showBanner("${parsedList.size} firmware(s) cargados desde ${extraction.sourceName}", isError = false)
            } catch (ex: Exception) {
                appendLocalLog(FrameDirection.ERROR, "Error cargando archivo: ${ex.message}")
                showBanner(ex.message ?: "Error al abrir el archivo de firmware.", isError = true)
            }
        }
    }

    fun selectFirmwareIndex(index: Int) {
        val list = _uiState.value.extractedFirmwares
        if (index in list.indices) {
            val fw = list[index]
            val updatedProfile = profileRegistry.findBestProfile(
                modelYear = _uiState.value.detectedVehicle?.modelYear,
                partNumber = fw.swPartNumber,
                protocol = _uiState.value.detectedVehicle?.protocol,
                targetModule = fw.targetModule
            )
            _uiState.update {
                it.copy(
                    selectedFirmwareIndex = index,
                    selectedProfile = updatedProfile
                )
            }
        }
    }

    fun setFlashMode(mode: FlashMode) {
        _uiState.update { it.copy(flashMode = mode) }
    }

    fun readBootloader() {
        val transceiver = activeTransceiver ?: run {
            showBanner("Conecta el vLinker antes de leer el Bootloader.", isError = true)
            return
        }
        val profile = _uiState.value.selectedProfile ?: return
        if (_uiState.value.progress.isRunning) return

        val vin = _uiState.value.detectedVehicle?.vin ?: "NOVIN"
        operationJob = viewModelScope.launch {
            try {
                val res = engine.readBootloader(transceiver, profile, vin)
                appendLocalLog(
                    FrameDirection.INFO,
                    "Bootloader ID: ${res.bootSoftwareId} | Guardado: ${res.savedFile.name} (${res.sectorBytes.size} bytes)"
                )
                showBanner("Bootloader ${res.bootSoftwareId} leído (${res.sectorBytes.size / 1024} KB)", isError = false)
            } catch (ex: Exception) {
                appendLocalLog(FrameDirection.ERROR, "Error leyendo Bootloader: ${ex.message}")
                showBanner(ex.message ?: "Error leyendo Bootloader.", isError = true)
            }
        }
    }

    fun performBackup() {
        val transceiver = activeTransceiver ?: run {
            showBanner("Conecta el vLinker antes de realizar el Backup.", isError = true)
            return
        }
        val profile = _uiState.value.selectedProfile ?: return
        if (_uiState.value.progress.isRunning) return

        val vin = _uiState.value.detectedVehicle?.vin ?: "NOVIN"
        val part = _uiState.value.detectedVehicle?.swPartNumber
            ?: _uiState.value.selectedFirmware?.swPartNumber
            ?: profile.targetModule.name

        operationJob = viewModelScope.launch {
            try {
                val res = engine.performBackup(transceiver, profile, vin, part)
                appendLocalLog(
                    FrameDirection.INFO,
                    "Backup completo: ${res.file.name} (${res.totalBytes / 1024} KB, CRC32=${res.crc32Hex}, ${String.format(Locale.US, "%.1f", res.averageSpeedKbps)} KB/s)"
                )
                showBanner("Backup guardado: ${res.file.name}", isError = false)
            } catch (ex: Exception) {
                appendLocalLog(FrameDirection.ERROR, "Error en Backup: ${ex.message}")
                showBanner(ex.message ?: "Fallo al realizar Backup.", isError = true)
            }
        }
    }

    fun requestWriteConfirmation() {
        if (activeTransceiver == null || !_uiState.value.isConnected) {
            showBanner("Conecta el adaptador vLinker antes de flashear.", isError = true)
            return
        }
        if (_uiState.value.selectedFirmware == null) {
            showBanner("Carga un archivo .VBF, .BIN o .PHF antes de escribir.", isError = true)
            return
        }
        if (_uiState.value.progress.isRunning) return
        _uiState.update { it.copy(showWriteConfirmation = true) }
    }

    fun dismissWriteConfirmation() {
        _uiState.update { it.copy(showWriteConfirmation = false) }
    }

    fun confirmAndWriteFirmware() {
        _uiState.update { it.copy(showWriteConfirmation = false) }
        val transceiver = activeTransceiver ?: return
        val profile = _uiState.value.selectedProfile ?: return
        val firmware = _uiState.value.selectedFirmware ?: return
        val mode = _uiState.value.flashMode

        operationJob = viewModelScope.launch {
            try {
                val res = engine.writeFirmware(transceiver, profile, firmware, mode)
                appendLocalLog(
                    FrameDirection.INFO,
                    "Flasheo ${res.mode.label} completado: ${res.blocksWritten} bloques, ${res.totalBytesWritten} bytes (${String.format(Locale.US, "%.1f", res.averageSpeedKbps)} KB/s). Reset ECU=${res.ecuResetConfirmed}"
                )
                showBanner("¡Flasheo ${res.mode.label} completado con éxito!", isError = false)
            } catch (ex: Exception) {
                appendLocalLog(FrameDirection.ERROR, "Flasheo abortado: ${ex.message}")
                showBanner(ex.message ?: "Error durante el flasheo.", isError = true)
            }
        }
    }

    fun clearConsole() {
        _uiState.update { it.copy(consoleLogs = emptyList()) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    private fun startTransceiverObservers(transceiver: VLinkerTransceiver) {
        logCollectorJob?.cancel()
        voltagePollJob?.cancel()

        logCollectorJob = viewModelScope.launch {
            transceiver.frameLogs.collect { entry ->
                _uiState.update { state ->
                    val updated = (state.consoleLogs + entry).takeLast(300)
                    state.copy(consoleLogs = updated)
                }
            }
        }

        viewModelScope.launch {
            transceiver.activeProtocol.collect { proto ->
                _uiState.update { it.copy(activeProtocol = proto) }
            }
        }

        viewModelScope.launch {
            transceiver.isConnected.collect { connected ->
                if (!connected && _uiState.value.isConnected) {
                    _uiState.update { it.copy(isConnected = false) }
                    showBanner("Se perdió la conexión Bluetooth con vLinker.", isError = true)
                }
            }
        }

        voltagePollJob = viewModelScope.launch {
            while (isActive && transceiver.isConnected.value) {
                if (!_uiState.value.progress.isRunning) {
                    val v = transceiver.readVoltage()
                    if (v != null) {
                        _uiState.update { it.copy(batteryVoltage = v) }
                    }
                }
                delay(2500L)
            }
        }
    }

    private fun appendLocalLog(direction: FrameDirection, message: String) {
        val entry = FrameLogEntry(direction = direction, payload = message)
        _uiState.update { state ->
            state.copy(consoleLogs = (state.consoleLogs + entry).takeLast(300))
        }
    }

    private fun showBanner(message: String, isError: Boolean) {
        _uiState.update {
            it.copy(
                statusBannerMessage = message,
                isErrorBanner = isError
            )
        }
    }

    fun formatTimestamp(ms: Long): String {
        return SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(ms))
    }

    override fun onCleared() {
        super.onCleared()
        disconnect()
    }
}
