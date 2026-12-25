package com.caminata.service

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.caminata.data.local.preferences.CaminataPreferences
import com.caminata.domain.model.BleDeviceInfo
import com.caminata.domain.model.HeartRateSample
import com.caminata.domain.repository.HeartRateSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Real BLE GATT Heart Rate Service (0x180D) reader with API 26-35 permission guards.
 * Scans for sensors advertising UUID 0x180D and subscribes to notifications on 0x2A37.
 */
@Singleton
class BleHeartRateSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: CaminataPreferences
) : HeartRateSource {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }

    private val _heartRateFlow = MutableSharedFlow<HeartRateSample>(extraBufferCapacity = 32)
    override val heartRateFlow: Flow<HeartRateSample> = _heartRateFlow.asSharedFlow()

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<BleDeviceInfo>>(emptyList())
    val discoveredDevices: StateFlow<List<BleDeviceInfo>> = _discoveredDevices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private var activeGatt: BluetoothGatt? = null
    private var scanCallback: ScanCallback? = null

    fun hasScanPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun hasConnectPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    @SuppressLint("MissingPermission")
    fun startScan() {
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled || !hasScanPermission() || _isScanning.value) return
        val scanner = adapter.bluetoothLeScanner ?: return

        _discoveredDevices.value = emptyList()
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(HEART_RATE_SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val address = device.address ?: return
                val name = runCatching {
                    if (hasConnectPermission()) device.name else null
                }.getOrNull().orEmpty().ifBlank { "Sensor HR (${address.takeLast(5)})" }
                val current = _discoveredDevices.value.toMutableList()
                val idx = current.indexOfFirst { it.address == address }
                val info = BleDeviceInfo(address, name, result.rssi)
                if (idx >= 0) current[idx] = info else current.add(info)
                _discoveredDevices.value = current
            }
        }
        scanCallback = callback
        runCatching {
            scanner.startScan(listOf(filter), settings, callback)
            _isScanning.value = true
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        val callback = scanCallback ?: return
        scanCallback = null
        _isScanning.value = false
        if (hasScanPermission()) {
            runCatching { bluetoothAdapter?.bluetoothLeScanner?.stopScan(callback) }
        }
    }

    @SuppressLint("MissingPermission")
    override fun start() {
        scope.launch {
            val savedAddress = preferences.preferencesFlow.first().bleHrDeviceAddress ?: return@launch
            connect(savedAddress)
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String) {
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled || !hasConnectPermission()) return
        stopScan()
        disconnect()

        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return
        activeGatt = device.connectGatt(
            context,
            false,
            gattCallback,
            BluetoothDeviceCompat.TRANSPORT_LE
        )
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        val gatt = activeGatt
        activeGatt = null
        _isConnected.value = false
        if (gatt != null && hasConnectPermission()) {
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    override fun stop() {
        stopScan()
        disconnect()
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _isConnected.value = true
                    if (hasConnectPermission()) {
                        runCatching { gatt.discoverServices() }
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    _isConnected.value = false
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS || !hasConnectPermission()) return
            val service = gatt.getService(HEART_RATE_SERVICE_UUID) ?: return
            val characteristic = service.getCharacteristic(HEART_RATE_MEASUREMENT_UUID) ?: return
            gatt.setCharacteristicNotification(characteristic, true)

            val descriptor = characteristic.getDescriptor(CCCD_UUID) ?: return
            val enableValue = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(descriptor, enableValue)
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = enableValue
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(descriptor)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == HEART_RATE_MEASUREMENT_UUID) {
                BleHeartRateParser.parseHeartRateMeasurement(value)?.let { bpm ->
                    _heartRateFlow.tryEmit(HeartRateSample(System.currentTimeMillis(), bpm))
                }
            }
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid == HEART_RATE_MEASUREMENT_UUID) {
                val bytes = characteristic.value ?: return
                BleHeartRateParser.parseHeartRateMeasurement(bytes)?.let { bpm ->
                    _heartRateFlow.tryEmit(HeartRateSample(System.currentTimeMillis(), bpm))
                }
            }
        }
    }

    private object BluetoothDeviceCompat {
        const val TRANSPORT_LE = 2
    }

    companion object {
        val HEART_RATE_SERVICE_UUID: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
        val HEART_RATE_MEASUREMENT_UUID: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
