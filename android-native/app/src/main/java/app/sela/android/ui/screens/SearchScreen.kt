package app.sela.android.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import app.sela.android.model.Track
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.SelaArtwork
import app.sela.android.ui.components.SelaTrackRow
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.theme.LocalSelaTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class MoodTile(
    val title: String,
    val query: String,
    val accent: Color,
)

private val SEARCH_MOODS = listOf(
    MoodTile("Santai", "chill relaxing music", Color(0xFF60A5FA)),
    MoodTile("Fokus", "instrumental focus study music", Color(0xFFA78BFA)),
    MoodTile("Semangat", "feel good upbeat music", Color(0xFFFBBF24)),
    MoodTile("Olahraga", "workout music", Color(0xFF34D399)),
)

@UnstableApi
@Composable
fun SearchScreen(
    vm: SelaViewModel,
    onTrackMenu: (Track) -> Unit,
    onOpenChannel: (name: String, videoId: String?) -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val playback by vm.playback.collectAsState()
    val discovery by vm.discovery.collectAsState()
    val recentSearches by vm.recentSearches.collectAsState()
    val settings by vm.settings.collectAsState()
    val isEn = settings.language == "en"
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var query by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var results by remember { mutableStateOf<List<Track>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) {
            suggestions = emptyList()
            if (q.isEmpty()) {
                results = emptyList()
                errorMsg = null
            }
            return@LaunchedEffect
        }
        delay(220L)
        suggestions = vm.searchSuggestions(q)
    }

    fun executeSearch(q: String) {
        val clean = q.trim()
        if (clean.isBlank()) return
        query = clean
        suggestions = emptyList()
        focusManager.clearFocus()
        vm.addRecentSearch(clean)
        scope.launch {
            searching = true
            errorMsg = null
            results = emptyList()
            runCatching { vm.searchTracks(clean) }
                .onSuccess { results = it }
                .onFailure { errorMsg = it.message ?: "Pencarian gagal" }
            searching = false
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 74.dp, bottom = 166.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "search_title") {
            Text(
                text = "Cari",
                style = MaterialTheme.typography.headlineSmall,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold,
                color = tokens.text,
            )
        }

        // --- Exact WebView Pill Search Form (`.search-form` in `styles.css` lines 6143-6161) ---
        item(key = "search_form") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(Color(0xDB1B1D22))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), CircleShape)
                    .padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = tokens.textMuted, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("Judul lagu atau artis", color = tokens.textMuted, fontSize = 14.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = tokens.text, fontSize = 14.5.sp),
                        cursorBrush = SolidColor(tokens.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { executeSearch(query) }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { query = ""; suggestions = emptyList(); results = emptyList() },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Bersihkan", tint = tokens.textMuted, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (query.isNotBlank()) Color.White else Color.White.copy(alpha = 0.25f))
                        .selaClickable(enabled = query.isNotBlank(), pressedScale = 0.92f) { executeSearch(query) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text("Cari", color = Color(0xFF0E1014), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // --- Autocomplete Suggestions ---
        if (suggestions.isNotEmpty() && query.trim().length >= 2) {
            item(key = "suggestions_box") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(tokens.surface.copy(alpha = 0.92f))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                        .padding(vertical = 4.dp),
                ) {
                    suggestions.take(6).forEach { sug ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selaClickable(pressedScale = 0.98f) { executeSearch(sug) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(sug, color = tokens.text, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Rounded.NorthWest, contentDescription = null, tint = tokens.textMuted, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        }

        // --- Loading / Error / Results ---
        if (searching) {
            item(key = "searching_spin") {
                Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = tokens.accent)
                }
            }
        } else if (!errorMsg.isNullOrBlank()) {
            item(key = "search_err") {
                Text(errorMsg!!, color = tokens.danger, fontSize = 13.5.sp)
            }
        } else if (results.isNotEmpty()) {
            // Quick "Buka Channel Artis" shortcut card for the top matched artist!
            val topMatch = results.firstOrNull { !it.channel.isNullOrBlank() }
            if (topMatch != null) {
                item(key = "sr_artist_shortcut") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF1A1C23))
                            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                            .selaClickable(pressedScale = 0.98f) {
                                onOpenChannel(topMatch.channel!!, topMatch.id)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SelaArtwork(
                            url = topMatch.thumbUrl,
                            cornerRadius = 999.dp,
                            modifier = Modifier
                                .size(44.dp)
                                .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("CHANNEL ARTIS", color = tokens.textMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                            Text(topMatch.channel!!, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White)
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        ) {
                            Text("Lihat", color = Color(0xFF0E1014), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            itemsIndexed(results, key = { idx, t -> "sr_${idx}_${t.id}" }) { _, track ->
                SelaTrackRow(
                    track = track,
                    isActive = playback.track?.id == track.id,
                    isPlaying = playback.isPlaying,
                    isLiked = vm.isLiked(track.id),
                    glassCard = true,
                    onPlay = { vm.playTrack(track) },
                    onToggleLike = { vm.toggleLike(track) },
                    onMenu = { onTrackMenu(track) },
                )
            }
        } else if (query.isBlank()) {
            // --- Recent Searches (`.search-recent` in `styles.css` lines 6163-6173) ---
            if (recentSearches.isNotEmpty()) {
                item(key = "recent_head") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Pencarian terbaru", color = tokens.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            text = "Hapus semua",
                            color = tokens.accent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .selaClickable(pressedScale = 0.92f) { vm.clearRecentSearches() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                items(recentSearches, key = { "rec_q_$it" }) { term ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(tokens.surface.copy(alpha = 0.80f))
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                            .selaClickable(pressedScale = 0.98f) { executeSearch(term) }
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.History, contentDescription = null, tint = tokens.textMuted, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(term, color = tokens.text, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { vm.removeRecentSearch(term) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Hapus", tint = tokens.textMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // --- Discovery "Untuk kamu" 2-Col Art Tiles (`.search-art-tile`) ---
            val pickTiles = discovery.items.distinctBy { it.id }.take(6)
            if (pickTiles.isNotEmpty()) {
                item(key = "disc_head") {
                    Column(modifier = Modifier.padding(top = 6.dp)) {
                        Text("Untuk kamu", color = tokens.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Text("Pilihan berdasarkan genre favoritmu", color = tokens.textMuted, fontSize = 12.5.sp)
                    }
                }
                itemsIndexed(pickTiles.chunked(2), key = { idx, _ -> "sat_$idx" }) { _, pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        pair.forEach { tr ->
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(tokens.surface.copy(alpha = 0.82f))
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                    .selaClickable(pressedScale = 0.97f) { executeSearch(tr.channel ?: tr.title) }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SelaArtwork(url = tr.thumbUrl, cornerRadius = 10.dp, modifier = Modifier.size(44.dp))
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tr.channel ?: tr.title,
                                        color = tokens.text,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = tr.title,
                                        color = tokens.textMuted,
                                        fontSize = 11.2.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            // --- "Suasana & momen" 2-Col Mood Cards (`.search-mood-tile` from `Search.svelte` lines 21-26, 367-392) ---
            item(key = "moods_head") {
                Text(
                    text = "Suasana & momen",
                    color = tokens.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            itemsIndexed(SEARCH_MOODS.chunked(2), key = { idx, _ -> "md_$idx" }) { _, pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    pair.forEach { mood ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(86.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            mood.accent.copy(alpha = 0.22f),
                                            tokens.surface.copy(alpha = 0.88f),
                                        ),
                                    ),
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(16.dp))
                                .selaClickable(pressedScale = 0.96f) { executeSearch(mood.query) }
                                .padding(14.dp),
                        ) {
                            Text(
                                text = mood.title,
                                color = tokens.text,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.5.sp,
                                modifier = Modifier.align(Alignment.TopStart),
                            )
                            Canvas(
                                modifier = Modifier
                                    .size(38.dp)
                                    .align(Alignment.BottomEnd),
                            ) {
                                val bars = listOf(0.42f, 0.86f, 0.64f, 1.0f, 0.38f)
                                val step = size.width / bars.size
                                bars.forEachIndexed { i, h ->
                                    val x = i * step + step / 2f
                                    val barH = size.height * h
                                    val topY = (size.height - barH) / 2f
                                    drawLine(
                                        color = mood.accent.copy(alpha = 0.85f),
                                        start = Offset(x, topY),
                                        end = Offset(x, topY + barH),
                                        strokeWidth = 3.dp.toPx(),
                                        cap = StrokeCap.Round,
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
