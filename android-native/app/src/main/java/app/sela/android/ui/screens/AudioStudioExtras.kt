package app.sela.android.ui.screens

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.sela.android.model.AudioStreamStats
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.theme.LocalSelaTokens
import kotlinx.coroutines.launch
import java.util.Locale

@UnstableApi
@Composable
fun AnimatedCanvasVideo(
    videoUrl: String,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val canvasPlayer = remember(videoUrl) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ALL
            videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
            setMediaItem(MediaItem.fromUri(videoUrl))
            prepare()
            playWhenReady = isPlaying
        }
    }

    LaunchedEffect(isPlaying, canvasPlayer) {
        canvasPlayer.playWhenReady = isPlaying
    }

    DisposableEffect(canvasPlayer) {
        onDispose {
            runCatching { canvasPlayer.release() }
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).also { tv ->
                canvasPlayer.setVideoTextureView(tv)
            }
        },
        update = { tv ->
            canvasPlayer.setVideoTextureView(tv)
        },
        modifier = modifier,
    )
}

@UnstableApi
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsForNerdsSheet(
    stats: AudioStreamStats,
    isEn: Boolean,
    vm: SelaViewModel? = null,
    track: app.sela.android.model.Track? = null,
    durationSec: Int? = null,
    onDismiss: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    var streamOptions by remember(track?.id) { mutableStateOf<List<app.sela.android.model.StreamOption>>(emptyList()) }
    var loadingOpts by remember(track?.id) { mutableStateOf(false) }

    LaunchedEffect(track?.id) {
        if (vm != null && track != null && !track.isLocal) {
            loadingOpts = true
            streamOptions = vm.listTrackStreamOptions(track, durationSec)
            loadingOpts = false
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.surface,
        contentColor = tokens.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(22.dp))
                Text(
                    text = if (isEn) "Audio Quality & Stream Source" else "Kualitas & Sumber Stream Audio",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = tokens.text,
                )
            }

            Surface(
                shape = CircleShape,
                color = if (stats.isLossless) Color(0xFF10B981).copy(alpha = 0.2f)
                    else if (stats.sourceKind == "jiosaavn" || stats.sourceKind == "audius" || (stats.kbps ?: 0) >= 256) Color(0xFFF59E0B).copy(alpha = 0.2f)
                    else tokens.accent.copy(alpha = 0.16f),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (stats.isLossless) Color(0xFF34D399).copy(alpha = 0.55f)
                    else if (stats.sourceKind == "jiosaavn" || stats.sourceKind == "audius" || (stats.kbps ?: 0) >= 256) Color(0xFFFBBF24).copy(alpha = 0.55f)
                    else tokens.accent.copy(alpha = 0.4f),
                ),
            ) {
                Text(
                    text = stats.qualityLabel.ifBlank { stats.shortBadge },
                    color = if (stats.isLossless) Color(0xFF6EE7B7)
                        else if (stats.sourceKind == "jiosaavn" || stats.sourceKind == "audius" || (stats.kbps ?: 0) >= 256) Color(0xFFFDE68A)
                        else tokens.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }

            Spacer(Modifier.height(2.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(tokens.surfaceElevated.copy(alpha = 0.7f))
                    .border(1.dp, tokens.border, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatRow(if (isEn) "Audio Source" else "Sumber Audio", stats.sourceName)
                StatRow("Codec", stats.codec)
                StatRow(
                    "Bitrate",
                    stats.kbps?.let { "$it kbps" } ?: (if (stats.isLossless) "Lossless VBR" else "—"),
                )
                StatRow(
                    if (isEn) "Sample Rate" else "Sample Rate",
                    stats.sampleRate?.let { String.format(Locale.US, "%.1f kHz", it / 1000.0) } ?: "48.0 kHz",
                )
                StatRow(
                    if (isEn) "Bit Depth" else "Kedalaman Bit",
                    stats.bitDepth?.let { "$it-bit" } ?: "16-bit",
                )
                StatRow(
                    if (isEn) "Lossless Output" else "Status Lossless",
                    if (stats.isLossless) (if (isEn) "True Lossless ✓" else "Lossless Asli ✓")
                    else (if (isEn) "Lossy Stream" else "Stream Kompresi"),
                )
                StatRow(if (isEn) "Network" else "Jaringan", stats.networkLabel)
            }

            if (vm != null && track != null && !track.isLocal) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (isEn) "Switch stream source for this song" else "Pilih sumber stream lagu ini",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.textMuted,
                )
                if (loadingOpts && streamOptions.isEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = tokens.accent)
                        Text(
                            text = if (isEn) "Scanning Lossless / Hi-Fi sources…" else "Mencari versi Lossless / Hi-Fi…",
                            fontSize = 12.5.sp,
                            color = tokens.textMuted,
                        )
                    }
                } else {
                    streamOptions.forEach { opt ->
                        val isActive = stats.sourceKind == opt.sourceKind &&
                            (opt.sourceKind != "addon" || stats.sourceName == opt.sourceName)
                        Surface(
                            onClick = {
                                if (opt.available) {
                                    vm.switchActiveStream(opt)
                                    onDismiss()
                                }
                            },
                            enabled = opt.available,
                            shape = RoundedCornerShape(14.dp),
                            color = if (isActive) tokens.accent.copy(alpha = 0.16f) else tokens.surfaceElevated.copy(alpha = 0.65f),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                when {
                                    isActive -> tokens.accent.copy(alpha = 0.65f)
                                    opt.isLossless -> Color(0xFF34D399).copy(alpha = 0.45f)
                                    else -> tokens.border
                                },
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = opt.sourceName,
                                        color = if (opt.available) tokens.text else tokens.textMuted.copy(alpha = 0.55f),
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = opt.qualityLabel,
                                        color = tokens.textMuted,
                                        fontSize = 11.5.sp,
                                    )
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = when {
                                        isActive -> tokens.accent
                                        opt.isLossless -> Color(0xFF10B981).copy(alpha = 0.24f)
                                        (opt.sourceKind == "jiosaavn" || opt.sourceKind == "audius") && opt.available -> Color(0xFFF59E0B).copy(alpha = 0.24f)
                                        else -> Color.White.copy(alpha = 0.08f)
                                    },
                                ) {
                                    Text(
                                        text = when {
                                            isActive -> if (isEn) "Active" else "Aktif"
                                            opt.isLossless -> "FLAC"
                                            (opt.sourceKind == "jiosaavn" || opt.sourceKind == "audius") && opt.available -> "320k"
                                            !opt.available -> "N/A"
                                            else -> if (isEn) "Pick" else "Pilih"
                                        },
                                        color = when {
                                            isActive -> Color(0xFF0E1014)
                                            opt.isLossless -> Color(0xFF6EE7B7)
                                            (opt.sourceKind == "jiosaavn" || opt.sourceKind == "audius") && opt.available -> Color(0xFFFDE68A)
                                            else -> tokens.textMuted
                                        },
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    val tokens = LocalSelaTokens.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = tokens.textMuted, fontSize = 13.sp)
        Text(value, color = tokens.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@UnstableApi
@Composable
fun AddAddonSourceDialog(
    vm: SelaViewModel,
    isEn: Boolean,
    onDismiss: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf("addon") }
    var label by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var testMsg by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surface,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = if (isEn) "Add Lossless Server" else "Tambah Server Lossless",
                fontWeight = FontWeight.Bold,
                color = tokens.text,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "addon" to "Addon",
                        "subsonic" to "Navidrome",
                        "jellyfin" to "Jellyfin",
                    ).forEach { (id, name) ->
                        val active = kind == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (active) tokens.accent.copy(alpha = 0.24f) else tokens.surfaceElevated)
                                .border(
                                    1.dp,
                                    if (active) tokens.accent else tokens.border,
                                    CircleShape,
                                )
                                .selaClickable(pressedScale = 0.94f) {
                                    kind = id
                                    testMsg = null
                                }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = name,
                                color = if (active) tokens.text else tokens.textMuted,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
                Text(
                    text = when (kind) {
                        "subsonic" -> if (isEn) "Connect Navidrome / OpenSubsonic FLAC server." else "Hubungkan server koleksi FLAC Navidrome / OpenSubsonic."
                        "jellyfin" -> if (isEn) "Connect Jellyfin personal FLAC server using your API Key." else "Hubungkan server musik FLAC Jellyfin dengan API Key."
                        else -> if (isEn) "Paste any custom FLAC/ALAC addon server URL." else "Tempel URL server addon FLAC/ALAC kustom."
                    },
                    color = tokens.textMuted,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(if (isEn) "Name (optional)" else "Nama sumber (opsional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; testMsg = null },
                    label = { Text("URL (https://…)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (kind == "subsonic") {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; testMsg = null },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (kind == "subsonic" || kind == "jellyfin") {
                    OutlinedTextField(
                        value = secret,
                        onValueChange = { secret = it; testMsg = null },
                        label = { Text(if (kind == "jellyfin") "API Key" else "Password") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (url.isBlank() || testing) return@OutlinedButton
                            testing = true
                            testMsg = if (isEn) "Testing…" else "Menguji koneksi…"
                            scope.launch {
                                runCatching {
                                    vm.testAudioSource(
                                        baseUrl = url.trim(),
                                        kind = kind,
                                        username = username.trim().ifBlank { null },
                                        secret = secret.trim().ifBlank { null },
                                    )
                                }
                                    .onSuccess { res ->
                                        testOk = res.ok
                                        testMsg = "${if (res.ok) "✓" else "✕"} ${res.name}: ${res.message}"
                                        if (res.ok && label.isBlank()) label = res.name
                                    }
                                    .onFailure {
                                        testOk = false
                                        testMsg = it.message ?: "Gagal terhubung"
                                    }
                                testing = false
                            }
                        },
                        enabled = url.isNotBlank() && !testing,
                        shape = CircleShape,
                        border = androidx.compose.foundation.BorderStroke(1.dp, tokens.border),
                    ) {
                        Text(if (isEn) "Test Health" else "Uji Koneksi", fontSize = 12.sp, color = tokens.text)
                    }
                }
                if (!testMsg.isNullOrBlank()) {
                    Text(
                        text = testMsg ?: "",
                        color = if (testOk) Color(0xFF86EFAC) else tokens.danger,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isEn) "Cancel" else "Batal", color = tokens.textMuted)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (url.isNotBlank()) {
                        vm.addAddonSource(
                            label = label.trim(),
                            baseUrl = url.trim(),
                            kind = kind,
                            username = username.trim().ifBlank { null },
                            secret = secret.trim().ifBlank { null },
                        )
                        onDismiss()
                    }
                },
                enabled = url.isNotBlank(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.onAccent),
            ) {
                Text(if (isEn) "Add Source" else "Tambah", fontWeight = FontWeight.Bold)
            }
        },
    )
}
