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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import app.sela.android.model.ChannelCollection
import app.sela.android.model.ChannelRelease
import app.sela.android.model.ChannelVideo
import app.sela.android.model.Track
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.SelaArtwork
import app.sela.android.ui.components.SelaEaseOut
import app.sela.android.ui.components.SelaTrackRow
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.theme.LocalSelaTokens
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun ChannelScreen(
    vm: SelaViewModel,
    onBack: () -> Unit,
    onTrackMenu: (Track) -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val context = LocalContext.current
    val profile by vm.channel.collectAsState()
    val loading by vm.channelLoading.collectAsState()
    val playback by vm.playback.collectAsState()
    val scope = rememberCoroutineScope()

    var tab by remember(profile?.channelId, profile?.name) { mutableStateOf("overview") }
    var songQuery by remember(profile?.channelId, profile?.name) { mutableStateOf("") }
    var activeCollection by remember(profile?.channelId, profile?.name) { mutableStateOf<ChannelCollection?>(null) }
    var loadingCollection by remember { mutableStateOf(false) }

    fun openRelease(rel: ChannelRelease) {
        scope.launch {
            loadingCollection = true
            activeCollection = vm.browseChannelCollection(rel.browseId)
            loadingCollection = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.bg),
    ) {
        // Subtle 120fps studio atmospheric glow
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(tokens.accent.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.08f),
                    radius = size.width * 0.95f,
                ),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // --- Clean Floating Top Navigation Header ---
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        if (activeCollection != null) activeCollection = null else onBack()
                    },
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Kembali", tint = tokens.text)
                }
                Text(
                    text = activeCollection?.title ?: profile?.name ?: "Channel Artis",
                    color = tokens.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val shareUrl = profile?.channelUrl
                if (activeCollection == null && !shareUrl.isNullOrBlank()) {
                    IconButton(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "${profile?.name ?: "Artis"} — $shareUrl")
                            }
                            runCatching { context.startActivity(Intent.createChooser(send, "Bagikan Channel")) }
                        },
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = "Bagikan", tint = tokens.textMuted, modifier = Modifier.size(20.dp))
                    }
                }
            }

            if (loading || loadingCollection) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
                        Text(
                            text = if (loadingCollection) "Memuat rilisan…" else "Memuat halaman artis…",
                            color = tokens.textMuted,
                            fontSize = 13.sp,
                        )
                    }
                }
            } else if (activeCollection != null) {
                val col = activeCollection!!
                LazyColumn(contentPadding = PaddingValues(bottom = 166.dp)) {
                    item(key = "col_hero") {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SelaArtwork(
                                    url = col.thumbnail ?: "",
                                    cornerRadius = 16.dp,
                                    cropYoutubeBars = false,
                                    modifier = Modifier
                                        .size(102.dp)
                                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp)),
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("ALBUM / RILISAN", color = tokens.textMuted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp)
                                    Text(col.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tokens.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (!col.subtitle.isNullOrBlank()) {
                                        Text(col.subtitle, color = tokens.textMuted, fontSize = 12.5.sp)
                                    }
                                    Text("${col.tracks.size} lagu", color = tokens.textMuted, fontSize = 12.sp)
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    Button(
                                        onClick = { vm.playTracksNow(col.tracks, shuffle = false) },
                                        enabled = col.tracks.isNotEmpty(),
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Putar semua", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = { vm.playTracksNow(col.tracks, shuffle = true) },
                                        enabled = col.tracks.size > 1,
                                        shape = CircleShape,
                                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                                    ) {
                                        Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Acak", color = Color.White, fontSize = 13.sp)
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = { vm.saveTracksAsPlaylist(col.title, col.tracks) },
                                        enabled = col.tracks.isNotEmpty(),
                                        shape = CircleShape,
                                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                                    ) {
                                        Icon(Icons.Rounded.PlaylistAdd, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Simpan", color = Color.White, fontSize = 13.sp)
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = { vm.batchDownloadOffline(col.tracks) },
                                        enabled = col.tracks.isNotEmpty(),
                                        shape = CircleShape,
                                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Offline", color = Color.White, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                    itemsIndexed(col.tracks, key = { idx, t -> "col_${idx}_${t.id}" }) { idx, track ->
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                            SelaTrackRow(
                                track = track,
                                index = idx,
                                isActive = playback.track?.id == track.id,
                                isPlaying = playback.isPlaying,
                                isLiked = vm.isLiked(track.id),
                                onPlay = { vm.playTrack(track) },
                                onToggleLike = { vm.toggleLike(track) },
                                onMenu = { onTrackMenu(track) },
                            )
                        }
                    }
                }
            } else if (profile != null) {
                val p = profile!!
                val tabs = buildList {
                    add("overview" to "Ikhtisar")
                    add("songs" to "Lagu (${p.tracks.size})")
                    if (p.albums.isNotEmpty() || p.singles.isNotEmpty()) {
                        add("releases" to "Rilisan (${p.albums.size + p.singles.size})")
                    }
                    if (p.videos.isNotEmpty()) {
                        add("videos" to "Video (${p.videos.size})")
                    }
                    add("about" to "Tentang")
                }

                LazyColumn(contentPadding = PaddingValues(bottom = 166.dp)) {
                    // --- Sela Desktop Full-Bleed Artist Banner + Profile Photo Hero ---
                    item(key = "hero") {
                        val heroBanner = p.banner ?: p.avatar ?: p.tracks.firstOrNull()?.artworkUrl
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(tokens.surface)
                                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(22.dp)),
                        ) {
                            // Top full-bleed studio artist banner (clean, crisp, 120fps)
                            if (!heroBanner.isNullOrBlank()) {
                                AsyncImage(
                                    model = heroBanner,
                                    contentDescription = p.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(152.dp)
                                        .align(Alignment.TopCenter),
                                    alpha = 0.82f,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(
                                        Brush.verticalGradient(
                                            0.0f to Color.Black.copy(alpha = 0.15f),
                                            0.40f to Color(0xCC13151B),
                                            0.72f to Color(0xF713151B),
                                            1.0f to Color(0xFF13151B),
                                        ),
                                    ),
                            )
                            Column(modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 74.dp, bottom = 18.dp)) {
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Box(
                                        modifier = Modifier
                                            .size(84.dp)
                                            .clip(CircleShape)
                                            .background(tokens.surfaceElevated)
                                            .border(2.5.dp, Color.White.copy(alpha = 0.30f), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        val avatarSrc = p.avatar ?: p.tracks.firstOrNull()?.artworkUrl
                                        if (!avatarSrc.isNullOrBlank()) {
                                            AsyncImage(
                                                model = avatarSrc,
                                                contentDescription = p.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize().clip(CircleShape),
                                            )
                                        } else {
                                            Text(p.name.take(1).uppercase(), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Spacer(Modifier.width(14.dp))
                                    Column(modifier = Modifier.weight(1f).padding(bottom = 2.dp)) {
                                        Text("YOUTUBE MUSIC ARTIST", color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                        Text(p.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        val stats = listOfNotNull(p.monthlyAudience, p.subscriberCount).joinToString(" · ")
                                        if (stats.isNotBlank()) {
                                            Text(stats, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(14.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    item {
                                        Button(
                                            onClick = { vm.playTracksNow(p.tracks, shuffle = false) },
                                            enabled = p.tracks.isNotEmpty(),
                                            shape = CircleShape,
                                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                                        ) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Putar", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        }
                                    }
                                    item {
                                        OutlinedButton(
                                            onClick = { vm.playTracksNow(p.tracks, shuffle = true) },
                                            enabled = p.tracks.size > 1,
                                            shape = CircleShape,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                                        ) {
                                            Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Acak", color = Color.White, fontSize = 13.sp)
                                        }
                                    }
                                    if (p.tracks.isNotEmpty()) {
                                        item {
                                            OutlinedButton(
                                                onClick = { vm.startSongRadio(p.tracks.first()) },
                                                shape = CircleShape,
                                                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                                            ) {
                                                Icon(Icons.Rounded.Radio, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Radio", color = Color.White, fontSize = 13.sp)
                                            }
                                        }
                                    }
                                    if (p.canSubscribe && !p.channelId.isNullOrBlank()) {
                                        item {
                                            OutlinedButton(
                                                onClick = { vm.toggleChannelSubscribe(p.channelId, !p.subscribed) },
                                                shape = CircleShape,
                                                colors = if (p.subscribed) ButtonDefaults.outlinedButtonColors(containerColor = Color.White.copy(alpha = 0.12f)) else ButtonDefaults.outlinedButtonColors(),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, if (p.subscribed) Color.White else Color.White.copy(alpha = 0.18f)),
                                            ) {
                                                Text(if (p.subscribed) "Disubscribe" else "+ Subscribe", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // --- Crisp Sela Desktop Pill Tab Bar ---
                    item(key = "tabs") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            items(tabs, key = { it.first }) { (id, label) ->
                                val selected = tab == id
                                val bg by animateColorAsState(
                                    targetValue = if (selected) Color.White else Color(0xFF1A1C22),
                                    animationSpec = tween(180, easing = SelaEaseOut),
                                    label = "chTabBg",
                                )
                                val fg by animateColorAsState(
                                    targetValue = if (selected) Color(0xFF0E1014) else tokens.text.copy(alpha = 0.85f),
                                    animationSpec = tween(160),
                                    label = "chTabFg",
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(bg)
                                        .border(1.dp, if (selected) Color.White else Color.White.copy(alpha = 0.10f), CircleShape)
                                        .selaClickable(pressedScale = 0.93f) { tab = id }
                                        .padding(horizontal = 14.dp, vertical = 7.dp),
                                ) {
                                    Text(label, color = fg, fontSize = 12.5.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                                }
                            }
                        }
                    }

                    // --- Songs Filter when inside Lagu tab ---
                    if (tab == "songs" && p.tracks.size > 6) {
                        item(key = "song_filter") {
                            OutlinedTextField(
                                value = songQuery,
                                onValueChange = { songQuery = it },
                                placeholder = { Text("Cari lagu dari ${p.name}…", fontSize = 13.sp, color = tokens.textMuted) },
                                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = tokens.textMuted, modifier = Modifier.size(18.dp)) },
                                trailingIcon = if (songQuery.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { songQuery = "" }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Bersihkan", tint = tokens.textMuted, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                } else null,
                                singleLine = true,
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color(0xFF181A20),
                                    unfocusedContainerColor = Color(0xFF181A20),
                                    focusedBorderColor = Color.White.copy(alpha = 0.4f),
                                    unfocusedBorderColor = Color.White.copy(alpha = 0.10f),
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                ),
                            )
                        }
                    }

                    if (tab == "overview" || tab == "songs") {
                        if (tab == "overview" && p.tracks.isNotEmpty()) {
                            item(key = "top_songs_head") {
                                ChannelSectionHeader(
                                    title = "Lagu Populer",
                                    action = if (p.tracks.size > 6) "Lihat semua" else null,
                                    onAction = { tab = "songs" },
                                )
                            }
                        }
                        val filteredSongs = if (tab == "overview") {
                            p.tracks.take(6)
                        } else {
                            p.tracks.filter {
                                songQuery.isBlank() || it.title.contains(songQuery, true)
                            }
                        }
                        itemsIndexed(filteredSongs, key = { idx, t -> "ch_${idx}_${t.id}" }) { idx, track ->
                            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                                SelaTrackRow(
                                    track = track,
                                    index = idx,
                                    isActive = playback.track?.id == track.id,
                                    isPlaying = playback.isPlaying,
                                    isLiked = vm.isLiked(track.id),
                                    onPlay = { vm.playTrack(track) },
                                    onToggleLike = { vm.toggleLike(track) },
                                    onMenu = { onTrackMenu(track) },
                                )
                            }
                        }
                    }

                    // --- Overview: Separate Albums, Singles & EP, Music Videos, Related Artists ---
                    if (tab == "overview") {
                        if (p.albums.isNotEmpty()) {
                            item(key = "ov_alb_head") {
                                ChannelSectionHeader("Album", if (p.albums.size > 3) "Semua" else null) { tab = "releases" }
                            }
                            item(key = "ov_alb_row") {
                                ReleaseCarouselRow(releases = p.albums, onOpen = ::openRelease)
                            }
                        }
                        if (p.singles.isNotEmpty()) {
                            item(key = "ov_sng_head") {
                                ChannelSectionHeader("Single & EP", if (p.singles.size > 3) "Semua" else null) { tab = "releases" }
                            }
                            item(key = "ov_sng_row") {
                                ReleaseCarouselRow(releases = p.singles, onOpen = ::openRelease)
                            }
                        }
                        if (p.videos.isNotEmpty()) {
                            item(key = "ov_vid_head") {
                                ChannelSectionHeader("Video Musik", if (p.videos.size > 3) "Semua" else null) { tab = "videos" }
                            }
                            item(key = "ov_vid_row") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    itemsIndexed(p.videos.take(10), key = { idx, v -> "ovv_${idx}_${v.id}" }) { _, vid ->
                                        ChannelVideoCard(
                                            video = vid,
                                            isActive = playback.track?.id == vid.id,
                                            modifier = Modifier.width(210.dp),
                                            onPlay = {
                                                vm.playTrack(Track(id = vid.id, title = vid.title, channel = vid.channel ?: p.name))
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (p.relatedArtists.isNotEmpty()) {
                            item(key = "related_head") {
                                ChannelSectionHeader("Penggemar juga menyukai")
                            }
                            item(key = "related_row") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    itemsIndexed(p.relatedArtists, key = { idx, art -> "ra_${idx}_${art.channelId}" }) { _, art ->
                                        Column(
                                            modifier = Modifier
                                                .width(94.dp)
                                                .selaClickable(pressedScale = 0.94f) { vm.openChannel(art.name, channelId = art.channelId) },
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            SelaArtwork(
                                                url = art.thumbnail ?: "",
                                                cornerRadius = 999.dp,
                                                cropYoutubeBars = false,
                                                modifier = Modifier
                                                    .size(74.dp)
                                                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
                                            )
                                            Spacer(Modifier.height(6.dp))
                                            Text(art.name, color = tokens.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (!art.subtitle.isNullOrBlank()) {
                                                Text(art.subtitle, color = tokens.textMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // --- Releases Tab: Clean 2-Col Albums + Singles & EP Grids ---
                    if (tab == "releases") {
                        if (p.albums.isNotEmpty()) {
                            item(key = "rel_alb_head") { ChannelSectionHeader("Album (${p.albums.size})") }
                            itemsIndexed(p.albums.chunked(2), key = { idx, _ -> "ralb_$idx" }) { _, pair ->
                                ReleaseGridRow(pair = pair, onOpen = ::openRelease)
                            }
                        }
                        if (p.singles.isNotEmpty()) {
                            item(key = "rel_sng_head") { ChannelSectionHeader("Single & EP (${p.singles.size})") }
                            itemsIndexed(p.singles.chunked(2), key = { idx, _ -> "rsng_$idx" }) { _, pair ->
                                ReleaseGridRow(pair = pair, onOpen = ::openRelease)
                            }
                        }
                    }

                    // --- Music Videos Tab (NEW Desktop Parity!) ---
                    if (tab == "videos") {
                        item(key = "vid_tab_head") { ChannelSectionHeader("Video Musik (${p.videos.size})") }
                        itemsIndexed(p.videos, key = { idx, v -> "vid_${idx}_${v.id}" }) { _, vid ->
                            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)) {
                                ChannelVideoCard(
                                    video = vid,
                                    isActive = playback.track?.id == vid.id,
                                    modifier = Modifier.fillMaxWidth(),
                                    onPlay = {
                                        vm.playTrack(Track(id = vid.id, title = vid.title, channel = vid.channel ?: p.name))
                                    },
                                )
                            }
                        }
                    }

                    // --- About Tab ---
                    if (tab == "about") {
                        item(key = "bio") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(tokens.surface.copy(alpha = 0.88f))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("TENTANG ARTIS", color = tokens.textMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp)
                                val stats = listOfNotNull(p.monthlyAudience, p.subscriberCount).joinToString(" · ")
                                if (stats.isNotBlank()) {
                                    Text(stats, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                }
                                Text(
                                    text = p.description ?: "Tidak ada deskripsi resmi untuk artis ini.",
                                    color = tokens.textMuted,
                                    fontSize = 13.8.sp,
                                    lineHeight = 21.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelSectionHeader(
    title: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val tokens = LocalSelaTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = tokens.text,
            fontSize = 18.sp,
            modifier = Modifier.weight(1f),
        )
        if (!action.isNullOrBlank() && onAction != null) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.07f))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .selaClickable(pressedScale = 0.92f, onClick = onAction)
                    .padding(horizontal = 11.dp, vertical = 4.dp),
            ) {
                Text(action, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ReleaseCarouselRow(
    releases: List<ChannelRelease>,
    onOpen: (ChannelRelease) -> Unit,
) {
    val tokens = LocalSelaTokens.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        itemsIndexed(releases, key = { idx, rel -> "rc_${idx}_${rel.browseId}" }) { _, rel ->
            Column(
                modifier = Modifier
                    .width(136.dp)
                    .selaClickable(pressedScale = 0.96f) { onOpen(rel) },
            ) {
                SelaArtwork(
                    url = rel.thumbnail ?: "",
                    cornerRadius = 13.dp,
                    cropYoutubeBars = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(13.dp)),
                )
                Spacer(Modifier.height(6.dp))
                Text(rel.title, color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(rel.subtitle ?: rel.kind, color = tokens.textMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ReleaseGridRow(
    pair: List<ChannelRelease>,
    onOpen: (ChannelRelease) -> Unit,
) {
    val tokens = LocalSelaTokens.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        pair.forEach { rel ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .selaClickable(pressedScale = 0.96f) { onOpen(rel) },
            ) {
                SelaArtwork(
                    url = rel.thumbnail ?: "",
                    cornerRadius = 14.dp,
                    cropYoutubeBars = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp)),
                )
                Spacer(Modifier.height(6.dp))
                Text(rel.title, color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(rel.subtitle ?: rel.kind, color = tokens.textMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (pair.size == 1) Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun ChannelVideoCard(
    video: ChannelVideo,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    onPlay: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(15.dp))
            .background(tokens.surface.copy(alpha = 0.82f))
            .border(1.dp, if (isActive) Color.White else Color.White.copy(alpha = 0.08f), RoundedCornerShape(15.dp))
            .selaClickable(pressedScale = 0.97f, onClick = onPlay)
            .padding(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(tokens.surfaceElevated),
        ) {
            AsyncImage(
                model = video.thumbnail,
                contentDescription = video.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.62f))
                    .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Putar", tint = Color.White, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = video.title,
            color = if (isActive) Color.White else tokens.text,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!video.subtitle.isNullOrBlank()) {
            Text(
                text = video.subtitle,
                color = tokens.textMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
