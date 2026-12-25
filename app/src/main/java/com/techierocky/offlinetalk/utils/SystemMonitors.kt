package com.techierocky.offlinetalk.utils

import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.techierocky.offlinetalk.data.model.WirelessHardwareStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.random.Random

/**
 * Monitors real device wireless capabilities, battery level, and incoming phone calls.
 */
class SystemStatusMonitor(private val context: Context) {

    @Volatile
    private var inPhoneCall: Boolean = false

    private val _hardwareStatus = MutableStateFlow(WirelessHardwareStatus())
    val hardwareStatus: StateFlow<WirelessHardwareStatus> = _hardwareStatus.asStateFlow()

    private var onCallStateChanged: ((inCall: Boolean) -> Unit)? = null
    private var receiverRegistered = false
    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyPhoneListener: PhoneStateListener? = null

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            refresh()
        }
    }

    init {
        refresh()
    }

    fun start(onCallChanged: (Boolean) -> Unit) {
        this.onCallStateChanged = onCallChanged
        if (!receiverRegistered) {
            runCatching {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_BATTERY_CHANGED)
                    addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
                    addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(stateReceiver, filter)
                }
                receiverRegistered = true
            }
        }
        registerPhoneStateObserver()
        refresh()
    }

    fun stop() {
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(stateReceiver) }
            receiverRegistered = false
        }
        unregisterPhoneStateObserver()
        onCallStateChanged = null
    }

    fun refresh() {
        _hardwareStatus.value = readSnapshot()
    }

    fun isBatteryOptimizationIgnored(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    private fun readSnapshot(): WirelessHardwareStatus {
        val pm = runCatching { context.packageManager }.getOrNull()
        val btManager = runCatching {
            context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        }.getOrNull()
        val btAdapter = runCatching { btManager?.adapter }.getOrNull()
        val wifiManager = runCatching {
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        }.getOrNull()

        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val hasMic = runCatching { PermissionHelper.hasMicrophonePermission(context) }.getOrDefault(false)
        val hasNearby = runCatching {
            PermissionHelper.hasBluetoothPermissions(context) &&
                PermissionHelper.hasWifiDirectPermissions(context)
        }.getOrDefault(false)
        val hasNotif = runCatching { PermissionHelper.hasNotificationPermission(context) }.getOrDefault(true)

        val btSupported = btAdapter != null &&
            runCatching { pm?.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) == true }.getOrDefault(false)
        val btEnabled = runCatching { btAdapter?.isEnabled == true }.getOrDefault(false)
        val bleAdvSupported = if (btEnabled) {
            runCatching { btAdapter?.isMultipleAdvertisementSupported == true }.getOrDefault(false)
        } else {
            false
        }
        val wifiDirectSupported = runCatching {
            pm?.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT) == true
        }.getOrDefault(false)
        val wifiEnabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)

        return WirelessHardwareStatus(
            bluetoothSupported = btSupported,
            bluetoothEnabled = btEnabled,
            bleAdvertisingSupported = bleAdvSupported,
            wifiDirectSupported = wifiDirectSupported,
            wifiEnabled = wifiEnabled,
            hasRequiredPermissions = hasMic && hasNearby,
            hasMicPermission = hasMic,
            hasNearbyPermissions = hasNearby,
            hasNotificationPermission = hasNotif,
            micAvailable = runCatching { pm?.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) ?: true }.getOrDefault(true),
            isInPhoneCall = inPhoneCall,
            batteryPercent = batteryPct.coerceIn(0, 100),
            isCharging = isCharging,
            isLowBattery = batteryPct in 0..15 && !isCharging
        )
    }

    private fun registerPhoneStateObserver() {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        // Only register if READ_PHONE_STATE is already granted — we do NOT request it unnecessarily.
        val granted = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) {
                        val inCall = state != TelephonyManager.CALL_STATE_IDLE
                        inPhoneCall = inCall
                        _hardwareStatus.value = _hardwareStatus.value.copy(isInPhoneCall = inCall)
                        onCallStateChanged?.invoke(inCall)
                    }
                }
                tm.registerTelephonyCallback(context.mainExecutor, cb)
                telephonyCallback = cb
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                        val inCall = state != TelephonyManager.CALL_STATE_IDLE
                        inPhoneCall = inCall
                        _hardwareStatus.value = _hardwareStatus.value.copy(isInPhoneCall = inCall)
                        onCallStateChanged?.invoke(inCall)
                    }
                }
                @Suppress("DEPRECATION")
                tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                legacyPhoneListener = listener
            }
        }
    }

    private fun unregisterPhoneStateObserver() {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (telephonyCallback as? TelephonyCallback)?.let { tm.unregisterTelephonyCallback(it) }
                telephonyCallback = null
            } else {
                @Suppress("DEPRECATION")
                legacyPhoneListener?.let { tm.listen(it, PhoneStateListener.LISTEN_NONE) }
                legacyPhoneListener = null
            }
        }
    }
}

object NetworkUtils {
    /**
     * Resolves the local IPv4 address on the Wi-Fi Direct (p2p*) interface first,
     * falling back to wlan0 or any non-loopback site-local IPv4 interface.
     */
    fun getLocalP2pIpAddress(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val p2p = interfaces.firstOrNull { it.name.startsWith("p2p", ignoreCase = true) && it.isUp }
            p2p?.inetAddresses?.toList()?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
                ?: interfaces
                    .filter { it.isUp && !it.isLoopback }
                    .flatMap { it.inetAddresses.toList() }
                    .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                    ?.hostAddress
                ?: ""
        }.getOrDefault("")
    }

    fun generateRoomPin(length: Int = 6): String {
        val digits = (0 until length).map { Random.nextInt(0, 10) }
        return digits.joinToString("")
    }

    fun generateRoomCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..6).map { chars[Random.nextInt(chars.length)] }.joinToString("")
    }
}
