package com.mochy.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.data.MochySettings
import com.mochy.android.playback.AudioDspBridge
import com.mochy.android.ui.MochyUiState
import com.mochy.android.ui.theme.InterFontFamily
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: MochyUiState,
    bottomPad: Dp,
    onUpdateSettings: ((MochySettings) -> MochySettings) -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSelectAccountProfile: (Int) -> Unit,
    onClearArtworkCache: () -> Unit,
    onClearLyricsCache: () -> Unit,
    onRescan: () -> Unit,
    onPickFile: () -> Unit,
) {
    val s = state.settings
    val cacheMb = String.format("%.1f MB", state.onlineCacheBytes / (1024f * 1024f))

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SettingsCard("Appearance & Backdrop", "Adaptive OKLab mosaic palette across every screen.") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Backdrop Readability Scrim", color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text("${(s.backdropScrim * 100f).roundToInt()}%", color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily, fontSize = 12.sp)
                    }
                    Slider(
                        value = s.backdropScrim,
                        onValueChange = { v -> onUpdateSettings { it.copy(backdropScrim = v) } },
                        valueRange = 0f..0.60f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                        ),
                    )
                }
                ChoiceRow("Glass / Blur Quality", listOf("High", "Balanced", "Reduced"), s.glassQuality) { q ->
                    onUpdateSettings { it.copy(glassQuality = q) }
                }
                ChoiceRow("Ambient Motion", listOf("On", "Paused", "Static"), s.ambientMotion) { m ->
                    onUpdateSettings { it.copy(ambientMotion = m) }
                }
                ToggleRow("Auto-hide lyrics controls", "Fade transport controls out while reading lyrics; tap anywhere to show.", s.autoHideLyricsControls) { v ->
                    onUpdateSettings { it.copy(autoHideLyricsControls = v) }
                }
            }
        }

        item {
            SettingsCard("YouTube Music Account", "Sign in to load your playlists and personalized Home shelves. Cookies stay only on device.") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Rounded.AccountCircle,
                        contentDescription = null,
                        tint = if (state.ytSignedIn) Color(0xFF76F7B4) else Color.White.copy(alpha = 0.70f),
                        modifier = Modifier.size(32.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (state.ytSignedIn) state.ytAccountName.ifEmpty { "Signed in" } else "Not signed in",
                            color = Color.White,
                            fontFamily = InterFontFamily,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (state.ytSignedIn && state.ytAccountHandle.isNotEmpty()) {
                            Text(state.ytAccountHandle, color = Color.White.copy(alpha = 0.65f), fontFamily = InterFontFamily, fontSize = 11.sp)
                        }
                    }
                    ActionPill(if (state.ytSignedIn) "Sign Out" else "Sign In", primary = !state.ytSignedIn) {
                        if (state.ytSignedIn) onSignOut() else onSignIn()
                    }
                }
                if (state.ytSignedIn && state.ytAccounts.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text("Use YouTube As", color = Color.White.copy(alpha = 0.75f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    state.ytAccounts.forEachIndexed { idx, profile ->
                        val selected = idx == s.activeAccountIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.05f))
                                .clickable { onSelectAccountProfile(idx) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, Color.White.copy(alpha = if (selected) 0.95f else 0.45f), CircleShape)
                                    .padding(3.dp),
                            ) {
                                if (selected) {
                                    Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.White))
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(profile.name, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                if (profile.handle.isNotEmpty()) {
                                    Text(profile.handle, color = Color.White.copy(alpha = 0.60f), fontFamily = InterFontFamily, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            SettingsCard("Discovery, Matching & Lyrics", "Local lossless files play automatically when matching online tracks.") {
                ToggleRow("Online Discovery (YouTube Music)", "Show Home shelves and online search results.", s.onlineDiscoveryEnabled) { v ->
                    onUpdateSettings { it.copy(onlineDiscoveryEnabled = v) }
                }
                ToggleRow("Prefer Local Lossless Match", "Play local FLAC/ALAC/WAV masters whenever title, artist & duration match.", s.preferLocalLosslessMatch) { v ->
                    onUpdateSettings { it.copy(preferLocalLosslessMatch = v) }
                }
                ToggleRow("Official Versions Only", "Prefer official song releases over user uploads.", s.officialVersionsOnly) { v ->
                    onUpdateSettings { it.copy(officialVersionsOnly = v) }
                }
                ToggleRow("Online Lyrics Lookup", "Fetch word-synced TTML & LRC lyrics with 7-day SQLite miss cache.", s.lyricsOnlineEnabled) { v ->
                    onUpdateSettings { it.copy(lyricsOnlineEnabled = v) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Online Artwork Cache", color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(cacheMb, color = Color.White.copy(alpha = 0.62f), fontFamily = InterFontFamily, fontSize = 11.sp)
                    }
                    ActionPill("Clear Art", onClick = onClearArtworkCache)
                    ActionPill("Clear Lyrics", onClick = onClearLyricsCache)
                }
            }
        }

        item {
            SettingsCard("Local Music Library", "Filters out short untagged voice notes & call recordings by default.") {
                ToggleRow("Include Voice Notes & Short WAVs", "Turn on only if you want raw recorder clips inside Library.", s.includeVoiceNotes) { v ->
                    onUpdateSettings { it.copy(includeVoiceNotes = v) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionPill("Rescan Device", primary = true, onClick = onRescan)
                    ActionPill("Open Audio File", onClick = onPickFile)
                }
                Text(
                    "${state.tracks.size} tracks indexed • Hardware buttons control output volume (player gain locked at 100%).",
                    color = Color.White.copy(alpha = 0.60f),
                    fontFamily = InterFontFamily,
                    fontSize = 11.sp,
                )
            }
        }

        item {
            SettingsCard("Audio DSP Lab", "Android native Equalizer & Loudness Enhancer attached to ExoPlayer.") {
                ToggleRow("Enable Equalizer & Loudness", "Applies preset EQ curves directly to audio output.", s.eqEnabled) { v ->
                    onUpdateSettings { it.copy(eqEnabled = v) }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(AudioDspBridge.presets.keys.toList()) { preset ->
                        val active = s.eqPreset == preset
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Color.White else Color.White.copy(alpha = 0.12f))
                                .clickable { onUpdateSettings { it.copy(eqPreset = preset, eqEnabled = true) } }
                                .padding(horizontal = 13.dp, vertical = 6.dp),
                        ) {
                            Text(
                                preset,
                                color = if (active) Color(0xFF0C0D12) else Color.White,
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Loudness Boost", color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text("+${s.loudnessBoostMb / 100f} dB", color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 12.sp)
                }
                Slider(
                    value = s.loudnessBoostMb.toFloat(),
                    onValueChange = { v -> onUpdateSettings { it.copy(loudnessBoostMb = v.roundToInt()) } },
                    valueRange = 0f..1000f,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                    ),
                )
            }
        }

        item {
            SettingsCard("About Mochy", "Free software licensed under GPL-3.0.") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                    Text(
                        "Mochy Android • Desktop Parity Edition\nBundled font: Inter (SIL OFL 1.1)\nCredits: upstream Mochy-Music project",
                        color = Color.White.copy(alpha = 0.74f),
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xC2131520))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color.White, fontFamily = InterFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Color.White.copy(alpha = 0.62f), fontFamily = InterFontFamily, fontSize = 12.sp)
        }
        content()
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Color.White.copy(alpha = 0.58f), fontFamily = InterFontFamily, fontSize = 11.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0C0D12),
                checkedTrackColor = Color.White,
                uncheckedThumbColor = Color.White.copy(alpha = 0.72f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.16f),
            ),
        )
    }
}

@Composable
private fun ChoiceRow(label: String, options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { opt ->
                val active = opt == selected
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) Color.White else Color.White.copy(alpha = 0.12f))
                        .clickable { onSelect(opt) }
                        .padding(horizontal = 13.dp, vertical = 6.dp),
                ) {
                    Text(
                        opt,
                        color = if (active) Color(0xFF0C0D12) else Color.White,
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
fun ActionPill(text: String, primary: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (primary) Color.White else Color.White.copy(alpha = 0.13f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            color = if (primary) Color(0xFF0C0D12) else Color.White,
            fontFamily = InterFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
