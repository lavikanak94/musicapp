package com.mochy.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.mochy.android.lossless.LosslessSettings
import com.mochy.android.lossless.OpenSubsonicAuthMode
import com.mochy.android.lossless.OpenSubsonicConfig
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.R
import com.mochy.android.data.MochySettings
import com.mochy.android.playback.AudioDspBridge
import com.mochy.android.ui.MochyUiState
import com.mochy.android.ui.glass.LiquidGlassSurface
import com.mochy.android.ui.theme.InterFontFamily
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Settings screen with appearance, account, library, playback, audio effects, and about sections.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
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
    onUpdateLosslessSettings: ((LosslessSettings) -> LosslessSettings) -> Unit = {},
    onSaveSubsonicConfig: (OpenSubsonicConfig) -> Unit = {},
    onTestSubsonicConfig: (OpenSubsonicConfig) -> Unit = {},
    onClearSubsonicConfig: () -> Unit = {},
) {
    val s = state.settings
    val cacheMb = String.format(Locale.US, "%.1f MB", state.onlineCacheBytes / (1024f * 1024f))
    var draftBackdropScrim by remember(s.backdropScrim) { mutableFloatStateOf(s.backdropScrim) }
    var draftLoudnessMb by remember(s.loudnessBoostMb) { mutableIntStateOf(s.loudnessBoostMb) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPad, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "settings_glass") {
            GlassSettingsCard("Liquid Glass & Backdrop", "Adaptive OKLab Voronoi mosaic synced with active cover art.") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Backdrop Readability Scrim", color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text("${(draftBackdropScrim * 100f).roundToInt()}%", color = Color.White.copy(alpha = 0.78f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = draftBackdropScrim,
                        onValueChange = { draftBackdropScrim = it },
                        onValueChangeFinished = {
                            val committed = draftBackdropScrim
                            onUpdateSettings { it.copy(backdropScrim = committed) }
                        },
                        valueRange = 0f..0.60f,
                        thumb = { GlassSliderThumb() },
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                        ),
                    )
                }
                GlassChoiceRow("Glass Quality", listOf("High", "Balanced", "Reduced"), s.glassQuality) { q ->
                    onUpdateSettings { it.copy(glassQuality = q) }
                }
                GlassChoiceRow(
                    label = "Ambient Motion",
                    options = listOf("On", "Paused", "Static"),
                    selected = s.ambientMotion,
                    labelFor = { if (it == "Paused") "While Playing" else it },
                ) { m ->
                    onUpdateSettings { it.copy(ambientMotion = m) }
                }
                GlassToggleRow("Auto-hide lyrics controls", "Fade controls out while reading lyrics; tap anywhere to reveal.", s.autoHideLyricsControls) { v ->
                    onUpdateSettings { it.copy(autoHideLyricsControls = v) }
                }
            }
        }

        item(key = "settings_account") {
            GlassSettingsCard("YouTube Music Account", "Personalized Discover shelves & playlists. Credentials remain local only.") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(if (state.ytSignedIn) Color(0x3376F7B4) else Color.White.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_account_brand_logo),
                            contentDescription = null,
                            tint = if (state.ytSignedIn) Color(0xFF76F7B4) else Color.White.copy(alpha = 0.80f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (state.ytSignedIn) state.ytAccountName.ifEmpty { "Signed in" } else "Anonymous Mode",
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
                    HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
                    Text("Use YouTube As", color = Color.White.copy(alpha = 0.78f), fontFamily = InterFontFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    state.ytAccounts.forEachIndexed { idx, profile ->
                        val selected = idx == s.activeAccountIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.05f))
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
                                if (selected) Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.White))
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

        item(key = "settings_automix") {
            GlassSettingsCard("Automix, Lossless Matching & Lyrics", "User-queued songs always play first; Automix fills in endlessly below.") {
                GlassToggleRow("Infinite Automix (∞)", "Autoplay similar YouTube Music tracks after your Up Next queue ends.", s.upNextAutoplay) { v ->
                    onUpdateSettings { it.copy(upNextAutoplay = v) }
                }
                GlassToggleRow("Online Discovery", "Show YouTube Music Home shelves and search results.", s.onlineDiscoveryEnabled) { v ->
                    onUpdateSettings { it.copy(onlineDiscoveryEnabled = v) }
                }
                GlassToggleRow("Prefer Local Lossless Match", "Play matching FLAC/ALAC/WAV masters on disk automatically.", s.preferLocalLosslessMatch) { v ->
                    onUpdateSettings { it.copy(preferLocalLosslessMatch = v) }
                }
                GlassToggleRow("Online Lyrics Lookup", "Fetch synced lyrics online and cache results locally.", s.lyricsOnlineEnabled) { v ->
                    onUpdateSettings { it.copy(lyricsOnlineEnabled = v) }
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Cache Storage", color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text("Online artwork: $cacheMb", color = Color.White.copy(alpha = 0.65f), fontFamily = InterFontFamily, fontSize = 11.sp)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ActionPill("Clear Art", onClick = onClearArtworkCache)
                        ActionPill("Clear Lyrics", onClick = onClearLyricsCache)
                    }
                }
            }
        }

        item(key = "settings_lossless_sources") {
            LosslessSourcesCard(
                state = state,
                onUpdateLosslessSettings = onUpdateLosslessSettings,
                onSaveSubsonicConfig = onSaveSubsonicConfig,
                onTestSubsonicConfig = onTestSubsonicConfig,
                onClearSubsonicConfig = onClearSubsonicConfig,
            )
        }

        item(key = "settings_library") {
            GlassSettingsCard("Local Music Library", "Automatically excludes short voice notes & call recordings.") {
                GlassToggleRow("Include Voice Notes & Short WAVs", "Show raw recorder clips inside Library.", s.includeVoiceNotes) { v ->
                    onUpdateSettings { it.copy(includeVoiceNotes = v) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionPill("Rescan Device", primary = true, iconRes = R.drawable.ic_refresh, onClick = onRescan)
                    ActionPill("Open Audio File", iconRes = R.drawable.ic_folder, onClick = onPickFile)
                }
                Text(
                    "${state.tracks.size} tracks indexed • Controlled by device volume buttons.",
                    color = Color.White.copy(alpha = 0.64f),
                    fontFamily = InterFontFamily,
                    fontSize = 11.sp,
                )
            }
        }

        item(key = "settings_dsp") {
            GlassSettingsCard("Audio DSP Lab", "Equalizer presets and loudness boost.") {
                GlassToggleRow("Enable Equalizer & Loudness", "Applies preset EQ curves in real time.", s.eqEnabled) { v ->
                    onUpdateSettings { it.copy(eqEnabled = v) }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AudioDspBridge.presets.keys.forEach { preset ->
                        val active = s.eqPreset == preset
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Color.White else Color.White.copy(alpha = 0.14f))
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
                    Icon(painterResource(R.drawable.ic_lossless_wave), contentDescription = null, tint = Color.White.copy(alpha = 0.80f), modifier = Modifier.width(18.dp).height(10.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Loudness Boost", color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(String.format(Locale.US, "+%.2f dB", draftLoudnessMb / 100f), color = Color.White.copy(alpha = 0.72f), fontFamily = InterFontFamily, fontSize = 12.sp)
                }
                Slider(
                    value = draftLoudnessMb.toFloat(),
                    onValueChange = { draftLoudnessMb = it.roundToInt() },
                    onValueChangeFinished = {
                        val committed = draftLoudnessMb
                        onUpdateSettings {
                            it.copy(
                                loudnessBoostMb = committed,
                                eqEnabled = if (committed > 0) true else it.eqEnabled,
                            )
                        }
                    },
                    valueRange = 0f..1000f,
                    thumb = { GlassSliderThumb() },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                    ),
                )
            }
        }

        item(key = "settings_about") {
            GlassSettingsCard("About Shruti", "GPL-3.0 open-source music player.") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.ic_about_brand_logo), contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
                    Text(
                        "Shruti Android\nBundled font: Inter (SIL OFL 1.1)\nCredits: upstream Mochy-Music project",
                        color = Color.White.copy(alpha = 0.78f),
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
private fun GlassSliderThumb() {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(Color.White),
    )
}

@Composable
private fun LosslessSourcesCard(
    state: MochyUiState,
    onUpdateLosslessSettings: ((LosslessSettings) -> LosslessSettings) -> Unit,
    onSaveSubsonicConfig: (OpenSubsonicConfig) -> Unit,
    onTestSubsonicConfig: (OpenSubsonicConfig) -> Unit,
    onClearSubsonicConfig: () -> Unit,
) {
    val ls = state.losslessSettings
    val cfg = ls.subsonic
    var draftUrl by remember(cfg.serverUrl) { mutableStateOf(cfg.serverUrl) }
    var draftAuthMode by remember(cfg.authMode) { mutableStateOf(cfg.authMode) }
    var draftUsername by remember(cfg.username) { mutableStateOf(cfg.username) }
    var draftApiKey by remember(cfg.apiKey) { mutableStateOf(cfg.apiKey) }
    var draftSecret by remember(cfg.secret) { mutableStateOf(cfg.secret) }
    var draftAllowHttp by remember(cfg.allowInsecureHttp) { mutableStateOf(cfg.allowInsecureHttp) }
    var showSecret by remember { mutableStateOf(false) }

    fun buildDraftConfig(): OpenSubsonicConfig = OpenSubsonicConfig(
        serverUrl = draftUrl.trim(),
        authMode = draftAuthMode,
        username = draftUsername.trim(),
        apiKey = if (draftAuthMode == OpenSubsonicAuthMode.API_KEY) draftApiKey.trim() else "",
        secret = if (draftAuthMode == OpenSubsonicAuthMode.TOKEN_SALT) draftSecret else "",
        allowInsecureHttp = draftAllowHttp,
    )

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Color.White.copy(alpha = 0.45f),
        unfocusedBorderColor = Color.White.copy(alpha = 0.20f),
        focusedContainerColor = Color.White.copy(alpha = 0.08f),
        unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        focusedLabelColor = Color.White.copy(alpha = 0.80f),
        unfocusedLabelColor = Color.White.copy(alpha = 0.55f),
    )

    GlassSettingsCard(
        "Lossless Sources",
        "Zero-cost FLAC priority: Local disk → OpenSubsonic server → online stream. Video tracks are never swapped.",
    ) {
        GlassToggleRow(
            "Wi-Fi Only Lossless",
            "Skip remote raw FLAC streaming on metered cellular connections.",
            ls.wifiOnlyLossless,
        ) { v -> onUpdateLosslessSettings { it.copy(wifiOnlyLossless = v) } }

        GlassToggleRow(
            "Internet Archive (Public Audio)",
            "Enable Archive FLAC browsing and playback in Search.",
            ls.internetArchiveEnabled,
        ) { v -> onUpdateLosslessSettings { it.copy(internetArchiveEnabled = v) } }

        HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
        Text(
            "OpenSubsonic / Navidrome / Subsonic Server",
            color = Color.White,
            fontFamily = InterFontFamily,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "Credentials are stored encrypted in Android Keystore and never logged.",
            color = Color.White.copy(alpha = 0.62f),
            fontFamily = InterFontFamily,
            fontSize = 11.sp,
        )
        GlassChoiceRow(
            label = "Auth Mode",
            options = listOf("API_KEY", "TOKEN_SALT"),
            selected = draftAuthMode.name,
            labelFor = { if (it == "API_KEY") "API Key" else "Token + Salt" },
        ) { chosen -> draftAuthMode = OpenSubsonicAuthMode.valueOf(chosen) }

        OutlinedTextField(
            value = draftUrl,
            onValueChange = { draftUrl = it },
            label = { Text("Server URL (https://...)", fontFamily = InterFontFamily, fontSize = 12.sp) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth(),
        )

        if (draftAuthMode == OpenSubsonicAuthMode.API_KEY) {
            OutlinedTextField(
                value = draftApiKey,
                onValueChange = { draftApiKey = it },
                label = { Text("API Key (e.g. nds_...)", fontFamily = InterFontFamily, fontSize = 12.sp) },
                singleLine = true,
                visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            OutlinedTextField(
                value = draftUsername,
                onValueChange = { draftUsername = it },
                label = { Text("Username", fontFamily = InterFontFamily, fontSize = 12.sp) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draftSecret,
                onValueChange = { draftSecret = it },
                label = { Text("Password / Secret", fontFamily = InterFontFamily, fontSize = 12.sp) },
                singleLine = true,
                visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { draftAllowHttp = !draftAllowHttp },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = draftAllowHttp,
                onCheckedChange = { draftAllowHttp = it },
                colors = CheckboxDefaults.colors(
                    checkedColor = Color.White,
                    checkmarkColor = Color(0xFF0C0D12),
                    uncheckedColor = Color.White.copy(alpha = 0.55f),
                ),
            )
            Text(
                "Allow insecure HTTP (LAN / VPN only)",
                color = Color.White.copy(alpha = 0.80f),
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActionPill(if (state.subsonicTesting) "Testing..." else "Test Connection") {
                if (!state.subsonicTesting) onTestSubsonicConfig(buildDraftConfig())
            }
            ActionPill("Save", primary = true) {
                onSaveSubsonicConfig(buildDraftConfig())
            }
            ActionPill(if (showSecret) "Hide Key" else "Show Key") {
                showSecret = !showSecret
            }
            if (cfg.isConfigured || draftUrl.isNotBlank()) {
                ActionPill("Clear") {
                    draftUrl = ""
                    draftUsername = ""
                    draftApiKey = ""
                    draftSecret = ""
                    draftAllowHttp = false
                    onClearSubsonicConfig()
                }
            }
        }

        if (state.subsonicStatusMessage.isNotBlank()) {
            Text(
                state.subsonicStatusMessage,
                color = if (state.subsonicStatusOk) Color(0xFF76F7B4) else Color(0xFFFF8A8A),
                fontFamily = InterFontFamily,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun GlassSettingsCard(
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 22.dp,
        tintAlpha = 0.56f,
        tintColor = Color(0xFF141826),
        borderAlpha = 0.30f,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = Color.White, fontFamily = InterFontFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = Color.White.copy(alpha = 0.68f), fontFamily = InterFontFamily, fontSize = 12.sp)
            }
            content()
        }
    }
}

@Composable
private fun GlassToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Color.White.copy(alpha = 0.62f), fontFamily = InterFontFamily, fontSize = 11.sp)
        }
        Box(
            modifier = Modifier
                .width(46.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(50))
                .background(if (checked) Color.White else Color.White.copy(alpha = 0.16f))
                .border(1.dp, Color.White.copy(alpha = if (checked) 0.9f else 0.28f), RoundedCornerShape(50))
                .padding(3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(if (checked) Color(0xFF0E1018) else Color.White),
            )
        }
    }
}

@Composable
private fun GlassChoiceRow(
    label: String,
    options: List<String>,
    selected: String,
    labelFor: (String) -> String = { it },
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = Color.White, fontFamily = InterFontFamily, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Row(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { opt ->
                val active = opt == selected
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) Color.White else Color.White.copy(alpha = 0.14f))
                        .selectable(selected = active, role = Role.RadioButton, onClick = { onSelect(opt) })
                        .padding(horizontal = 13.dp, vertical = 6.dp),
                ) {
                    Text(
                        labelFor(opt),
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
fun ActionPill(
    text: String,
    primary: Boolean = false,
    iconRes: Int? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (primary) Color.White else Color.White.copy(alpha = 0.16f))
            .border(1.dp, Color.White.copy(alpha = if (primary) 0.9f else 0.24f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (iconRes != null) {
            Icon(
                painterResource(iconRes),
                contentDescription = null,
                tint = if (primary) Color(0xFF0C0D12) else Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = text,
            color = if (primary) Color(0xFF0C0D12) else Color.White,
            fontFamily = InterFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
