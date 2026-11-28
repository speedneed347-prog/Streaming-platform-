package com.example.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.EncodingProfile
import com.example.domain.model.EnginePreferences
import com.example.domain.model.LoopMode
import com.example.domain.model.ResolutionPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.loopCastDataStore: DataStore<Preferences> by preferencesDataStore(name = "loopcast_prefs")

class PreferencesManager(private val context: Context) {

    private object Keys {
        val PRESET = stringPreferencesKey("default_preset")
        val WIDTH = intPreferencesKey("default_width")
        val HEIGHT = intPreferencesKey("default_height")
        val FPS = intPreferencesKey("default_fps")
        val VIDEO_BITRATE = intPreferencesKey("default_video_bitrate_kbps")
        val AUDIO_BITRATE = intPreferencesKey("default_audio_bitrate_kbps")
        val KEYFRAME_INTERVAL = intPreferencesKey("default_keyframe_interval_sec")
        val CBR_MODE = booleanPreferencesKey("default_cbr_mode")
        val LOOP_MODE = stringPreferencesKey("default_loop_mode")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val THERMAL_PROTECTION = booleanPreferencesKey("thermal_protection")
        val BATTERY_WARNING_PCT = intPreferencesKey("battery_warning_pct")
        val PREFER_HARDWARE_ENCODER = booleanPreferencesKey("prefer_hardware_encoder")
        val ACTIVE_PLAYLIST_ID = stringPreferencesKey("active_playlist_id")
        val ACTIVE_SINGLE_VIDEO_ID = stringPreferencesKey("active_single_video_id")
    }

    val preferencesFlow: Flow<EnginePreferences> = context.loopCastDataStore.data.map { prefs ->
        val presetName = prefs[Keys.PRESET] ?: ResolutionPreset.P720.name
        val preset = runCatching { ResolutionPreset.valueOf(presetName) }.getOrDefault(ResolutionPreset.P720)
        val loopModeName = prefs[Keys.LOOP_MODE] ?: LoopMode.SINGLE_VIDEO.name
        val loopMode = runCatching { LoopMode.valueOf(loopModeName) }.getOrDefault(LoopMode.SINGLE_VIDEO)
        EnginePreferences(
            defaultEncodingProfile = EncodingProfile(
                preset = preset,
                width = prefs[Keys.WIDTH] ?: preset.width,
                height = prefs[Keys.HEIGHT] ?: preset.height,
                fps = prefs[Keys.FPS] ?: 30,
                videoBitrateKbps = prefs[Keys.VIDEO_BITRATE] ?: preset.recommendedBitrateKbps,
                audioBitrateKbps = prefs[Keys.AUDIO_BITRATE] ?: 128,
                keyframeIntervalSec = prefs[Keys.KEYFRAME_INTERVAL] ?: 2,
                cbrMode = prefs[Keys.CBR_MODE] ?: true
            ),
            defaultLoopMode = loopMode,
            autoReconnectEnabled = prefs[Keys.AUTO_RECONNECT] ?: true,
            thermalProtectionEnabled = prefs[Keys.THERMAL_PROTECTION] ?: true,
            batteryWarningThresholdPercent = prefs[Keys.BATTERY_WARNING_PCT] ?: 20,
            preferHardwareEncoder = prefs[Keys.PREFER_HARDWARE_ENCODER] ?: true,
            activePlaylistId = prefs[Keys.ACTIVE_PLAYLIST_ID]?.takeIf { it.isNotBlank() },
            activeSingleVideoId = prefs[Keys.ACTIVE_SINGLE_VIDEO_ID]?.takeIf { it.isNotBlank() }
        )
    }

    suspend fun updateDefaultEncodingProfile(profile: EncodingProfile) {
        context.loopCastDataStore.edit { prefs ->
            prefs[Keys.PRESET] = profile.preset.name
            prefs[Keys.WIDTH] = profile.width
            prefs[Keys.HEIGHT] = profile.height
            prefs[Keys.FPS] = profile.fps
            prefs[Keys.VIDEO_BITRATE] = profile.videoBitrateKbps
            prefs[Keys.AUDIO_BITRATE] = profile.audioBitrateKbps
            prefs[Keys.KEYFRAME_INTERVAL] = profile.keyframeIntervalSec
            prefs[Keys.CBR_MODE] = profile.cbrMode
        }
    }

    suspend fun updateLoopMode(loopMode: LoopMode) {
        context.loopCastDataStore.edit { prefs ->
            prefs[Keys.LOOP_MODE] = loopMode.name
        }
    }

    suspend fun updateActiveSelection(singleVideoId: String?, playlistId: String?) {
        context.loopCastDataStore.edit { prefs ->
            if (singleVideoId != null) {
                prefs[Keys.ACTIVE_SINGLE_VIDEO_ID] = singleVideoId
            } else {
                prefs.remove(Keys.ACTIVE_SINGLE_VIDEO_ID)
            }
            if (playlistId != null) {
                prefs[Keys.ACTIVE_PLAYLIST_ID] = playlistId
            } else {
                prefs.remove(Keys.ACTIVE_PLAYLIST_ID)
            }
        }
    }

    suspend fun updateAutoReconnect(enabled: Boolean) {
        context.loopCastDataStore.edit { it[Keys.AUTO_RECONNECT] = enabled }
    }

    suspend fun updateThermalProtection(enabled: Boolean) {
        context.loopCastDataStore.edit { it[Keys.THERMAL_PROTECTION] = enabled }
    }

    suspend fun updateBatteryWarningThreshold(percent: Int) {
        context.loopCastDataStore.edit { it[Keys.BATTERY_WARNING_PCT] = percent.coerceIn(5, 50) }
    }
}
