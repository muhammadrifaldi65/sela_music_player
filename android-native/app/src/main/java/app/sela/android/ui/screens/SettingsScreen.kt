package app.sela.android.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import app.sela.android.BuildConfig
import app.sela.android.island.DynamicIslandManager
import app.sela.android.playback.Source
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.SelaConfirmDialog
import app.sela.android.ui.components.SelaEaseOut
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.theme.LocalSelaTokens
import app.sela.android.ui.theme.SELA_THEME_TEMPLATES
import app.sela.android.ui.theme.parseHexColor
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class SettingsTab(val label: String, val icon: ImageVector) {
    APPEARANCE("Tampilan", Icons.Rounded.Palette),
    AUDIO("Audio", Icons.Rounded.GraphicEq),
    FEATURES("Fitur", Icons.Rounded.AutoAwesome),
    DATA("Data & Info", Icons.Rounded.CloudSync),
}

@OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
fun SettingsScreen(
    vm: SelaViewModel,
    onClose: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val context = LocalContext.current
    val settings by vm.settings.collectAsState()
    val blockedItems by vm.blockedItems.collectAsState()
    val backups by vm.backups.collectAsState()
    val syncHost by vm.syncHostInfo.collectAsState()
    val audioSources by vm.audioSources.collectAsState()
    val isEn = settings.language == "en"
    var showAddAddonDialog by remember { mutableStateOf(false) }
    val eqPreset by vm.eqPreset.collectAsState()
    val bassBoost by vm.bassBoost.collectAsState()
    val playbackSpeed by vm.playbackSpeed.collectAsState()
    val audioVibe by vm.audioVibe.collectAsState()
    val skipSilence by vm.skipSilence.collectAsState()
    val scope = rememberCoroutineScope()
    val dateFmt = remember { SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.getDefault()) }

    var activeTab by remember { mutableStateOf(SettingsTab.APPEARANCE) }
    var offsetDp by remember { mutableIntStateOf(DynamicIslandManager.getOffsetY(context)) }
    var hasOverlayPerm by remember { mutableStateOf(DynamicIslandManager.hasOverlayPermission(context)) }
    var audioQuality by remember { mutableStateOf(Source.audioQuality) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    var confirmResetHome by remember { mutableStateOf(false) }
    var showSyncDialog by remember { mutableStateOf(false) }
    var showTogetherSheet by remember { mutableStateOf(false) }
    val togetherState by vm.togetherState.collectAsState()

    LaunchedEffect(Unit) {
        hasOverlayPerm = DynamicIslandManager.hasOverlayPermission(context)
        vm.refreshBlockedItems()
        vm.refreshBackups()
        vm.refreshAudioSources()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // --- Sticky Clean Header + Sela Desktop Tab Bar ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Kembali", tint = tokens.text)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Pengaturan",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = tokens.text,
                    fontSize = 20.sp,
                )
                Text(
                    text = "Sela Studio · v${BuildConfig.VERSION_NAME}",
                    color = tokens.textMuted,
                    fontSize = 11.5.sp,
                )
            }
        }

        // Crisp Horizontal Tab Pill Bar
        val tabListState = rememberLazyListState()
        LaunchedEffect(activeTab) {
            tabListState.animateScrollToItem(activeTab.ordinal)
        }
        LazyRow(
            state = tabListState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(SettingsTab.entries) { tab ->
                val selected = activeTab == tab
                val bg by animateColorAsState(
                    targetValue = if (selected) Color.White else Color(0xFF1A1C22),
                    animationSpec = tween(180, easing = SelaEaseOut),
                    label = "setTabBg",
                )
                val fg by animateColorAsState(
                    targetValue = if (selected) Color(0xFF0E1014) else tokens.text.copy(alpha = 0.84f),
                    animationSpec = tween(160),
                    label = "setTabFg",
                )
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(bg)
                        .border(
                            1.dp,
                            if (selected) Color.White else Color.White.copy(alpha = 0.10f),
                            CircleShape,
                        )
                        .selaClickable(pressedScale = 0.93f) { activeTab = tab }
                        .padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(tab.icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.5.dp))
                    Text(
                        text = tab.label,
                        color = fg,
                        fontSize = 11.8.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        // --- Smooth Direction-Aware Tab Body ---
        AnimatedContent(
            targetState = activeTab,
            transitionSpec = {
                val forward = targetState.ordinal >= initialState.ordinal
                (fadeIn(tween(200, easing = SelaEaseOut)) +
                    slideInHorizontally(tween(220, easing = SelaEaseOut)) { w -> if (forward) w / 12 else -w / 12 })
                    .togetherWith(
                        fadeOut(tween(140)) +
                            slideOutHorizontally(tween(160)) { w -> if (forward) -w / 16 else w / 16 },
                    )
            },
            label = "settingsTabBody",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { tab ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 44.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (tab) {
                    SettingsTab.APPEARANCE -> {
                        item(key = "tpl") {
                            SettingsCard(title = "Tema Warna") {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(end = 6.dp),
                                ) {
                                    items(SELA_THEME_TEMPLATES) { tpl ->
                                        val active = settings.appearance.themePreset == tpl.id
                                        Column(
                                            modifier = Modifier
                                                .width(96.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(parseHexColor(tpl.bgHex, tokens.bg))
                                                .border(
                                                    width = if (active) 2.dp else 1.dp,
                                                    color = if (active) Color.White else tokens.border,
                                                    shape = RoundedCornerShape(14.dp),
                                                )
                                                .selaClickable(pressedScale = 0.95f) {
                                                    vm.updateSettings { s ->
                                                        s.copy(
                                                            appearance = s.appearance.copy(
                                                                themePreset = tpl.id,
                                                                accent = tpl.accentHex,
                                                                background = tpl.bgHex,
                                                                radius = tpl.radius,
                                                            ),
                                                        )
                                                    }
                                                }
                                                .padding(10.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(20.dp)
                                                    .clip(CircleShape)
                                                    .background(parseHexColor(tpl.accentHex, tokens.accent)),
                                            )
                                            Spacer(Modifier.height(8.dp))
                                            Text(tpl.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }

                        item(key = "layout_style") {
                            SettingsCard(title = "Tata Letak & Cover Pemutar") {
                                OptionPillGroup(
                                    label = "Gaya Cover Artwork",
                                    options = listOf("rounded" to "Klasik", "vinyl" to "Vinyl Sleeve", "disc" to "Spinning Disc"),
                                    selected = settings.appearance.coverStyle,
                                    onSelect = { id -> vm.updateSettings { it.copy(appearance = it.appearance.copy(coverStyle = id)) } },
                                )
                                Spacer(Modifier.height(14.dp))
                                OptionPillGroup(
                                    label = "Kerapatan Home",
                                    options = listOf("classic" to "Klasik", "compact" to "Ringkas", "editorial" to "Editorial"),
                                    selected = settings.appearance.layoutStyle,
                                    onSelect = { id -> vm.updateSettings { it.copy(appearance = it.appearance.copy(layoutStyle = id)) } },
                                )
                                Spacer(Modifier.height(14.dp))
                                OptionPillGroup(
                                    label = "Gaya Progress Bar",
                                    options = listOf("minimal" to "Minimalis", "glow" to "Neon Glow", "waveform" to "Waveform"),
                                    selected = settings.appearance.scrubberStyle,
                                    onSelect = { id -> vm.updateSettings { it.copy(appearance = it.appearance.copy(scrubberStyle = id)) } },
                                )
                                Spacer(Modifier.height(14.dp))
                                OptionPillGroup(
                                    label = "Tipografi Studio",
                                    options = listOf("modern" to "Modern", "editorial" to "Editorial", "mono" to "Mono"),
                                    selected = settings.appearance.fontPreset,
                                    onSelect = { id -> vm.updateSettings { it.copy(appearance = it.appearance.copy(fontPreset = id)) } },
                                )
                            }
                        }

                        item(key = "visual_switches") {
                            SettingsCard(title = "Efek Visual") {
                                SettingsSwitchRow(
                                    title = "Adaptive Artwork Accent",
                                    subtitle = "Aksen dan glow otomatis mengikuti warna dominan sampul lagu aktif.",
                                    checked = settings.appearance.adaptiveAccent,
                                    onCheckedChange = { v -> vm.updateSettings { it.copy(appearance = it.appearance.copy(adaptiveAccent = v)) } },
                                )
                                SettingsSwitchRow(
                                    title = "Animasi Mulus 120Hz",
                                    subtitle = "Equalizer hidup, rotasi piringan hitam, dan transisi spring.",
                                    checked = settings.appearance.animations,
                                    onCheckedChange = { v -> vm.updateSettings { it.copy(appearance = it.appearance.copy(animations = v)) } },
                                )
                            }
                        }
                    }

                    SettingsTab.AUDIO -> {
                        item(key = "eq_card") {
                            SettingsCard(title = "Studio Equalizer & Bass Boost") {
                                Text("Preset Equalizer Hardware", color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                Spacer(Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    listOf(
                                        "flat" to "Flat",
                                        "bass" to "Bass Boost",
                                        "vocal" to "Vocal",
                                        "pop" to "Pop",
                                        "rock" to "Rock",
                                        "lofi" to "Lo-Fi",
                                        "concert" to "Concert",
                                    ).forEach { (id, label) ->
                                        val active = eqPreset == id
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(if (active) Color.White else tokens.surfaceElevated)
                                                .border(1.dp, if (active) Color.White else tokens.border, CircleShape)
                                                .selaClickable(pressedScale = 0.93f) { vm.setEqPreset(id) }
                                                .padding(horizontal = 13.dp, vertical = 7.dp),
                                        ) {
                                            Text(
                                                text = label,
                                                color = if (active) Color(0xFF0E1014) else tokens.text,
                                                fontSize = 12.sp,
                                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Bass Boost", color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                    Text("$bassBoost%", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                                Slider(
                                    value = bassBoost.toFloat(),
                                    onValueChange = { vm.setBassBoost(it.roundToInt()) },
                                    valueRange = 0f..100f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = Color.White,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                                    ),
                                )
                            }
                        }

                        item(key = "vibe_speed") {
                            SettingsCard(title = "Mode Vibe & Kecepatan Putar") {
                                OptionPillGroup(
                                    label = "Vibe Preset",
                                    options = listOf("normal" to "Normal", "slowed" to "Slowed", "nightcore" to "Nightcore"),
                                    selected = audioVibe,
                                    onSelect = { vm.setAudioVibe(it) },
                                )
                                Spacer(Modifier.height(12.dp))
                                Text("Kecepatan Kustom", color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                Spacer(Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    listOf(0.75f, 0.9f, 1.0f, 1.15f, 1.25f, 1.5f).forEach { sp ->
                                        val active = audioVibe == "normal" && abs(playbackSpeed - sp) < 0.01f
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(if (active) Color.White else tokens.surfaceElevated)
                                                .border(1.dp, if (active) Color.White else tokens.border, CircleShape)
                                                .selaClickable(pressedScale = 0.93f) { vm.setPlaybackSpeed(sp) }
                                                .padding(horizontal = 12.dp, vertical = 7.dp),
                                        ) {
                                            Text(
                                                text = String.format(Locale.US, "%.2gx", sp),
                                                color = if (active) Color(0xFF0E1014) else tokens.text,
                                                fontSize = 12.sp,
                                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        item(key = "multi_source_lossless") {
                            SettingsCard(
                                title = if (isEn) "Audio Sources & Lossless (Multi-Source)" else "Sumber Audio & Lossless (Multi-Source)",
                            ) {
                                Text(
                                    text = if (isEn) {
                                        "Checked in parallel: Personal Navidrome/Jellyfin & Addon FLAC → Internet Archive FLAC → JioSaavn 320k → Audius 320k → YouTube Opus."
                                    } else {
                                        "Dicek paralel otomatis: Server Navidrome/Jellyfin & Addon FLAC → Internet Archive FLAC → JioSaavn 320k → Audius 320k → YouTube Opus."
                                    },
                                    color = tokens.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                )
                                Spacer(Modifier.height(10.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    audioSources.forEach { src ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(tokens.surfaceElevated.copy(alpha = 0.72f))
                                                .border(1.dp, tokens.border, RoundedCornerShape(14.dp))
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(src.label, color = tokens.text, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    text = when (src.kind) {
                                                        "youtube" -> if (isEn) "Always active fallback" else "Fallback utama selalu aktif"
                                                        "archive" -> "True Lossless FLAC 16/24-bit · Built-in"
                                                        "jiosaavn" -> "320 kbps AAC Hi-Fi · Built-in"
                                                        "audius" -> "320 kbps Hi-Fi (EDM/Indie) · Built-in"
                                                        "subsonic" -> "Navidrome/Subsonic · ${src.baseUrl}"
                                                        "jellyfin" -> "Jellyfin · ${src.baseUrl}"
                                                        else -> src.baseUrl
                                                    },
                                                    color = tokens.textMuted,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (src.kind in setOf("addon", "subsonic", "jellyfin")) {
                                                IconButton(
                                                    onClick = { vm.removeAudioSource(src.id) },
                                                    modifier = Modifier.size(32.dp),
                                                ) {
                                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Hapus", tint = tokens.danger, modifier = Modifier.size(18.dp))
                                                }
                                            }
                                            Switch(
                                                checked = src.enabled,
                                                enabled = src.kind != "youtube",
                                                onCheckedChange = { vm.toggleAudioSource(src.id, it) },
                                                colors = SwitchDefaults.colors(checkedThumbColor = tokens.onAccent, checkedTrackColor = tokens.accent),
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                FilledTonalButton(
                                    onClick = { showAddAddonDialog = true },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = tokens.accent,
                                        contentColor = tokens.onAccent,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = if (isEn) "Add Lossless Server (Addon / Navidrome / Jellyfin)" else "Tambah Server Lossless (Addon / Navidrome / Jellyfin)",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                    )
                                }
                            }
                        }

                        item(key = "stream_quality") {
                            SettingsCard(title = if (isEn) "Streaming, Crossfade & Canvas" else "Streaming, Crossfade & Canvas") {
                                OptionPillGroup(
                                    label = if (isEn) "Wi-Fi Audio Quality" else "Kualitas Audio (Wi-Fi)",
                                    options = listOf(
                                        "lossless" to "Lossless",
                                        "high" to if (isEn) "High" else "Tinggi",
                                        "standard" to if (isEn) "Standard" else "Standar",
                                        "saver" to if (isEn) "Saver" else "Hemat",
                                    ),
                                    selected = settings.wifiQuality,
                                    onSelect = { q ->
                                        vm.updateSettings { it.copy(wifiQuality = q) }
                                        vm.showToast(if (isEn) "Wi-Fi quality set to $q" else "Kualitas Wi-Fi diatur ke $q")
                                    },
                                )
                                Spacer(Modifier.height(12.dp))
                                OptionPillGroup(
                                    label = if (isEn) "Cellular Audio Quality" else "Kualitas Audio (Data Seluler)",
                                    options = listOf(
                                        "lossless" to "Lossless",
                                        "high" to if (isEn) "High" else "Tinggi",
                                        "standard" to if (isEn) "Standard" else "Standar",
                                        "saver" to if (isEn) "Saver" else "Hemat",
                                    ),
                                    selected = settings.mobileQuality,
                                    onSelect = { q ->
                                        vm.updateSettings { it.copy(mobileQuality = q) }
                                        vm.showToast(if (isEn) "Cellular quality set to $q" else "Kualitas seluler diatur ke $q")
                                    },
                                )
                                Spacer(Modifier.height(14.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(if (isEn) "Crossfade" else "Crossfade Antar Lagu", color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                    Text(
                                        text = if (settings.crossfadeSec == 0) (if (isEn) "Off" else "Mati") else "${settings.crossfadeSec}s",
                                        color = tokens.accent,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                    )
                                }
                                Slider(
                                    value = settings.crossfadeSec.toFloat(),
                                    onValueChange = { vm.updateSettings { s -> s.copy(crossfadeSec = it.roundToInt().coerceIn(0, 12)) } },
                                    valueRange = 0f..12f,
                                    steps = 11,
                                    colors = SliderDefaults.colors(thumbColor = tokens.accent, activeTrackColor = tokens.accent),
                                )
                                SettingsSwitchRow(
                                    title = if (isEn) "AutoMix (Smart Transitions)" else "AutoMix (Transisi Pintar)",
                                    subtitle = if (isEn) "Equal-power cosine S-curve transitions between tracks." else "Transisi kurva equal-power (S-curve) halus otomatis antar lagu.",
                                    checked = settings.automix,
                                    onCheckedChange = { v -> vm.updateSettings { it.copy(automix = v) } },
                                )
                                SettingsSwitchRow(
                                    title = if (isEn) "Loudness Normalization" else "Normalisasi Volume (Loudness)",
                                    subtitle = if (isEn) "Keep volume balanced across tracks and sources." else "Menjaga kenyaringan tetap seimbang antar lagu & sumber.",
                                    checked = settings.normalizeLoudness,
                                    onCheckedChange = { v -> vm.updateSettings { it.copy(normalizeLoudness = v) } },
                                )
                                SettingsSwitchRow(
                                    title = if (isEn) "Animated Album Canvas" else "Animated Album Canvas (Apple Music)",
                                    subtitle = if (isEn) "Show looping motion artwork on Now Playing when available." else "Tampilkan sampul album bergerak di Now Playing jika tersedia.",
                                    checked = settings.animatedCanvas,
                                    onCheckedChange = { v -> vm.updateSettings { it.copy(animatedCanvas = v) } },
                                )
                                SettingsSwitchRow(
                                    title = if (isEn) "Skip Silence" else "Lewati Bagian Hening (Skip Silence)",
                                    subtitle = if (isEn) "Automatically trim long quiet intros and outros." else "Mempercepat jeda hening panjang di awal atau akhir lagu secara otomatis.",
                                    checked = skipSilence,
                                    onCheckedChange = { vm.setSkipSilence(it) },
                                )
                                SettingsSwitchRow(
                                    title = if (isEn) "Record Listening History" else "Catat Riwayat Putar",
                                    subtitle = if (isEn) "Save plays for Sela Replay & Smart Mixes." else "Simpan lagu yang diputar untuk Sela Replay & Mix Pintar.",
                                    checked = settings.recordHistory,
                                    onCheckedChange = { v -> vm.updateSettings { it.copy(recordHistory = v) } },
                                )
                            }
                        }
                    }

                    SettingsTab.FEATURES -> {
                        item(key = "listen_together_card") {
                            SettingsCard(title = if (isEn) "Listen Together" else "Dengar Bareng (Real-Time)") {
                                Text(
                                    text = if (togetherState.active) {
                                        if (isEn) "Connected to Room ${togetherState.roomCode} (${togetherState.listeners.size} listeners)"
                                        else "Terhubung ke Room ${togetherState.roomCode} (${togetherState.listeners.size} pendengar)"
                                    } else {
                                        if (isEn) "Join a Sela Desktop room via invite link or code to listen in sync with live chat."
                                        else "Gabung ke room Sela Desktop lewat link undangan atau kode room untuk dengar bareng & obrolan langsung."
                                    },
                                    color = if (togetherState.active) Color(0xFF6EE7B7) else tokens.textMuted,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                )
                                Spacer(Modifier.height(10.dp))
                                Button(
                                    onClick = { showTogetherSheet = true },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = tokens.accent,
                                        contentColor = tokens.onAccent,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.Rounded.Groups, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        text = if (togetherState.active) {
                                            if (isEn) "Open Active Room" else "Buka Room Aktif"
                                        } else {
                                            if (isEn) "Join Listen Together Room" else "Buka Dengar Bareng"
                                        },
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }

                        item(key = "island_card") {
                            SettingsCard(title = "Dynamic Island (Luar Aplikasi)") {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (hasOverlayPerm) Color(0xFF4ADE80).copy(alpha = 0.16f) else tokens.danger.copy(alpha = 0.16f),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(if (hasOverlayPerm) Color(0xFF4ADE80) else tokens.danger),
                                            )
                                            Text(
                                                text = if (hasOverlayPerm) "Izin Overlay Aktif" else "Butuh Izin Overlay",
                                                color = if (hasOverlayPerm) Color(0xFF86EFAC) else tokens.danger,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                                SettingsSwitchRow(
                                    title = "Aktifkan Dynamic Island",
                                    subtitle = "Muncul melayang di kamera punch-hole saat kamu keluar dari Sela sambil memutar musik.",
                                    checked = settings.dynamicIsland,
                                    onCheckedChange = { enabled ->
                                        vm.updateSettings { it.copy(dynamicIsland = enabled) }
                                        if (enabled && !DynamicIslandManager.hasOverlayPermission(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                            val intent = Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}"),
                                            )
                                            context.startActivity(intent)
                                        }
                                    },
                                )
                                if (settings.dynamicIsland && !hasOverlayPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                    Spacer(Modifier.height(8.dp))
                                    Button(
                                        onClick = {
                                            val intent = Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}"),
                                            )
                                            context.startActivity(intent)
                                        },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                                    ) {
                                        Text("Izinkan Tampil di Atas Aplikasi Lain", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                                    }
                                }
                                if (settings.dynamicIsland) {
                                    Spacer(Modifier.height(10.dp))
                                    Text("Posisi vertikal kamera (Punch-hole): ${offsetDp}dp", color = tokens.textMuted, fontSize = 12.5.sp)
                                    Slider(
                                        value = offsetDp.toFloat(),
                                        onValueChange = {
                                            offsetDp = it.toInt()
                                            DynamicIslandManager.setOffsetY(context, offsetDp)
                                        },
                                        valueRange = -4f..24f,
                                        colors = SliderDefaults.colors(
                                            thumbColor = Color.White,
                                            activeTrackColor = Color.White,
                                            inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                                        ),
                                    )
                                }
                            }
                        }

                        item(key = "lang_card") {
                            SettingsCard(title = "Bahasa Antarmuka") {
                                OptionPillGroup(
                                    label = "Bahasa",
                                    options = listOf("id" to "Indonesia", "en" to "English"),
                                    selected = if (settings.language == "en") "en" else "id",
                                    onSelect = { lang -> vm.updateSettings { it.copy(language = lang) } },
                                )
                            }
                        }

                        item(key = "blocked_card") {
                            SettingsCard(title = "Daftar Blokir (${blockedItems.size})") {
                                if (blockedItems.isEmpty()) {
                                    Text("Belum ada lagu atau artis yang diblokir.", color = tokens.textMuted, fontSize = 12.5.sp)
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        blockedItems.forEach { item ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(tokens.surfaceElevated.copy(alpha = 0.7f))
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(item.label, color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(if (item.kind == "artist") "Artis diblokir" else "Lagu diblokir", color = tokens.textMuted, fontSize = 11.sp)
                                                }
                                                TextButton(onClick = { vm.unblockItem(item.kind, item.key) }) {
                                                    Text("Buka", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsTab.DATA -> {
                        item(key = "lan_sync") {
                            SettingsCard(title = "Sinkronisasi Wi-Fi LAN (PC & HP)") {
                                Text(
                                    "Sinkronkan playlist & lagu disukai langsung antar Sela Desktop dan Android dalam 1 jaringan Wi-Fi tanpa akun.",
                                    color = tokens.textMuted,
                                    fontSize = 12.sp,
                                )
                                Spacer(Modifier.height(10.dp))
                                if (syncHost != null) {
                                    val h = syncHost!!
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = 0.08f))
                                            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text("Server Aktif · Siap Ditarik", color = Color(0xFF86EFAC), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                        Text("Alamat: ${h.address}", color = tokens.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Text("PIN: ${h.pin}", color = tokens.text, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                                        Text("${h.playlistCount} playlist · ${h.likedCount} lagu disukai", color = tokens.textMuted, fontSize = 11.5.sp)
                                        Spacer(Modifier.height(4.dp))
                                        OutlinedButton(
                                            onClick = { vm.stopLanSyncHost() },
                                            shape = CircleShape,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.danger.copy(alpha = 0.5f)),
                                        ) {
                                            Text("Hentikan Server", color = tokens.danger, fontSize = 12.sp)
                                        }
                                    }
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { showSyncDialog = true },
                                            shape = CircleShape,
                                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Tarik dari PC", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { vm.startLanSyncHost() },
                                            shape = CircleShape,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.border),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Bagikan (Host)", color = tokens.text, fontSize = 12.5.sp)
                                        }
                                    }
                                }
                            }
                        }

                        item(key = "backup_card") {
                            SettingsCard(title = "Cadangan Otomatis (Auto-Backup)") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${backups.size} cadangan tersimpan",
                                        color = tokens.textMuted,
                                        fontSize = 12.5.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                    FilledTonalButton(
                                        onClick = { vm.createBackupNow() },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = tokens.surfaceElevated, contentColor = tokens.text),
                                    ) {
                                        Icon(Icons.Rounded.Backup, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Cadangkan", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                if (backups.isNotEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        backups.forEach { bk ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(tokens.surfaceElevated.copy(alpha = 0.7f))
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(dateFmt.format(Date(bk.createdAt * 1000L)), color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                                                    Text("${bk.playlistCount} playlist · ${bk.likedCount} disukai", color = tokens.textMuted, fontSize = 11.sp)
                                                }
                                                TextButton(onClick = { vm.restoreBackup(bk.filename) }) {
                                                    Text("Pulihkan", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item(key = "privacy_card") {
                            SettingsCard(title = "Privasi & Pembersihan Data") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { confirmResetHome = true },
                                        shape = CircleShape,
                                        border = androidx.compose.foundation.BorderStroke(1.dp, tokens.border),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("Reset Home", color = tokens.text, fontSize = 12.5.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { confirmClearHistory = true },
                                        shape = CircleShape,
                                        border = androidx.compose.foundation.BorderStroke(1.dp, tokens.danger.copy(alpha = 0.5f)),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("Hapus Riwayat", color = tokens.danger, fontSize = 12.5.sp)
                                    }
                                }
                            }
                        }

                        item(key = "about_card") {
                            SettingsCard(title = "Tentang Sela") {
                                Text("Sela Native Android · v${BuildConfig.VERSION_NAME}", color = tokens.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text("Jetpack Compose + Media3 ExoPlayer + Rust Core", color = tokens.textMuted, fontSize = 12.5.sp)
                                Spacer(Modifier.height(10.dp))
                                FilledTonalButton(
                                    onClick = { vm.checkUpdate(notifyIfLatest = true) },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                                ) {
                                    Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Cek Pembaruan (In-App)", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showTogetherSheet) {
        ListenTogetherSheet(
            vm = vm,
            isEn = isEn,
            onDismiss = { showTogetherSheet = false },
        )
    }

    if (showAddAddonDialog) {
        AddAddonSourceDialog(
            vm = vm,
            isEn = isEn,
            onDismiss = { showAddAddonDialog = false },
        )
    }

    if (confirmClearHistory) {
        SelaConfirmDialog(
            title = "Hapus riwayat putar",
            message = "Hapus semua riwayat dengar? Tindakan ini tidak dapat dibatalkan.",
            confirmLabel = "Hapus riwayat",
            isDanger = true,
            onConfirm = { vm.deleteHistory() },
            onDismiss = { confirmClearHistory = false },
        )
    }

    if (confirmResetHome) {
        SelaConfirmDialog(
            title = "Reset aktivitas Home",
            message = "Reset personalisasi Home lokal agar rekomendasi dimulai ulang?",
            confirmLabel = "Reset",
            isDanger = false,
            onConfirm = { vm.resetHomeActivity() },
            onDismiss = { confirmResetHome = false },
        )
    }

    if (showSyncDialog) {
        var addr by remember { mutableStateOf("") }
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSyncDialog = false },
            containerColor = tokens.surface,
            title = { Text("Tarik Data dari Desktop (Wi-Fi)", fontWeight = FontWeight.Bold, color = tokens.text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = addr, onValueChange = { addr = it }, label = { Text("Alamat IP:Port") }, singleLine = true)
                    OutlinedTextField(value = pin, onValueChange = { pin = it }, label = { Text("PIN 6 digit") }, singleLine = true)
                }
            },
            dismissButton = { TextButton(onClick = { showSyncDialog = false }) { Text("Batal") } },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            runCatching { vm.pullLanSync(addr, pin) }
                                .onSuccess { vm.showToast("Sinkron selesai: $it"); showSyncDialog = false }
                                .onFailure { vm.showToast(it.message ?: "Sinkronisasi gagal") }
                        }
                    },
                    shape = CircleShape,
                ) { Text("Sinkronkan") }
            },
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalSelaTokens.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(tokens.surface.copy(alpha = 0.88f))
            .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(18.dp))
            .padding(16.dp),
    ) {
        Text(
            text = title.uppercase(Locale.getDefault()),
            color = tokens.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp,
        )
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val tokens = LocalSelaTokens.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(subtitle, color = tokens.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0E1014),
                checkedTrackColor = Color.White,
                uncheckedTrackColor = Color.White.copy(alpha = 0.14f),
            ),
        )
    }
}

@Composable
private fun OptionPillGroup(
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val tokens = LocalSelaTokens.current
    Column {
        Text(label, color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
        Spacer(Modifier.height(7.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            options.forEach { (id, text) ->
                val active = selected == id
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (active) Color.White else tokens.surfaceElevated)
                        .border(1.dp, if (active) Color.White else Color.White.copy(alpha = 0.10f), CircleShape)
                        .selaClickable(pressedScale = 0.94f) { onSelect(id) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = text,
                        color = if (active) Color(0xFF0E1014) else tokens.text,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
