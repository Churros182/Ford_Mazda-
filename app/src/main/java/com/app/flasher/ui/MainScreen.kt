package com.app.flasher.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.flasher.engine.FlashMode
import com.app.flasher.engine.FlasherEngine
import com.app.flasher.parsers.BlockRole
import com.app.flasher.parsers.ParsedFirmware
import com.app.flasher.transport.bluetooth.FrameDirection
import com.example.R
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.TelemetryAmber
import com.example.ui.theme.TelemetryGreen
import com.example.ui.theme.TelemetryRed
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MainScreen(viewModel: FlasherViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val firmwarePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.loadFirmwarePackage(it) }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 860.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                TopTelemetryHeader(
                    isConnected = state.isConnected,
                    adapterInfo = state.adapterInfo,
                    voltage = state.batteryVoltage
                )

                AnimatedVisibility(visible = state.statusBannerMessage != null) {
                    state.statusBannerMessage?.let { msg ->
                        StatusAlertBanner(
                            message = msg,
                            isError = state.isErrorBanner,
                            onDismiss = viewModel::dismissBanner
                        )
                    }
                }

                BluetoothPermissionBanner(
                    hasPermissions = state.hasBluetoothPermissions,
                    onPermissionsResult = viewModel::onPermissionsUpdated
                )

                BluetoothAndAutoVinSection(
                    state = state,
                    onSelectDevice = viewModel::selectDevice,
                    onRefreshDevices = viewModel::refreshDevices,
                    onToggleConnection = viewModel::toggleConnection,
                    onAutoVin = viewModel::runAutomaticVin,
                    onSelectProfile = viewModel::selectProfile
                )

                FirmwareExplorerSection(
                    loadedPackageName = state.loadedPackageName,
                    firmwares = state.extractedFirmwares,
                    selectedIndex = state.selectedFirmwareIndex,
                    onLoadPackageClick = {
                        firmwarePickerLauncher.launch(
                            arrayOf(
                                "application/zip",
                                "application/x-rar-compressed",
                                "application/vnd.rar",
                                "application/octet-stream",
                                "*/*"
                            )
                        )
                    },
                    onSelectFirmware = viewModel::selectFirmwareIndex
                )

                EcuOperationsSection(
                    state = state,
                    onModeSelected = viewModel::setFlashMode,
                    onReadBootloader = viewModel::readBootloader,
                    onBackup = viewModel::performBackup,
                    onWrite = viewModel::requestWriteConfirmation
                )

                HexConsoleAndProgressSection(
                    state = state,
                    formatTime = viewModel::formatTimestamp,
                    onClearConsole = viewModel::clearConsole
                )

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (state.showWriteConfirmation) {
        WriteConfirmationDialog(
            state = state,
            onDismiss = viewModel::dismissWriteConfirmation,
            onConfirm = viewModel::confirmAndWriteFirmware
        )
    }
}

@Composable
private fun TopTelemetryHeader(
    isConnected: Boolean,
    adapterInfo: String?,
    voltage: Float?
) {
    val headerGradient = Brush.horizontalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        )
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(headerGradient)
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (isConnected) TelemetryGreen else TelemetryAmber)
                    )
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = adapterInfo ?: stringResource(R.string.subtitle_vlinker),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            VoltageTelemetryPill(voltage = voltage)
        }
    }
}

@Composable
private fun VoltageTelemetryPill(voltage: Float?) {
    val voltageColor = when {
        voltage == null -> MaterialTheme.colorScheme.onSurfaceVariant
        voltage > FlasherEngine.MIN_FLASH_BATTERY_VOLTAGE -> TelemetryGreen
        voltage >= 12.0f -> TelemetryAmber
        else -> TelemetryRed
    }
    val cdText = stringResource(R.string.cd_battery_voltage)

    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, voltageColor.copy(alpha = 0.65f)),
        modifier = Modifier.semantics { contentDescription = cdText }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.BatteryChargingFull,
                contentDescription = null,
                tint = voltageColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = voltage?.let { String.format(Locale.US, "%.2f V", it) } ?: "--.- V",
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily),
                color = voltageColor
            )
        }
    }
}

@Composable
private fun StatusAlertBanner(
    message: String,
    isError: Boolean,
    onDismiss: () -> Unit
) {
    val accent = if (isError) TelemetryRed else TelemetryGreen
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isError) Icons.Filled.Warning else Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = accent
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onDismiss) {
                Text("OK")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BluetoothAndAutoVinSection(
    state: FlasherUiState,
    onSelectDevice: (com.app.flasher.transport.bluetooth.BluetoothAdapterDevice) -> Unit,
    onRefreshDevices: () -> Unit,
    onToggleConnection: () -> Unit,
    onAutoVin: () -> Unit,
    onSelectProfile: (com.app.flasher.profiles.EcuProfile) -> Unit
) {
    var deviceMenuExpanded by remember { mutableStateOf(false) }
    var profileMenuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (state.isConnected) Icons.Filled.BluetoothConnected else Icons.Filled.Bluetooth,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Conexión vLinker Bluetooth & Auto-VIN",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ExposedDropdownMenuBox(
                    expanded = deviceMenuExpanded,
                    onExpandedChange = { if (!state.isConnected) deviceMenuExpanded = !deviceMenuExpanded },
                    modifier = Modifier.weight(1f)
                ) {
                    OutlinedTextField(
                        value = state.selectedDevice?.let {
                            val badge = if (it.isVLinker && !it.isMock) "[vLinker] " else ""
                            "$badge${it.name}"
                        } ?: "Sin dispositivos",
                        onValueChange = {},
                        readOnly = true,
                        enabled = !state.isConnected,
                        label = { Text("Adaptador Bluetooth / Simulador") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = deviceMenuExpanded) },
                        singleLine = true,
                        modifier = Modifier
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = !state.isConnected)
                            .fillMaxWidth()
                            .testTag("bt_device_dropdown")
                    )
                    ExposedDropdownMenu(
                        expanded = deviceMenuExpanded,
                        onDismissRequest = { deviceMenuExpanded = false }
                    ) {
                        state.availableDevices.forEach { device ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(
                                            text = device.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (device.isVLinker) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                        Text(
                                            text = if (device.isMock) "Emulación local sin hardware" else "${device.address}${if (device.isVLinker) " • STN vLinker" else ""}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                onClick = {
                                    onSelectDevice(device)
                                    deviceMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onRefreshDevices,
                    enabled = !state.isConnected,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("refresh_devices_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_devices)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onToggleConnection,
                    enabled = !state.isConnecting && state.selectedDevice != null,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.isConnected) TelemetryRed else MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("bt_connect_button")
                ) {
                    if (state.isConnecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = if (state.isConnected) stringResource(R.string.btn_disconnect) else stringResource(R.string.btn_connect)
                    )
                }

                FilledTonalButton(
                    onClick = onAutoVin,
                    enabled = state.isConnected && !state.progress.isRunning,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("auto_vin_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DirectionsCar,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    Text(stringResource(R.string.btn_auto_vin))
                }
            }

            // Tarjetas con VIN, Año, Protocolo y Módulo
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                maxItemsInEachRow = 2
            ) {
                TelemetryInfoTile(
                    label = "VIN",
                    value = state.detectedVehicle?.vin ?: "Pendiente Auto-VIN",
                    modifier = Modifier.weight(1f, fill = true)
                )
                TelemetryInfoTile(
                    label = "Año / Marca",
                    value = state.detectedVehicle?.let { "${it.modelYear ?: "N/D"} • ${it.makeName}" } ?: "N/D",
                    modifier = Modifier.weight(1f, fill = true)
                )
                TelemetryInfoTile(
                    label = "Protocolo Activo",
                    value = state.activeProtocol.displayName,
                    modifier = Modifier.weight(1f, fill = true)
                )
                TelemetryInfoTile(
                    label = "Módulo / Part #",
                    value = state.detectedVehicle?.let {
                        "${it.activeModule.name} • ${it.swPartNumber}"
                    } ?: (state.selectedProfile?.targetModule?.name ?: "PCM"),
                    modifier = Modifier.weight(1f, fill = true)
                )
            }

            ExposedDropdownMenuBox(
                expanded = profileMenuExpanded,
                onExpandedChange = { profileMenuExpanded = !profileMenuExpanded }
            ) {
                OutlinedTextField(
                    value = state.selectedProfile?.name ?: "Seleccionar perfil ECU",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Perfil ECU / Mapa de Memoria") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = profileMenuExpanded) },
                    singleLine = true,
                    modifier = Modifier
                        .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = profileMenuExpanded,
                    onDismissRequest = { profileMenuExpanded = false }
                ) {
                    state.availableProfiles.forEach { profile ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(profile.name, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        text = "${profile.generation.label} • TX:${profile.txHeaderHex} RX:${profile.rxHeaderHex}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                onSelectProfile(profile)
                                profileMenuExpanded = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryInfoTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.widthIn(min = 140.dp),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun FirmwareExplorerSection(
    loadedPackageName: String?,
    firmwares: List<ParsedFirmware>,
    selectedIndex: Int,
    onLoadPackageClick: () -> Unit,
    onSelectFirmware: (Int) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Explorador de Firmware",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            OutlinedButton(
                onClick = onLoadPackageClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("load_firmware_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(stringResource(R.string.btn_load_firmware))
            }

            if (firmwares.isEmpty()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Ningún archivo cargado. Selecciona un paquete .ZIP / .RAR o un archivo .VBF, .BIN o .PHF para inspeccionar su cabecera, Part Number y bloques Bootloader / Estrategia / Calibración.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                if (loadedPackageName != null) {
                    Text(
                        text = "Paquete: $loadedPackageName (${firmwares.size} archivo(s))",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    firmwares.forEachIndexed { idx, fw ->
                        val isSelected = idx == selectedIndex
                        val borderColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.small)
                                .border(1.dp, borderColor, MaterialTheme.shapes.small)
                                .clickable { onSelectFirmware(idx) },
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            }
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = fw.fileName,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    AssistChip(
                                        onClick = { onSelectFirmware(idx) },
                                        label = { Text("${fw.format.name} • ${fw.targetModule.name}") },
                                        colors = AssistChipDefaults.assistChipColors(
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                                        )
                                    )
                                }

                                Text(
                                    text = "Part #: ${fw.swPartNumber} | ${fw.headerVersion} | CRC: ${if (fw.checksumValid) "OK" else "ADVERTENCIA"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (fw.checksumValid) MaterialTheme.colorScheme.onSurfaceVariant else TelemetryAmber
                                )

                                Text(
                                    text = "Rango: 0x${fw.startAddress.toString(16).uppercase(Locale.ROOT)} – 0x${fw.endAddress.toString(16).uppercase(Locale.ROOT)} (${fw.totalPayloadBytes / 1024} KB en ${fw.blocks.size} bloque(s))",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                if (isSelected) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                                    fw.blocks.forEach { block ->
                                        val roleColor = when (block.role) {
                                            BlockRole.BOOTLOADER -> TelemetryAmber
                                            BlockRole.STRATEGY -> MaterialTheme.colorScheme.secondary
                                            BlockRole.CALIBRATION -> TelemetryGreen
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                        Text(
                                            text = "• [${block.role.name}] ${block.label} @ 0x${block.startAddress.toString(16).uppercase(Locale.ROOT)} (${block.length} B)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = roleColor
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EcuOperationsSection(
    state: FlasherUiState,
    onModeSelected: (FlashMode) -> Unit,
    onReadBootloader: () -> Unit,
    onBackup: () -> Unit,
    onWrite: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Build,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Operaciones de Diagnóstico y Flashing",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilterChip(
                    selected = state.flashMode == FlashMode.CALIBRATION_ONLY,
                    onClick = { onModeSelected(FlashMode.CALIBRATION_ONLY) },
                    label = { Text("Calibration") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("mode_calibration_chip")
                )
                FilterChip(
                    selected = state.flashMode == FlashMode.FULL_FLASH,
                    onClick = { onModeSelected(FlashMode.FULL_FLASH) },
                    label = { Text("Full Flash") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = TelemetryAmber.copy(alpha = 0.25f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("mode_full_flash_chip")
                )
            }

            Text(
                text = state.flashMode.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onReadBootloader,
                    enabled = state.isConnected && !state.progress.isRunning,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("read_bootloader_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.btn_read_bootloader),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = onBackup,
                    enabled = state.isConnected && !state.progress.isRunning,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("backup_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Save,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.btn_backup),
                        maxLines = 1
                    )
                }

                Button(
                    onClick = onWrite,
                    enabled = state.isConnected && state.selectedFirmware != null && !state.progress.isRunning,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TelemetryAmber,
                        contentColor = Color(0xFF1E1400)
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("write_flash_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Upload,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.btn_write),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun HexConsoleAndProgressSection(
    state: FlasherUiState,
    formatTime: (Long) -> String,
    onClearConsole: () -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.consoleLogs.size) {
        if (state.consoleLogs.isNotEmpty()) {
            listState.animateScrollToItem(state.consoleLogs.lastIndex)
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Consola Hexadecimal & Transferencia",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                IconButton(
                    onClick = onClearConsole,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("clear_console_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteSweep,
                        contentDescription = stringResource(R.string.cd_clear_console)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${state.progress.operationName}: ${state.progress.stage}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${state.progress.percentage}% • ${String.format(Locale.US, "%.1f", state.progress.speedKbps)} KB/s",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                LinearProgressIndicator(
                    progress = { state.progress.percentage / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp),
                shape = MaterialTheme.shapes.small,
                color = Color(0xFF060B10),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            ) {
                if (state.consoleLogs.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Esperando tramas STN / UDS / J1850...",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(state.consoleLogs) { entry ->
                            val color = when (entry.direction) {
                                FrameDirection.TX -> Color(0xFF38BDF8)
                                FrameDirection.RX -> TelemetryGreen
                                FrameDirection.INFO -> TelemetryAmber
                                FrameDirection.ERROR -> TelemetryRed
                            }
                            Text(
                                text = "[${formatTime(entry.timestampMs)}] ${entry.direction.name}: ${entry.payload}",
                                style = MaterialTheme.typography.labelSmall,
                                color = color
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WriteConfirmationDialog(
    state: FlasherUiState,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val voltageText = state.batteryVoltage?.let { String.format(Locale.US, "%.2f V", it) } ?: "N/D"
    val fw = state.selectedFirmware
    val profile = state.selectedProfile

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = TelemetryAmber
            )
        },
        title = {
            Text("Confirmar Escritura ECU (${state.flashMode.label})")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Verifica las condiciones de seguridad antes de iniciar el borrado (0x31) y programación (0x34/0x36):")
                Text("• Voltaje actual: $voltageText (Mínimo requerido: > ${FlasherEngine.MIN_FLASH_BATTERY_VOLTAGE} V)")
                Text("• Perfil ECU: ${profile?.name ?: "N/D"}")
                Text("• Firmware: ${fw?.fileName ?: "N/D"} (${fw?.swPartNumber ?: ""})")
                Text("• Modo: ${state.flashMode.label}")
                Text(
                    text = "No desconectes el vLinker ni apagues el encendido (IGN ON) durante la transferencia.",
                    color = TelemetryAmber,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = TelemetryAmber, contentColor = Color(0xFF1E1400)),
                modifier = Modifier.testTag("confirm_flash_button")
            ) {
                Text("Iniciar Flasheo")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}
