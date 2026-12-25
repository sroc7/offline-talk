package com.techierocky.offlinetalk.wifi

import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import com.techierocky.offlinetalk.utils.NetworkUtils
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Coordinates higher-level Wi-Fi Direct group creation, joining, Group Owner IP resolution,
 * and group teardown with bounded timeouts.
 */
class WifiGroupManager(
    context: android.content.Context,
    private val onStatusMessage: (String) -> Unit
) {
    private var groupReadyDeferred: CompletableDeferred<String>? = null
    private var memberConnectedDeferred: CompletableDeferred<String>? = null

    private val _groupOwnerIp = MutableStateFlow("")
    val groupOwnerIp: StateFlow<String> = _groupOwnerIp.asStateFlow()

    private val _isGroupOwner = MutableStateFlow(false)
    val isGroupOwner: StateFlow<Boolean> = _isGroupOwner.asStateFlow()

    private val _localDeviceAddress = MutableStateFlow("")
    val localDeviceAddress: StateFlow<String> = _localDeviceAddress.asStateFlow()

    val directManager = WifiDirectManager(
        context = context,
        onConnectionInfoAvailable = { info -> handleConnectionInfo(info) },
        onGroupInfoAvailable = { group -> handleGroupInfo(group) },
        onStatusMessage = onStatusMessage
    )

    val discoveredPeers: StateFlow<List<WifiP2pDevice>> get() = directManager.peers
    val isP2pEnabled: StateFlow<Boolean> get() = directManager.isP2pEnabled

    fun start(): Boolean {
        val ok = directManager.initialize()
        if (ok) {
            directManager.thisDevice.value?.deviceAddress?.let {
                if (it.isNotBlank() && it != "02:00:00:00:00:00") {
                    _localDeviceAddress.value = it
                }
            }
        }
        return ok
    }

    fun startDiscovery(onResult: (Boolean, String?) -> Unit = { _, _ -> }) {
        directManager.discoverPeers(onResult)
    }

    /**
     * Creates a Wi-Fi Direct group and waits up to [timeoutMs] for the Group Owner IP.
     */
    suspend fun createHostGroup(timeoutMs: Long = 10_000L): Result<String> {
        val deferred = CompletableDeferred<String>()
        groupReadyDeferred = deferred

        val initiated = CompletableDeferred<Pair<Boolean, String?>>()
        directManager.createGroup { ok, err ->
            initiated.complete(ok to err)
        }
        val (ok, err) = initiated.await()
        if (!ok) {
            groupReadyDeferred = null
            return Result.failure(IllegalStateException(err ?: "Failed to create Wi-Fi Direct group"))
        }

        val ip = withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: NetworkUtils.getLocalP2pIpAddress().ifBlank { "192.168.49.1" }
        groupReadyDeferred = null
        _isGroupOwner.value = true
        _groupOwnerIp.value = ip
        return Result.success(ip)
    }

    /**
     * Joins a host's Wi-Fi Direct group and waits for the real Group Owner IP address.
     */
    suspend fun joinHostGroup(hostDeviceAddress: String, timeoutMs: Long = 14_000L): Result<String> {
        if (hostDeviceAddress.isBlank()) {
            return Result.failure(IllegalArgumentException("Host Wi-Fi Direct address is missing."))
        }
        val deferred = CompletableDeferred<String>()
        memberConnectedDeferred = deferred

        val initiated = CompletableDeferred<Pair<Boolean, String?>>()
        directManager.connectToPeer(hostDeviceAddress) { ok, err ->
            initiated.complete(ok to err)
        }
        val (ok, err) = initiated.await()
        if (!ok) {
            memberConnectedDeferred = null
            return Result.failure(IllegalStateException(err ?: "Could not connect to host"))
        }

        val goIp = withTimeoutOrNull(timeoutMs) { deferred.await() }
        memberConnectedDeferred = null
        return if (!goIp.isNullOrBlank()) {
            _groupOwnerIp.value = goIp
            Result.success(goIp)
        } else {
            Result.failure(IllegalStateException("Timed out waiting for Wi-Fi Direct group connection."))
        }
    }

    fun leaveGroup() {
        groupReadyDeferred?.cancel()
        memberConnectedDeferred?.cancel()
        groupReadyDeferred = null
        memberConnectedDeferred = null
        directManager.removeGroup()
        _groupOwnerIp.value = ""
        _isGroupOwner.value = false
    }

    fun release() {
        leaveGroup()
        directManager.release()
    }

    private fun handleConnectionInfo(info: WifiP2pInfo) {
        directManager.thisDevice.value?.deviceAddress?.let {
            if (it.isNotBlank() && it != "02:00:00:00:00:00") {
                _localDeviceAddress.value = it
            }
        }
        if (info.groupFormed) {
            val goAddress = info.groupOwnerAddress?.hostAddress.orEmpty()
            _isGroupOwner.value = info.isGroupOwner
            if (goAddress.isNotBlank()) {
                _groupOwnerIp.value = goAddress
                if (info.isGroupOwner) {
                    groupReadyDeferred?.complete(goAddress)
                } else {
                    memberConnectedDeferred?.complete(goAddress)
                }
            }
        }
    }

    private fun handleGroupInfo(group: WifiP2pGroup?) {
        if (group == null) return
        if (group.isGroupOwner && group.owner != null) {
            val addr = group.owner.deviceAddress.orEmpty()
            if (addr.isNotBlank() && addr != "02:00:00:00:00:00") {
                _localDeviceAddress.value = addr
            }
            val ip = NetworkUtils.getLocalP2pIpAddress().ifBlank { "192.168.49.1" }
            _groupOwnerIp.value = ip
            groupReadyDeferred?.complete(ip)
        }
    }
}
