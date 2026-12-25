package com.techierocky.offlinetalk.security

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages active room encryption keys, sender tag assignments, replay protection windows,
 * and failed PIN attempt throttling. Zeroes all sensitive key material on clear().
 */
class SessionManager(val crypto: EncryptionManager = EncryptionManager()) {

    @Volatile
    var roomId: String = ""
        private set

    @Volatile
    var roomPin: String = ""
        private set

    @Volatile
    var localSenderTag: Int = 1
        private set

    @Volatile
    private var groupKey: ByteArray? = null

    private val nextSenderTag = AtomicInteger(2)
    private val senderTagToDeviceId = ConcurrentHashMap<Int, String>()
    private val deviceIdToSenderTag = ConcurrentHashMap<String, Int>()
    private val replayWindows = ConcurrentHashMap<Int, ReplayWindow>()
    private val pairwiseKeys = ConcurrentHashMap<String, ByteArray>()
    private val failedAttempts = ConcurrentHashMap<String, Pair<Int, Long>>() // deviceId -> (count, lastMs)

    fun startHostSession(roomId: String, roomPin: String, hostDeviceId: String) {
        clear()
        this.roomId = roomId
        this.roomPin = roomPin.trim()
        this.groupKey = crypto.generateGroupKey()
        this.localSenderTag = 1
        senderTagToDeviceId[1] = hostDeviceId
        deviceIdToSenderTag[hostDeviceId] = 1
        nextSenderTag.set(2)
    }

    fun startMemberSession(
        roomId: String,
        groupKey: ByteArray,
        assignedSenderTag: Int,
        localDeviceId: String,
        hostDeviceId: String
    ) {
        clear()
        this.roomId = roomId
        this.groupKey = groupKey.copyOf()
        this.localSenderTag = assignedSenderTag
        senderTagToDeviceId[1] = hostDeviceId
        deviceIdToSenderTag[hostDeviceId] = 1
        senderTagToDeviceId[assignedSenderTag] = localDeviceId
        deviceIdToSenderTag[localDeviceId] = assignedSenderTag
    }

    fun getGroupKeyCopy(): ByteArray? = groupKey?.copyOf()

    fun assignSenderTag(deviceId: String): Int {
        return deviceIdToSenderTag.getOrPut(deviceId) {
            val tag = nextSenderTag.getAndIncrement()
            senderTagToDeviceId[tag] = deviceId
            tag
        }
    }

    fun updateSenderTags(map: Map<Int, String>) {
        senderTagToDeviceId.clear()
        deviceIdToSenderTag.clear()
        map.forEach { (tag, devId) ->
            senderTagToDeviceId[tag] = devId
            deviceIdToSenderTag[devId] = tag
        }
    }

    fun getSenderTagsSnapshot(): Map<Int, String> = HashMap(senderTagToDeviceId)

    fun getDeviceIdForTag(tag: Int): String? = senderTagToDeviceId[tag]

    fun getTagForDeviceId(deviceId: String): Int? = deviceIdToSenderTag[deviceId]

    fun removeParticipant(deviceId: String) {
        val tag = deviceIdToSenderTag.remove(deviceId)
        if (tag != null) {
            senderTagToDeviceId.remove(tag)
            replayWindows.remove(tag)
        }
        crypto.zeroOut(pairwiseKeys.remove(deviceId))
    }

    fun storePairwiseKey(deviceId: String, key: ByteArray) {
        crypto.zeroOut(pairwiseKeys.put(deviceId, key.copyOf()))
    }

    fun getPairwiseKey(deviceId: String): ByteArray? = pairwiseKeys[deviceId]?.copyOf()

    fun checkAndMarkReplay(senderTag: Int, sequence: Int): Boolean {
        val window = replayWindows.getOrPut(senderTag) { ReplayWindow() }
        return window.checkAndMark(sequence)
    }

    fun resetReplayWindow(senderTag: Int) {
        replayWindows[senderTag]?.reset()
    }

    fun isPinRateLimited(clientKey: String): Boolean {
        val entry = failedAttempts[clientKey] ?: return false
        val (count, lastMs) = entry
        val elapsed = System.currentTimeMillis() - lastMs
        if (elapsed > LOCKOUT_MS) {
            failedAttempts.remove(clientKey)
            return false
        }
        return count >= MAX_FAILED_PIN_ATTEMPTS
    }

    fun recordPinFailure(clientKey: String) {
        val prev = failedAttempts[clientKey]
        val now = System.currentTimeMillis()
        val count = if (prev != null && now - prev.second <= LOCKOUT_MS) prev.first + 1 else 1
        failedAttempts[clientKey] = count to now
    }

    fun recordPinSuccess(clientKey: String) {
        failedAttempts.remove(clientKey)
    }

    fun encryptVoiceFrame(plaintextOpus: ByteArray, aad: ByteArray): Pair<ByteArray, ByteArray>? {
        val key = groupKey ?: return null
        return crypto.encrypt(key, plaintextOpus, aad)
    }

    fun decryptVoiceFrame(nonce: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray? {
        val key = groupKey ?: return null
        return runCatching { crypto.decrypt(key, nonce, ciphertext, aad) }.getOrNull()
    }

    fun clear() {
        crypto.zeroOut(groupKey)
        groupKey = null
        pairwiseKeys.values.forEach { crypto.zeroOut(it) }
        pairwiseKeys.clear()
        senderTagToDeviceId.clear()
        deviceIdToSenderTag.clear()
        replayWindows.clear()
        failedAttempts.clear()
        roomId = ""
        roomPin = ""
        localSenderTag = 1
    }

    companion object {
        const val MAX_FAILED_PIN_ATTEMPTS = 5
        const val LOCKOUT_MS = 30_000L
    }
}
