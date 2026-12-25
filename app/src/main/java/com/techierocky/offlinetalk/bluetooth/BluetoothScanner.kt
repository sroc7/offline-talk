package com.techierocky.offlinetalk.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import com.techierocky.offlinetalk.data.model.DiscoveredRoom
import com.techierocky.offlinetalk.data.model.TransportType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Discovers nearby OFFLINE TALK rooms advertised via Bluetooth LE, smoothly tracks RSSI,
 * and sequentially fetches full JSON room details from the advertiser's GATT server.
 */
class BluetoothScanner(
    private val context: Context,
    private val onStatusMessage: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private var scanner: BluetoothLeScanner? = null
    private val isScanning = AtomicBoolean(false)

    private val roomsByAddress = ConcurrentHashMap<String, DiscoveredRoom>()
    private val gattQueue = ConcurrentLinkedQueue<Pair<BluetoothDevice, Int>>()
    private val gattInProgress = AtomicBoolean(false)
    private val lastGattFetchMs = ConcurrentHashMap<String, Long>()

    private val _discoveredRooms = MutableStateFlow<List<DiscoveredRoom>>(emptyList())
    val discoveredRooms: StateFlow<List<DiscoveredRoom>> = _discoveredRooms.asStateFlow()

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleScanResult(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { handleScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            isScanning.set(false)
            Log.w(TAG, "BLE scan failed with code=$errorCode")
            onStatusMessage("BLE scan error ($errorCode). Check Bluetooth and permissions.")
        }
    }

    @SuppressLint("MissingPermission")
    fun startScanning(): Boolean {
        val adapter = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onStatusMessage("Turn on Bluetooth to discover nearby OFFLINE TALK rooms.")
            return false
        }
        val leScanner = adapter.bluetoothLeScanner
        if (leScanner == null) {
            onStatusMessage("Bluetooth LE scanning is unavailable on this phone.")
            return false
        }
        if (!isScanning.compareAndSet(false, true)) return true

        scanner = leScanner
        roomsByAddress.clear()
        publishRooms()

        val filters = listOf(
            ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(BleConstants.SERVICE_UUID))
                .build()
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        return try {
            leScanner.startScan(filters, settings, scanCallback)
            startPruningLoop()
            true
        } catch (t: Throwable) {
            isScanning.set(false)
            Log.w(TAG, "Failed to start BLE scan", t)
            onStatusMessage("Unable to scan for nearby rooms: ${t.message ?: "permission denied"}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScanning() {
        if (isScanning.compareAndSet(true, false)) {
            runCatching { scanner?.stopScan(scanCallback) }
        }
        scanner = null
        gattQueue.clear()
    }

    private fun startPruningLoop() {
        scope.launch {
            while (isScanning.get()) {
                delay(4_000L)
                val now = System.currentTimeMillis()
                val removed = roomsByAddress.entries.removeIf {
                    now - it.value.lastSeenMs > BleConstants.ROOM_STALE_TIMEOUT_MS
                }
                if (removed) publishRooms()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleScanResult(result: ScanResult) {
        val device = result.device ?: return
        val address = device.address ?: return
        val rssi = result.rssi
        val now = System.currentTimeMillis()

        val existing = roomsByAddress[address]
        val serviceData = result.scanRecord?.getServiceData(ParcelUuid(BleConstants.SERVICE_UUID))

        if (serviceData != null && serviceData.size >= 10) {
            val memberCount = serviceData[1].toInt() and 0xFF
            val maxMembers = (serviceData[2].toInt() and 0xFF).coerceAtLeast(2)
            val flags = serviceData[3].toInt() and 0xFF
            val pinRequired = (flags and 0x01) != 0
            val isBtFallback = (flags and 0x02) != 0
            val roomCode = String(serviceData, 4, 6, Charsets.US_ASCII).trim()

            val smoothedRssi = if (existing != null) ((existing.rssi * 3 + rssi) / 4) else rssi
            val quickRoom = existing?.copy(
                memberCount = memberCount,
                maxMembers = maxMembers,
                pinRequired = pinRequired,
                rssi = smoothedRssi,
                lastSeenMs = now
            ) ?: DiscoveredRoom(
                roomId = roomCode.ifEmpty { address.takeLast(6) },
                roomName = "Room $roomCode",
                hostId = address,
                hostName = "Fetching host...",
                memberCount = memberCount,
                maxMembers = maxMembers,
                pinRequired = pinRequired,
                rssi = smoothedRssi,
                transport = if (isBtFallback) TransportType.BLUETOOTH_CLASSIC else TransportType.WIFI_DIRECT,
                btClassicAddress = address,
                lastSeenMs = now
            )
            roomsByAddress[address] = quickRoom
            publishRooms()
        } else if (existing != null) {
            roomsByAddress[address] = existing.copy(
                rssi = (existing.rssi * 3 + rssi) / 4,
                lastSeenMs = now
            )
            publishRooms()
        }

        // Queue serialized GATT read for full room metadata every 12 seconds per device
        val lastFetch = lastGattFetchMs[address] ?: 0L
        if (now - lastFetch > 12_000L || existing?.hostName == "Fetching host...") {
            lastGattFetchMs[address] = now
            gattQueue.offer(device to rssi)
            processNextGattFetch()
        }
    }

    @SuppressLint("MissingPermission")
    private fun processNextGattFetch() {
        if (!gattInProgress.compareAndSet(false, true)) return
        val next = gattQueue.poll()
        if (next == null) {
            gattInProgress.set(false)
            return
        }
        val (device, rssi) = next
        val address = device.address

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    finishGatt(gatt)
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    runCatching { gatt.requestMtu(247) }
                        .onFailure { gatt.discoverServices() }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    finishGatt(gatt)
                    return
                }
                val char = gatt.getService(BleConstants.SERVICE_UUID)
                    ?.getCharacteristic(BleConstants.ROOM_INFO_CHAR_UUID)
                if (char == null) {
                    finishGatt(gatt)
                    return
                }
                runCatching { gatt.readCharacteristic(char) }.onFailure { finishGatt(gatt) }
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    @Suppress("DEPRECATION")
                    parseRoomInfo(address, rssi, characteristic.value)
                }
                finishGatt(gatt)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    parseRoomInfo(address, rssi, value)
                }
                finishGatt(gatt)
            }
        }

        val gatt = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                device.connectGatt(context, false, gattCallback)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "GATT connect failed for $address", t)
            null
        }

        if (gatt == null) {
            gattInProgress.set(false)
            processNextGattFetch()
            return
        }

        // Guard against stuck GATT callbacks
        scope.launch {
            delay(BleConstants.GATT_CONNECT_TIMEOUT_MS)
            if (gattInProgress.get()) {
                finishGatt(gatt)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun finishGatt(gatt: BluetoothGatt) {
        runCatching { gatt.disconnect() }
        runCatching { gatt.close() }
        if (gattInProgress.compareAndSet(true, false)) {
            processNextGattFetch()
        }
    }

    private fun parseRoomInfo(address: String, rssi: Int, bytes: ByteArray?) {
        if (bytes == null || bytes.isEmpty()) return
        runCatching {
            val decoded = json.decodeFromString<DiscoveredRoom>(String(bytes, Charsets.UTF_8))
            roomsByAddress[address] = decoded.copy(
                rssi = rssi,
                btClassicAddress = decoded.btClassicAddress.ifBlank { address },
                lastSeenMs = System.currentTimeMillis()
            )
            publishRooms()
        }.onFailure {
            Log.w(TAG, "Malformed room info payload from $address", it)
        }
    }

    private fun publishRooms() {
        _discoveredRooms.value = roomsByAddress.values
            .sortedByDescending { it.rssi }
            .toList()
    }

    companion object {
        private const val TAG = "OfflineTalkBleScan"
    }
}
