package app.sela.android.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import app.sela.android.model.CommunityPlaylist
import app.sela.android.model.Track
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.MiniEqualizerBars
import app.sela.android.ui.components.SelaArtwork
import app.sela.android.ui.components.SelaCompactCarouselCard
import app.sela.android.ui.components.SelaEaseOut
import app.sela.android.ui.components.SelaTrackRow
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.components.selaGlowGlass
import app.sela.android.ui.theme.LocalSelaTokens
import java.util.Calendar

@UnstableApi
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: SelaViewModel,
    onTrackMenu: (Track) -> Unit,
    onOpenChannel: (name: String, videoId: String?) -> Unit,
    onOpenCommunityTab: () -> Unit,
    onOpenCommunityPlaylist: (CommunityPlaylist) -> Unit = { onOpenCommunityTab() },
    onOpenPlaylist: (Long) -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val playback by vm.playback.collectAsState()
    val ytm by vm.ytmStatus.collectAsState()
    val discovery by vm.discovery.collectAsState()
    val shelves by vm.homeShelves.collectAsState()
    val history by vm.history.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val community by vm.community.collectAsState()
    val loading by vm.homeLoading.collectAsState()
    val settings by vm.settings.collectAsState()
    val availableGenres by vm.availableGenres.collectAsState()
    val selectedGenres by vm.selectedGenres.collectAsState()

    var selectedFilter by remember { mutableStateOf("Semua") }
    var showRegionMenu by remember { mutableStateOf(false) }
    var showGenreSheet by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (community.isEmpty()) vm.loadCommunity("")
    }

    val isEn = settings.language == "en"
    val cardWidth = when (settings.appearance.layoutStyle) {
        "compact" -> 122.dp
        "editorial" -> 146.dp
        else -> 134.dp
    }

    val recentTracks = remember(history) {
        history.distinctBy { it.videoId }.take(9).map {
            Track(id = it.videoId, title = it.title, channel = it.artist)
        }
    }

    // YT Music Quick Picks: columns of 4 compact track rows for effortless horizontal swiping
    val quickPickColumns = remember(discovery.items) {
        discovery.items.distinctBy { it.id }.take(16).chunked(4)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(top = 64.dp, bottom = 168.dp),
    ) {
        // --- Compact Greeting + Subtle Utility Pills (zero vertical bloat!) ---
        item(key = "greeting") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            ) {
                Text(
                    text = "Home",
                    color = tokens.text,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                    maxLines = 1,
                )
                if (!ytm.connected && discovery.profile.regions.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        item(key = "act_region") {
                            Box {
                                MiniGlassPill(
                                    icon = Icons.Rounded.Public,
                                    label = discovery.profile.regionLabel,
                                    onClick = { showRegionMenu = true },
                                )
                                DropdownMenu(
                                    expanded = showRegionMenu,
                                    onDismissRequest = { showRegionMenu = false },
                                    containerColor = tokens.surfaceElevated,
                                ) {
                                    discovery.profile.regions.forEach { reg ->
                                        DropdownMenuItem(
                                            text = { Text(if (isEn) reg.labelEn else reg.label, color = tokens.text) },
                                            onClick = {
                                                showRegionMenu = false
                                                vm.setRegion(reg.code)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "act_taste") {
                            MiniGlassPill(
                                icon = Icons.Rounded.Tune,
                                label = if (isEn) "Taste" else "Selera",
                                onClick = {
                                    vm.loadGenres()
                                    showGenreSheet = true
                                },
                            )
                        }
                        item(key = "act_reset") {
                            MiniGlassPill(
                                icon = Icons.Rounded.RestartAlt,
                                label = "Reset",
                                onClick = { vm.resetHomeActivity() },
                            )
                        }
                    }
                }
            }
        }

        // --- Filter chips, below the large Home title ---
        item(key = "chips") {
            val filters = listOf("Semua", "Untuk kamu", "Rilisan baru", "Trending", "Putar lagi", "Koleksi")
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filters, key = { "flt_$it" }) { label ->
                    val active = selectedFilter == label
                    val chipBg by animateColorAsState(
                        targetValue = if (active) Color.White else Color(0xFF1A1C22),
                        animationSpec = tween(180, easing = SelaEaseOut),
                        label = "chipBg",
                    )
                    val chipTxt by animateColorAsState(
                        targetValue = if (active) Color(0xFF0E1014) else tokens.text.copy(alpha = 0.88f),
                        animationSpec = tween(160),
                        label = "chipTxt",
                    )
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(chipBg)
                            .border(
                                width = 1.dp,
                                color = if (active) Color.White else Color.White.copy(alpha = 0.10f),
                                shape = CircleShape,
                            )
                            .selaClickable(pressedScale = 0.93f) { selectedFilter = label }
                            .padding(horizontal = 14.dp, vertical = 6.5.dp),
                    ) {
                        Text(
                            text = label,
                            color = chipTxt,
                            fontSize = 12.5.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
        }

        // --- Clean Compact Skeletons while Loading First Time ---
        if (loading && quickPickColumns.isEmpty() && shelves.isEmpty()) {
            item(key = "skel_qp") {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(4) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(tokens.surface.copy(alpha = 0.55f)),
                        )
                    }
                }
            }
        }

        // --- "Koleksi" Filter: Compact 3-Column Playlists Grid ---
        if (selectedFilter == "Koleksi") {
            item(key = "col_head") {
                YtmShelfHeader(
                    eyebrow = "KOLEKSI LOKAL",
                    title = if (isEn) "Your playlists" else "Playlist pribadi",
                )
            }
            if (playlists.isEmpty()) {
                item(key = "col_empty") {
                    Text(
                        text = "Buat playlist melalui tab Playlist.",
                        color = tokens.textMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            } else {
                itemsIndexed(playlists.chunked(3), key = { idx, _ -> "pl_row_$idx" }) { _, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        row.forEach { pl ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .selaClickable(pressedScale = 0.96f) { onOpenPlaylist(pl.id) },
                            ) {
                                SelaArtwork(
                                    url = pl.coverUrl ?: "",
                                    cornerRadius = 12.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                                )
                                Spacer(Modifier.height(5.dp))
                                Text(pl.name, color = tokens.text, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${pl.trackCount} lagu", color = tokens.textMuted, fontSize = 11.sp)
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        // --- 1. YT Music Speed Dial ("Putar lagi") — Compact 3-Column Square Mini Tiles ---
        if ((selectedFilter == "Semua" || selectedFilter == "Putar lagi") && recentTracks.isNotEmpty()) {
            item(key = "speed_dial_head") {
                YtmShelfHeader(
                    eyebrow = if (isEn) "RECENTLY PLAYED" else "BARU DIPUTAR",
                    title = if (isEn) "Listen again" else "Putar lagi",
                    actionLabel = if (isEn) "Play all" else "Putar semua",
                    onAction = { vm.playTracksNow(recentTracks) },
                )
            }
            item(key = "recent_shelf") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(recentTracks.take(9), key = { "recent_${it.id}" }) { tr ->
                        val active = playback.track?.id == tr.id
                        Column(
                            modifier = Modifier
                                .width(150.dp)
                                .selaClickable(pressedScale = 0.96f) { vm.playTrack(tr) },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(150.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(
                                        width = if (active) 1.5.dp else 0.75.dp,
                                        color = if (active) tokens.accent else Color.White.copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(12.dp),
                                    ),
                            ) {
                                SelaArtwork(
                                    url = tr.artworkUrl,
                                    cornerRadius = 12.dp,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (active) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(6.dp)
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(Color.Black.copy(alpha = 0.55f))
                                            .padding(horizontal = 5.dp, vertical = 4.dp),
                                    ) {
                                        MiniEqualizerBars(isPlaying = playback.isPlaying)
                                    }
                                }
                            }
                            Spacer(Modifier.height(7.dp))
                            Text(
                                text = tr.title,
                                color = if (active) tokens.accent else tokens.text,
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = tr.channel ?: "Sela",
                                color = tokens.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // --- 2. YT Music Quick Picks ("Untuk kamu") — Horizontal Swipeable 4-Row Columns! ---
        if ((selectedFilter == "Semua" || selectedFilter == "Untuk kamu") && quickPickColumns.isNotEmpty()) {
            item(key = "qp_header") {
                YtmShelfHeader(
                    eyebrow = if (ytm.connected) "YOUTUBE MUSIC" else "MULAI RADIO DARI LAGU",
                    title = if (isEn) "Quick picks" else "Pilihan cepat untukmu",
                    actionLabel = if (isEn) "Play all" else "Putar semua",
                    onAction = { vm.playTracksNow(discovery.items.take(16)) },
                )
            }
            item(key = "qp_pager") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(quickPickColumns, key = { colIdx, _ -> "qpc_$colIdx" }) { _, columnTracks ->
                        Column(
                            modifier = Modifier
                                .width(316.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(tokens.surface.copy(alpha = 0.84f))
                                .border(0.85.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            columnTracks.forEach { tr ->
                                SelaTrackRow(
                                    track = tr,
                                    isActive = playback.track?.id == tr.id,
                                    isPlaying = playback.isPlaying,
                                    isLiked = vm.isLiked(tr.id),
                                    compact = true,
                                    onPlay = { vm.playTrack(tr) },
                                    onToggleLike = { vm.toggleLike(tr) },
                                    onMenu = { onTrackMenu(tr) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // --- 3. Dynamic YouTube Music & Public Shelves (Sleek Compact Horizontal Carousels!) ---
        shelves.forEachIndexed { shelfIdx, shelf ->
            val matchFilter = when (selectedFilter) {
                "Semua" -> true
                "Rilisan baru" -> shelf.id == "new-releases"
                "Trending" -> shelf.id == "trending"
                "Untuk kamu" -> shelf.id != "new-releases" && shelf.id != "trending"
                else -> false
            }
            val uniqueItems = shelf.items.distinctBy { it.id }
            if (matchFilter && uniqueItems.isNotEmpty()) {
                item(key = "head_${shelfIdx}_${shelf.id}") {
                    YtmShelfHeader(
                        eyebrow = when (shelf.id) {
                            "trending" -> "TANGGA LAGU · ${discovery.profile.regionLabel.uppercase()}"
                            "new-releases" -> "BARU DIRILIS"
                            else -> "UNTUK KAMU"
                        },
                        title = shelf.title,
                        actionLabel = if (isEn) "Play all" else "Putar semua",
                        onAction = { vm.playTracksNow(uniqueItems.take(15)) },
                    )
                }
                if (shelf.id == "trending") {
                    // YT Music Chart Pager: horizontal swipeable 4-row ranked columns!
                    val chartCols = uniqueItems.take(12).chunked(4)
                    item(key = "trend_pager_$shelfIdx") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(chartCols, key = { colIdx, _ -> "tc_${shelfIdx}_$colIdx" }) { colIdx, colTracks ->
                                Column(
                                    modifier = Modifier
                                        .width(316.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(tokens.surface.copy(alpha = 0.84f))
                                        .border(0.85.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    colTracks.forEachIndexed { rowIdx, tr ->
                                        SelaTrackRow(
                                            track = tr,
                                            index = colIdx * 4 + rowIdx,
                                            isActive = playback.track?.id == tr.id,
                                            isPlaying = playback.isPlaying,
                                            isLiked = vm.isLiked(tr.id),
                                            compact = true,
                                            onPlay = { vm.playTrack(tr) },
                                            onToggleLike = { vm.toggleLike(tr) },
                                            onMenu = { onTrackMenu(tr) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Compact Horizontal Carousel (`134dp` cards -> 2.7 cards across, super airy!)
                    item(key = "row_${shelfIdx}_${shelf.id}") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(uniqueItems.take(16), key = { idx, t -> "sh_${shelfIdx}_${idx}_${t.id}" }) { _, track ->
                                SelaCompactCarouselCard(
                                    track = track,
                                    isPlaying = playback.track?.id == track.id,
                                    cardWidth = cardWidth,
                                    onPlay = { vm.playTrack(track) },
                                    onMenu = { onTrackMenu(track) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // --- 4. Community Playlists Compact Horizontal Carousel ---
        if (selectedFilter == "Semua" && community.isNotEmpty()) {
            item(key = "home_comm_head") {
                YtmShelfHeader(
                    eyebrow = "KOMUNITAS",
                    title = if (isEn) "From the community" else "Playlist komunitas",
                    actionLabel = if (isEn) "More" else "Lainnya",
                    onAction = onOpenCommunityTab,
                )
            }
            item(key = "home_comm_row") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(community.take(10), key = { idx, pl -> "hcomm_${idx}_${pl.id}" }) { _, pl ->
                        Column(
                            modifier = Modifier
                                .width(cardWidth)
                                .selaClickable(pressedScale = 0.96f) { onOpenCommunityPlaylist(pl) },
                        ) {
                            SelaArtwork(
                                url = pl.thumbnail ?: "",
                                cornerRadius = 14.dp,
                                cropYoutubeBars = false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp)),
                            )
                            Spacer(Modifier.height(7.dp))
                            Text(
                                text = pl.title,
                                color = tokens.text,
                                fontSize = 13.sp,
                                lineHeight = 16.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = pl.author ?: "YouTube Music",
                                color = tokens.textMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    // --- Music Taste / Genre Picker Sheet ---
    if (showGenreSheet) {
        var draft by remember(selectedGenres) { mutableStateOf(selectedGenres) }
        ModalBottomSheet(
            onDismissRequest = { showGenreSheet = false },
            containerColor = tokens.surface,
            contentColor = tokens.text,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Selera Musikmu", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tokens.text)
                Text("Pilih genre favorit untuk melatih rekomendasi Untuk Kamu di Home.", color = tokens.textMuted, fontSize = 13.sp)
                availableGenres.chunked(2).forEach { rowGenres ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        rowGenres.forEach { g ->
                            val picked = g.id in draft
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (picked) tokens.accent.copy(alpha = 0.22f) else tokens.surfaceElevated)
                                    .border(1.dp, if (picked) tokens.accent else tokens.border, RoundedCornerShape(14.dp))
                                    .selaClickable(pressedScale = 0.95f) {
                                        draft = if (picked) draft - g.id else draft + g.id
                                    }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                            ) {
                                Text(
                                    text = g.label,
                                    color = if (picked) tokens.accent else tokens.text,
                                    fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (rowGenres.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Button(
                    onClick = {
                        vm.saveGenres(draft)
                        showGenreSheet = false
                    },
                    enabled = draft.isNotEmpty(),
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.onAccent),
                ) {
                    Text("Simpan Selera (${draft.size})", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun MiniGlassPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    Row(
        modifier = Modifier
            .selaGlowGlass(shape = CircleShape, accentGlow = false, alpha = 0.72f)
            .selaClickable(pressedScale = 0.93f, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            color = tokens.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun YtmShelfHeader(
    eyebrow: String?,
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val tokens = LocalSelaTokens.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (!eyebrow.isNullOrBlank()) {
                Text(
                    text = eyebrow,
                    color = tokens.textMuted.copy(alpha = 0.8f),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.9.sp,
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontSize = 20.sp,
                color = tokens.text,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .selaClickable(pressedScale = 0.92f, onClick = onAction)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text(
                    text = actionLabel,
                    color = tokens.text,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private fun buildGreeting(name: String?, isEn: Boolean): Pair<String, String> {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val who = name?.trim()?.takeIf { it.isNotBlank() }
    return if (isEn) {
        val base = when (hour) {
            in 5..11 -> if (who != null) "Good morning, $who" else "Good morning"
            in 12..16 -> if (who != null) "Good afternoon, $who" else "Good afternoon"
            in 17..20 -> if (who != null) "Good evening, $who" else "Good evening"
            else -> if (who != null) "Late-night mix, $who" else "Late night listening"
        }
        base to ""
    } else {
        val base = when (hour) {
            in 5..11 -> if (who != null) "Selamat pagi, $who" else "Selamat pagi"
            in 12..15 -> if (who != null) "Selamat siang, $who" else "Selamat siang"
            in 16..18 -> if (who != null) "Selamat sore, $who" else "Selamat sore"
            else -> if (who != null) "Santai malam ini, $who" else "Teman santai malam ini"
        }
        base to ""
    }
}
