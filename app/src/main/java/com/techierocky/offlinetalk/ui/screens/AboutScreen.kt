package com.techierocky.offlinetalk.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.techierocky.offlinetalk.BuildConfig
import com.techierocky.offlinetalk.ui.components.OfflineBadge
import com.techierocky.offlinetalk.ui.components.SectionCard
import com.techierocky.offlinetalk.ui.theme.RadioColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    contactEmail: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("About OFFLINE TALK") },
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("OFFLINE TALK", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelLarge,
                        color = RadioColors.CyanAccent
                    )
                    OfflineBadge()
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "OFFLINE TALK is a peer-to-peer group walkie-talkie engineered for real-time voice communication between nearby Android phones without mobile data, Wi-Fi routers, or cloud servers. It combines Bluetooth LE discovery, Wi-Fi Direct UDP/TCP streaming with Opus compression, Bluetooth Classic RFCOMM fallback, and AES-256-GCM encryption.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Developer", style = MaterialTheme.typography.titleMedium)
                    Text("TechieRocky", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://techierocky.com")))
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Language, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("https://techierocky.com")
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.MailOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = contactEmail.ifBlank { "Contact email not configured (set it in Settings)." },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Privacy Policy", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "• Voice audio is compressed in memory using Opus, encrypted with AES-256-GCM, and streamed directly between nearby devices.\n" +
                            "• Microphone audio is never recorded or saved to storage.\n" +
                            "• No analytics, ads, Firebase, cloud servers, or internet requests are used.\n" +
                            "• Android 8–12 require location permission strictly to scan BLE/Wi-Fi Direct hardware; location coordinates are never read or stored.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            SectionCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Disclaimer & Limitations", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Offline wireless performance depends on each phone's radio chip, obstacles, interference, and OS power management. Typical Wi-Fi Direct group size is 4–8 phones; Bluetooth Classic fallback is capped at 4 phones with lower audio headroom. Always test on at least 3 physical Android devices before relying on OFFLINE TALK for critical field or emergency use.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
