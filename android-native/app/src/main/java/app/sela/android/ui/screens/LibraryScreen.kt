package app.sela.android.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import app.sela.android.model.PlaylistSummary
import app.sela.android.model.QueueEntry
import app.sela.android.model.SmartMix
import app.sela.android.model.Track
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.SelaArtwork
import app.sela.android.ui.components.SelaConfirmDialog
import app.sela.android.ui.components.SelaEaseOut
import app.sela.android.ui.components.SelaTrackRow
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.theme.LocalSelaTokens
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

private enum class LibrarySubView { ROOT, LIKED, OFFLINE, SMARTMIX, SMARTMIX_DETAIL, PLAYLIST }

@UnstableApi
@Composable
fun LibraryScreen(
    vm: SelaViewModel,
    initialPlaylistId: Long? = null,
    onConsumeInitialPlaylist: () -> Unit = {},
    onTrackMenu: (Track) -> Unit,
    onOpenLocalAudio: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val context = LocalContext.current
    val playback by vm.playback.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val liked by vm.likedTracks.collectAsState()
    val offline by vm.offlineTracks.collectAsState()
    val mixes by vm.smartMixes.collectAsState()
    val batchProgress by vm.batchDownloadProgress.collectAsState()
    val scope = rememberCoroutineScope()

    var subView by remember { mutableStateOf(LibrarySubView.ROOT) }
    var activePlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }
    var activeSmartMix by remember { mutableStateOf<SmartMix?>(null) }
    var plEntries by remember { mutableStateOf<List<QueueEntry>>(emptyList()) }

    fun shareTracklist(name: String, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val body = buildString {
            appendLine("$name (${tracks.size} lagu) — Sela")
            appendLine()
            tracks.take(30).forEachIndexed { idx, t ->
                appendLine("${idx + 1}. ${t.title} — ${t.channel ?: "YouTube Music"}")
            }
            if (tracks.size > 30) appendLine("…dan ${tracks.size - 30} lagu lainnya")
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, body)
        }
        runCatching { context.startActivity(Intent.createChooser(send, "Bagikan $name")) }
    }
    var createDrawerOpen by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var deletePlaylistTarget by remember { mutableStateOf<PlaylistSummary?>(null) }
    var confirmClearOffline by remember { mutableStateOf(false) }
    var filterQuery by remember { mutableStateOf("") }

    LaunchedEffect(initialPlaylistId, playlists) {
        if (initialPlaylistId != null) {
            val found = playlists.firstOrNull { it.id == initialPlaylistId }
            if (found != null) {
                activePlaylist = found
                filterQuery = ""
                subView = LibrarySubView.PLAYLIST
                onConsumeInitialPlaylist()
            }
        }
    }

    LaunchedEffect(activePlaylist?.id) {
        val pl = activePlaylist ?: return@LaunchedEffect
        plEntries = vm.loadPlaylistTracks(pl.id)
    }

    AnimatedContent(
        targetState = subView,
        transitionSpec = {
            val enteringDetail = targetState != LibrarySubView.ROOT
            (fadeIn(tween(220, easing = SelaEaseOut)) + slideInHorizontally(tween(250, easing = SelaEaseOut)) { if (enteringDetail) it / 10 else -it / 10 })
                .togetherWith(fadeOut(tween(160)) + slideOutHorizontally(tween(180)) { if (enteringDetail) -it / 12 else it / 12 })
        },
        label = "librarySubView",
    ) { view ->
        when (view) {
            LibrarySubView.ROOT -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 74.dp, bottom = 166.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // --- Exact WebView `.library-header` + `.mobile-new-playlist-btn` ---
                    item(key = "lib_head") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Playlist saya",
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontSize = 25.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = tokens.text,
                                    )
                                    Text(
                                        text = "Tersimpan di perangkat ini · ${playlists.size} playlist",
                                        color = tokens.textMuted,
                                        fontSize = 12.8.sp,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.White)
                                        .selaClickable(pressedScale = 0.92f) { createDrawerOpen = !createDrawerOpen }
                                        .padding(horizontal = 16.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        text = if (createDrawerOpen) "Tutup" else "+ Baru",
                                        color = Color(0xFF0E1014),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.5.sp,
                                    )
                                }
                            }

                            // Smoothly expandable `.library-header-tools` card (matching WebView `is-mobile-create-open`)
                            AnimatedVisibility(
                                visible = createDrawerOpen,
                                enter = expandVertically(tween(260, easing = SelaEaseOut)) + fadeIn(tween(220)),
                                exit = shrinkVertically(tween(200, easing = SelaEaseOut)) + fadeOut(tween(160)),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color(0xE01B1D22))
                                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("Nama playlist", color = tokens.textMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    OutlinedTextField(
                                        value = newPlaylistName,
                                        onValueChange = { newPlaylistName = it },
                                        placeholder = { Text("Perjalanan pulang", color = tokens.textMuted) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedContainerColor = tokens.bg,
                                            unfocusedContainerColor = tokens.bg,
                                            focusedBorderColor = tokens.accent,
                                            unfocusedBorderColor = tokens.border,
                                            focusedTextColor = tokens.text,
                                            unfocusedTextColor = tokens.text,
                                        ),
                                    )
                                    Button(
                                        onClick = {
                                            val clean = newPlaylistName.trim()
                                            if (clean.isNotEmpty()) {
                                                vm.createPlaylist(clean)
                                                newPlaylistName = ""
                                                createDrawerOpen = false
                                            }
                                        },
                                        enabled = newPlaylistName.isNotBlank(),
                                        shape = CircleShape,
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                                    ) {
                                        Text("Buat playlist", fontWeight = FontWeight.Bold)
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = { showImportDialog = true },
                                            shape = CircleShape,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.border),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("Impor Spotify/YT", fontSize = 12.sp, color = tokens.text, maxLines = 1)
                                        }
                                        OutlinedButton(
                                            onClick = onOpenLocalAudio,
                                            shape = CircleShape,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.border),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text("Putar lokal", fontSize = 12.sp, color = tokens.text, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (batchProgress != null) {
                        item(key = "batch_prog") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(tokens.accent.copy(alpha = 0.16f))
                                    .border(1.dp, tokens.accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(color = tokens.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(batchProgress ?: "", color = tokens.text, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    // --- Exact WebView `.special-shortcuts`: 2-Col Glass Cards + 3rd Card Full-Width! ---
                    item(key = "shortcuts") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                GlassShortcutCard(
                                    title = "Disukai",
                                    subtitle = "${liked.size} lagu favorit",
                                    icon = Icons.Rounded.Favorite,
                                    iconGradient = listOf(Color(0xFF2C3E5E), Color(0xFF5483C9)),
                                    modifier = Modifier.weight(1f),
                                    onClick = { filterQuery = ""; subView = LibrarySubView.LIKED },
                                )
                                GlassShortcutCard(
                                    title = "Offline",
                                    subtitle = "${offline.size} lagu tersimpan",
                                    icon = Icons.Rounded.DownloadDone,
                                    iconGradient = listOf(Color(0xFF21372C), Color(0xFF3C7B5C)),
                                    modifier = Modifier.weight(1f),
                                    onClick = { filterQuery = ""; subView = LibrarySubView.OFFLINE },
                                )
                            }
                            GlassShortcutCard(
                                title = "Mix Pintar",
                                subtitle = "${mixes.size} mix · Top 25 & suasana hati otomatis",
                                icon = Icons.Rounded.AutoAwesome,
                                iconGradient = listOf(Color(0xFF3C2B5E), Color(0xFF7B60C2)),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { subView = LibrarySubView.SMARTMIX },
                            )
                        }
                    }

                    // --- Exact WebView `.playlists`: Full-Width Glass Rows Keeping 50dp Cover + Chevron `›` ---
                    if (playlists.isEmpty()) {
                        item(key = "empty_pl") {
                            Text(
                                "Belum ada playlist. Tekan + Baru untuk membuat koleksi pertamamu.",
                                color = tokens.textMuted,
                                fontSize = 13.5.sp,
                                modifier = Modifier.padding(vertical = 18.dp),
                            )
                        }
                    } else {
                        items(playlists, key = { it.id }) { pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(tokens.surface.copy(alpha = 0.82f))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                    .selaClickable(pressedScale = 0.975f) {
                                        activePlaylist = pl
                                        filterQuery = ""
                                        subView = LibrarySubView.PLAYLIST
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SelaArtwork(
                                    url = pl.coverUrl ?: "",
                                    cornerRadius = 12.dp,
                                    modifier = Modifier.size(50.dp),
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = pl.name,
                                        color = tokens.text,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (pl.trackCount > 0) "${pl.trackCount} lagu" else "Buka playlist",
                                        color = tokens.textMuted,
                                        fontSize = 12.5.sp,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = tokens.textMuted,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }

            LibrarySubView.LIKED -> {
                val filtered = liked.filter {
                    filterQuery.isBlank() || it.title.contains(filterQuery, true) || (it.channel ?: "").contains(filterQuery, true)
                }
                CollectionDetailScaffold(
                    title = "Lagu yang Disukai",
                    eyebrow = "AUTO PLAYLIST",
                    subtitle = "${liked.size} lagu favorit · Melatih rekomendasi Home",
                    coverUrl = liked.firstOrNull()?.artworkUrl ?: "",
                    tracks = filtered,
                    filterQuery = filterQuery,
                    onFilterChange = { filterQuery = it },
                    onBack = { subView = LibrarySubView.ROOT },
                    onPlayAll = { vm.playTracksNow(filtered, shuffle = false) },
                    onShuffleAll = { vm.playTracksNow(filtered, shuffle = true) },
                    batchProgress = batchProgress,
                    onDownloadAllOffline = if (filtered.isNotEmpty()) { { vm.batchDownloadOffline(filtered) } } else null,
                    onShare = if (filtered.isNotEmpty()) { { shareTracklist("Lagu yang Disukai", filtered) } } else null,
                    playbackTrackId = playback.track?.id,
                    isPlaying = playback.isPlaying,
                    isLiked = { true },
                    onPlayTrack = { vm.playTrack(it) },
                    onToggleLike = { vm.toggleLike(it) },
                    onTrackMenu = onTrackMenu,
                )
            }

            LibrarySubView.OFFLINE -> {
                val tracks = offline.map { Track(it.id, it.title, it.channel) }
                val filtered = tracks.filter {
                    filterQuery.isBlank() || it.title.contains(filterQuery, true) || (it.channel ?: "").contains(filterQuery, true)
                }
                CollectionDetailScaffold(
                    title = "Unduhan Offline",
                    eyebrow = "TANPA INTERNET",
                    subtitle = "${offline.size} lagu tersimpan (${formatMb(offline.sumOf { it.sizeBytes })})",
                    coverUrl = tracks.firstOrNull()?.artworkUrl ?: "",
                    tracks = filtered,
                    filterQuery = filterQuery,
                    onFilterChange = { filterQuery = it },
                    onBack = { subView = LibrarySubView.ROOT },
                    onPlayAll = { vm.playTracksNow(filtered, shuffle = false) },
                    onShuffleAll = { vm.playTracksNow(filtered, shuffle = true) },
                    extraDangerLabel = if (offline.isNotEmpty()) "Hapus semua" else null,
                    onExtraDanger = { confirmClearOffline = true },
                    playbackTrackId = playback.track?.id,
                    isPlaying = playback.isPlaying,
                    isLiked = { vm.isLiked(it.id) },
                    onPlayTrack = { vm.playTrack(it) },
                    onToggleLike = { vm.toggleLike(it) },
                    onTrackMenu = onTrackMenu,
                    onRemoveRow = { idx -> filtered.getOrNull(idx)?.let { vm.removeOffline(it.id) } },
                )
            }

            LibrarySubView.SMARTMIX -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().statusBarsPadding(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 74.dp, bottom = 166.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { subView = LibrarySubView.ROOT }, modifier = Modifier.offset(x = (-10).dp)) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Kembali", tint = tokens.text)
                            }
                            Text("Mix Pintar", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tokens.text)
                        }
                    }
                    if (mixes.isEmpty()) {
                        item {
                            Text("Putar beberapa lagu dulu agar Sela bisa meracik Mix Pintar otomatis untukmu.", color = tokens.textMuted)
                        }
                    } else {
                        items(mixes, key = { it.id }) { mix ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(tokens.surface.copy(alpha = 0.86f))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                    .selaClickable(pressedScale = 0.975f) {
                                        activeSmartMix = mix
                                        filterQuery = ""
                                        subView = LibrarySubView.SMARTMIX_DETAIL
                                    }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SelaArtwork(url = mix.tracks.firstOrNull()?.artworkUrl ?: "", cornerRadius = 11.dp, modifier = Modifier.size(54.dp))
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(mix.title, color = tokens.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text("${mix.subtitle} · ${mix.tracks.size} lagu", color = tokens.textMuted, fontSize = 12.sp)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                        .selaClickable(pressedScale = 0.88f) { vm.playTracksNow(mix.tracks, shuffle = false) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Putar", tint = Color(0xFF0E1014))
                                }
                            }
                        }
                    }
                }
            }

            LibrarySubView.SMARTMIX_DETAIL -> {
                val mix = activeSmartMix
                if (mix == null) {
                    subView = LibrarySubView.SMARTMIX
                } else {
                    val filtered = mix.tracks.filter {
                        filterQuery.isBlank() || it.title.contains(filterQuery, true) || (it.channel ?: "").contains(filterQuery, true)
                    }
                    CollectionDetailScaffold(
                        title = mix.title,
                        eyebrow = "MIX PINTAR",
                        subtitle = "${mix.subtitle} · ${mix.tracks.size} lagu",
                        coverUrl = mix.tracks.firstOrNull()?.artworkUrl ?: "",
                        tracks = filtered,
                        filterQuery = filterQuery,
                        onFilterChange = { filterQuery = it },
                        onBack = { subView = LibrarySubView.SMARTMIX },
                        onPlayAll = { vm.playTracksNow(filtered, shuffle = false) },
                        onShuffleAll = { vm.playTracksNow(filtered, shuffle = true) },
                        batchProgress = batchProgress,
                        onSaveAsPlaylist = if (filtered.isNotEmpty()) { { vm.saveTracksAsPlaylist(mix.title, filtered) } } else null,
                        onDownloadAllOffline = if (filtered.isNotEmpty()) { { vm.batchDownloadOffline(filtered) } } else null,
                        onShare = if (filtered.isNotEmpty()) { { shareTracklist(mix.title, filtered) } } else null,
                        playbackTrackId = playback.track?.id,
                        isPlaying = playback.isPlaying,
                        isLiked = { vm.isLiked(it.id) },
                        onPlayTrack = { vm.playTrack(it) },
                        onToggleLike = { vm.toggleLike(it) },
                        onTrackMenu = onTrackMenu,
                    )
                }
            }

            LibrarySubView.PLAYLIST -> {
                val pl = activePlaylist
                if (pl == null) {
                    subView = LibrarySubView.ROOT
                } else {
                    val filteredEntries = plEntries.filter {
                        filterQuery.isBlank() || it.track.title.contains(filterQuery, true) || (it.track.channel ?: "").contains(filterQuery, true)
                    }
                    CollectionDetailScaffold(
                        title = pl.name,
                        eyebrow = "PLAYLIST PRIBADI",
                        subtitle = "${plEntries.size} lagu tersimpan di perangkat",
                        coverUrl = plEntries.firstOrNull()?.track?.artworkUrl ?: (pl.coverUrl ?: ""),
                        tracks = filteredEntries.map { it.track },
                        filterQuery = filterQuery,
                        onFilterChange = { filterQuery = it },
                        onBack = { subView = LibrarySubView.ROOT },
                        onPlayAll = { vm.playTracksNow(filteredEntries.map { it.track }, shuffle = false) },
                        onShuffleAll = { vm.playTracksNow(filteredEntries.map { it.track }, shuffle = true) },
                        batchProgress = batchProgress,
                        onDownloadAllOffline = if (filteredEntries.isNotEmpty()) {
                            { vm.batchDownloadOffline(filteredEntries.map { it.track }) }
                        } else null,
                        onShare = if (filteredEntries.isNotEmpty()) {
                            { shareTracklist(pl.name, filteredEntries.map { it.track }) }
                        } else null,
                        onRename = { showRenameDialog = true },
                        onDeduplicate = {
                            scope.launch {
                                vm.deduplicatePlaylist(pl.id)
                                plEntries = vm.loadPlaylistTracks(pl.id)
                            }
                        },
                        onSort = { by ->
                            scope.launch {
                                plEntries = vm.sortPlaylist(pl.id, by)
                                vm.showToast("Playlist diurutkan")
                            }
                        },
                        extraDangerLabel = "Hapus playlist",
                        onExtraDanger = { deletePlaylistTarget = pl },
                        playbackTrackId = playback.track?.id,
                        isPlaying = playback.isPlaying,
                        isLiked = { vm.isLiked(it.id) },
                        onPlayTrack = { vm.playTrack(it) },
                        onToggleLike = { vm.toggleLike(it) },
                        onTrackMenu = onTrackMenu,
                        onRemoveRow = { idx ->
                            filteredEntries.getOrNull(idx)?.let { entry ->
                                vm.removeTrackFromPlaylist(entry.entryId) {
                                    scope.launch { plEntries = vm.loadPlaylistTracks(pl.id) }
                                }
                            }
                        },
                        onMoveRow = if (filterQuery.isBlank() && plEntries.size > 1) {
                            { from, to ->
                                if (from in plEntries.indices && to in plEntries.indices && from != to) {
                                    val reordered = plEntries.toMutableList()
                                    val moved = reordered.removeAt(from)
                                    reordered.add(to, moved)
                                    plEntries = reordered
                                    scope.launch {
                                        vm.reorderPlaylistTracks(pl.id, reordered.map { it.entryId })
                                    }
                                }
                            }
                        } else null,
                    )
                }
            }
        }
    }

    if (showRenameDialog && activePlaylist != null) {
        val pl = activePlaylist!!
        var nameInput by remember(pl.id) { mutableStateOf(pl.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = tokens.surface,
            title = { Text("Ubah Nama Playlist", fontWeight = FontWeight.Bold, color = tokens.text) },
            text = { OutlinedTextField(value = nameInput, onValueChange = { nameInput = it }, singleLine = true) },
            dismissButton = { TextButton(onClick = { showRenameDialog = false }) { Text("Batal") } },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = nameInput.trim()
                        if (trimmed.isNotEmpty()) {
                            vm.renamePlaylist(pl.id, trimmed)
                            activePlaylist = pl.copy(name = trimmed)
                            showRenameDialog = false
                        }
                    },
                    shape = CircleShape,
                ) { Text("Simpan") }
            },
        )
    }

    if (showImportDialog) {
        var urlInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = tokens.surface,
            title = { Text("Impor Spotify / YT Music", fontWeight = FontWeight.Bold, color = tokens.text) },
            text = { OutlinedTextField(value = urlInput, onValueChange = { urlInput = it }, placeholder = { Text("Tempel tautan playlist…") }, singleLine = true) },
            dismissButton = { TextButton(onClick = { showImportDialog = false }) { Text("Batal") } },
            confirmButton = {
                Button(
                    onClick = {
                        if (urlInput.isNotBlank()) {
                            vm.importExternalPlaylist(urlInput.trim())
                            showImportDialog = false
                        }
                    },
                    shape = CircleShape,
                ) { Text("Impor") }
            },
        )
    }

    deletePlaylistTarget?.let { target ->
        SelaConfirmDialog(
            title = "Hapus playlist",
            message = "Hapus playlist \"${target.name}\"? Tindakan ini tidak dapat dibatalkan.",
            confirmLabel = "Hapus",
            isDanger = true,
            onConfirm = {
                vm.deletePlaylist(target.id)
                if (activePlaylist?.id == target.id) {
                    activePlaylist = null
                    subView = LibrarySubView.ROOT
                }
            },
            onDismiss = { deletePlaylistTarget = null },
        )
    }

    if (confirmClearOffline) {
        SelaConfirmDialog(
            title = "Hapus semua unduhan offline",
            message = "Hapus semua ${offline.size} lagu offline dari perangkat ini?",
            confirmLabel = "Hapus semua",
            isDanger = true,
            onConfirm = { vm.clearAllOffline() },
            onDismiss = { confirmClearOffline = false },
        )
    }
}

/**
 * Exact WebView `.special-shortcut-card` (`styles.css` lines 4717-4766, 6318-6329):
 * Dark glass card with 44dp rounded gradient icon badge on the left + title & subtitle.
 */
@Composable
private fun GlassShortcutCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconGradient: List<Color>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(tokens.surface.copy(alpha = 0.82f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            .selaClickable(pressedScale = 0.97f, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(iconGradient)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = tokens.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = tokens.textMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CollectionDetailScaffold(
    title: String,
    eyebrow: String,
    subtitle: String,
    coverUrl: String,
    tracks: List<Track>,
    filterQuery: String,
    onFilterChange: (String) -> Unit,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onShuffleAll: () -> Unit,
    batchProgress: String? = null,
    onSaveAsPlaylist: (() -> Unit)? = null,
    onDownloadAllOffline: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    onDeduplicate: (() -> Unit)? = null,
    onSort: ((String) -> Unit)? = null,
    extraDangerLabel: String? = null,
    onExtraDanger: (() -> Unit)? = null,
    playbackTrackId: String?,
    isPlaying: Boolean,
    isLiked: (Track) -> Boolean,
    onPlayTrack: (Track) -> Unit,
    onToggleLike: (Track) -> Unit,
    onTrackMenu: (Track) -> Unit,
    onRemoveRow: ((Int) -> Unit)? = null,
    onMoveRow: ((from: Int, to: Int) -> Unit)? = null,
) {
    val tokens = LocalSelaTokens.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 166.dp),
    ) {
        item(key = "hero") {
            Box(modifier = Modifier.fillMaxWidth()) {
                // Full-bleed atmospheric cover banner matching Sela Desktop (`PlaylistTracks.svelte`) — ZERO live .blur()!
                if (coverUrl.isNotBlank()) {
                    AsyncImage(
                        model = coverUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .matchParentSize(),
                        alpha = 0.34f,
                    )
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.25f),
                                0.55f to tokens.bg.copy(alpha = 0.80f),
                                1.0f to tokens.bg,
                            ),
                        ),
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 72.dp, bottom = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.08f))
                                .selaClickable(pressedScale = 0.92f, onClick = onBack)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Kembali", tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Kembali", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.weight(1f))
                        if (onShare != null) {
                            IconButton(onClick = onShare) {
                                Icon(Icons.Rounded.Share, contentDescription = "Bagikan", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                            }
                        }
                        if (onRename != null) {
                            IconButton(onClick = onRename) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Ubah nama", tint = Color.White)
                            }
                        }
                        if (extraDangerLabel != null && onExtraDanger != null) {
                            IconButton(onClick = onExtraDanger) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = extraDangerLabel, tint = tokens.danger)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SelaArtwork(
                            url = coverUrl,
                            cornerRadius = 16.dp,
                            modifier = Modifier
                                .size(100.dp)
                                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp)),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(eyebrow, color = tokens.textMuted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(subtitle, color = Color.White.copy(alpha = 0.7f), fontSize = 12.5.sp)
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onPlayAll,
                            enabled = tracks.isNotEmpty(),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Putar semua", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = onShuffleAll,
                            enabled = tracks.size > 1,
                            shape = CircleShape,
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                        ) {
                            Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color.White)
                            Spacer(Modifier.width(4.dp))
                            Text("Acak", fontSize = 13.sp, color = Color.White)
                        }
                    }

                    if (onSaveAsPlaylist != null || onDownloadAllOffline != null || onSort != null || onDeduplicate != null) {
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (onSaveAsPlaylist != null) {
                                item { HeroToolChip(Icons.Rounded.PlaylistAdd, "Simpan ke Playlist", onSaveAsPlaylist) }
                            }
                            if (onDownloadAllOffline != null) {
                                item { HeroToolChip(Icons.Rounded.Download, "Unduh Offline", onDownloadAllOffline) }
                            }
                            if (onSort != null) {
                                item { HeroToolChip(Icons.Rounded.SortByAlpha, "A–Z") { onSort("title") } }
                                item { HeroToolChip(Icons.Rounded.Person, "Artis") { onSort("artist") } }
                                item { HeroToolChip(Icons.Rounded.Schedule, "Terbaru") { onSort("recent") } }
                            }
                            if (onDeduplicate != null) {
                                item { HeroToolChip(Icons.Rounded.CleaningServices, "Hapus Duplikat", onDeduplicate) }
                            }
                        }
                    }

                    if (batchProgress != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(batchProgress, color = tokens.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = filterQuery,
                        onValueChange = onFilterChange,
                        placeholder = { Text("Filter lagu…", fontSize = 13.sp, color = tokens.textMuted) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = tokens.textMuted, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = tokens.surface,
                            unfocusedContainerColor = tokens.surface.copy(alpha = 0.9f),
                            focusedBorderColor = tokens.accent,
                            unfocusedBorderColor = tokens.border,
                            focusedTextColor = tokens.text,
                            unfocusedTextColor = tokens.text,
                        ),
                    )
                }
            }
        }
        itemsIndexed(tracks, key = { idx, t -> "col_${idx}_${t.id}" }) { idx, track ->
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        SelaTrackRow(
                            track = track,
                            index = idx,
                            isActive = playbackTrackId == track.id,
                            isPlaying = isPlaying,
                            isLiked = isLiked(track),
                            glassCard = false,
                            onPlay = { onPlayTrack(track) },
                            onToggleLike = { onToggleLike(track) },
                            onMenu = { onTrackMenu(track) },
                        )
                    }
                    if (onMoveRow != null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            IconButton(
                                onClick = { if (idx > 0) onMoveRow(idx, idx - 1) },
                                enabled = idx > 0,
                                modifier = Modifier.size(22.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.KeyboardArrowUp,
                                    contentDescription = "Naik",
                                    tint = if (idx > 0) tokens.textMuted else tokens.textMuted.copy(alpha = 0.25f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            IconButton(
                                onClick = { if (idx < tracks.lastIndex) onMoveRow(idx, idx + 1) },
                                enabled = idx < tracks.lastIndex,
                                modifier = Modifier.size(22.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "Turun",
                                    tint = if (idx < tracks.lastIndex) tokens.textMuted else tokens.textMuted.copy(alpha = 0.25f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                    if (onRemoveRow != null) {
                        IconButton(onClick = { onRemoveRow(idx) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.RemoveCircleOutline, contentDescription = "Keluarkan", tint = tokens.textMuted, modifier = Modifier.size(17.dp))
                        }
                    }
                }
                if (idx < tracks.lastIndex) {
                    HorizontalDivider(
                        color = Color.White.copy(alpha = 0.055f),
                        thickness = 0.5.dp,
                        modifier = Modifier.padding(start = 94.dp, end = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroToolChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .selaClickable(pressedScale = 0.92f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
    }
}

private fun formatMb(bytes: Long): String = String.format("%.1f MB", bytes / (1024.0 * 1024.0))
