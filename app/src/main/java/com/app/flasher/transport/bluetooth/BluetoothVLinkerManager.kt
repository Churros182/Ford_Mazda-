package com.app.flasher.transport.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class BluetoothVLinkerManager(private val context: Context) {

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val VLINKER_NAME_KEYWORDS = listOf("VLINKER", "VGATE", "STN", "OBDLINK", "V-LINK")
    }

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    fun hasRequiredBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun listAvailableDevices(includeMockPresets: Boolean = true): List<BluetoothAdapterDevice> {
        val devices = mutableListOf<BluetoothAdapterDevice>()

        if (bluetoothAdapter != null && bluetoothAdapter.isEnabled && hasRequiredBluetoothPermissions()) {
            val bonded: Set<BluetoothDevice> = bluetoothAdapter.bondedDevices ?: emptySet()
            val mapped = bonded.map { device ->
                val name = device.name ?: "Dispositivo Bluetooth"
                val upper = name.uppercase(Locale.ROOT)
                val isVLinker = VLINKER_NAME_KEYWORDS.any { upper.contains(it) }
                BluetoothAdapterDevice(
                    name = name,
                    address = device.address,
                    isVLinker = isVLinker,
                    isMock = false
                )
            }.sortedWith(compareByDescending<BluetoothAdapterDevice> { it.isVLinker }.thenBy { it.name })
            devices += mapped
        }

        if (includeMockPresets) {
            MockVehicleEra.entries.forEachIndexed { idx, era ->
                devices += BluetoothAdapterDevice(
                    name = era.label,
                    address = "SIM:STN:22:00:00:0${idx + 1}",
                    isVLinker = true,
                    isMock = true,
                    mockEraPreset = era
                )
            }
        }

        return devices
    }

    @SuppressLint("MissingPermission")
    suspend fun connect(device: BluetoothAdapterDevice): VLinkerTransceiver = withContext(Dispatchers.IO) {
        if (device.isMock) {
            val era = device.mockEraPreset ?: MockVehicleEra.FORD_2015_EMS2204
            val mock = MockVLinkerTransceiver(era)
            mock.initialize()
            return@withContext mock
        }

        if (!hasRequiredBluetoothPermissions()) {
            throw SecurityException("Faltan permisos de Bluetooth para conectar con ${device.name}.")
        }
        val adapter = bluetoothAdapter
            ?: throw IllegalStateException("Este dispositivo no dispone de adaptador Bluetooth.")
        if (!adapter.isEnabled) {
            throw IllegalStateException("El Bluetooth está desactivado. Actívalo antes de conectar.")
        }

        runCatching { adapter.cancelDiscovery() }

        val btDevice = adapter.getRemoteDevice(device.address)
        val socket: BluetoothSocket = createAndConnectSocket(btDevice)
        val transceiver = SerialVLinkerTransceiver(socket)
        try {
            transceiver.initialize()
            transceiver
        } catch (ex: Exception) {
            transceiver.close()
            throw ex
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAndConnectSocket(btDevice: BluetoothDevice): BluetoothSocket {
        val primarySocket = btDevice.createRfcommSocketToServiceRecord(SPP_UUID)
        return try {
            primarySocket.connect()
            primarySocket
        } catch (primaryEx: IOException) {
            runCatching { primarySocket.close() }
            try {
                val insecureSocket = btDevice.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                insecureSocket.connect()
                insecureSocket
            } catch (fallbackEx: IOException) {
                throw IOException(
                    "No se pudo abrir el canal SPP con vLinker (${btDevice.address}): ${primaryEx.message}",
                    fallbackEx
                )
            }
        }
    }
}
