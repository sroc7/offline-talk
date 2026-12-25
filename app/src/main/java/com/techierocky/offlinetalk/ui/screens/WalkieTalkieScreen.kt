package com.techierocky.offlinetalk.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techierocky.offlinetalk.data.model.ActiveRoomState
import com.techierocky.offlinetalk.data.model.FloorState
import com.techierocky.offlinetalk.data.model.TransportType
import com.techierocky.offlinetalk.data.model.WirelessHardwareStatus
import com.techierocky.offlinetalk.ui.components.BatteryBadge
import com.techierocky.offlinetalk.ui.components.PushToTalkButton
import com.techierocky.offlinetalk.ui.components.SignalBars
import com.techierocky.offlinetalk.ui.components.StatusDot
import com.techierocky.offlinetalk.ui.theme.RadioColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalkieTalkieScreen(
    roomState: ActiveRoomState,
    hardwareStatus: WirelessHardwareStatus,
    onPttDown: () -> Unit,
    onPttUp: () -> Unit,
    onPttCancel: () -> Unit,
    onOpenParticipants: () -> Unit,
    onLeaveRoom: () -> Unit
) {
    var confirmLeave by remember { mutableStateOf(false) }

    val signalLevel = when {
        !roomState.isConnected -> 0
        roomState.isHost -> 4
        roomState.rssi >= -55 -> 4
        roomState.rssi >= -68 -> 3
        roomState.rssi >= -80 -> 2
        else -> 1
    }

    val bannerColor = when (roomState.floorState) {
        FloorState.TRANSMITTING -> RadioColors.CrimsonTransmit
        FloorState.RECEIVING -> RadioColors.EmeraldLive
        FloorState.CHANNEL_BUSY -> RadioColors.AmberWait
        FloorState.REQUESTING -> RadioColors.BlueAccent
        FloorState.IDLE -> RadioColors.CyanAccent
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = roomState.roomName.ifBlank { "Offline Room" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${roomState.channelName} • ${roomState.roomId}",
                                style = MaterialTheme.typography.labelMedium,
                                color = RadioColors.CyanAccent
                            )
                            if (roomState.isHost && roomState.roomPin.isNotBlank()) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(Icons.Rounded.Lock, contentDescription = null, tint = RadioColors.CyanAccent, modifier = Modifier.size(12.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "PIN: ${roomState.roomPin}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onOpenParticipants) {
                        Icon(Icons.Rounded.Group, contentDescription = "Participants")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.background,
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top telemetry strip
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (roomState.transport == TransportType.BLUETOOTH_CLASSIC) {
                                    Icons.Rounded.Bluetooth
                                } else Icons.Rounded.WifiTethering,
                                contentDescription = null,
                                tint = if (roomState.isConnected) RadioColors.CyanAccent else RadioColors.AmberWait,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = roomState.transport.displayName,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable(onClick = onOpenParticipants)
                        ) {
                            Icon(Icons.Rounded.Group, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "${roomState.connectedCount}/${roomState.maxParticipants}",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SignalBars(level = signalLevel)
                            Spacer(modifier = Modifier.width(10.dp))
                            BatteryBadge(
                                percent = hardwareStatus.batteryPercent,
                                isCharging = hardwareStatus.isCharging,
                                isLow = hardwareStatus.isLowBattery
                            )
                        }
                    }
                }

                // Fallback or low battery warning banner
                roomState.transportWarning?.let { warning ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = RadioColors.AmberWait.copy(alpha = 0.14f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, RadioColors.AmberWait.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = RadioColors.AmberWait, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(warning, style = MaterialTheme.typography.bodyMedium, color = RadioColors.AmberWait)
                        }
                    }
                }

                // Speaker status readout
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = bannerColor.copy(alpha = 0.13f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, bannerColor.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(color = bannerColor, size = 10.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when (roomState.floorState) {
                                    FloorState.TRANSMITTING -> "YOU ARE SPEAKING"
                                    FloorState.CHANNEL_BUSY -> "WAITING FOR CHANNEL"
                                    FloorState.RECEIVING -> "INCOMING TRANSMISSION"
                                    FloorState.REQUESTING -> "REQUESTING CHANNEL"
                                    FloorState.IDLE -> if (roomState.isConnected) "CHANNEL CLEAR" else roomState.connectionState.name
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = bannerColor,
                                letterSpacing = 1.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.RecordVoiceOver,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when {
                                    !roomState.activeSpeakerName.isNullOrBlank() -> "Speaker: ${roomState.activeSpeakerName}"
                                    roomState.isConnected -> "No one speaking • AES-256 encrypted"
                                    else -> roomState.statusMessage
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            // Hero circular Push-to-Talk Button
            PushToTalkButton(
                floorState = roomState.floorState,
                micLevel = roomState.audioStats.micLevel,
                enabled = roomState.isConnected && hardwareStatus.hasMicPermission && !hardwareStatus.isInPhoneCall,
                onDown = onPttDown,
                onUp = onPttUp,
                onCancel = onPttCancel
            )

            // Bottom mic / telemetry / Leave Room bar
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (hardwareStatus.hasMicPermission && !hardwareStatus.isInPhoneCall) {
                                Icons.Rounded.Mic
                            } else Icons.Rounded.MicOff,
                            contentDescription = null,
                            tint = if (roomState.floorState == FloorState.TRANSMITTING) {
                                RadioColors.CrimsonTransmit
                            } else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (roomState.floorState == FloorState.TRANSMITTING) "Mic Live"
                            else if (hardwareStatus.isInPhoneCall) "Call Active"
                            else "Mic Ready",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    Text(
                        text = "Opus • Jitter ${roomState.audioStats.jitterMs}ms",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "TX ${roomState.audioStats.packetsSent} / RX ${roomState.audioStats.packetsReceived}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedButton(
                    onClick = { confirmLeave = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RadioColors.CrimsonTransmit)
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ExitToApp, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (roomState.isHost) "Close Room" else "Leave Room", fontWeight = FontWeight.SemiBold)
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(if (roomState.isHost) "Close Room?" else "Leave Room?") },
            text = {
                Text(
                    if (roomState.isHost) {
                        "Closing the room disconnects all connected participants immediately."
                    } else {
                        "You will disconnect from ${roomState.roomName}."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmLeave = false
                        onLeaveRoom()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = RadioColors.CrimsonTransmit)
                ) {
                    Text(if (roomState.isHost) "Close" else "Leave")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) { Text("Cancel") }
            }
        )
    }
}
