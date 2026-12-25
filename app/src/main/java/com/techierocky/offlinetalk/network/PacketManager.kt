package com.techierocky.offlinetalk.network

import com.techierocky.offlinetalk.security.EncryptionManager
import java.nio.ByteBuffer

/**
 * Binary wire framing for encrypted Opus voice packets over UDP or RFCOMM fallback.
 *
 * Format (30-byte header + ciphertext + 16-byte GCM tag):
 * [1B version=1][1B flags][4B senderTag][4B sequence][8B timestampMs][12B nonce][N bytes ciphertext+tag]
 *
 * The first 18 bytes [version..timestampMs] are authenticated as AES-GCM AAD so attackers
 * cannot tamper with sender identity, sequence numbers, or timestamps.
 */
data class EncryptedVoicePacket(
    val version: Byte = PROTOCOL_VERSION,
    val flags: Byte = 0,
    val senderTag: Int,
    val sequence: Int,
    val timestampMs: Long,
    val nonce: ByteArray,
    val ciphertext: ByteArray
) {
    fun headerAad(): ByteArray = PacketManager.buildAad(version, flags, senderTag, sequence, timestampMs)

    fun toBytes(): ByteArray {
        val total = HEADER_SIZE + ciphertext.size
        return ByteBuffer.allocate(total)
            .put(version)
            .put(flags)
            .putInt(senderTag)
            .putInt(sequence)
            .putLong(timestampMs)
            .put(nonce)
            .put(ciphertext)
            .array()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedVoicePacket) return false
        return version == other.version &&
            flags == other.flags &&
            senderTag == other.senderTag &&
            sequence == other.sequence &&
            timestampMs == other.timestampMs &&
            nonce.contentEquals(other.nonce) &&
            ciphertext.contentEquals(other.ciphertext)
    }

    override fun hashCode(): Int {
        var result = version.toInt()
        result = 31 * result + flags
        result = 31 * result + senderTag
        result = 31 * result + sequence
        result = 31 * result + timestampMs.hashCode()
        result = 31 * result + nonce.contentHashCode()
        result = 31 * result + ciphertext.contentHashCode()
        return result
    }

    companion object {
        const val PROTOCOL_VERSION: Byte = 1
        const val AAD_SIZE = 18
        const val HEADER_SIZE = AAD_SIZE + EncryptionManager.NONCE_BYTES // 30 bytes
        const val MAX_PACKET_SIZE = 1400
    }
}

object PacketManager {
    const val FLAG_WIFI_DIRECT: Byte = 0x01
    const val FLAG_BT_FALLBACK: Byte = 0x02

    fun buildAad(version: Byte, flags: Byte, senderTag: Int, sequence: Int, timestampMs: Long): ByteArray =
        ByteBuffer.allocate(EncryptedVoicePacket.AAD_SIZE)
            .put(version)
            .put(flags)
            .putInt(senderTag)
            .putInt(sequence)
            .putLong(timestampMs)
            .array()

    fun parse(data: ByteArray, length: Int = data.size): EncryptedVoicePacket? {
        if (length < EncryptedVoicePacket.HEADER_SIZE + EncryptionManager.GCM_TAG_BYTES) return null
        if (length > EncryptedVoicePacket.MAX_PACKET_SIZE) return null

        val buffer = ByteBuffer.wrap(data, 0, length)
        val version = buffer.get()
        if (version != EncryptedVoicePacket.PROTOCOL_VERSION) return null

        val flags = buffer.get()
        val senderTag = buffer.int
        val sequence = buffer.int
        val timestampMs = buffer.long

        val nonce = ByteArray(EncryptionManager.NONCE_BYTES)
        buffer.get(nonce)

        val cipherLen = length - EncryptedVoicePacket.HEADER_SIZE
        if (cipherLen < EncryptionManager.GCM_TAG_BYTES) return null
        val ciphertext = ByteArray(cipherLen)
        buffer.get(ciphertext)

        return EncryptedVoicePacket(
            version = version,
            flags = flags,
            senderTag = senderTag,
            sequence = sequence,
            timestampMs = timestampMs,
            nonce = nonce,
            ciphertext = ciphertext
        )
    }
}

object NetworkPorts {
    const val TCP_CONTROL_PORT = 45678
    const val UDP_AUDIO_PORT = 45679
    const val HEARTBEAT_INTERVAL_MS = 3_000L
    const val HEARTBEAT_TIMEOUT_MS = 10_000L
    const val CONNECT_TIMEOUT_MS = 7_000
    const val MAX_CONTROL_FRAME_BYTES = 64 * 1024
}
