package com.techierocky.offlinetalk.data.local

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.techierocky.offlinetalk.data.model.AppSettings
import com.techierocky.offlinetalk.data.model.AudioQualityPreset
import com.techierocky.offlinetalk.data.model.RecentRoom
import com.techierocky.offlinetalk.data.model.ThemeMode
import com.techierocky.offlinetalk.data.model.TransportPreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

private val Context.offlineTalkDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "offline_talk_settings"
)

class SettingsDataStore(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val PREFERRED_TRANSPORT = stringPreferencesKey("preferred_transport")
        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val SOUND_EFFECTS = booleanPreferencesKey("sound_effects")
        val VIBRATION = booleanPreferencesKey("vibration")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val CONTACT_EMAIL = stringPreferencesKey("contact_email")
        val DEFAULT_MAX_PARTICIPANTS = intPreferencesKey("default_max_participants")
        val RECENT_ROOMS = stringPreferencesKey("recent_rooms")
    }

    val settingsFlow: Flow<AppSettings> = context.offlineTalkDataStore.data.map { prefs ->
        val deviceId = prefs[Keys.DEVICE_ID] ?: ""
        val defaultName = Build.MODEL?.take(20)?.ifBlank { "Android Radio" } ?: "Android Radio"
        AppSettings(
            deviceId = deviceId,
            deviceName = prefs[Keys.DEVICE_NAME]?.ifBlank { defaultName } ?: defaultName,
            preferredTransport = prefs[Keys.PREFERRED_TRANSPORT]
                ?.let { runCatching { TransportPreference.valueOf(it) }.getOrNull() }
                ?: TransportPreference.AUTO,
            audioQuality = prefs[Keys.AUDIO_QUALITY]
                ?.let { runCatching { AudioQualityPreset.valueOf(it) }.getOrNull() }
                ?: AudioQualityPreset.BALANCED,
            soundEffectsEnabled = prefs[Keys.SOUND_EFFECTS] ?: true,
            vibrationEnabled = prefs[Keys.VIBRATION] ?: true,
            themeMode = prefs[Keys.THEME_MODE]
                ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.DARK,
            contactEmail = prefs[Keys.CONTACT_EMAIL] ?: "",
            defaultMaxParticipants = (prefs[Keys.DEFAULT_MAX_PARTICIPANTS] ?: 6).coerceIn(2, 8)
        )
    }

    val recentRoomsFlow: Flow<List<RecentRoom>> = context.offlineTalkDataStore.data.map { prefs ->
        val raw = prefs[Keys.RECENT_ROOMS] ?: return@map emptyList()
        runCatching { json.decodeFromString<List<RecentRoom>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun ensureDeviceIdentity(): String {
        var resolvedId = ""
        context.offlineTalkDataStore.edit { prefs ->
            val existing = prefs[Keys.DEVICE_ID]
            if (existing.isNullOrBlank()) {
                resolvedId = UUID.randomUUID().toString()
                prefs[Keys.DEVICE_ID] = resolvedId
            } else {
                resolvedId = existing
            }
            if (prefs[Keys.DEVICE_NAME].isNullOrBlank()) {
                val modelName = Build.MODEL?.take(20)?.ifBlank { "Android Radio" } ?: "Android Radio"
                prefs[Keys.DEVICE_NAME] = modelName
            }
        }
        return resolvedId
    }

    suspend fun updateDeviceName(name: String) {
        val cleaned = name.trim().take(24).ifEmpty { "Android Radio" }
        context.offlineTalkDataStore.edit { it[Keys.DEVICE_NAME] = cleaned }
    }

    suspend fun updatePreferredTransport(pref: TransportPreference) {
        context.offlineTalkDataStore.edit { it[Keys.PREFERRED_TRANSPORT] = pref.name }
    }

    suspend fun updateAudioQuality(preset: AudioQualityPreset) {
        context.offlineTalkDataStore.edit { it[Keys.AUDIO_QUALITY] = preset.name }
    }

    suspend fun updateSoundEffects(enabled: Boolean) {
        context.offlineTalkDataStore.edit { it[Keys.SOUND_EFFECTS] = enabled }
    }

    suspend fun updateVibration(enabled: Boolean) {
        context.offlineTalkDataStore.edit { it[Keys.VIBRATION] = enabled }
    }

    suspend fun updateThemeMode(mode: ThemeMode) {
        context.offlineTalkDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updateContactEmail(email: String) {
        context.offlineTalkDataStore.edit { it[Keys.CONTACT_EMAIL] = email.trim().take(120) }
    }

    suspend fun updateDefaultMaxParticipants(max: Int) {
        context.offlineTalkDataStore.edit { it[Keys.DEFAULT_MAX_PARTICIPANTS] = max.coerceIn(2, 8) }
    }

    suspend fun addRecentRoom(room: RecentRoom) {
        context.offlineTalkDataStore.edit { prefs ->
            val current = prefs[Keys.RECENT_ROOMS]
                ?.let { runCatching { json.decodeFromString<List<RecentRoom>>(it) }.getOrNull() }
                ?: emptyList()
            val updated = (listOf(room) + current.filterNot { it.roomId == room.roomId }).take(10)
            prefs[Keys.RECENT_ROOMS] = json.encodeToString(updated)
        }
    }

    suspend fun clearRecentRooms() {
        context.offlineTalkDataStore.edit { it.remove(Keys.RECENT_ROOMS) }
    }
}
