package com.techierocky.offlinetalk.network

import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Host-side floor-control state machine and group voice packet router.
 *
 * Guarantees:
 * - Only ONE participant holds the speaking token at a time (prevents collisions/feedback).
 * - Host relays voice packets to every connected peer EXCEPT the original sender.
 * - Drops packets from devices that do not currently hold the floor token.
 * - Enforces a maximum talk-burst duration and idle-speaker auto-release.
 */
class GroupAudioRouter(
    private val maxContinuousTalkMs: Long = 60_000L,
    private val idleReleaseMs: Long = 2_500L
) {
    data class RouteTarget(
        val deviceId: String,
        val senderTag: Int,
        val address: InetAddress? = null,
        val udpPort: Int = 0
    )

    data class FloorHolder(
        val deviceId: String,
        val deviceName: String,
        val grantedAtMs: Long,
        @Volatile var lastAudioAtMs: Long
    )

    private val targets = ConcurrentHashMap<String, RouteTarget>()

    @Volatile
    var activeFloor: FloorHolder? = null
        private set

    fun registerTarget(target: RouteTarget) {
        targets[target.deviceId] = target
    }

    fun updateUdpEndpoint(deviceId: String, address: InetAddress, port: Int) {
        targets.computeIfPresent(deviceId) { _, existing ->
            existing.copy(address = address, udpPort = port)
        }
    }

    fun removeTarget(deviceId: String): Boolean {
        targets.remove(deviceId)
        val current = activeFloor
        if (current?.deviceId == deviceId) {
            activeFloor = null
            return true // Signal floor was freed
        }
        return false
    }

    fun getTargetByTag(senderTag: Int): RouteTarget? =
        targets.values.firstOrNull { it.senderTag == senderTag }

    @Synchronized
    fun requestFloor(deviceId: String, deviceName: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val current = activeFloor
        if (current == null) {
            activeFloor = FloorHolder(deviceId, deviceName, nowMs, nowMs)
            return true
        }
        if (current.deviceId == deviceId) {
            current.lastAudioAtMs = nowMs
            return true
        }
        // Reclaim stale/expired floor token safely
        val exceededMax = nowMs - current.grantedAtMs > maxContinuousTalkMs
        val exceededIdle = nowMs - current.lastAudioAtMs > idleReleaseMs
        return if (exceededMax || exceededIdle) {
            activeFloor = FloorHolder(deviceId, deviceName, nowMs, nowMs)
            true
        } else {
            false
        }
    }

    @Synchronized
    fun releaseFloor(deviceId: String): Boolean {
        if (activeFloor?.deviceId == deviceId) {
            activeFloor = null
            return true
        }
        return false
    }

    @Synchronized
    fun forceClearFloor() {
        activeFloor = null
    }

    @Synchronized
    fun checkFloorExpiry(nowMs: Long = System.currentTimeMillis()): FloorHolder? {
        val current = activeFloor ?: return null
        if (nowMs - current.grantedAtMs > maxContinuousTalkMs || nowMs - current.lastAudioAtMs > idleReleaseMs) {
            activeFloor = null
            return current
        }
        return null
    }

    /**
     * Returns all connected targets EXCEPT [senderDeviceId] if that sender currently
     * holds the active speaking token (anti-hijack enforcement).
     */
    @Synchronized
    fun resolveForwardTargets(senderDeviceId: String, nowMs: Long = System.currentTimeMillis()): List<RouteTarget> {
        val current = activeFloor ?: return emptyList()
        if (current.deviceId != senderDeviceId) return emptyList()
        if (nowMs - current.grantedAtMs > maxContinuousTalkMs) {
            activeFloor = null
            return emptyList()
        }
        current.lastAudioAtMs = nowMs
        return targets.values.filter { it.deviceId != senderDeviceId }
    }

    fun getAllTargets(): List<RouteTarget> = targets.values.toList()

    fun clear() {
        targets.clear()
        activeFloor = null
    }
}
