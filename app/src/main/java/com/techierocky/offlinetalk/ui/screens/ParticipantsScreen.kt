package com.techierocky.offlinetalk.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.techierocky.offlinetalk.data.model.ActiveRoomState
import com.techierocky.offlinetalk.data.model.Participant
import com.techierocky.offlinetalk.ui.components.SectionCard
import com.techierocky.offlinetalk.ui.components.SignalBars
import com.techierocky.offlinetalk.ui.theme.RadioColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParticipantsScreen(
    roomState: ActiveRoomState,
    onBack: () -> Unit,
    onRemoveParticipant: (String) -> Unit
) {
    var pendingRemove by remember { mutableStateOf<Participant?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Participants (${roomState.connectedCount}/${roomState.maxParticipants})") },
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
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (roomState.participants.isEmpty()) {
                item {
                    SectionCard {
                        Text(
                            "No participants connected.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(roomState.participants, key = { it.id }) { member ->
                    SectionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (member.isSpeaking) RadioColors.EmeraldLive.copy(alpha = 0.2f)
                                        else MaterialTheme.colorScheme.surfaceVariant
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (member.isSpeaking) Icons.Rounded.GraphicEq else Icons.Rounded.Person,
                                    contentDescription = null,
                                    tint = if (member.isSpeaking) RadioColors.EmeraldLive else RadioColors.CyanAccent
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = member.name + if (member.isSelf) " (You)" else "",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (member.isHost) {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Surface(
                                            shape = RoundedCornerShape(50),
                                            color = RadioColors.CyanAccent.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                "HOST",
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = RadioColors.CyanAccent,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = buildString {
                                        append(if (member.isSpeaking) "Speaking now" else "Connected")
                                        if (member.rttMs > 0) append(" • ${member.rttMs} ms")
                                        append(" • ${member.transport.displayName}")
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (member.isSpeaking) RadioColors.EmeraldLive else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            SignalBars(level = member.signalQuality)
                            if (roomState.isHost && !member.isSelf) {
                                IconButton(onClick = { pendingRemove = member }) {
                                    Icon(
                                        Icons.Rounded.PersonRemove,
                                        contentDescription = "Remove participant",
                                        tint = RadioColors.CrimsonTransmit
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingRemove?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("Remove ${target.name}?") },
            text = { Text("They will be disconnected from ${roomState.roomName} immediately.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRemove = null
                        onRemoveParticipant(target.id)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFEF4444))
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text("Cancel") }
            }
        )
    }
}
