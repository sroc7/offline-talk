package com.techierocky.offlinetalk.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techierocky.offlinetalk.data.model.ActiveRoomState
import com.techierocky.offlinetalk.data.model.ConnectionState
import com.techierocky.offlinetalk.data.model.TransportPreference
import com.techierocky.offlinetalk.ui.components.SectionCard
import com.techierocky.offlinetalk.ui.theme.RadioColors
import com.techierocky.offlinetalk.utils.NetworkUtils
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateRoomScreen(
    deviceName: String,
    preferredTransport: TransportPreference,
    roomState: ActiveRoomState,
    onBack: () -> Unit,
    onCreateRoom: (roomName: String, pin: String, maxParticipants: Int, channelName: String) -> Unit
) {
    var roomName by remember { mutableStateOf("${deviceName.ifBlank { "Field" }} Team") }
    var channelName by remember { mutableStateOf("CH 1") }
    var roomPin by remember { mutableStateOf(NetworkUtils.generateRoomPin(6)) }
    val maxCap = if (preferredTransport == TransportPreference.BLUETOOTH_FALLBACK) 4 else 8
    var maxParticipantsSlider by remember { mutableFloatStateOf(minOf(6, maxCap).toFloat()) }

    val isCreating = roomState.connectionState == ConnectionState.CREATING_ROOM

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Create Room") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Room Identity", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = roomName,
                        onValueChange = { roomName = it.take(28) },
                        label = { Text("Room Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = channelName,
                        onValueChange = { channelName = it.take(10).uppercase() },
                        label = { Text("Channel Label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = RadioColors.CyanAccent)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Security PIN (Encrypted ECDH Handshake)", style = MaterialTheme.typography.titleMedium)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = roomPin,
                            onValueChange = { input -> roomPin = input.filter { it.isDigit() }.take(8) },
                            label = { Text("Room PIN (4–8 digits)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = { roomPin = NetworkUtils.generateRoomPin(6) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Generate PIN")
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("New")
                        }
                    }
                    Text(
                        text = "Share this PIN with nearby teammates. It is never sent in plain text.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val count = maxParticipantsSlider.roundToInt().coerceIn(2, maxCap)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Maximum Participants", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "$count devices",
                            style = MaterialTheme.typography.titleMedium,
                            color = RadioColors.CyanAccent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Slider(
                        value = maxParticipantsSlider,
                        onValueChange = { maxParticipantsSlider = it },
                        valueRange = 2f..maxCap.toFloat(),
                        steps = (maxCap - 3).coerceAtLeast(0)
                    )
                    Text(
                        text = if (preferredTransport == TransportPreference.BLUETOOTH_FALLBACK) {
                            "Bluetooth Classic fallback supports up to 4 total devices (Host + 3 peers)."
                        } else {
                            "Wi-Fi Direct supports 4–8 devices smoothly depending on phone hardware. If fallback activates, max caps at 4."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.WifiTethering, contentDescription = null, tint = RadioColors.EmeraldLive)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Host Status", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (isCreating) roomState.statusMessage else "Your device will act as the local Group Owner and encrypted audio relay.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Button(
                onClick = {
                    onCreateRoom(
                        roomName,
                        roomPin,
                        maxParticipantsSlider.roundToInt().coerceIn(2, maxCap),
                        channelName.ifBlank { "CH 1" }
                    )
                },
                enabled = !isCreating && roomName.isNotBlank() && roomPin.length >= 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                shape = RoundedCornerShape(18.dp)
            ) {
                if (isCreating) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.padding(end = 10.dp).height(20.dp).width(20.dp)
                    )
                    Text("Creating Room...", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                } else {
                    Text("Start Offline Room", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
