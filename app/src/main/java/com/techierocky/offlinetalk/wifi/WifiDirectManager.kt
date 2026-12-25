package com.techierocky.offlinetalk.wifi

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Low-level Android Wi-Fi Direct ([WifiP2pManager]) wrapper handling peer discovery,
 * group state broadcasts, group-owner IP discovery, and clean receiver registration.
 */
class WifiDirectManager(
    private val context: Context,
    private val onConnectionInfoAvailable: (WifiP2pInfo) -> Unit,
    private val onGroupInfoAvailable: (WifiP2pGroup?) -> Unit,
    private val onStatusMessage: (String) -> Unit
) {
    private val manager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var receiverRegistered = false

    private val _isP2pEnabled = MutableStateFlow(false)
    val isP2pEnabled: StateFlow<Boolean> = _isP2pEnabled.asStateFlow()

    private val _peers = MutableStateFlow<List<WifiP2pDevice>>(emptyList())
    val peers: StateFlow<List<WifiP2pDevice>> = _peers.asStateFlow()

    private val _thisDevice = MutableStateFlow<WifiP2pDevice?>(null)
    val thisDevice: StateFlow<WifiP2pDevice?> = _thisDevice.asStateFlow()

    private val _connectionInfo = MutableStateFlow<WifiP2pInfo?>(null)
    val connectionInfo: StateFlow<WifiP2pInfo?> = _connectionInfo.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    _isP2pEnabled.value = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    val ch = channel ?: return
                    runCatching {
                        manager?.requestPeers(ch) { peerList ->
                            _peers.value = peerList.deviceList.toList()
                        }
                    }
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val ch = channel ?: return
                    runCatching {
                        manager?.requestConnectionInfo(ch) { info ->
                            _connectionInfo.value = info
                            onConnectionInfoAvailable(info)
                        }
                        manager?.requestGroupInfo(ch) { group ->
                            onGroupInfoAvailable(group)
                        }
                    }
                }

                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> {
                    val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE, WifiP2pDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE)
                    }
                    _thisDevice.value = device
                }
            }
        }
    }

    fun initialize(): Boolean {
        val p2p = manager ?: run {
            onStatusMessage("Wi-Fi Direct hardware is not available on this phone.")
            return false
        }
        if (channel == null) {
            channel = runCatching {
                p2p.initialize(context, Looper.getMainLooper()) {
                    Log.w(TAG, "Wi-Fi P2P channel disconnected")
                }
            }.onFailure {
                Log.w(TAG, "Wi-Fi P2P initialize failed", it)
            }.getOrNull()
        }
        if (!receiverRegistered) {
            runCatching {
                val filter = IntentFilter().apply {
                    addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                    addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                    addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                    addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    context.registerReceiver(receiver, filter)
                }
                receiverRegistered = true
            }.onFailure {
                Log.w(TAG, "Wi-Fi P2P receiver registration failed", it)
            }
        }
        return channel != null
    }

    @SuppressLint("MissingPermission")
    fun discoverPeers(onResult: (Boolean, String?) -> Unit = { _, _ -> }) {
        val p2p = manager ?: return onResult(false, "Wi-Fi Direct unavailable")
        val ch = channel ?: return onResult(false, "Wi-Fi Direct not initialized")
        try {
            p2p.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = onResult(true, null)
                override fun onFailure(reason: Int) = onResult(false, p2pErrorMessage(reason))
            })
        } catch (t: Throwable) {
            onResult(false, t.message ?: "Wi-Fi Direct discovery failed")
        }
    }

    @SuppressLint("MissingPermission")
    fun stopPeerDiscovery() {
        val ch = channel ?: return
        runCatching { manager?.stopPeerDiscovery(ch, null) }
    }

    @SuppressLint("MissingPermission")
    fun createGroup(onResult: (Boolean, String?) -> Unit) {
        val p2p = manager ?: return onResult(false, "Wi-Fi Direct unavailable")
        val ch = channel ?: return onResult(false, "Wi-Fi Direct not initialized")
        try {
            p2p.createGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    requestCurrentGroupInfo()
                    onResult(true, null)
                }

                override fun onFailure(reason: Int) {
                    onResult(false, p2pErrorMessage(reason))
                }
            })
        } catch (t: Throwable) {
            onResult(false, t.message ?: "Unable to create Wi-Fi Direct group")
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToPeer(deviceAddress: String, onResult: (Boolean, String?) -> Unit) {
        val p2p = manager ?: return onResult(false, "Wi-Fi Direct unavailable")
        val ch = channel ?: return onResult(false, "Wi-Fi Direct not initialized")
        val config = WifiP2pConfig().apply {
            this.deviceAddress = deviceAddress
            wps.setup = WpsInfo.PBC
            groupOwnerIntent = 0 // Member prefers remote Host to stay Group Owner
        }
        try {
            p2p.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = onResult(true, null)
                override fun onFailure(reason: Int) = onResult(false, p2pErrorMessage(reason))
            })
        } catch (t: Throwable) {
            onResult(false, t.message ?: "Unable to connect via Wi-Fi Direct")
        }
    }

    @SuppressLint("MissingPermission")
    fun removeGroup(onResult: (Boolean) -> Unit = {}) {
        val ch = channel ?: return onResult(false)
        try {
            manager?.removeGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _connectionInfo.value = null
                    onResult(true)
                }

                override fun onFailure(reason: Int) = onResult(false)
            })
        } catch (_: Throwable) {
            onResult(false)
        }
    }

    @SuppressLint("MissingPermission")
    fun requestCurrentGroupInfo() {
        val ch = channel ?: return
        runCatching {
            manager?.requestConnectionInfo(ch) { info ->
                _connectionInfo.value = info
                onConnectionInfoAvailable(info)
            }
            manager?.requestGroupInfo(ch) { group ->
                onGroupInfoAvailable(group)
            }
        }
    }

    fun release() {
        stopPeerDiscovery()
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(receiver) }
            receiverRegistered = false
        }
    }

    private fun p2pErrorMessage(reason: Int): String = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct is not supported on this device."
        WifiP2pManager.BUSY -> "Wi-Fi Direct is busy. Wait a moment and try again."
        WifiP2pManager.ERROR -> "Wi-Fi Direct internal error. Check that Wi-Fi is turned on."
        else -> "Wi-Fi Direct error ($reason)."
    }

    companion object {
        private const val TAG = "OfflineTalkWifiP2p"
    }
}
