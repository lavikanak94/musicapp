package com.mochy.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class MochySettings(
    val backdropScrim: Float = 0.14f, // Desktop default: 14%
    val glassQuality: String = "Balanced", // High | Balanced | Reduced
    val ambientMotion: String = "On", // On | Paused | Static
    val autoHideLyricsControls: Boolean = true,
    val preferLocalLosslessMatch: Boolean = true,
    val officialVersionsOnly: Boolean = true,
    val allowLowBandwidthFallback: Boolean = false,
    val onlineDiscoveryEnabled: Boolean = true,
    val lyricsOnlineEnabled: Boolean = true,
    val upNextAutoplay: Boolean = true,
    val includeVoiceNotes: Boolean = false,
    val eqEnabled: Boolean = false,
    val eqPreset: String = "Flat",
    val loudnessBoostMb: Int = 0,
    val activeAccountIndex: Int = 0,
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("mochy_settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<MochySettings> = _settings.asStateFlow()

    private fun load(): MochySettings = MochySettings(
        backdropScrim = prefs.getFloat("backdropScrim", 0.14f).coerceIn(0f, 0.60f),
        glassQuality = prefs.getString("glassQuality", "Balanced") ?: "Balanced",
        ambientMotion = normalizeAmbientMotion(prefs.getString("ambientMotion", "On")),
        autoHideLyricsControls = prefs.getBoolean("autoHideLyricsControls", true),
        preferLocalLosslessMatch = prefs.getBoolean("preferLocalLosslessMatch", true),
        officialVersionsOnly = prefs.getBoolean("officialVersionsOnly", true),
        allowLowBandwidthFallback = prefs.getBoolean("allowLowBandwidthFallback", false),
        onlineDiscoveryEnabled = prefs.getBoolean("onlineDiscoveryEnabled", true),
        lyricsOnlineEnabled = prefs.getBoolean("lyricsOnlineEnabled", true),
        upNextAutoplay = prefs.getBoolean("upNextAutoplay", true),
        includeVoiceNotes = prefs.getBoolean("includeVoiceNotes", false),
        eqEnabled = prefs.getBoolean("eqEnabled", false),
        eqPreset = prefs.getString("eqPreset", "Flat") ?: "Flat",
        loudnessBoostMb = prefs.getInt("loudnessBoostMb", 0).coerceIn(0, 1000),
        activeAccountIndex = prefs.getInt("activeAccountIndex", 0).coerceAtLeast(0),
    )

    companion object {
        /** Accepts legacy TitleCase ("On"/"Paused"/"Static") and Desktop lowercase ("on"/"paused"/"static"). */
        internal fun normalizeAmbientMotion(raw: String?): String = when (raw?.trim()?.lowercase(java.util.Locale.US)) {
            "paused" -> "Paused"
            "static" -> "Static"
            else -> "On"
        }
    }

    fun update(transform: (MochySettings) -> MochySettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putFloat("backdropScrim", next.backdropScrim)
            .putString("glassQuality", next.glassQuality)
            .putString("ambientMotion", next.ambientMotion)
            .putBoolean("autoHideLyricsControls", next.autoHideLyricsControls)
            .putBoolean("preferLocalLosslessMatch", next.preferLocalLosslessMatch)
            .putBoolean("officialVersionsOnly", next.officialVersionsOnly)
            .putBoolean("allowLowBandwidthFallback", next.allowLowBandwidthFallback)
            .putBoolean("onlineDiscoveryEnabled", next.onlineDiscoveryEnabled)
            .putBoolean("lyricsOnlineEnabled", next.lyricsOnlineEnabled)
            .putBoolean("upNextAutoplay", next.upNextAutoplay)
            .putBoolean("includeVoiceNotes", next.includeVoiceNotes)
            .putBoolean("eqEnabled", next.eqEnabled)
            .putString("eqPreset", next.eqPreset)
            .putInt("loudnessBoostMb", next.loudnessBoostMb)
            .putInt("activeAccountIndex", next.activeAccountIndex)
            .apply()
    }
}
