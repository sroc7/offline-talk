package com.techierocky.offlinetalk.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.techierocky.offlinetalk.data.model.ActiveRoomState
import com.techierocky.offlinetalk.data.model.ConnectionState
import com.techierocky.offlinetalk.data.model.DiscoveredRoom
import com.techierocky.offlinetalk.data.model.TransportType
import com.techierocky.offlinetalk.ui.components.SectionCard
import com.techierocky.offlinetalk.ui.components.SignalBars
import com.techierocky.offlinetalk.ui.theme.RadioColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NearbyRoomsScreen(
    rooms: List<DiscoveredRoom>,
    isScanning: Boolean,
    roomState: ActiveRoomState,
    onBack: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onJoinRoom: (DiscoveredRoom, String) -> Unit
) {
    var selectedRoom by remember { mutableStateOf<DiscoveredRoom?>(null) }
    var pinInput by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onStartDiscovery()
        onDispose { onStopDiscovery() }
    }

    val isJoining = roomState.connectionState == ConnectionState.JOINING ||
        roomState.connectionState == ConnectionState.AUTHENTICATING

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Nearby Rooms") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onStartDiscovery) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh discovery")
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
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Scanning banner
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isScanning || isJoining) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = RadioColors.CyanAccent
                        )
                    } else {
                        Icon(Icons.Rounded.Radar, contentDescription = null, tint = RadioColors.CyanAccent, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isJoining) roomState.statusMessage
                        else if (isScanning) "Scanning BLE & Wi-Fi Direct for OFFLINE TALK rooms..."
                        else "Discovery paused. Tap refresh to scan again.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (rooms.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Radar,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(56.dp)
                        )
                        Text("No rooms discovered yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Ask a nearby host to tap Create Room on their phone.\nMake sure Bluetooth and Wi-Fi are turned on.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(onClick = onStartDiscovery) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Scan Again")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(rooms, key = { "${it.roomId}-${it.hostId}" }) { room ->
                        SectionCard {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                room.roomName,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                            if (room.pinRequired) {
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Icon(
                                                    Icons.Rounded.Lock,
                                                    contentDescription = "PIN protected",
                                                    tint = RadioColors.CyanAccent,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            "Host: ${room.hostName}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    SignalBars(level = room.signalLevel)
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            "${room.memberCount}/${room.maxMembers} members • ${room.rssi} dBm",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = if (room.transport == TransportType.BLUETOOTH_CLASSIC) {
                                                "Bluetooth Fallback (Limited capacity)"
                                            } else {
                                                "Wi-Fi Direct"
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (room.transport == TransportType.BLUETOOTH_CLASSIC) {
                                                RadioColors.AmberWait
                                            } else {
                                                RadioColors.CyanAccent
                                            }
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            if (room.pinRequired) {
                                                pinInput = ""
                                                selectedRoom = room
                                            } else {
                                                onJoinRoom(room, "")
                                            }
                                        },
                                        enabled = !isJoining && room.memberCount < room.maxMembers
                                    ) {
                                        Text(if (room.memberCount >= room.maxMembers) "Full" else "Join")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedRoom?.let { target ->
        AlertDialog(
            onDismissRequest = { selectedRoom = null },
            title = { Text("Join ${target.roomName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Enter the Room PIN shared by ${target.hostName}.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { input -> pinInput = input.filter { it.isDigit() }.take(8) },
                        label = { Text("Room PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val pin = pinInput
                        selectedRoom = null
                        onJoinRoom(target, pin)
                    },
                    enabled = pinInput.length >= 4
                ) {
                    Text("Connect")
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedRoom = null }) { Text("Cancel") }
            }
        )
    }
}
