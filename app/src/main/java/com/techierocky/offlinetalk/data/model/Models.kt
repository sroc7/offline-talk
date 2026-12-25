package com.techierocky.offlinetalk.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class TransportType(val displayName: String, val maxMembers: Int) {
    NONE("Disconnected", 0),
    WIFI_DIRECT("Wi-Fi Direct", 8),
    BLUETOOTH_CLASSIC("Bluetooth Fallback", 4); // 1 host + up to 3 RFCOMM peers
}

@Serializable
enum class TransportPreference(val displayName: String, val description: String) {
    AUTO("Automatic (Recommended)", "Prefers Wi-Fi Direct and falls back to Bluetooth Classic when unavailable."),
    WIFI_DIRECT_ONLY("Wi-Fi Direct Only", "Highest quality and up to 8 participants. No fallback."),
    BLUETOOTH_FALLBACK("Bluetooth Classic", "Limited to 4 devices and lower audio bandwidth.")
}

@Serializable
enum class AudioQualityPreset(val displayName: String, val bitrateBps: Int, val complexity: Int) {
    LOW("Data Saver (16 kbps)", 16000, 4),
    BALANCED("Balanced Voice (20 kbps)", 20000, 5),
    HIGH("Clear Voice (24 kbps)", 24000, 6)
}

@Serializable
enum class ThemeMode(val displayName: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System Default")
}

enum class ConnectionState {
    IDLE,
    DISCOVERING,
    CREATING_ROOM,
    JOINING,
    AUTHENTICATING,
    CONNECTED,
    RECONNECTING,
    DISCONNECTED,
    ERROR
}

enum class FloorState {
    IDLE,
    REQUESTING,
    TRANSMITTING,
    RECEIVING,
    CHANNEL_BUSY
}

@Serializable
data class AppSettings(
    val deviceId: String = "",
    val deviceName: String = "",
    val preferredTransport: TransportPreference = TransportPreference.AUTO,
    val audioQuality: AudioQualityPreset = AudioQualityPreset.BALANCED,
    val soundEffectsEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val contactEmail: String = "",
    val defaultMaxParticipants: Int = 6
)

@Serializable
data class RecentRoom(
    val roomId: String,
    val roomName: String,
    val hostName: String,
    val lastTransport: TransportType,
    val lastConnectedMs: Long
)

@Serializable
data class DiscoveredRoom(
    val roomId: String,
    val roomName: String,
    val hostId: String,
    val hostName: String,
    val memberCount: Int,
    val maxMembers: Int,
    val pinRequired: Boolean,
    val rssi: Int,
    val transport: TransportType,
    val wifiDirectDeviceAddress: String = "",
    val btClassicAddress: String = "",
    val lastSeenMs: Long = System.currentTimeMillis()
) {
    val signalLevel: Int
        get() = when {
            rssi >= -55 -> 4
            rssi >= -68 -> 3
            rssi >= -80 -> 2
            rssi >= -92 -> 1
            else -> 0
        }
}

@Serializable
data class Participant(
    val id: String,
    val name: String,
    val isHost: Boolean = false,
    val isSpeaking: Boolean = false,
    val isSelf: Boolean = false,
    val transport: TransportType = TransportType.WIFI_DIRECT,
    val rttMs: Int = 0,
    val signalQuality: Int = 3, // 0..4 bars
    val isConnected: Boolean = true,
    val lastSeenMs: Long = System.currentTimeMillis()
)

data class WirelessHardwareStatus(
    val bluetoothSupported: Boolean = false,
    val bluetoothEnabled: Boolean = false,
    val bleAdvertisingSupported: Boolean = false,
    val wifiDirectSupported: Boolean = false,
    val wifiEnabled: Boolean = false,
    val hasRequiredPermissions: Boolean = false,
    val hasMicPermission: Boolean = false,
    val hasNearbyPermissions: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val micAvailable: Boolean = true,
    val isInPhoneCall: Boolean = false,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val isLowBattery: Boolean = false
)

data class AudioStats(
    val micLevel: Float = 0f,
    val packetsSent: Long = 0L,
    val packetsReceived: Long = 0L,
    val packetsLost: Long = 0L,
    val duplicatePacketsDropped: Long = 0L,
    val jitterMs: Int = 0
)

data class ActiveRoomState(
    val roomId: String = "",
    val roomName: String = "",
    val roomPin: String = "",
    val channelName: String = "CH 1",
    val isHost: Boolean = false,
    val maxParticipants: Int = 6,
    val hostName: String = "",
    val hostId: String = "",
    val transport: TransportType = TransportType.NONE,
    val connectionState: ConnectionState = ConnectionState.IDLE,
    val floorState: FloorState = FloorState.IDLE,
    val activeSpeakerId: String? = null,
    val activeSpeakerName: String? = null,
    val participants: List<Participant> = emptyList(),
    val statusMessage: String = "Ready",
    val transportWarning: String? = null,
    val audioStats: AudioStats = AudioStats(),
    val localIp: String = "",
    val groupOwnerIp: String = "",
    val rssi: Int = -50
) {
    val connectedCount: Int get() = participants.count { it.isConnected }
    val isConnected: Boolean get() = connectionState == ConnectionState.CONNECTED
    val isFallbackMode: Boolean get() = transport == TransportType.BLUETOOTH_CLASSIC
}

data class UserMessage(
    val id: Long = System.currentTimeMillis(),
    val text: String,
    val isError: Boolean = false
)
