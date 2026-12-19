package app.sela.android.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import app.sela.android.model.CommunityPlaylist
import app.sela.android.model.ListenEntry
import app.sela.android.model.Track
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.SelaArtwork
import app.sela.android.ui.components.SelaEaseOut
import app.sela.android.ui.components.SelaTrackRow
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.theme.LocalSelaTokens
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@UnstableApi
@Composable
fun CommunityScreen(
    vm: SelaViewModel,
    initialPlaylist: CommunityPlaylist? = null,
    onConsumeInitialPlaylist: () -> Unit = {},
    onTrackMenu: (Track) -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val playlists by vm.community.collectAsState()
    val playback by vm.playback.collectAsState()
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<CommunityPlaylist?>(null) }
    var selectedTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var loadingTracks by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (playlists.isEmpty()) vm.loadCommunity("")
    }

    LaunchedEffect(initialPlaylist) {
        if (initialPlaylist != null) {
            selected = initialPlaylist
            onConsumeInitialPlaylist()
            loadingTracks = true
            selectedTracks = vm.loadCommunityTracks(initialPlaylist.id)
            loadingTracks = false
        }
    }

    AnimatedContent(
        targetState = selected,
        transitionSpec = {
            (fadeIn(tween(220, easing = SelaEaseOut)) + slideInHorizontally(tween(240, easing = SelaEaseOut)) { if (targetState != null) it / 10 else -it / 10 })
                .togetherWith(fadeOut(tween(160)) + slideOutHorizontally(tween(180)) { if (targetState != null) -it / 12 else it / 12 })
        },
        label = "commTransition",
    ) { pl ->
        if (pl != null) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().statusBarsPadding(),
                contentPadding = PaddingValues(top = 74.dp, bottom = 166.dp),
            ) {
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.07f))
                                .selaClickable(pressedScale = 0.92f) { selected = null }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Kembali", tint = tokens.text, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Kembali", color = tokens.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SelaArtwork(url = pl.thumbnail ?: "", cornerRadius = 14.dp, cropYoutubeBars = false, modifier = Modifier.size(92.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pl.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tokens.text)
                                Text(pl.author ?: "Komunitas YouTube Music", color = tokens.textMuted, fontSize = 13.sp)
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item {
                                Button(
                                    onClick = { vm.playTracksNow(selectedTracks, shuffle = false) },
                                    enabled = selectedTracks.isNotEmpty(),
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Putar semua", fontWeight = FontWeight.Bold)
                                }
                            }
                            item {
                                OutlinedButton(
                                    onClick = { vm.playTracksNow(selectedTracks, shuffle = true) },
                                    enabled = selectedTracks.size > 1,
                                    shape = CircleShape,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                                ) {
                                    Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Acak", color = Color.White)
                                }
                            }
                            item {
                                OutlinedButton(
                                    onClick = { vm.saveCommunityPlaylist(pl.id, pl.title) },
                                    shape = CircleShape,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                                ) {
                                    Text("Simpan ke koleksi", color = Color.White)
                                }
                            }
                        }
                    }
                }
                if (loadingTracks) {
                    item {
                        Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = tokens.accent)
                        }
                    }
                } else {
                    itemsIndexed(selectedTracks, key = { idx, t -> "ct_${idx}_${t.id}" }) { idx, track ->
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                            SelaTrackRow(
                                track = track,
                                index = idx,
                                isActive = playback.track?.id == track.id,
                                isPlaying = playback.isPlaying,
                                isLiked = vm.isLiked(track.id),
                                glassCard = false,
                                onPlay = { vm.playTrack(track) },
                                onToggleLike = { vm.toggleLike(track) },
                                onMenu = { onTrackMenu(track) },
                            )
                            if (idx < selectedTracks.lastIndex) {
                                HorizontalDivider(
                                    color = Color.White.copy(alpha = 0.055f),
                                    thickness = 0.5.dp,
                                    modifier = Modifier.padding(start = 86.dp, end = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // --- Exact WebView Android Community: Pill Search + 2-Column Rounded Glass Cards (`.community-grid`) ---
            LazyColumn(
                modifier = Modifier.fillMaxSize().statusBarsPadding(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 74.dp, bottom = 166.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "comm_head") {
                    Column {
                        Text(
                            text = "Playlist komunitas",
                            style = MaterialTheme.typography.headlineSmall,
                            fontSize = 25.sp,
                            fontWeight = FontWeight.Bold,
                            color = tokens.text,
                        )
                        Text(
                            text = "Temukan musik pilihan pendengar YouTube Music.",
                            color = tokens.textMuted,
                            fontSize = 13.sp,
                        )
                    }
                }

                item(key = "comm_search") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(Color(0xDB1B1D22))
                                .border(1.dp, Color.White.copy(alpha = 0.10f), CircleShape)
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                if (query.isEmpty()) {
                                    Text("Cari mood, genre, atau playlist…", color = tokens.textMuted, fontSize = 13.5.sp)
                                }
                                BasicTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    singleLine = true,
                                    textStyle = TextStyle(color = tokens.text, fontSize = 14.sp),
                                    cursorBrush = SolidColor(tokens.accent),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { vm.loadCommunity(query) }),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White)
                                .selaClickable(pressedScale = 0.92f) { vm.loadCommunity(query) }
                                .padding(horizontal = 18.dp, vertical = 11.dp),
                        ) {
                            Text("Cari", color = Color(0xFF0E1014), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Quick Mood / Genre Discovery Chips for Community Playlists
                item(key = "comm_mood_chips") {
                    val moods = listOf("Populer" to "", "Santai" to "chill vibes", "Galau" to "lagu galau indonesia", "Indie ID" to "indie indonesia", "Lo-Fi" to "lofi study", "Workout" to "workout gym")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        items(moods) { (label, q) ->
                            val active = query.equals(q, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (active) Color.White else Color(0xFF1A1C22))
                                    .border(1.dp, if (active) Color.White else Color.White.copy(alpha = 0.10f), CircleShape)
                                    .selaClickable(pressedScale = 0.93f) {
                                        query = q
                                        vm.loadCommunity(q)
                                    }
                                    .padding(horizontal = 13.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = label,
                                    color = if (active) Color(0xFF0E1014) else tokens.text.copy(alpha = 0.85f),
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                itemsIndexed(playlists.chunked(2), key = { rowIdx, _ -> "cgrid_$rowIdx" }) { _, pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        pair.forEach { item ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(tokens.surface.copy(alpha = 0.82f))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                    .selaClickable(pressedScale = 0.97f) {
                                        selected = item
                                        scope.launch {
                                            loadingTracks = true
                                            selectedTracks = vm.loadCommunityTracks(item.id)
                                            loadingTracks = false
                                        }
                                    }
                                    .padding(10.dp),
                            ) {
                                SelaArtwork(
                                    url = item.thumbnail ?: "",
                                    cornerRadius = 11.dp,
                                    cropYoutubeBars = false,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = item.title,
                                    color = tokens.text,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.5.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    lineHeight = 17.sp,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = listOfNotNull(item.author, item.count).joinToString(" · "),
                                    color = tokens.textMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@UnstableApi
@Composable
fun HistoryScreen(
    vm: SelaViewModel,
    onTrackMenu: (Track) -> Unit,
    onOpenChannel: (name: String, videoId: String?) -> Unit = { _, _ -> },
) {
    val tokens = LocalSelaTokens.current
    val context = LocalContext.current
    val history by vm.history.collectAsState()
    val replay by vm.replayStats.collectAsState()
    val replayLoading by vm.replayLoading.collectAsState()
    val playback by vm.playback.collectAsState()

    var activeTab by remember { mutableStateOf("history") } // history | replay
    var replayRange by remember { mutableStateOf("month") } // week | month | all

    LaunchedEffect(Unit) { vm.refreshHistory() }
    LaunchedEffect(activeTab, replayRange) {
        if (activeTab == "replay") vm.loadReplayStats(replayRange)
    }

    val groupedHistory = remember(history) { groupHistoryByDay(history) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 74.dp, bottom = 166.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "hist_head") {
            Column {
                Text(
                    text = if (activeTab == "replay") "Sela Replay" else "Riwayat putar",
                    style = MaterialTheme.typography.headlineSmall,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.text,
                )
                Text(
                    text = if (activeTab == "replay") "Statistik mendengarkan pribadimu di perangkat ini." else "Lagu yang benar-benar mulai diputar di perangkat ini.",
                    color = tokens.textMuted,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("history" to "Riwayat putar", "replay" to "Sela Replay").forEach { (id, label) ->
                        val sel = activeTab == id
                        val bg by animateColorAsState(
                            targetValue = if (sel) Color.White else Color(0xD1181A1F),
                            animationSpec = tween(200, easing = SelaEaseOut),
                            label = "histChipBg",
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(bg)
                                .border(1.dp, if (sel) Color.White else Color.White.copy(alpha = 0.10f), CircleShape)
                                .selaClickable(pressedScale = 0.93f) { activeTab = id }
                                .padding(horizontal = 15.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = label,
                                color = if (sel) Color(0xFF0E1014) else tokens.textMuted,
                                fontSize = 12.8.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        if (activeTab == "history") {
            if (history.isEmpty()) {
                item(key = "hist_empty") {
                    Text(
                        "Belum ada riwayat. Putar lagu dari Home atau pencarian.",
                        color = tokens.textMuted,
                        fontSize = 13.5.sp,
                        modifier = Modifier.padding(vertical = 18.dp),
                    )
                }
            } else {
                // Exact WebView Android History: Grouped by date + Glass Track Cards with right accent relative timestamp
                groupedHistory.forEach { (dayLabel, itemsInDay) ->
                    item(key = "day_$dayLabel") {
                        Text(
                            text = dayLabel,
                            color = tokens.textMuted,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                        )
                    }
                    itemsIndexed(itemsInDay, key = { _, e -> "h_${e.id}" }) { idx, entry ->
                        val track = Track(entry.videoId, entry.title, entry.artist)
                        val rel = formatRelativeTime(entry.playedAt, isFirstToday = dayLabel == "Hari ini" && idx == 0)
                        SelaTrackRow(
                            track = track,
                            isActive = playback.track?.id == track.id,
                            isPlaying = playback.isPlaying,
                            glassCard = true,
                            trailingBadge = rel,
                            onPlay = { vm.playTrack(track) },
                            onMenu = { onTrackMenu(track) },
                        )
                    }
                }
            }
        } else {
            item(key = "replay_range") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) {
                    listOf("week" to "7 Hari", "month" to "30 Hari", "all" to "Semua Waktu").forEach { (id, label) ->
                        val sel = replayRange == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (sel) Color.White else tokens.surface.copy(alpha = 0.82f))
                                .border(1.dp, if (sel) Color.White else Color.White.copy(alpha = 0.08f), CircleShape)
                                .selaClickable(pressedScale = 0.94f) { replayRange = id }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (sel) Color(0xFF0E1014) else tokens.textMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }

            if (replayLoading && replay == null) {
                item(key = "rep_load") {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = tokens.accent)
                    }
                }
            } else if (replay == null || replay!!.totalPlays == 0) {
                item(key = "rep_empty") {
                    Text(
                        "Belum cukup data putar untuk menampilkan Sela Replay pada periode ini.",
                        color = tokens.textMuted,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                val stats = replay!!
                item(key = "rep_kpis") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ReplayStatCard("Total Putar", "${stats.totalPlays}", "lagu diputar", Modifier.weight(1f))
                            ReplayStatCard("Waktu Dengar", "${stats.estimatedMinutes}", "menit estimasi", Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ReplayStatCard("Lagu Unik", "${stats.uniqueTracks}", "judul berbeda", Modifier.weight(1f))
                            ReplayStatCard(
                                "Jam Puncak",
                                stats.peakHour?.let { String.format(Locale.US, "%02d:00", it) } ?: "—",
                                "${stats.uniqueArtists} artis unik",
                                Modifier.weight(1f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            if (stats.topTracks.isNotEmpty()) {
                                Button(
                                    onClick = { vm.playTracksNow(stats.topTracks.map { it.toTrack() }) },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Putar Top Lagu", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    val rangeLabel = when (replayRange) {
                                        "week" -> "7 Hari Terakhir"
                                        "month" -> "30 Hari Terakhir"
                                        else -> "Semua Waktu"
                                    }
                                    val card = buildString {
                                        appendLine("Sela Replay ($rangeLabel)")
                                        appendLine("${stats.totalPlays} putar · ${stats.estimatedMinutes} menit · ${stats.uniqueTracks} lagu unik")
                                        stats.topArtists.firstOrNull()?.let { appendLine("Artis #1: ${it.artist} (${it.plays}x)") }
                                        stats.topTracks.firstOrNull()?.let { appendLine("Lagu #1: ${it.title} (${it.plays}x)") }
                                    }
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, card)
                                    }
                                    runCatching { context.startActivity(Intent.createChooser(send, "Bagikan Sela Replay")) }
                                },
                                shape = CircleShape,
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Bagikan Replay", color = Color.White, fontSize = 12.5.sp)
                            }
                        }
                    }
                }

                if (stats.topArtists.isNotEmpty()) {
                    item(key = "rep_art_head") {
                        Text(
                            "Artis Teratas",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.text,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                    item(key = "rep_art_row") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            itemsIndexed(stats.topArtists, key = { idx, a -> "ta_${idx}_${a.artist}" }) { idx, art ->
                                Column(
                                    modifier = Modifier
                                        .width(126.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(tokens.surface.copy(alpha = 0.82f))
                                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                        .selaClickable(pressedScale = 0.95f) {
                                            onOpenChannel(art.artist, art.coverVideoId.takeIf { it.length == 11 })
                                        }
                                        .padding(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    SelaArtwork(url = art.coverUrl, cornerRadius = 999.dp, modifier = Modifier.size(72.dp))
                                    Spacer(Modifier.height(8.dp))
                                    Text("#${idx + 1} ${art.artist}", color = tokens.text, fontWeight = FontWeight.Bold, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${art.plays}x diputar", color = tokens.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                if (stats.topTracks.isNotEmpty()) {
                    item(key = "rep_trk_head") {
                        Text(
                            "Lagu Paling Sering Diputar",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = tokens.text,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                    itemsIndexed(stats.topTracks, key = { idx, t -> "tt_${idx}_${t.videoId}" }) { idx, tt ->
                        val track = tt.toTrack()
                        SelaTrackRow(
                            track = track,
                            index = idx,
                            isActive = playback.track?.id == track.id,
                            isPlaying = playback.isPlaying,
                            isLiked = vm.isLiked(track.id),
                            glassCard = true,
                            subtitleOverride = "${tt.artist ?: "Sela"} · ${tt.plays}x diputar",
                            onPlay = { vm.playTrack(track) },
                            onToggleLike = { vm.toggleLike(track) },
                            onMenu = { onTrackMenu(track) },
                        )
                    }
                }
            }
        }
    }
}

private fun groupHistoryByDay(rows: List<ListenEntry>): List<Pair<String, List<ListenEntry>>> {
    val calNow = Calendar.getInstance()
    val todayDay = calNow.get(Calendar.DAY_OF_YEAR)
    val todayYear = calNow.get(Calendar.YEAR)
    val fullFmt = SimpleDateFormat("EEEE, d MMMM yyyy", Locale("id", "ID"))

    val map = LinkedHashMap<String, MutableList<ListenEntry>>()
    rows.forEach { row ->
        val c = Calendar.getInstance().apply { timeInMillis = row.playedAt * 1000L }
        val day = c.get(Calendar.DAY_OF_YEAR)
        val year = c.get(Calendar.YEAR)
        val label = when {
            year == todayYear && day == todayDay -> "Hari ini"
            year == todayYear && day == todayDay - 1 -> "Kemarin"
            else -> fullFmt.format(c.time)
        }
        map.getOrPut(label) { mutableListOf() }.add(row)
    }
    return map.entries.map { it.key to it.value }
}

private fun formatRelativeTime(playedAtSec: Long, isFirstToday: Boolean): String {
    val diffMins = ((System.currentTimeMillis() / 1000L - playedAtSec) / 60L).coerceAtLeast(0L)
    if (isFirstToday && diffMins < 5L) return "Sekarang"
    if (diffMins < 60L) return "${diffMins}m"
    if (diffMins < 24L * 60L) return "${diffMins / 60L}j"
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(playedAtSec * 1000L))
}

@Composable
private fun ReplayStatCard(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSelaTokens.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    listOf(tokens.surfaceElevated.copy(alpha = 0.85f), tokens.surface.copy(alpha = 0.82f)),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        Text(label, color = tokens.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(value, color = tokens.accent, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        Text(sub, color = tokens.textMuted, fontSize = 11.sp)
    }
}
