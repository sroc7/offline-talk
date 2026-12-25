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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.techierocky.offlinetalk.data.model.ActiveRoomState
import com.techierocky.offlinetalk.data.model.RecentRoom
import com.techierocky.offlinetalk.data.model.WirelessHardwareStatus
import com.techierocky.offlinetalk.ui.components.BatteryBadge
import com.techierocky.offlinetalk.ui.components.OfflineBadge
import com.techierocky.offlinetalk.ui.components.SectionCard
import com.techierocky.offlinetalk.ui.components.StatusDot
import com.techierocky.offlinetalk.ui.theme.RadioColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    deviceName: String,
    hardwareStatus: WirelessHardwareStatus,
    activeRoom: ActiveRoomState,
    recentRooms: List<RecentRoom>,
    onCreateRoom: () -> Unit,
    onJoinNearby: () -> Unit,
    onScanDevices: () -> Unit,
    onOpenActiveRoom: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onRequestPermissions: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(listOf(RadioColors.CyanAccent, RadioColors.BlueAccent))
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Radio, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("OFFLINE TALK", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold)
                            Text(
                                text = deviceName.ifBlank { "Android Radio" },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    BatteryBadge(
                        percent = hardwareStatus.batteryPercent,
                        isCharging = hardwareStatus.isCharging,
                        isLow = hardwareStatus.isLowBattery,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Settings")
                    }
                    IconButton(onClick = onOpenAbout) {
                        Icon(Icons.Rounded.Info, contentDescription = "About")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Spacer(modifier = Modifier.height(2.dp))
                OfflineBadge()
            }

            if (activeRoom.isConnected) {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenActiveRoom),
                        shape = RoundedCornerShape(20.dp),
                        color = RadioColors.EmeraldLive.copy(alpha = 0.14f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, RadioColors.EmeraldLive.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusDot(RadioColors.EmeraldLive, size = 12.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Active Room: ${activeRoom.roomName}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${activeRoom.connectedCount} connected • ${activeRoom.transport.displayName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = RadioColors.EmeraldLive
                                )
                            }
                            Text(
                                text = "OPEN",
                                style = MaterialTheme.typography.labelLarge,
                                color = RadioColors.EmeraldLive
                            )
                        }
                    }
                }
            }

            if (!hardwareStatus.hasRequiredPermissions) {
                item {
                    SectionCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Permissions Required",
                                style = MaterialTheme.typography.titleMedium,
                                color = RadioColors.AmberWait
                            )
                            Text(
                                "OFFLINE TALK needs Microphone and Nearby Devices permissions to discover nearby phones and transmit encrypted voice without internet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = onRequestPermissions,
                                colors = ButtonDefaults.buttonColors(containerColor = RadioColors.AmberWait, contentColor = Color.Black)
                            ) {
                                Text("Grant Permissions")
                            }
                        }
                    }
                }
            }

            // Wireless hardware status strip
            item {
                SectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Wireless Status", style = MaterialTheme.typography.titleMedium)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            HardwareChip(
                                icon = Icons.Rounded.WifiTethering,
                                label = "Wi-Fi Direct",
                                status = when {
                                    !hardwareStatus.wifiDirectSupported -> "Unsupported"
                                    hardwareStatus.wifiEnabled -> "Ready"
                                    else -> "Wi-Fi Off"
                                },
                                active = hardwareStatus.wifiDirectSupported && hardwareStatus.wifiEnabled,
                                modifier = Modifier.weight(1f)
                            )
                            HardwareChip(
                                icon = Icons.Rounded.Bluetooth,
                                label = "Bluetooth LE",
                                status = when {
                                    !hardwareStatus.bluetoothSupported -> "Unsupported"
                                    hardwareStatus.bluetoothEnabled -> "Ready"
                                    else -> "BT Off"
                                },
                                active = hardwareStatus.bluetoothSupported && hardwareStatus.bluetoothEnabled,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Primary actions
            item {
                Button(
                    onClick = onCreateRoom,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(Icons.Rounded.AddCircleOutline, contentDescription = null)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Create New Room", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onJoinNearby,
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Rounded.Radio, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Join Room")
                    }
                    OutlinedButton(
                        onClick = onScanDevices,
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scan Devices")
                    }
                }
            }

            // Recent connections
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Recent Connections", style = MaterialTheme.typography.titleMedium)
                }
            }

            if (recentRooms.isEmpty()) {
                item {
                    SectionCard {
                        Text(
                            text = "No recent offline sessions yet. Create a room or scan nearby phones to get started.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(recentRooms, key = { it.roomId }) { recent ->
                    val dateLabel = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
                        .format(Date(recent.lastConnectedMs))
                    SectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(recent.roomName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Host: ${recent.hostName} • ${recent.lastTransport.displayName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = dateLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun HardwareChip(
    icon: ImageVector,
    label: String,
    status: String,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    val accent = if (active) RadioColors.CyanAccent else RadioColors.AmberWait
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(status, style = MaterialTheme.typography.labelLarge, color = accent)
            }
        }
    }
}
