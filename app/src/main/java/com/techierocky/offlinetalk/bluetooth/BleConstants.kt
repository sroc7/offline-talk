package com.techierocky.offlinetalk.bluetooth

import java.util.UUID

/**
 * Dedicated UUIDs for OFFLINE TALK Bluetooth LE discovery, GATT room info exchange,
 * and Bluetooth Classic RFCOMM fallback voice transport.
 */
object BleConstants {
    // 128-bit BLE service UUID advertised by active room hosts
    val SERVICE_UUID: UUID = UUID.fromString("8e7c5d20-9b4f-4a12-a1b2-0ff1e7a10001")

    // Read-only GATT characteristic serving full JSON room metadata
    val ROOM_INFO_CHAR_UUID: UUID = UUID.fromString("8e7c5d20-9b4f-4a12-a1b2-0ff1e7a10002")

    // Bluetooth Classic RFCOMM SPP-style fallback service UUID
    val RFCOMM_SERVICE_UUID: UUID = UUID.fromString("8e7c5d20-9b4f-4a12-a1b2-0ff1e7a1c001")
    const val RFCOMM_SERVICE_NAME = "OfflineTalkVoiceFallback"

    // Practical fallback group limit (host + up to 3 RFCOMM clients)
    const val MAX_BT_FALLBACK_PARTICIPANTS = 4
    const val MAX_BT_FALLBACK_CLIENTS = 3

    // Discovery freshness window
    const val ROOM_STALE_TIMEOUT_MS = 18_000L
    const val GATT_CONNECT_TIMEOUT_MS = 6_000L
}
