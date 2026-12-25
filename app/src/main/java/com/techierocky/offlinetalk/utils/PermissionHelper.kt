package com.techierocky.offlinetalk.utils

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Resolves only the permissions required by the device's Android OS version (API 26–35).
 */
object PermissionHelper {

    fun requiredRuntimePermissions(): Array<String> {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+: NEARBY_WIFI_DEVICES + Bluetooth + Notifications
            perms.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            perms.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Android 12: New Bluetooth runtime perms + fine location for Wi-Fi Direct
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            perms.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            // Android 8.0–11: Location required for BLE scanning and Wi-Fi Direct peer discovery
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        return perms.distinct().toTypedArray()
    }

    fun hasMicrophonePermission(context: Context): Boolean =
        isGranted(context, Manifest.permission.RECORD_AUDIO)

    fun hasBluetoothPermissions(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            isGranted(context, Manifest.permission.BLUETOOTH_SCAN) &&
                isGranted(context, Manifest.permission.BLUETOOTH_CONNECT) &&
                isGranted(context, Manifest.permission.BLUETOOTH_ADVERTISE)
        } else {
            isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun hasWifiDirectPermissions(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(context, Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun hasNotificationPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(context, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }

    fun hasAllCorePermissions(context: Context): Boolean =
        hasMicrophonePermission(context) &&
            hasBluetoothPermissions(context) &&
            hasWifiDirectPermissions(context)

    fun permissionExplanation(permission: String): Pair<String, String> = when (permission) {
        Manifest.permission.RECORD_AUDIO ->
            "Microphone" to "Needed to capture your voice only while holding the Push-to-Talk button."
        Manifest.permission.NEARBY_WIFI_DEVICES ->
            "Nearby Wi-Fi Devices" to "Used to create and join peer-to-peer Wi-Fi Direct rooms with no router."
        Manifest.permission.BLUETOOTH_SCAN ->
            "Bluetooth Scan" to "Used to discover nearby OFFLINE TALK rooms using Bluetooth Low Energy."
        Manifest.permission.BLUETOOTH_CONNECT ->
            "Bluetooth Connect" to "Used to read room details and enable Bluetooth Classic voice fallback."
        Manifest.permission.BLUETOOTH_ADVERTISE ->
            "Bluetooth Advertise" to "Used to broadcast your created room to nearby phones."
        Manifest.permission.ACCESS_FINE_LOCATION ->
            "Location (Legacy Discovery)" to "Required by Android 8–12 to scan for nearby BLE and Wi-Fi Direct devices. Location is never tracked."
        Manifest.permission.POST_NOTIFICATIONS ->
            "Notifications" to "Shows an active radio status bar while connected to a room."
        else ->
            permission.substringAfterLast('.') to "Required for offline peer-to-peer communication."
    }

    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
