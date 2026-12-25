package com.techierocky.offlinetalk.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import com.techierocky.offlinetalk.data.model.DiscoveredRoom
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer

/**
 * Advertises an active OFFLINE TALK room over Bluetooth LE and exposes a local
 * GATT characteristic containing full room metadata (room name, host name,
 * member count, Wi-Fi Direct address, and Bluetooth Classic fallback address).
 */
class BluetoothAdvertiser(
    private val context: Context,
    private val onStatusMessage: (String) -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private var advertiser: BluetoothLeAdvertiser? = null
    private var gattServer: BluetoothGattServer? = null
    private var isAdvertising = false

    @Volatile
    private var currentRoomMetadataBytes: ByteArray = ByteArray(0)

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            isAdvertising = true
            Log.i(TAG, "BLE room advertising active")
        }

        override fun onStartFailure(errorCode: Int) {
            isAdvertising = false
            val reason = when (errorCode) {
                ADVERTISE_FAILED_DATA_TOO_LARGE -> "advertisement payload too large"
                ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "no free BLE advertiser slots"
                ADVERTISE_FAILED_ALREADY_STARTED -> "already advertising"
                ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "BLE advertising not supported on this device"
                else -> "BLE error code $errorCode"
            }
            Log.w(TAG, "BLE advertising failed: $reason")
            onStatusMessage("BLE broadcast unavailable ($reason). Wi-Fi Direct discovery remains active.")
        }
    }

    private val gattCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.d(TAG, "BLE GATT client connected: ${device.address}")
            }
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            val server = gattServer ?: return
            if (characteristic.uuid != BleConstants.ROOM_INFO_CHAR_UUID) {
                server.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
                return
            }
            val full = currentRoomMetadataBytes
            if (offset >= full.size) {
                server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, ByteArray(0))
            } else {
                val slice = full.copyOfRange(offset, full.size)
                server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startAdvertising(room: DiscoveredRoom): Boolean {
        stopAdvertising()
        val adapter = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onStatusMessage("Bluetooth is off. Nearby BLE room beacon is disabled.")
            return false
        }

        updateRoomMetadata(room)

        // Start GATT server first so scanners can immediately read full JSON room info
        val server = runCatching {
            btManager?.openGattServer(context, gattCallback)?.also { srv ->
                val service = BluetoothGattService(
                    BleConstants.SERVICE_UUID,
                    BluetoothGattService.SERVICE_TYPE_PRIMARY
                )
                val infoChar = BluetoothGattCharacteristic(
                    BleConstants.ROOM_INFO_CHAR_UUID,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ
                )
                service.addCharacteristic(infoChar)
                srv.addService(service)
            }
        }.onFailure {
            Log.w(TAG, "Failed to open BLE GATT server", it)
        }.getOrNull()
        gattServer = server

        val leAdvertiser = adapter.bluetoothLeAdvertiser
        if (leAdvertiser == null) {
            onStatusMessage("This phone does not support BLE advertising. Wi-Fi Direct discovery is still available.")
            return false
        }
        advertiser = leAdvertiser

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        // Keep legacy ADV packet strictly under 31 bytes: 128-bit Service UUID only (18 bytes)
        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(BleConstants.SERVICE_UUID))
            .build()

        // Put compact room beacon flags inside scan response packet
        val compactServiceData = buildCompactBeacon(room)
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceData(ParcelUuid(BleConstants.SERVICE_UUID), compactServiceData)
            .build()

        return try {
            leAdvertiser.startAdvertising(settings, advData, scanResponse, advertiseCallback)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to start BLE advertising", t)
            onStatusMessage("Unable to start BLE room broadcast: ${t.message ?: "error"}")
            false
        }
    }

    fun updateRoomMetadata(room: DiscoveredRoom) {
        val payload = json.encodeToString(room).toByteArray(Charsets.UTF_8)
        currentRoomMetadataBytes = payload
    }

    @SuppressLint("MissingPermission")
    fun stopAdvertising() {
        runCatching {
            if (isAdvertising) {
                advertiser?.stopAdvertising(advertiseCallback)
            }
        }
        isAdvertising = false
        advertiser = null
        runCatching {
            gattServer?.clearServices()
            gattServer?.close()
        }
        gattServer = null
    }

    /**
     * Compact 10-byte service data:
     * [1B version][1B memberCount][1B maxMembers][1B flags][6B roomId UTF-8]
     */
    private fun buildCompactBeacon(room: DiscoveredRoom): ByteArray {
        val codeBytes = room.roomId.padEnd(6, ' ').take(6).toByteArray(Charsets.US_ASCII)
        var flags = 0
        if (room.pinRequired) flags = flags or 0x01
        if (room.transport == com.techierocky.offlinetalk.data.model.TransportType.BLUETOOTH_CLASSIC) {
            flags = flags or 0x02
        }
        return ByteBuffer.allocate(10)
            .put(1.toByte())
            .put(room.memberCount.coerceIn(0, 255).toByte())
            .put(room.maxMembers.coerceIn(0, 255).toByte())
            .put(flags.toByte())
            .put(codeBytes)
            .array()
    }

    companion object {
        private const val TAG = "OfflineTalkBleAdv"
    }
}
