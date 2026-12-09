package com.nexusremote.core.storage

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.nexusDataStore by preferencesDataStore(name = "nexus_settings")

data class NexusSettings(
    val onboardingCompleted: Boolean = false,
    val touchpadSensitivity: Float = 1.3f,
    val scrollSpeed: Float = 1.0f,
    val streamQualityPreset: String = "BALANCED",
    val streamFps: Int = 30,
    val lowPowerMode: Boolean = false,
    val lanDiscoveryEnabled: Boolean = true,
    val autoReconnect: Boolean = true,
    val connectionTimeoutSec: Int = 10,
    val remoteSignalingUrl: String = "",
    val defaultConflictPolicy: String = "ask",
    val notificationsEnabled: Boolean = true
)

class NexusSettingsStore(context: Context) {
    private val store = context.applicationContext.nexusDataStore

    val settingsFlow: Flow<NexusSettings> = store.data.map { prefs ->
        NexusSettings(
            onboardingCompleted = prefs[Keys.ONBOARDING] ?: false,
            touchpadSensitivity = prefs[Keys.SENSITIVITY] ?: 1.3f,
            scrollSpeed = prefs[Keys.SCROLL_SPEED] ?: 1.0f,
            streamQualityPreset = prefs[Keys.STREAM_QUALITY] ?: "BALANCED",
            streamFps = prefs[Keys.STREAM_FPS] ?: 30,
            lowPowerMode = prefs[Keys.LOW_POWER] ?: false,
            lanDiscoveryEnabled = prefs[Keys.LAN_DISCOVERY] ?: true,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            connectionTimeoutSec = prefs[Keys.TIMEOUT_SEC] ?: 10,
            remoteSignalingUrl = prefs[Keys.REMOTE_SIGNALING_URL] ?: "",
            defaultConflictPolicy = prefs[Keys.CONFLICT_POLICY] ?: "ask",
            notificationsEnabled = prefs[Keys.NOTIFICATIONS] ?: true
        )
    }

    suspend fun update(transform: (NexusSettings) -> NexusSettings) {
        store.edit { prefs ->
            val current = NexusSettings(
                onboardingCompleted = prefs[Keys.ONBOARDING] ?: false,
                touchpadSensitivity = prefs[Keys.SENSITIVITY] ?: 1.3f,
                scrollSpeed = prefs[Keys.SCROLL_SPEED] ?: 1.0f,
                streamQualityPreset = prefs[Keys.STREAM_QUALITY] ?: "BALANCED",
                streamFps = prefs[Keys.STREAM_FPS] ?: 30,
                lowPowerMode = prefs[Keys.LOW_POWER] ?: false,
                lanDiscoveryEnabled = prefs[Keys.LAN_DISCOVERY] ?: true,
                autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
                connectionTimeoutSec = prefs[Keys.TIMEOUT_SEC] ?: 10,
                remoteSignalingUrl = prefs[Keys.REMOTE_SIGNALING_URL] ?: "",
                defaultConflictPolicy = prefs[Keys.CONFLICT_POLICY] ?: "ask",
                notificationsEnabled = prefs[Keys.NOTIFICATIONS] ?: true
            )
            val next = transform(current)
            prefs[Keys.ONBOARDING] = next.onboardingCompleted
            prefs[Keys.SENSITIVITY] = next.touchpadSensitivity
            prefs[Keys.SCROLL_SPEED] = next.scrollSpeed
            prefs[Keys.STREAM_QUALITY] = next.streamQualityPreset
            prefs[Keys.STREAM_FPS] = next.streamFps
            prefs[Keys.LOW_POWER] = next.lowPowerMode
            prefs[Keys.LAN_DISCOVERY] = next.lanDiscoveryEnabled
            prefs[Keys.AUTO_RECONNECT] = next.autoReconnect
            prefs[Keys.TIMEOUT_SEC] = next.connectionTimeoutSec
            prefs[Keys.REMOTE_SIGNALING_URL] = next.remoteSignalingUrl
            prefs[Keys.CONFLICT_POLICY] = next.defaultConflictPolicy
            prefs[Keys.NOTIFICATIONS] = next.notificationsEnabled
        }
    }

    private object Keys {
        val ONBOARDING = booleanPreferencesKey("onboarding_completed")
        val SENSITIVITY = floatPreferencesKey("touchpad_sensitivity")
        val SCROLL_SPEED = floatPreferencesKey("scroll_speed")
        val STREAM_QUALITY = stringPreferencesKey("stream_quality")
        val STREAM_FPS = intPreferencesKey("stream_fps")
        val LOW_POWER = booleanPreferencesKey("low_power_mode")
        val LAN_DISCOVERY = booleanPreferencesKey("lan_discovery_enabled")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val TIMEOUT_SEC = intPreferencesKey("connection_timeout_sec")
        val REMOTE_SIGNALING_URL = stringPreferencesKey("remote_signaling_url")
        val CONFLICT_POLICY = stringPreferencesKey("conflict_policy")
        val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
    }
}
