package com.techierocky.offlinetalk.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * JSON control-plane messages exchanged over the authenticated local TCP socket
 * (Wi-Fi Direct mode) or multiplexed RFCOMM stream (Bluetooth Classic fallback).
 *
 * Plaintext room PINs are NEVER placed in any message.
 */
@Serializable
sealed class ControlMessage {

    @Serializable
    @SerialName("handshake_init")
    data class HandshakeInit(
        val protocolVersion: Int = 1,
        val deviceId: String,
        val deviceName: String,
        val ecdhPublicKeyB64: String,
        val clientNonceB64: String,
        val udpPort: Int
    ) : ControlMessage()

    @Serializable
    @SerialName("handshake_challenge")
    data class HandshakeChallenge(
        val protocolVersion: Int = 1,
        val roomId: String,
        val roomName: String,
        val hostId: String,
        val hostName: String,
        val ecdhPublicKeyB64: String,
        val hostNonceB64: String,
        val transport: TransportType
    ) : ControlMessage()

    @Serializable
    @SerialName("handshake_proof")
    data class HandshakeProof(
        val deviceId: String,
        val deviceName: String,
        val proofHmacB64: String,
        val udpPort: Int
    ) : ControlMessage()

    @Serializable
    @SerialName("join_accept")
    data class JoinAccept(
        val roomId: String,
        val roomName: String,
        val hostId: String,
        val hostName: String,
        val maxParticipants: Int,
        val transport: TransportType,
        val groupKeyB64: String,
        val assignedSenderTag: Int,
        val hostProofHmacB64: String,
        val hostUdpPort: Int,
        val participants: List<Participant>
    ) : ControlMessage()

    @Serializable
    @SerialName("join_reject")
    data class JoinReject(
        val reason: String
    ) : ControlMessage()

    @Serializable
    @SerialName("member_list")
    data class MemberList(
        val participants: List<Participant>,
        val senderTags: Map<Int, String>
    ) : ControlMessage()

    @Serializable
    @SerialName("floor_request")
    data class FloorRequest(
        val deviceId: String,
        val timestampMs: Long
    ) : ControlMessage()

    @Serializable
    @SerialName("floor_grant")
    data class FloorGrant(
        val speakerId: String,
        val speakerName: String,
        val grantedAtMs: Long,
        val maxDurationMs: Long = 60_000L
    ) : ControlMessage()

    @Serializable
    @SerialName("floor_deny")
    data class FloorDeny(
        val activeSpeakerId: String?,
        val activeSpeakerName: String?,
        val reason: String
    ) : ControlMessage()

    @Serializable
    @SerialName("floor_release")
    data class FloorRelease(
        val deviceId: String,
        val timestampMs: Long
    ) : ControlMessage()

    @Serializable
    @SerialName("floor_update")
    data class FloorUpdate(
        val activeSpeakerId: String?,
        val activeSpeakerName: String?
    ) : ControlMessage()

    @Serializable
    @SerialName("ping")
    data class Ping(
        val id: Long,
        val sentAtMs: Long
    ) : ControlMessage()

    @Serializable
    @SerialName("pong")
    data class Pong(
        val id: Long,
        val sentAtMs: Long
    ) : ControlMessage()

    @Serializable
    @SerialName("kick")
    data class Kick(
        val targetDeviceId: String,
        val reason: String = "Removed by room host"
    ) : ControlMessage()

    @Serializable
    @SerialName("leave")
    data class Leave(
        val deviceId: String
    ) : ControlMessage()

    @Serializable
    @SerialName("room_closing")
    data class RoomClosing(
        val reason: String = "Host ended the room"
    ) : ControlMessage()
}
