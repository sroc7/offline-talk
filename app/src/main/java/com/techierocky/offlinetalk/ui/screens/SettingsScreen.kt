package com.techierocky.offlinetalk.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.techierocky.offlinetalk.data.model.AppSettings
import com.techierocky.offlinetalk.data.model.AudioQualityPreset
import com.techierocky.offlinetalk.data.model.ThemeMode
import com.techierocky.offlinetalk.data.model.TransportPreference
import com.techierocky.offlinetalk.data.model.WirelessHardwareStatus
import com.techierocky.offlinetalk.ui.components.SectionCard
import com.techierocky.offlinetalk.ui.theme.RadioColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    hardwareStatus: WirelessHardwareStatus,
    isBatteryOptimizationIgnored: Boolean,
    onBack: () -> Unit,
    onUpdateDeviceName: (String) -> Unit,
    onUpdateTransport: (TransportPreference) -> Unit,
    onUpdateAudioQuality: (AudioQualityPreset) -> Unit,
    onUpdateSoundEffects: (Boolean) -> Unit,
    onUpdateVibration: (Boolean) -> Unit,
    onUpdateTheme: (ThemeMode) -> Unit,
    onUpdateContactEmail: (String) -> Unit,
    onClearRecentRooms: () -> Unit,
    onRequestPermissions: () -> Unit
) {
    val context = LocalContext.current
    var nameDraft by remember(settings.deviceName) { mutableStateOf(settings.deviceName) }
    var emailDraft by remember(settings.contactEmail) { mutableStateOf(settings.contactEmail) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Device Identity", style = MaterialTheme.typography.titleMedium)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = nameDraft,
                            onValueChange = { nameDraft = it.take(24) },
                            label = { Text("Display Name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = { onUpdateDeviceName(nameDraft) }) { Text("Save") }
                    }
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Preferred Wireless Technology", style = MaterialTheme.typography.titleMedium)
                    TransportPreference.entries.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onUpdateTransport(option) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.preferredTransport == option,
                                onClick = { onUpdateTransport(option) }
                            )
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(option.displayName, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    option.description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Opus Voice Audio Quality", style = MaterialTheme.typography.titleMedium)
                    AudioQualityPreset.entries.forEach { preset ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onUpdateAudioQuality(preset) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = settings.audioQuality == preset,
                                onClick = { onUpdateAudioQuality(preset) }
                            )
                            Text(preset.displayName, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Feedback & Appearance", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Sound Effects (Roger chirp)", style = MaterialTheme.typography.bodyLarge)
                        Switch(checked = settings.soundEffectsEnabled, onCheckedChange = onUpdateSoundEffects)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Vibration Feedback", style = MaterialTheme.typography.bodyLarge)
                        Switch(checked = settings.vibrationEnabled, onCheckedChange = onUpdateVibration)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Theme", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            OutlinedButton(
                                onClick = { onUpdateTheme(mode) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    mode.displayName.substringBefore(" "),
                                    color = if (settings.themeMode == mode) RadioColors.CyanAccent
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Battery & Background Reliability", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Current battery: ${hardwareStatus.batteryPercent}%" +
                            if (hardwareStatus.isCharging) " (Charging)" else "",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = if (isBatteryOptimizationIgnored) {
                            "Battery optimization is disabled for OFFLINE TALK — active sessions will stay connected reliably."
                        } else {
                            "Tip: Android may pause background Wi-Fi Direct sessions during Doze mode. Open battery settings if calls drop while screen is off."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(onClick = {
                        runCatching {
                            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            context.startActivity(intent)
                        }
                    }) {
                        Text("Open Battery Optimization Settings")
                    }
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Permissions", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Microphone: ${if (hardwareStatus.hasMicPermission) "Granted" else "Not granted"}",
                        color = if (hardwareStatus.hasMicPermission) RadioColors.EmeraldLive else RadioColors.AmberWait,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "Nearby Wireless: ${if (hardwareStatus.hasNearbyPermissions) "Granted" else "Not granted"}",
                        color = if (hardwareStatus.hasNearbyPermissions) RadioColors.EmeraldLive else RadioColors.AmberWait,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRequestPermissions) { Text("Grant") }
                        OutlinedButton(onClick = {
                            runCatching {
                                val intent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)
                                )
                                context.startActivity(intent)
                            }
                        }) {
                            Text("App Info")
                        }
                    }
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Contact Email (Optional, shown in About)", style = MaterialTheme.typography.titleMedium)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = emailDraft,
                            onValueChange = { emailDraft = it.take(120) },
                            label = { Text("Configure support email") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = { onUpdateContactEmail(emailDraft) }) { Text("Save") }
                    }
                }
            }

            OutlinedButton(
                onClick = onClearRecentRooms,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Clear Recent Room History")
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
