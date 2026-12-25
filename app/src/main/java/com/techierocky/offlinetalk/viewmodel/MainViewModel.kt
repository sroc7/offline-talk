package com.techierocky.offlinetalk.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.techierocky.offlinetalk.OfflineTalkApp
import com.techierocky.offlinetalk.data.model.ActiveRoomState
import com.techierocky.offlinetalk.data.model.AppSettings
import com.techierocky.offlinetalk.data.model.AudioQualityPreset
import com.techierocky.offlinetalk.data.model.DiscoveredRoom
import com.techierocky.offlinetalk.data.model.RecentRoom
import com.techierocky.offlinetalk.data.model.ThemeMode
import com.techierocky.offlinetalk.data.model.TransportPreference
import com.techierocky.offlinetalk.data.model.UserMessage
import com.techierocky.offlinetalk.data.model.WirelessHardwareStatus
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = (application as OfflineTalkApp).repository

    val settings: StateFlow<AppSettings> = repo.settings
    val hardwareStatus: StateFlow<WirelessHardwareStatus> = repo.hardwareStatus
    val discoveredRooms: StateFlow<List<DiscoveredRoom>> = repo.discoveredRooms
    val roomState: StateFlow<ActiveRoomState> = repo.roomState
    val isScanning: StateFlow<Boolean> = repo.isScanning
    val userMessages: SharedFlow<UserMessage> = repo.userMessages

    val recentRooms: StateFlow<List<RecentRoom>> = repo.recentRooms.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    fun refreshHardwareStatus() = repo.refreshHardwareStatus()
    fun isBatteryOptimizationIgnored(): Boolean = repo.isBatteryOptimizationIgnored()

    fun startDiscovery() = repo.startDiscovery()
    fun stopDiscovery() = repo.stopDiscovery()

    fun createRoom(
        roomName: String,
        pin: String,
        maxParticipants: Int,
        channelName: String = "CH 1",
        onResult: (Boolean) -> Unit
    ) = repo.createRoom(roomName, pin, maxParticipants, channelName, onResult)

    fun joinRoom(room: DiscoveredRoom, pin: String, onResult: (Boolean) -> Unit) =
        repo.joinRoom(room, pin, onResult)

    fun leaveRoom() = repo.leaveRoom()

    fun onPttDown() = repo.onPttDown()
    fun onPttUp() = repo.onPttUp()
    fun onPttCancel() = repo.onPttCancel()

    fun removeParticipant(participantId: String) = repo.removeParticipant(participantId)

    fun updateDeviceName(name: String) = repo.updateDeviceName(name)
    fun updatePreferredTransport(pref: TransportPreference) = repo.updatePreferredTransport(pref)
    fun updateAudioQuality(preset: AudioQualityPreset) = repo.updateAudioQuality(preset)
    fun updateSoundEffects(enabled: Boolean) = repo.updateSoundEffects(enabled)
    fun updateVibration(enabled: Boolean) = repo.updateVibration(enabled)
    fun updateThemeMode(mode: ThemeMode) = repo.updateThemeMode(mode)
    fun updateContactEmail(email: String) = repo.updateContactEmail(email)
    fun clearRecentRooms() = repo.clearRecentRooms()
}
