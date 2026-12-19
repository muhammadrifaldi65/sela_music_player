package app.sela.android.ui

import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import androidx.palette.graphics.Palette
import app.sela.android.SelaCore
import app.sela.android.island.DynamicIslandManager
import app.sela.android.model.*
import app.sela.android.playback.SelaPlaybackService
import app.sela.android.playback.Source
import app.sela.android.ui.screens.TogetherChatMsg
import app.sela.android.ui.screens.TogetherUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@UnstableApi
class SelaViewModel(application: Application) : AndroidViewModel(application) {
    val playback: StateFlow<PlaybackUiState> = SelaPlaybackService.uiState

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _adaptiveAccent = MutableStateFlow<Color?>(null)
    val adaptiveAccent: StateFlow<Color?> = _adaptiveAccent.asStateFlow()

    private val _artworkPalette = MutableStateFlow<List<Color>>(emptyList())
    val artworkPalette: StateFlow<List<Color>> = _artworkPalette.asStateFlow()

    private val _eqPreset = MutableStateFlow("flat")
    val eqPreset: StateFlow<String> = _eqPreset.asStateFlow()

    private val _bassBoost = MutableStateFlow(0)
    val bassBoost: StateFlow<Int> = _bassBoost.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1.0f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _playbackPitch = MutableStateFlow(1.0f)
    val playbackPitch: StateFlow<Float> = _playbackPitch.asStateFlow()

    private val _audioVibe = MutableStateFlow("normal") // normal | slowed | nightcore
    val audioVibe: StateFlow<String> = _audioVibe.asStateFlow()

    private val _skipSilence = MutableStateFlow(false)
    val skipSilence: StateFlow<Boolean> = _skipSilence.asStateFlow()

    private val _spatialAudio = MutableStateFlow(false)
    val spatialAudio: StateFlow<Boolean> = _spatialAudio.asStateFlow()

    private val _ytmStatus = MutableStateFlow(YtmStatus())
    val ytmStatus: StateFlow<YtmStatus> = _ytmStatus.asStateFlow()

    private val _homeShelves = MutableStateFlow<List<HomeShelf>>(emptyList())
    val homeShelves: StateFlow<List<HomeShelf>> = _homeShelves.asStateFlow()

    private val _discovery = MutableStateFlow(DiscoveryFeedResult())
    val discovery: StateFlow<DiscoveryFeedResult> = _discovery.asStateFlow()

    private val _homeLoading = MutableStateFlow(true)
    val homeLoading: StateFlow<Boolean> = _homeLoading.asStateFlow()

    private val _playlists = MutableStateFlow<List<PlaylistSummary>>(emptyList())
    val playlists: StateFlow<List<PlaylistSummary>> = _playlists.asStateFlow()

    private val _likedTracks = MutableStateFlow<List<Track>>(emptyList())
    val likedTracks: StateFlow<List<Track>> = _likedTracks.asStateFlow()

    private val _offlineTracks = MutableStateFlow<List<OfflineTrack>>(emptyList())
    val offlineTracks: StateFlow<List<OfflineTrack>> = _offlineTracks.asStateFlow()

    private val _history = MutableStateFlow<List<ListenEntry>>(emptyList())
    val history: StateFlow<List<ListenEntry>> = _history.asStateFlow()

    private val _smartMixes = MutableStateFlow<List<SmartMix>>(emptyList())
    val smartMixes: StateFlow<List<SmartMix>> = _smartMixes.asStateFlow()

    private val _community = MutableStateFlow<List<CommunityPlaylist>>(emptyList())
    val community: StateFlow<List<CommunityPlaylist>> = _community.asStateFlow()

    private val _queue = MutableStateFlow<List<QueueEntry>>(emptyList())
    val queue: StateFlow<List<QueueEntry>> = _queue.asStateFlow()

    private val _lyrics = MutableStateFlow(LyricState())
    val lyrics: StateFlow<LyricState> = _lyrics.asStateFlow()

    private val _lyricOffsetSec = MutableStateFlow(0.0)
    val lyricOffsetSec: StateFlow<Double> = _lyricOffsetSec.asStateFlow()

    private val _lyricTranslations = MutableStateFlow<List<TranslatedLyricLine>>(emptyList())
    val lyricTranslations: StateFlow<List<TranslatedLyricLine>> = _lyricTranslations.asStateFlow()

    private val _lyricTranslateEnabled = MutableStateFlow(false)
    val lyricTranslateEnabled: StateFlow<Boolean> = _lyricTranslateEnabled.asStateFlow()

    private val _lyricTranslating = MutableStateFlow(false)
    val lyricTranslating: StateFlow<Boolean> = _lyricTranslating.asStateFlow()

    private val _sleepRemainingSec = MutableStateFlow<Int?>(null)
    val sleepRemainingSec: StateFlow<Int?> = _sleepRemainingSec.asStateFlow()

    private val _sleepEndOfTrack = MutableStateFlow(false)
    val sleepEndOfTrack: StateFlow<Boolean> = _sleepEndOfTrack.asStateFlow()

    private val _replayStats = MutableStateFlow<ReplayStats?>(null)
    val replayStats: StateFlow<ReplayStats?> = _replayStats.asStateFlow()

    private val _replayLoading = MutableStateFlow(false)
    val replayLoading: StateFlow<Boolean> = _replayLoading.asStateFlow()

    private val _availableGenres = MutableStateFlow<List<GenreOption>>(emptyList())
    val availableGenres: StateFlow<List<GenreOption>> = _availableGenres.asStateFlow()

    private val _selectedGenres = MutableStateFlow<Set<String>>(emptySet())
    val selectedGenres: StateFlow<Set<String>> = _selectedGenres.asStateFlow()

    private val _blockedItems = MutableStateFlow<List<BlockedItem>>(emptyList())
    val blockedItems: StateFlow<List<BlockedItem>> = _blockedItems.asStateFlow()

    private val _backups = MutableStateFlow<List<BackupEntry>>(emptyList())
    val backups: StateFlow<List<BackupEntry>> = _backups.asStateFlow()

    private val _syncHostInfo = MutableStateFlow<SyncHostInfo?>(null)
    val syncHostInfo: StateFlow<SyncHostInfo?> = _syncHostInfo.asStateFlow()

    private val _batchDownloadProgress = MutableStateFlow<String?>(null)
    val batchDownloadProgress: StateFlow<String?> = _batchDownloadProgress.asStateFlow()

    private val _abLoopA = MutableStateFlow<Double?>(null)
    val abLoopA: StateFlow<Double?> = _abLoopA.asStateFlow()

    private val _abLoopB = MutableStateFlow<Double?>(null)
    val abLoopB: StateFlow<Double?> = _abLoopB.asStateFlow()

    private val _recentSearches = MutableStateFlow<List<String>>(emptyList())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    private val _likedCommentIds = MutableStateFlow<Set<String>>(emptySet())
    val likedCommentIds: StateFlow<Set<String>> = _likedCommentIds.asStateFlow()

    private val _audioSources = MutableStateFlow<List<AudioSourceConfig>>(emptyList())
    val audioSources: StateFlow<List<AudioSourceConfig>> = _audioSources.asStateFlow()

    private val _canvasInfo = MutableStateFlow<CanvasInfo?>(null)
    val canvasInfo: StateFlow<CanvasInfo?> = _canvasInfo.asStateFlow()

    private var sleepTimerJob: Job? = null

    private val _comments = MutableStateFlow(CommentsPage())
    val comments: StateFlow<CommentsPage> = _comments.asStateFlow()

    private val _commentsLoading = MutableStateFlow(false)
    val commentsLoading: StateFlow<Boolean> = _commentsLoading.asStateFlow()

    private val _channel = MutableStateFlow<ChannelProfile?>(null)
    val channel: StateFlow<ChannelProfile?> = _channel.asStateFlow()

    private val _channelLoading = MutableStateFlow(false)
    val channelLoading: StateFlow<Boolean> = _channelLoading.asStateFlow()

    private val _updateResult = MutableStateFlow<UpdateCheckResult?>(null)
    val updateResult: StateFlow<UpdateCheckResult?> = _updateResult.asStateFlow()

    private val _updateDownloading = MutableStateFlow(false)
    val updateDownloading: StateFlow<Boolean> = _updateDownloading.asStateFlow()

    private val _updateProgress = MutableStateFlow(0f)
    val updateProgress: StateFlow<Float> = _updateProgress.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val paletteCache = ConcurrentHashMap<String, Color>()
    private val auroraPaletteCache = ConcurrentHashMap<String, List<Color>>()
    private var lastObservedTrackId: String? = null
    private var lyricPollJob: Job? = null
    private var rotation = 0

    private val cachePrefs by lazy {
        getApplication<Application>().getSharedPreferences("sela_feed_cache", android.content.Context.MODE_PRIVATE)
    }

    init {
        restoreCachedHome()
        restoreRecentSearches()
        restoreLikedComments()
        restoreAudioFx()
        loadInitialData()
        observePlaybackChanges()
    }

    private fun restoreLikedComments() {
        runCatching {
            val saved = cachePrefs.getStringSet("liked_comment_ids", emptySet()) ?: emptySet()
            _likedCommentIds.value = saved.toSet()
        }
    }

    fun toggleCommentLike(commentId: String) {
        val next = if (commentId in _likedCommentIds.value) {
            _likedCommentIds.value - commentId
        } else {
            _likedCommentIds.value + commentId
        }
        _likedCommentIds.value = next
        runCatching {
            cachePrefs.edit().putStringSet("liked_comment_ids", next.take(500).toSet()).apply()
        }
    }

    private fun restoreAudioFx() {
        runCatching {
            val eq = cachePrefs.getString("fx_eq", "flat") ?: "flat"
            val bass = cachePrefs.getInt("fx_bass", 0).coerceIn(0, 100)
            val speed = cachePrefs.getFloat("fx_speed", 1.0f).coerceIn(0.5f, 2.0f)
            val pitch = cachePrefs.getFloat("fx_pitch", 1.0f).coerceIn(0.6f, 1.5f)
            val vibe = cachePrefs.getString("fx_vibe", "normal") ?: "normal"
            val skip = cachePrefs.getBoolean("fx_skip_silence", false)
            val spatial = cachePrefs.getBoolean("fx_spatial", false)
            _eqPreset.value = eq
            _bassBoost.value = bass
            _playbackSpeed.value = speed
            _playbackPitch.value = pitch
            _audioVibe.value = vibe
            _skipSilence.value = skip
            _spatialAudio.value = spatial
            SelaPlaybackService.withService(getApplication()) { svc ->
                svc.applyEqPreset(eq)
                svc.applyBassBoost(bass)
                svc.setPlaybackSpeedAndPitch(speed, pitch)
                svc.setSkipSilence(skip)
                svc.setSpatialAudioEnabled(spatial)
            }
        }
    }

    fun setSpatialAudioEnabled(enabled: Boolean) {
        _spatialAudio.value = enabled
        cachePrefs.edit().putBoolean("fx_spatial", enabled).apply()
        SelaPlaybackService.withService(getApplication()) { it.setSpatialAudioEnabled(enabled) }
    }

    fun setEqPreset(preset: String) {
        _eqPreset.value = preset
        cachePrefs.edit().putString("fx_eq", preset).apply()
        SelaPlaybackService.withService(getApplication()) { it.applyEqPreset(preset) }
    }

    fun setBassBoost(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        _bassBoost.value = clamped
        cachePrefs.edit().putInt("fx_bass", clamped).apply()
        SelaPlaybackService.withService(getApplication()) { it.applyBassBoost(clamped) }
    }

    fun setPlaybackSpeed(speed: Float) {
        val s = speed.coerceIn(0.5f, 2.0f)
        _playbackSpeed.value = s
        _playbackPitch.value = 1.0f
        _audioVibe.value = "normal"
        cachePrefs.edit()
            .putFloat("fx_speed", s)
            .putFloat("fx_pitch", 1.0f)
            .putString("fx_vibe", "normal")
            .apply()
        SelaPlaybackService.withService(getApplication()) { it.setPlaybackSpeedAndPitch(s, 1.0f) }
    }

    fun setAudioVibe(vibe: String) {
        _audioVibe.value = vibe
        val (speed, pitch) = when (vibe) {
            "slowed" -> 0.86f to 0.88f
            "nightcore" -> 1.22f to 1.18f
            else -> 1.0f to 1.0f
        }
        _playbackSpeed.value = speed
        _playbackPitch.value = pitch
        cachePrefs.edit()
            .putFloat("fx_speed", speed)
            .putFloat("fx_pitch", pitch)
            .putString("fx_vibe", vibe)
            .apply()
        SelaPlaybackService.withService(getApplication()) { it.setPlaybackSpeedAndPitch(speed, pitch) }
    }

    fun setSkipSilence(enabled: Boolean) {
        _skipSilence.value = enabled
        cachePrefs.edit().putBoolean("fx_skip_silence", enabled).apply()
        SelaPlaybackService.withService(getApplication()) { it.setSkipSilence(enabled) }
    }

    private fun restoreRecentSearches() {
        runCatching {
            val raw = cachePrefs.getString("recent_searches_json", null) ?: return
            val arr = JSONArray(raw)
            _recentSearches.value = (0 until arr.length())
                .mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                .take(8)
        }
    }

    private fun persistRecentSearches(list: List<String>) {
        _recentSearches.value = list
        runCatching {
            val arr = JSONArray().apply { list.forEach { put(it) } }
            cachePrefs.edit().putString("recent_searches_json", arr.toString()).apply()
        }
    }

    fun addRecentSearch(term: String) {
        val clean = term.trim().replace(Regex("\\s+"), " ").take(160)
        if (clean.isBlank()) return
        val next = listOf(clean) + _recentSearches.value.filterNot { it.equals(clean, ignoreCase = true) }
        persistRecentSearches(next.take(8))
    }

    fun removeRecentSearch(term: String) {
        persistRecentSearches(_recentSearches.value.filterNot { it == term })
    }

    fun clearRecentSearches() {
        persistRecentSearches(emptyList())
    }

    private fun restoreCachedHome() {
        runCatching {
            cachePrefs.getString("discovery_json", null)?.let { raw ->
                _discovery.value = DiscoveryFeedResult.fromJson(JSONObject(raw))
                _homeLoading.value = false
            }
            cachePrefs.getString("shelves_json", null)?.let { raw ->
                val arr = JSONArray(raw)
                _homeShelves.value = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { HomeShelf.fromJson(it) }
                }
                if (_homeShelves.value.isNotEmpty()) _homeLoading.value = false
            }
        }
    }

    fun showToast(message: String) {
        _toast.value = message
    }

    fun clearToast() {
        _toast.value = null
    }

    private fun loadInitialData() {
        viewModelScope.launch {
            runCatching {
                val st = AppSettings.fromJson(SelaCore.invokeObject("get_app_settings"))
                _settings.value = st
                DynamicIslandManager.setEnabled(getApplication(), st.dynamicIsland)
                syncAudioEngine(st)
            }
            refreshAudioSources()
            refreshYtmStatus()
            refreshHome()
            refreshLibrary()
            refreshQueue()
            refreshHistory()
            checkUpdateSilently()
        }
    }

    private fun observePlaybackChanges() {
        viewModelScope.launch {
            playback.collect { state ->
                val tr = state.track ?: return@collect
                if (tr.id != lastObservedTrackId) {
                    val prevId = lastObservedTrackId
                    lastObservedTrackId = tr.id
                    if (prevId != null && _sleepEndOfTrack.value) {
                        _sleepEndOfTrack.value = false
                        SelaPlaybackService.withService(getApplication()) {
                            if (!SelaPlaybackService.uiState.value.paused) it.togglePlayPause()
                        }
                        showToast("Sleep Timer: berhenti di akhir lagu")
                    }
                    _lyricOffsetSec.value = 0.0
                    _lyricTranslations.value = emptyList()
                    _lyricTranslateEnabled.value = false
                    _abLoopA.value = null
                    _abLoopB.value = null
                    _canvasInfo.value = null
                    prepareLyricsFor(tr)
                    loadCommentsFor(tr.id)
                    updateAdaptiveAccent(tr)
                    fetchCanvasFor(tr)
                    refreshQueue()
                }
                val loopA = _abLoopA.value
                val loopB = _abLoopB.value
                if (loopA != null && loopB != null && loopB > loopA + 0.4 && !state.paused && state.positionSec >= loopB) {
                    seekTo(loopA)
                }
            }
        }
    }

    private fun updateAdaptiveAccent(track: Track) {
        if (track.isLocal || track.artworkUrl.isBlank()) {
            _adaptiveAccent.value = null
            _artworkPalette.value = emptyList()
            return
        }
        val cachedAccent = paletteCache[track.id]
        val cachedAurora = auroraPaletteCache[track.id]
        if (cachedAccent != null && !cachedAurora.isNullOrEmpty()) {
            _adaptiveAccent.value = cachedAccent
            _artworkPalette.value = cachedAurora
            if (_settings.value.appearance.adaptiveAccent) {
                DynamicIslandManager.setAccentColor(cachedAccent.toArgb())
            }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val bmp = runCatching {
                URL(track.thumbUrl).openStream().use { BitmapFactory.decodeStream(it) }
            }.getOrNull() ?: return@launch
            val palette = Palette.from(bmp).maximumColorCount(16).generate()

            fun boostSwatch(rgb: Int, minSat: Float, maxSat: Float, minL: Float, maxL: Float): Color {
                val hsl = FloatArray(3)
                androidx.core.graphics.ColorUtils.colorToHSL(rgb, hsl)
                hsl[1] = hsl[1].coerceIn(minSat, maxSat)
                hsl[2] = hsl[2].coerceIn(minL, maxL)
                return Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
            }

            val raw = palette.lightVibrantSwatch?.rgb
                ?: palette.vibrantSwatch?.rgb
                ?: palette.lightMutedSwatch?.rgb
                ?: palette.dominantSwatch?.rgb
                ?: return@launch

            val lifted = boostSwatch(raw, 0.38f, 0.78f, 0.64f, 0.78f)
            paletteCache[track.id] = lifted
            _adaptiveAccent.value = lifted

            // Extract 3 lush, atmospheric album-art colors for Fullscreen Lyrics Aurora
            val candidateRgbs = listOfNotNull(
                palette.vibrantSwatch?.rgb,
                palette.darkVibrantSwatch?.rgb,
                palette.lightVibrantSwatch?.rgb,
                palette.dominantSwatch?.rgb,
                palette.mutedSwatch?.rgb,
                palette.darkMutedSwatch?.rgb,
            ).distinct()
            val auroraColors = candidateRgbs.take(3).mapIndexed { idx, rgb ->
                when (idx) {
                    0 -> boostSwatch(rgb, 0.58f, 0.92f, 0.42f, 0.58f)
                    1 -> boostSwatch(rgb, 0.50f, 0.88f, 0.34f, 0.52f)
                    else -> boostSwatch(rgb, 0.45f, 0.82f, 0.30f, 0.48f)
                }
            }.ifEmpty { listOf(lifted) }
            auroraPaletteCache[track.id] = auroraColors
            _artworkPalette.value = auroraColors

            if (_settings.value.appearance.adaptiveAccent) {
                DynamicIslandManager.setAccentColor(lifted.toArgb())
            }
        }
    }

    fun refreshYtmStatus() {
        viewModelScope.launch {
            runCatching {
                _ytmStatus.value = YtmStatus.fromJson(SelaCore.invokeObject("ytm_status"))
            }
        }
    }

    fun signInWithCookie(rawCookie: String) {
        viewModelScope.launch {
            runCatching {
                val st = YtmStatus.fromJson(
                    SelaCore.invokeObject("ytm_sign_in_cookie", JSONObject().put("rawCookie", rawCookie)),
                )
                _ytmStatus.value = st
                showToast("Terhubung sebagai ${st.name ?: "YouTube Music"}")
                SelaCore.invokeRaw("ytm_sync_library")
                refreshYtmStatus()
                refreshHome()
                refreshLibrary()
            }.onFailure { showToast(it.message ?: "Login YouTube Music gagal") }
        }
    }

    fun logoutYtm() {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("ytm_logout")
                _ytmStatus.value = YtmStatus()
                showToast("Keluar dari akun YouTube Music")
                refreshHome()
            }.onFailure { showToast(it.message ?: "Gagal keluar akun") }
        }
    }

    fun refreshHome() {
        viewModelScope.launch {
            if (_discovery.value.items.isEmpty() && _homeShelves.value.isEmpty()) {
                _homeLoading.value = true
            }
            rotation += 1
            val discJob = launch {
                runCatching {
                    val obj = SelaCore.invokeObject("discovery_feed", JSONObject().put("rotation", rotation))
                    val parsed = DiscoveryFeedResult.fromJson(obj)
                    _discovery.value = parsed
                    if (parsed.items.isNotEmpty()) {
                        _homeLoading.value = false
                        cachePrefs.edit().putString("discovery_json", obj.toString()).apply()
                    }
                }
            }
            val shelvesJob = launch {
                runCatching {
                    val arr = SelaCore.invokeArray("music_home")
                    val list = (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let { HomeShelf.fromJson(it) }
                    }
                    _homeShelves.value = list
                    if (list.isNotEmpty()) {
                        _homeLoading.value = false
                        cachePrefs.edit().putString("shelves_json", arr.toString()).apply()
                    }
                }
            }
            discJob.join()
            shelvesJob.join()
            _homeLoading.value = false
        }
    }

    fun setRegion(code: String) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeObject("set_discovery_region", JSONObject().put("region", code))
                refreshHome()
            }.onFailure { showToast(it.message ?: "Gagal mengganti wilayah") }
        }
    }

    fun resetHomeActivity() {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeObject("reset_home_activity")
                showToast("Aktivitas Home berhasil direset")
                refreshHome()
            }.onFailure { showToast(it.message ?: "Gagal mereset Home") }
        }
    }

    fun toggleLike(track: Track) {
        if (track.isLocal) return
        val currentlyLiked = (_discovery.value.profile.feedback[track.id] ?: 0) == 1
        val nextSignal = if (currentlyLiked) 0 else 1
        viewModelScope.launch {
            runCatching {
                val prof = DiscoveryProfile.fromJson(
                    SelaCore.invokeObject(
                        "submit_track_feedback",
                        JSONObject().put("track", track.toJson()).put("signal", nextSignal),
                    ),
                )
                _discovery.value = _discovery.value.copy(profile = prof)
                refreshLiked()
                showToast(if (nextSignal == 1) "Ditambahkan ke Lagu Disukai" else "Dihapus dari Lagu Disukai")
            }.onFailure { showToast(it.message ?: "Gagal memperbarui suka") }
        }
    }

    fun isLiked(trackId: String): Boolean = (_discovery.value.profile.feedback[trackId] ?: 0) == 1

    fun isDisliked(trackId: String): Boolean = (_discovery.value.profile.feedback[trackId] ?: 0) == -1

    fun toggleDislike(track: Track) {
        if (track.isLocal) return
        val currentlyDisliked = isDisliked(track.id)
        val nextSignal = if (currentlyDisliked) 0 else -1
        viewModelScope.launch {
            runCatching {
                val prof = DiscoveryProfile.fromJson(
                    SelaCore.invokeObject(
                        "submit_track_feedback",
                        JSONObject().put("track", track.toJson()).put("signal", nextSignal),
                    ),
                )
                _discovery.value = _discovery.value.copy(profile = prof)
                refreshLiked()
                showToast(if (nextSignal == -1) "Rekomendasi lagu serupa dikurangi" else "Status tidak suka dihapus")
            }.onFailure { showToast(it.message ?: "Gagal memperbarui umpan balik") }
        }
    }

    fun setLoopA() {
        val pos = playback.value.positionSec.coerceAtLeast(0.0)
        _abLoopA.value = pos
        val curB = _abLoopB.value
        if (curB != null && curB <= pos + 0.5) _abLoopB.value = null
        showToast("Titik A diatur ke ${formatSimpleTime(pos)}")
    }

    fun setLoopB() {
        val pos = playback.value.positionSec.coerceAtLeast(0.0)
        val curA = _abLoopA.value
        if (curA == null) {
            _abLoopA.value = 0.0
        }
        if (pos <= (_abLoopA.value ?: 0.0) + 0.5) {
            showToast("Titik B harus setelah titik A")
            return
        }
        _abLoopB.value = pos
        showToast("A–B Loop aktif (${formatSimpleTime(_abLoopA.value ?: 0.0)} – ${formatSimpleTime(pos)})")
    }

    fun clearAbLoop() {
        _abLoopA.value = null
        _abLoopB.value = null
        showToast("A–B Loop dimatikan")
    }

    private fun formatSimpleTime(secs: Double): String {
        val total = secs.toInt().coerceAtLeast(0)
        return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
    }

    fun playTrack(track: Track, entryId: Long? = null) {
        SelaPlaybackService.withService(getApplication(), foreground = true) { service ->
            service.playTrack(track, entryId)
        }
    }

    fun playTracksNow(tracks: List<Track>, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val arr = JSONArray().apply { tracks.forEach { put(it.toJson()) } }
                val res = SelaCore.invokeArray(
                    "replace_queue_tracks",
                    JSONObject().put("tracks", arr).put("shuffle", shuffle),
                )
                val entries = (0 until res.length()).mapNotNull { i ->
                    res.optJSONObject(i)?.let { QueueEntry.fromJson(it) }
                }
                _queue.value = entries
                val first = entries.firstOrNull() ?: return@launch
                SelaPlaybackService.withService(getApplication(), foreground = true) { svc ->
                    svc.syncFromStore()
                    svc.playTrack(first.track, first.entryId)
                }
            }.onFailure { showToast(it.message ?: "Gagal memutar daftar lagu") }
        }
    }

    fun togglePlayPause() {
        SelaPlaybackService.withService(getApplication(), foreground = true) { it.togglePlayPause() }
    }

    fun skipNext() {
        SelaPlaybackService.withService(getApplication(), foreground = true) { it.advance(1, false) }
    }

    fun skipPrevious() {
        SelaPlaybackService.withService(getApplication(), foreground = true) { it.advance(-1, false) }
    }

    fun seekTo(seconds: Double) {
        SelaPlaybackService.withService(getApplication()) { it.seekToSec(seconds) }
    }

    fun cycleRepeat() {
        val next = when (playback.value.repeat) {
            "off" -> "queue"
            "queue" -> "song"
            else -> "off"
        }
        setPlaybackOptions(next, playback.value.autoplay)
    }

    fun setPlaybackOptions(repeat: String, autoplay: Boolean) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw(
                    "set_playback_options",
                    JSONObject().put("repeat", repeat).put("autoplay", autoplay),
                )
                SelaPlaybackService.withService(getApplication()) { it.syncFromStore() }
            }
        }
    }

    fun enqueue(track: Track, next: Boolean = false) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw(
                    if (next) "enqueue_next" else "enqueue",
                    JSONObject().put("track", track.toJson()),
                )
                refreshQueue()
                SelaPlaybackService.withService(getApplication()) { it.syncFromStore() }
                showToast(if (next) "Akan diputar berikutnya" else "Ditambahkan ke antrean")
            }.onFailure { showToast(it.message ?: "Gagal menambah antrean") }
        }
    }

    fun refreshQueue() {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray("queue_entries")
                _queue.value = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { QueueEntry.fromJson(it) }
                }
            }
        }
    }

    fun shuffleQueue() {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("shuffle_queue")
                refreshQueue()
                SelaPlaybackService.withService(getApplication()) { it.syncFromStore() }
                showToast("Antrean diacak")
            }
        }
    }

    fun clearUpcomingQueue() {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("clear_upcoming_queue")
                refreshQueue()
                SelaPlaybackService.withService(getApplication()) { it.syncFromStore() }
                showToast("Antrean berikutnya dibersihkan")
            }
        }
    }

    fun removeQueueEntry(entryId: Long) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("remove_queue_entry", JSONObject().put("id", entryId))
                refreshQueue()
                SelaPlaybackService.withService(getApplication()) { it.syncFromStore() }
            }
        }
    }

    // --- Search ---
    suspend fun searchTracks(query: String): List<Track> = withContext(Dispatchers.IO) {
        Source.searchTracks(query)
    }

    suspend fun searchSuggestions(query: String): List<String> {
        return runCatching {
            val arr = SelaCore.invokeArray("search_suggestions", JSONObject().put("query", query))
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }.getOrDefault(emptyList())
    }

    // --- Library, Playlists, Liked, Offline, Smart Mix ---
    fun refreshLibrary() {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray("playlists")
                _playlists.value = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { PlaylistSummary.fromJson(it) }
                }
            }
            refreshLiked()
            refreshOffline()
            refreshSmartMixes()
        }
    }

    fun refreshLiked() {
        viewModelScope.launch {
            runCatching {
                _likedTracks.value = SelaCore.invokeArray("liked_tracks").toTrackList()
            }
        }
    }

    fun refreshOffline() {
        viewModelScope.launch {
            runCatching {
                val obj = SelaCore.invokeObject("offline_tracks")
                val arr = obj.optJSONArray("items") ?: JSONArray()
                _offlineTracks.value = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    OfflineTrack(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        channel = o.optString("channel").takeIf { it.isNotBlank() && it != "null" },
                        sizeBytes = o.optLong("sizeBytes"),
                        savedAt = o.optLong("savedAt"),
                    )
                }
            }
        }
    }

    fun saveOffline(track: Track) {
        if (track.isLocal) return
        viewModelScope.launch {
            showToast("Mengunduh offline: ${track.title}…")
            runCatching {
                val (path, size) = withContext(Dispatchers.IO) {
                    val dir = File(getApplication<Application>().filesDir, "offline")
                    Source.downloadOffline(track, dir)
                }
                SelaCore.invokeRaw(
                    "record_offline_track",
                    JSONObject()
                        .put("track", track.toJson())
                        .put("path", path)
                        .put("sizeBytes", size),
                )
                refreshOffline()
                showToast("Tersimpan offline: ${track.title}")
            }.onFailure { showToast(it.message ?: "Gagal mengunduh offline") }
        }
    }

    fun removeOffline(id: String) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("remove_offline_track", JSONObject().put("id", id))
                refreshOffline()
                showToast("Dihapus dari offline")
            }
        }
    }

    fun clearAllOffline() {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("clear_all_offline_tracks")
                refreshOffline()
                showToast("Semua unduhan offline dihapus")
            }
        }
    }

    fun createPlaylist(name: String) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("create_playlist", JSONObject().put("name", name))
                refreshLibrary()
                showToast("Playlist \"$name\" dibuat")
            }.onFailure { showToast(it.message ?: "Gagal membuat playlist") }
        }
    }

    fun saveTracksAsPlaylist(name: String, tracks: List<Track>) {
        if (name.isBlank() || tracks.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val created = SelaCore.invokeObject("create_playlist", JSONObject().put("name", name.trim()))
                val newId = created.optLong("id", -1L)
                if (newId > 0L) {
                    tracks.forEach { tr ->
                        runCatching {
                            SelaCore.invokeRaw(
                                "add_track",
                                JSONObject().put("playlistId", newId).put("track", tr.toJson()),
                            )
                        }
                    }
                    refreshLibrary()
                    showToast("Disimpan ke playlist \"${name.trim()}\" (${tracks.size} lagu)")
                } else {
                    showToast("Gagal membuat playlist")
                }
            }.onFailure { showToast(it.message ?: "Gagal menyimpan playlist") }
        }
    }

    fun deletePlaylist(id: Long) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("delete_playlist", JSONObject().put("id", id))
                refreshLibrary()
                showToast("Playlist dihapus")
            }.onFailure { showToast(it.message ?: "Gagal menghapus playlist") }
        }
    }

    fun renamePlaylist(id: Long, name: String) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("rename_playlist", JSONObject().put("id", id).put("name", name))
                refreshLibrary()
                showToast("Nama playlist diperbarui")
            }.onFailure { showToast(it.message ?: "Gagal mengubah nama") }
        }
    }

    suspend fun loadPlaylistTracks(playlistId: Long): List<QueueEntry> {
        return runCatching {
            val arr = SelaCore.invokeArray("playlist_tracks", JSONObject().put("playlistId", playlistId))
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { QueueEntry.fromJson(it) } }
        }.getOrDefault(emptyList())
    }

    fun addTrackToPlaylist(playlistId: Long, track: Track) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw(
                    "add_track",
                    JSONObject().put("playlistId", playlistId).put("track", track.toJson()),
                )
                refreshLibrary()
                showToast("Ditambahkan ke playlist")
            }.onFailure { showToast(it.message ?: "Gagal menambah lagu") }
        }
    }

    fun removeTrackFromPlaylist(entryId: Long, onDone: () -> Unit) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("remove_track", JSONObject().put("entryId", entryId))
                refreshLibrary()
                onDone()
            }
        }
    }

    suspend fun reorderPlaylistTracks(playlistId: Long, entryIds: List<Long>) {
        runCatching {
            val arr = JSONArray().apply { entryIds.forEach { put(it) } }
            SelaCore.invokeRaw(
                "reorder_tracks",
                JSONObject().put("playlistId", playlistId).put("ids", arr),
            )
            refreshLibrary()
        }
    }

    fun importExternalPlaylist(url: String, customName: String? = null) {
        viewModelScope.launch {
            showToast("Mengimpor playlist…")
            runCatching {
                val args = JSONObject().put("url", url)
                if (!customName.isNullOrBlank()) args.put("name", customName)
                val res = SelaCore.invokeObject("import_external_playlist", args)
                refreshLibrary()
                showToast("Diimpor: ${res.optString("name")} (${res.optInt("imported")} lagu)")
            }.onFailure { showToast(it.message ?: "Gagal mengimpor playlist") }
        }
    }

    fun refreshSmartMixes() {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray("smart_mixes")
                _smartMixes.value = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    SmartMix(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        subtitle = o.optString("subtitle"),
                        tracks = o.optJSONArray("tracks").toTrackList(),
                    )
                }
            }
        }
    }

    // --- History & Community ---
    fun refreshHistory() {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray("listening_history")
                _history.value = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    ListenEntry(
                        id = o.optLong("id"),
                        videoId = o.optString("video_id"),
                        title = o.optString("title"),
                        artist = o.optString("artist").takeIf { it.isNotBlank() && it != "null" },
                        playedAt = o.optLong("played_at"),
                    )
                }
            }
        }
    }

    fun deleteHistory() {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("delete_listening_history")
                refreshHistory()
                showToast("Riwayat putar dihapus")
            }
        }
    }

    fun loadCommunity(query: String = "") {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray("community_playlists", JSONObject().put("query", query))
                _community.value = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    CommunityPlaylist(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        author = o.optString("author").takeIf { it.isNotBlank() && it != "null" },
                        thumbnail = o.optString("thumbnail").takeIf { it.isNotBlank() && it != "null" },
                        count = o.optString("count").takeIf { it.isNotBlank() && it != "null" },
                    )
                }
            }
        }
    }

    suspend fun loadCommunityTracks(id: String): List<Track> = runCatching {
        SelaCore.invokeArray("community_playlist_tracks", JSONObject().put("id", id)).toTrackList()
    }.getOrDefault(emptyList())

    fun saveCommunityPlaylist(id: String, name: String) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("save_community_playlist", JSONObject().put("id", id).put("name", name))
                refreshLibrary()
                showToast("Disimpan ke Playlist saya")
            }.onFailure { showToast(it.message ?: "Gagal menyimpan playlist") }
        }
    }

    // --- Lyrics ---
    fun prepareLyricsFor(track: Track) {
        lyricPollJob?.cancel()
        _lyrics.value = LyricState(status = "loading")
        lyricPollJob = viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw(
                    "prepare_lyrics",
                    JSONObject()
                        .put("trackId", track.id)
                        .put("title", track.title)
                        .put("artist", track.channel ?: ""),
                )
            }
            repeat(36) {
                val st = runCatching {
                    val args = JSONObject().put("trackId", track.id)
                    val dur = playback.value.durationSec
                    if (dur > 0) args.put("duration", dur)
                    LyricState.fromJson(SelaCore.invokeObject("lyric_state", args))
                }.getOrNull()
                if (st != null) {
                    _lyrics.value = st
                    val anyProvLoading = st.providers.any { it.state == "loading" }
                    if (!anyProvLoading && (st.status == "ready" || st.status == "unavailable" || st.status == "empty" || st.status == "error")) {
                        return@launch
                    }
                }
                delay(400L)
            }
        }
    }

    fun selectLyricProvider(trackId: String, provider: String) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw(
                    "select_lyric_provider",
                    JSONObject().put("trackId", trackId).put("provider", provider).put("retry", true),
                )
                _lyricTranslations.value = emptyList()
                _lyricTranslateEnabled.value = false
                playback.value.track?.takeIf { it.id == trackId }?.let { prepareLyricsFor(it) }
            }
        }
    }

    fun searchLyricsOverride(trackId: String, title: String, artist: String) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw(
                    "search_lyrics_override",
                    JSONObject()
                        .put("trackId", trackId)
                        .put("title", title.trim())
                        .put("artist", artist.trim()),
                )
                _lyricTranslations.value = emptyList()
                _lyricTranslateEnabled.value = false
                showToast("Mencari ulang lirik…")
                playback.value.track?.takeIf { it.id == trackId }?.let { prepareLyricsFor(it) }
            }.onFailure { showToast(it.message ?: "Gagal mencari lirik") }
        }
    }

    fun adjustLyricOffset(deltaSec: Double) {
        _lyricOffsetSec.value = (_lyricOffsetSec.value + deltaSec).coerceIn(-3.0, 3.0)
    }

    fun resetLyricOffset() {
        _lyricOffsetSec.value = 0.0
    }

    fun toggleLyricTranslation() {
        if (_lyricTranslateEnabled.value) {
            _lyricTranslateEnabled.value = false
            return
        }
        val currentLines = _lyrics.value.lines
        val trackId = playback.value.track?.id ?: return
        if (currentLines.isEmpty()) return
        if (_lyricTranslations.value.size == currentLines.size) {
            _lyricTranslateEnabled.value = true
            return
        }
        viewModelScope.launch {
            _lyricTranslating.value = true
            runCatching {
                val arr = JSONArray().apply { currentLines.forEach { put(it.text) } }
                val target = if (_settings.value.language == "en") "en" else "id"
                val res = SelaCore.invokeArray(
                    "translate_lyric_lines",
                    JSONObject()
                        .put("trackId", trackId)
                        .put("lines", arr)
                        .put("targetLang", target),
                )
                _lyricTranslations.value = (0 until res.length()).mapNotNull { i ->
                    res.optJSONObject(i)?.let { TranslatedLyricLine.fromJson(it) }
                }
                _lyricTranslateEnabled.value = true
            }.onFailure { showToast(it.message ?: "Gagal menerjemahkan lirik") }
            _lyricTranslating.value = false
        }
    }

    // --- Sleep Timer ---
    fun startSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        _sleepEndOfTrack.value = false
        val totalSec = (minutes * 60).coerceAtLeast(60)
        _sleepRemainingSec.value = totalSec
        showToast("Sleep Timer diatur: $minutes menit")
        sleepTimerJob = viewModelScope.launch {
            var left = totalSec
            while (left > 0) {
                delay(1000L)
                left -= 1
                _sleepRemainingSec.value = left
            }
            _sleepRemainingSec.value = null
            SelaPlaybackService.withService(getApplication()) {
                if (!SelaPlaybackService.uiState.value.paused) it.togglePlayPause()
            }
            showToast("Sleep Timer selesai · Musik dijeda")
        }
    }

    fun startSleepEndOfTrack() {
        sleepTimerJob?.cancel()
        _sleepRemainingSec.value = null
        _sleepEndOfTrack.value = true
        showToast("Musik akan berhenti setelah lagu ini selesai")
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        _sleepRemainingSec.value = null
        _sleepEndOfTrack.value = false
        showToast("Sleep Timer dibatalkan")
    }

    // --- Song Radio, Queue Save & Reorder ---
    fun startSongRadio(track: Track) {
        if (track.isLocal) return
        viewModelScope.launch {
            showToast("Membuat radio dari ${track.title}…")
            runCatching {
                val res = SelaCore.invokeArray(
                    "start_song_radio",
                    JSONObject().put("track", track.toJson()),
                )
                val entries = (0 until res.length()).mapNotNull { i ->
                    res.optJSONObject(i)?.let { QueueEntry.fromJson(it) }
                }
                _queue.value = entries
                val first = entries.firstOrNull() ?: return@launch
                SelaPlaybackService.withService(getApplication(), foreground = true) { svc ->
                    svc.syncFromStore()
                    svc.playTrack(first.track, first.entryId)
                }
                showToast("Radio dimulai (${entries.size} lagu)")
            }.onFailure { showToast(it.message ?: "Gagal memulai radio") }
        }
    }

    fun saveQueueAsPlaylist(name: String) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("save_queue_as_playlist", JSONObject().put("name", name))
                refreshLibrary()
                showToast("Antrean disimpan ke playlist \"$name\"")
            }.onFailure { showToast(it.message ?: "Gagal menyimpan antrean") }
        }
    }

    fun moveQueueEntry(fromIdx: Int, toIdx: Int) {
        val current = _queue.value.toMutableList()
        if (fromIdx !in current.indices || toIdx !in current.indices || fromIdx == toIdx) return
        val item = current.removeAt(fromIdx)
        current.add(toIdx, item)
        _queue.value = current
        viewModelScope.launch {
            runCatching {
                val ids = JSONArray().apply { current.forEach { put(it.entryId) } }
                SelaCore.invokeRaw("reorder_queue", JSONObject().put("ids", ids))
                SelaPlaybackService.withService(getApplication()) { it.syncFromStore() }
            }
        }
    }

    // --- Playlist Sort, Deduplicate & Batch Offline ---
    suspend fun sortPlaylist(playlistId: Long, by: String): List<QueueEntry> {
        return runCatching {
            val arr = SelaCore.invokeArray(
                "sort_playlist",
                JSONObject().put("playlistId", playlistId).put("by", by),
            )
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { QueueEntry.fromJson(it) } }
        }.getOrElse { loadPlaylistTracks(playlistId) }
    }

    suspend fun deduplicatePlaylist(playlistId: Long): Int {
        return runCatching {
            val removed = (SelaCore.invokeRaw("deduplicate_playlist", JSONObject().put("playlistId", playlistId)) as? Number)?.toInt() ?: 0
            refreshLibrary()
            showToast(if (removed > 0) "$removed lagu duplikat dihapus" else "Tidak ada duplikat ditemukan")
            removed
        }.getOrDefault(0)
    }

    fun batchDownloadOffline(tracks: List<Track>) {
        val existingIds = _offlineTracks.value.map { it.id }.toSet()
        val targets = tracks.filter { !it.isLocal && it.id !in existingIds }.distinctBy { it.id }
        if (targets.isEmpty()) {
            showToast("Semua lagu sudah tersimpan offline")
            return
        }
        viewModelScope.launch {
            var ok = 0
            val dir = File(getApplication<Application>().filesDir, "offline")
            targets.forEachIndexed { idx, tr ->
                _batchDownloadProgress.value = "Mengunduh ${idx + 1}/${targets.size}: ${tr.title}"
                runCatching {
                    val (path, size) = withContext(Dispatchers.IO) { Source.downloadOffline(tr, dir) }
                    SelaCore.invokeRaw(
                        "record_offline_track",
                        JSONObject().put("track", tr.toJson()).put("path", path).put("sizeBytes", size),
                    )
                    ok += 1
                }
            }
            _batchDownloadProgress.value = null
            refreshOffline()
            showToast("$ok/${targets.size} lagu tersimpan offline")
        }
    }

    // --- Comments Sort, Pagination & Replies ---
    fun switchCommentSort(token: String) {
        val ep = _comments.value.endpoint
        viewModelScope.launch {
            _commentsLoading.value = true
            runCatching {
                val lang = if (_settings.value.language == "en") "en" else "id"
                val obj = SelaCore.invokeObject(
                    "get_comments_page",
                    JSONObject().put("token", token).put("endpoint", ep).put("lang", lang),
                )
                val next = CommentsPage.fromJson(obj)
                _comments.value = _comments.value.copy(
                    threads = next.threads,
                    continuation = next.continuation,
                    sorts = _comments.value.sorts.map { it.copy(selected = it.token == token) },
                )
            }
            _commentsLoading.value = false
        }
    }

    fun loadMoreComments() {
        val token = _comments.value.continuation ?: return
        val ep = _comments.value.endpoint
        viewModelScope.launch {
            runCatching {
                val lang = if (_settings.value.language == "en") "en" else "id"
                val obj = SelaCore.invokeObject(
                    "get_comments_page",
                    JSONObject().put("token", token).put("endpoint", ep).put("lang", lang),
                )
                val next = CommentsPage.fromJson(obj)
                _comments.value = _comments.value.copy(
                    threads = _comments.value.threads + next.threads,
                    continuation = next.continuation,
                )
            }
        }
    }

    fun loadCommentReplies(commentId: String, token: String) {
        val ep = _comments.value.endpoint
        _comments.value = _comments.value.copy(
            threads = _comments.value.threads.map { th ->
                if (th.comment.id == commentId) th.copy(repliesLoading = true) else th
            },
        )
        viewModelScope.launch {
            runCatching {
                val lang = if (_settings.value.language == "en") "en" else "id"
                val obj = SelaCore.invokeObject(
                    "get_comment_replies",
                    JSONObject().put("token", token).put("endpoint", ep).put("lang", lang),
                )
                val page = CommentRepliesPage.fromJson(obj)
                _comments.value = _comments.value.copy(
                    threads = _comments.value.threads.map { th ->
                        if (th.comment.id == commentId) {
                            th.copy(
                                replies = th.replies + page.replies,
                                repliesToken = page.continuation,
                                repliesLoading = false,
                            )
                        } else th
                    },
                )
            }.onFailure {
                _comments.value = _comments.value.copy(
                    threads = _comments.value.threads.map { th ->
                        if (th.comment.id == commentId) th.copy(repliesLoading = false) else th
                    },
                )
            }
        }
    }

    fun postCommentReply(parentCommentId: String, text: String, replyParams: String) {
        val ep = _comments.value.endpoint
        viewModelScope.launch {
            runCatching {
                val obj = SelaCore.invokeObject(
                    "post_comment_reply",
                    JSONObject()
                        .put("text", text)
                        .put("params", replyParams)
                        .put("endpoint", ep)
                        .put("lang", if (_settings.value.language == "en") "en" else "id"),
                )
                val item = CommentItem.fromJson(obj)
                _comments.value = _comments.value.copy(
                    threads = _comments.value.threads.map { th ->
                        if (th.comment.id == parentCommentId) th.copy(replies = th.replies + item) else th
                    },
                )
                showToast("Balasan terkirim")
            }.onFailure { showToast(it.message ?: "Gagal mengirim balasan") }
        }
    }

    // --- Sela Replay Stats ---
    fun loadReplayStats(range: String = "month") {
        viewModelScope.launch {
            _replayLoading.value = true
            runCatching {
                val obj = SelaCore.invokeObject("listening_stats", JSONObject().put("range", range))
                _replayStats.value = ReplayStats.fromJson(obj)
            }
            _replayLoading.value = false
        }
    }

    // --- Music Taste / Genres ---
    fun loadGenres() {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray("music_genres")
                _availableGenres.value = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    GenreOption(o.optString("id"), o.optString("label"))
                }
                val sel = SelaCore.invokeArray("music_preferences")
                _selectedGenres.value = (0 until sel.length()).mapNotNull { sel.optString(it).takeIf { s -> s.isNotBlank() } }.toSet()
            }
        }
    }

    fun saveGenres(genres: Set<String>) {
        viewModelScope.launch {
            runCatching {
                val arr = JSONArray().apply { genres.forEach { put(it) } }
                SelaCore.invokeArray("save_music_preferences", JSONObject().put("genres", arr))
                _selectedGenres.value = genres
                showToast("Selera musik diperbarui")
                refreshHome()
            }.onFailure { showToast(it.message ?: "Gagal menyimpan genre") }
        }
    }

    // --- Blocked Items, Backups & LAN Sync Host ---
    fun refreshBlockedItems() {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray("list_blocked_items")
                _blockedItems.value = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { BlockedItem.fromJson(it) }
                }
            }
        }
    }

    fun unblockItem(kind: String, key: String) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw("unblock_item", JSONObject().put("kind", kind).put("key", key))
                refreshBlockedItems()
                showToast("Blokir dibuka")
            }
        }
    }

    fun refreshBackups() {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray("list_auto_backups")
                _backups.value = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { BackupEntry.fromJson(it) }
                }
            }
        }
    }

    fun createBackupNow() {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeObject("create_backup_now")
                refreshBackups()
                showToast("Cadangan berhasil dibuat")
            }.onFailure { showToast(it.message ?: "Gagal membuat cadangan") }
        }
    }

    fun restoreBackup(filename: String) {
        viewModelScope.launch {
            runCatching {
                val res = SelaCore.invokeObject("restore_auto_backup", JSONObject().put("filename", filename))
                refreshLibrary()
                refreshHome()
                showToast("Dipulihkan: +${res.optInt("playlistsAdded")} playlist, +${res.optInt("tracksAdded")} lagu")
            }.onFailure { showToast(it.message ?: "Gagal memulihkan cadangan") }
        }
    }

    fun startLanSyncHost() {
        viewModelScope.launch {
            runCatching {
                _syncHostInfo.value = SyncHostInfo.fromJson(SelaCore.invokeObject("sync_start_host"))
            }.onFailure { showToast(it.message ?: "Gagal memulai server Wi-Fi Sync") }
        }
    }

    fun stopLanSyncHost() {
        viewModelScope.launch {
            runCatching { SelaCore.invokeRaw("sync_stop_host") }
            _syncHostInfo.value = null
        }
    }

    // --- Comments ---
    fun loadCommentsFor(videoId: String) {
        viewModelScope.launch {
            _commentsLoading.value = true
            runCatching {
                val lang = if (_settings.value.language == "en") "en" else "id"
                val obj = SelaCore.invokeObject(
                    "get_track_comments",
                    JSONObject().put("videoId", videoId).put("lang", lang),
                )
                _comments.value = CommentsPage.fromJson(obj)
            }.onFailure {
                _comments.value = CommentsPage(state = "error")
            }
            _commentsLoading.value = false
        }
    }

    fun postComment(text: String) {
        val params = _comments.value.createParams ?: return
        val ep = _comments.value.endpoint
        viewModelScope.launch {
            runCatching {
                val obj = SelaCore.invokeObject(
                    "post_track_comment",
                    JSONObject()
                        .put("text", text)
                        .put("params", params)
                        .put("endpoint", ep)
                        .put("lang", if (_settings.value.language == "en") "en" else "id"),
                )
                val item = CommentItem.fromJson(obj)
                _comments.value = _comments.value.copy(
                    threads = listOf(CommentThread(item, null, null)) + _comments.value.threads,
                )
                showToast("Komentar terkirim")
            }.onFailure { showToast(it.message ?: "Gagal mengirim komentar") }
        }
    }

    // --- Channel / Artist ---
    fun openChannel(name: String, videoId: String? = null, channelId: String? = null) {
        viewModelScope.launch {
            _channelLoading.value = true
            _channel.value = null
            runCatching {
                val args = JSONObject().put("channelName", name)
                if (!videoId.isNullOrBlank()) args.put("videoId", videoId)
                if (!channelId.isNullOrBlank()) args.put("channelId", channelId)
                _channel.value = ChannelProfile.fromJson(SelaCore.invokeObject("inspect_channel", args))
            }.onFailure { showToast(it.message ?: "Gagal memuat halaman artis") }
            _channelLoading.value = false
        }
    }

    fun closeChannel() {
        _channel.value = null
    }

    suspend fun browseChannelCollection(browseId: String): ChannelCollection? = runCatching {
        ChannelCollection.fromJson(
            SelaCore.invokeObject("browse_channel_collection", JSONObject().put("browseId", browseId)),
        )
    }.getOrNull()

    fun toggleChannelSubscribe(channelId: String, nextSubscribe: Boolean) {
        viewModelScope.launch {
            runCatching {
                val sub = SelaCore.invokeRaw(
                    "toggle_channel_subscribe",
                    JSONObject().put("channelId", channelId).put("subscribe", nextSubscribe),
                ) as? Boolean ?: nextSubscribe
                _channel.value = _channel.value?.copy(subscribed = sub)
                showToast(if (sub) "Berhasil subscribe" else "Berhenti subscribe")
            }.onFailure { showToast(it.message ?: "Gagal mengubah status subscribe") }
        }
    }

    // --- Settings & Block ---
    private fun syncAudioEngine(st: AppSettings) {
        Source.wifiQuality = st.wifiQuality
        Source.mobileQuality = st.mobileQuality
        val bands = FloatArray(5) { idx -> st.eqBands.getOrElse(idx) { 0.0 }.toFloat() }
        SelaPlaybackService.withService(getApplication()) { svc ->
            svc.applyEqBands(st.eqEnabled, st.eqPreset, bands)
            svc.applyBassBoost(st.bassBoost)
            svc.setPlaybackSpeedAndPitch(st.playbackSpeed.toFloat(), 1.0f)
            svc.setSkipSilence(st.skipSilence)
            svc.setNormalizeLoudness(st.normalizeLoudness)
            svc.setCrossfadeSec(st.crossfadeSec)
            svc.setAutoMix(st.automix)
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        DynamicIslandManager.setEnabled(getApplication(), next.dynamicIsland)
        syncAudioEngine(next)
        viewModelScope.launch {
            runCatching {
                val saved = AppSettings.fromJson(
                    SelaCore.invokeObject("save_app_settings", JSONObject().put("settings", next.toJson())),
                )
                _settings.value = saved
                syncAudioEngine(saved)
            }.onFailure { showToast(it.message ?: "Gagal menyimpan pengaturan") }
        }
    }

    // --- Multi-Source Lossless & Animated Canvas ---
    fun refreshAudioSources() {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray("list_audio_sources")
                _audioSources.value = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { AudioSourceConfig.fromJson(it) }
                }
            }
        }
    }

    fun addAddonSource(
        label: String,
        baseUrl: String,
        kind: String = "addon",
        username: String? = null,
        secret: String? = null,
    ) {
        viewModelScope.launch {
            runCatching {
                val payload = JSONObject()
                    .put("label", label)
                    .put("baseUrl", baseUrl)
                    .put("kind", kind)
                if (!username.isNullOrBlank()) payload.put("username", username)
                if (!secret.isNullOrBlank()) payload.put("secret", secret)
                SelaCore.invokeObject("add_addon_source", payload)
                refreshAudioSources()
                showToast(if (_settings.value.language == "en") "Lossless source added" else "Sumber audio ditambahkan")
            }.onFailure { showToast(it.message ?: "URL server tidak valid") }
        }
    }

    fun toggleAudioSource(id: String, enabled: Boolean) {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray(
                    "toggle_audio_source",
                    JSONObject().put("id", id).put("enabled", enabled),
                )
                _audioSources.value = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { AudioSourceConfig.fromJson(it) }
                }
            }
        }
    }

    fun removeAudioSource(id: String) {
        viewModelScope.launch {
            runCatching {
                val arr = SelaCore.invokeArray("remove_audio_source", JSONObject().put("id", id))
                _audioSources.value = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { AudioSourceConfig.fromJson(it) }
                }
                showToast(if (_settings.value.language == "en") "Source removed" else "Sumber dihapus")
            }
        }
    }

    suspend fun testAudioSource(
        baseUrl: String,
        kind: String = "addon",
        username: String? = null,
        secret: String? = null,
    ): SourceHealthResult {
        val payload = JSONObject().put("baseUrl", baseUrl).put("kind", kind)
        if (!username.isNullOrBlank()) payload.put("username", username)
        if (!secret.isNullOrBlank()) payload.put("secret", secret)
        val obj = SelaCore.invokeObject("test_audio_source", payload)
        return SourceHealthResult.fromJson(obj)
    }

    private fun fetchCanvasFor(track: Track) {
        if (!_settings.value.animatedCanvas || track.isLocal) {
            _canvasInfo.value = null
            return
        }
        val trackId = track.id
        viewModelScope.launch {
            runCatching {
                val raw = SelaCore.invokeRaw(
                    "get_animated_canvas",
                    JSONObject()
                        .put("title", track.title)
                        .put("artist", track.channel ?: "")
                        .put("storefront", _discovery.value.profile.region.lowercase()),
                ) as? JSONObject
                if (playback.value.track?.id == trackId) {
                    _canvasInfo.value = raw?.let { CanvasInfo.fromJson(it) }
                }
            }
        }
    }

    fun blockItem(kind: String, key: String, label: String) {
        viewModelScope.launch {
            runCatching {
                SelaCore.invokeRaw(
                    "block_item",
                    JSONObject().put("kind", kind).put("key", key).put("label", label),
                )
                showToast("Diblokir: $label")
                refreshHome()
            }
        }
    }

    // --- In-App Auto Updater ---
    fun checkUpdate(notifyIfLatest: Boolean = false) {
        viewModelScope.launch {
            runCatching {
                val res = UpdateCheckResult.fromJson(SelaCore.invokeObject("check_app_update"))
                if (res.updateAvailable) {
                    _updateResult.value = res
                } else if (notifyIfLatest) {
                    showToast("Sela sudah menggunakan versi terbaru (v${res.currentVersion})")
                }
            }.onFailure {
                if (notifyIfLatest) showToast(it.message ?: "Gagal mengecek pembaruan")
            }
        }
    }

    private fun checkUpdateSilently() {
        viewModelScope.launch {
            delay(3500L)
            checkUpdate(notifyIfLatest = false)
        }
    }

    fun dismissUpdateDialog() {
        if (!_updateDownloading.value) _updateResult.value = null
    }

    fun downloadAndInstallUpdate() {
        val upd = _updateResult.value ?: return
        val url = upd.downloadUrl ?: run {
            showToast("APK belum tersedia di rilis GitHub ini")
            return
        }
        if (_updateDownloading.value) return
        viewModelScope.launch {
            _updateDownloading.value = true
            _updateProgress.value = 0f
            val pollJob = launch {
                while (_updateDownloading.value) {
                    runCatching {
                        val p = SelaCore.invokeObject("update_download_progress")
                        val dl = p.optLong("downloadedBytes", 0L)
                        val tot = p.optLong("totalBytes", upd.assetSizeBytes ?: 0L)
                        if (tot > 0) _updateProgress.value = (dl.toFloat() / tot.toFloat()).coerceIn(0f, 1f)
                    }
                    delay(200L)
                }
            }
            try {
                val apkPath = SelaCore.invokeRaw(
                    "download_update_apk",
                    JSONObject().put("downloadUrl", url).put("version", upd.latestVersion),
                ) as? String ?: error("Berkas APK tidak valid")
                _updateProgress.value = 1f
                installDownloadedApk(File(apkPath))
            } catch (e: Exception) {
                showToast(e.message ?: "Gagal mengunduh pembaruan")
            } finally {
                _updateDownloading.value = false
                pollJob.cancel()
            }
        }
    }

    private fun installDownloadedApk(apkFile: File) {
        val ctx = getApplication<Application>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            val perm = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(perm)
            showToast("Izinkan \"Instal aplikasi tak dikenal\", lalu klik Unduh & Pasang lagi.")
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    }

    // --- Multi-Source Home, Search & Live Stream Switcher ---
    private val _sourceShelves = MutableStateFlow<List<MultiSourceShelf>>(emptyList())
    val sourceShelves: StateFlow<List<MultiSourceShelf>> = _sourceShelves.asStateFlow()

    private val _sourceHomeLoading = MutableStateFlow(false)
    val sourceHomeLoading: StateFlow<Boolean> = _sourceHomeLoading.asStateFlow()

    fun loadSourceHomeFeed(sourceFilter: String) {
        viewModelScope.launch {
            _sourceHomeLoading.value = true
            runCatching {
                val arr = SelaCore.invokeArray(
                    "source_home_feed",
                    JSONObject().put("sourceFilter", sourceFilter),
                )
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { MultiSourceShelf.fromJson(it) }
                }
            }.onSuccess { list ->
                _sourceShelves.value = list
            }.onFailure {
                _sourceShelves.value = emptyList()
            }
            _sourceHomeLoading.value = false
        }
    }

    suspend fun searchMultiSource(query: String, sourceFilter: String): List<MultiSourceTrack> {
        return runCatching {
            val arr = SelaCore.invokeArray(
                "search_multi_source",
                JSONObject().put("query", query).put("sourceFilter", sourceFilter),
            )
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { MultiSourceTrack.fromJson(it) }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun listTrackStreamOptions(track: Track, durationSec: Int?): List<StreamOption> {
        return runCatching {
            val args = JSONObject()
                .put("title", track.title)
                .put("artist", track.channel ?: "")
                .put("videoId", track.id)
            if (durationSec != null && durationSec > 0) args.put("durationSec", durationSec)
            val arr = SelaCore.invokeArray("list_track_stream_options", args)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { StreamOption.fromJson(it) }
            }
        }.getOrDefault(emptyList())
    }

    fun switchActiveStream(option: StreamOption) {
        SelaPlaybackService.withService(getApplication()) { svc ->
            svc.switchActiveStream(option)
        }
        showToast("${option.sourceName} · ${option.qualityLabel}")
    }

    fun playMultiSourceTrack(item: MultiSourceTrack) {
        playTrack(item.toTrack())
    }

    // --- Wi-Fi LAN Sync ---
    suspend fun pullLanSync(address: String, pin: String): String {
        val res = SelaCore.invokeObject(
            "sync_pull_from_host",
            JSONObject().put("address", address).put("pin", pin),
        )
        refreshLibrary()
        refreshHome()
        return "+${res.optInt("playlistsAdded")} playlist, +${res.optInt("tracksAdded")} lagu, +${res.optInt("likesMerged")} disukai"
    }

    // --- Listen Together (Dengar Bareng Real-Time Client) ---
    private val _togetherState = MutableStateFlow(TogetherUiState())
    val togetherState: StateFlow<TogetherUiState> = _togetherState.asStateFlow()

    private val togetherHttp by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }
    private var togetherJob: Job? = null
    private var togetherBaseUrl: String = ""
    private var togetherCode: String = ""
    private var togetherName: String = "Sela Mobile"
    private var togetherIsHost: Boolean = false
    private var togetherHostSecret: String = ""
    private var lastTogetherTrackId: String? = null
    private var lastTogetherSeekMs: Long = 0L

    private fun generateTogetherCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val sb = StringBuilder("SELA-")
        repeat(4) { sb.append(chars[(0 until chars.length).random()]) }
        return sb.toString()
    }

    fun startTogetherHost(displayName: String) {
        val cloudOrigin = "https://sela-party.rifaldi0823666.workers.dev"
        val name = displayName.trim().ifBlank { "Host Sela" }.take(32)
        val code = generateTogetherCode()
        val secret = "mob-${System.currentTimeMillis()}-${(100000..999999).random()}"

        togetherJob?.cancel()
        togetherIsHost = true
        togetherHostSecret = secret
        togetherBaseUrl = cloudOrigin
        togetherCode = code
        togetherName = name
        lastTogetherTrackId = null
        _togetherState.value = TogetherUiState(connecting = true)

        togetherJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val url = "$cloudOrigin/api/together/host?code=$code"
                var first = true
                while (isActive) {
                    val pb = playback.value
                    val t = pb.track
                    val trackJson = t?.let {
                        JSONObject()
                            .put("id", it.id)
                            .put("title", it.title)
                            .put("channel", it.channel ?: "")
                            .put("artworkUrl", it.artworkUrl)
                            .put("thumb", it.thumbUrl)
                            .put("duration", pb.durationSec)
                    }
                    val body = JSONObject()
                        .put("hostName", name)
                        .put("hostSecret", secret)
                        .put("track", trackJson ?: JSONObject.NULL)
                        .put("position", pb.positionSec)
                        .put("duration", pb.durationSec)
                        .put("paused", pb.paused)
                        .toString()
                        .toRequestBody("application/json; charset=utf-8".toMediaType())

                    val req = Request.Builder().url(url).post(body).build()
                    val obj = togetherHttp.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("Gagal membuat room (HTTP ${resp.code})")
                        }
                        JSONObject(resp.body.string())
                    }
                    updateTogetherUiFromHost(obj, cloudOrigin, code)
                    if (first) {
                        first = false
                        withContext(Dispatchers.Main) {
                            showToast("Room $code aktif!")
                        }
                    }
                    delay(1500L)
                }
            } catch (e: Exception) {
                if (togetherIsHost) {
                    _togetherState.value = TogetherUiState(error = e.message ?: "Gagal membuat room")
                }
            }
        }
    }

    private fun updateTogetherUiFromHost(obj: JSONObject, addr: String, code: String) {
        val listenersArr = obj.optJSONArray("listeners")
        val listeners = buildList {
            if (listenersArr != null) {
                for (i in 0 until listenersArr.length()) {
                    listenersArr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }
        }
        val msgArr = obj.optJSONArray("messages")
        val msgs = buildList {
            if (msgArr != null) {
                for (i in 0 until msgArr.length()) {
                    val m = msgArr.optJSONObject(i) ?: continue
                    add(TogetherChatMsg(m.optString("sender", "Teman"), m.optString("text", ""), m.optLong("tsMs", 0L)))
                }
            }
        }
        val trackObj = obj.optJSONObject("track")
        val hostTrack = trackObj?.let { Track.fromJson(it) }
        _togetherState.value = TogetherUiState(
            active = true,
            isHost = true,
            roomCode = code,
            hostName = obj.optString("hostName", togetherName),
            address = addr,
            shareUrl = obj.optString("shareUrl", "https://sela-party.rifaldi0823666.workers.dev/join/$code"),
            listeners = listeners,
            messages = msgs,
            currentTitle = hostTrack?.title ?: playback.value.track?.title,
            error = null,
            connecting = false,
        )
    }

    fun joinTogetherRoom(rawAddress: String, rawCode: String, displayName: String) {
        val cloudOrigin = "https://sela-party.rifaldi0823666.workers.dev"
        val trimmed = rawAddress.trim()
        val joinWebMatch = Regex("/join/([A-Za-z0-9-]+)", RegexOption.IGNORE_CASE).find(trimmed)
        val deepLinkMatch = Regex("^sela-together://([^/]+)/([A-Za-z0-9-]+)$", RegexOption.IGNORE_CASE).matchEntire(trimmed)
        val (hostAddr, code) = when {
            joinWebMatch != null -> cloudOrigin to joinWebMatch.groupValues[1].uppercase()
            deepLinkMatch != null -> deepLinkMatch.groupValues[1] to deepLinkMatch.groupValues[2].uppercase()
            trimmed.isBlank() && rawCode.isNotBlank() -> cloudOrigin to rawCode.trim().uppercase()
            else -> trimmed to rawCode.trim().uppercase()
        }
        if (code.isBlank()) {
            _togetherState.value = _togetherState.value.copy(error = "Masukkan kode room atau tempel link undangan.")
            return
        }
        val baseUrl = when {
            hostAddr.startsWith("http://") || hostAddr.startsWith("https://") -> hostAddr.trimEnd('/')
            hostAddr.contains("workers.dev") || hostAddr.contains("rifaldi.my.id") -> "https://${hostAddr.trimEnd('/')}"
            else -> "http://${hostAddr.trimEnd('/')}"
        }
        val name = displayName.trim().ifBlank { "Sela Mobile" }.take(32)
        togetherJob?.cancel()
        togetherIsHost = false
        togetherHostSecret = ""
        _togetherState.value = TogetherUiState(connecting = true)

        togetherJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val encName = URLEncoder.encode(name, "UTF-8")
                val url = "$baseUrl/api/together/state?code=$code&name=$encName"
                val obj = fetchTogetherJson(url)
                togetherBaseUrl = baseUrl
                togetherCode = code
                togetherName = name
                lastTogetherTrackId = null
                applyTogetherSnapshot(obj, hostAddr, code)
                withContext(Dispatchers.Main) {
                    showToast("Terhubung ke Room $code")
                }
                while (isActive) {
                    delay(1500L)
                    runCatching {
                        val next = fetchTogetherJson(url)
                        applyTogetherSnapshot(next, hostAddr, code)
                    }.onFailure { err ->
                        _togetherState.value = _togetherState.value.copy(error = err.message ?: "Koneksi ke host terputus")
                    }
                }
            } catch (e: Exception) {
                _togetherState.value = TogetherUiState(error = e.message ?: "Gagal terhubung ke room")
            }
        }
    }

    private fun fetchTogetherJson(url: String): JSONObject {
        val req = Request.Builder().url(url).get().build()
        togetherHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Room menolak koneksi (HTTP ${resp.code}). Periksa kode room.")
            }
            val body = resp.body?.string().orEmpty()
            return JSONObject(body)
        }
    }

    private suspend fun applyTogetherSnapshot(obj: JSONObject, addr: String, code: String) {
        val listenersArr = obj.optJSONArray("listeners")
        val listeners = buildList {
            if (listenersArr != null) {
                for (i in 0 until listenersArr.length()) {
                    listenersArr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }
        }
        val msgArr = obj.optJSONArray("messages")
        val msgs = buildList {
            if (msgArr != null) {
                for (i in 0 until msgArr.length()) {
                    val m = msgArr.optJSONObject(i) ?: continue
                    add(TogetherChatMsg(m.optString("sender", "Teman"), m.optString("text", ""), m.optLong("tsMs", 0L)))
                }
            }
        }
        val trackObj = obj.optJSONObject("track")
        val hostTrack = trackObj?.let { Track.fromJson(it) }
        val hostPaused = obj.optBoolean("paused", true)
        val hostPos = obj.optDouble("position", 0.0)
        val updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())

        _togetherState.value = TogetherUiState(
            active = true,
            isHost = false,
            roomCode = code,
            hostName = obj.optString("hostName", "Host Sela"),
            address = addr,
            shareUrl = obj.optString(
                "shareUrl",
                if (addr.contains("workers.dev")) "https://sela-party.rifaldi0823666.workers.dev/join/$code" else "sela-together://$addr/$code",
            ),
            listeners = listeners,
            messages = msgs,
            currentTitle = hostTrack?.title,
            error = null,
            connecting = false,
        )

        if (hostTrack != null && hostTrack.id.isNotBlank()) {
            val localState = playback.value
            val localId = localState.track?.id
            if (hostTrack.id != localId && hostTrack.id != lastTogetherTrackId) {
                lastTogetherTrackId = hostTrack.id
                withContext(Dispatchers.Main) { playTrack(hostTrack) }
                return
            }
            if (!localState.loading) {
                if (localState.paused != hostPaused) {
                    withContext(Dispatchers.Main) { togglePlayPause() }
                }
                if (!hostPaused) {
                    val latencySec = ((System.currentTimeMillis() - updatedAtMs) / 1000.0).coerceIn(0.0, 3.0)
                    val expectedSec = hostPos + latencySec
                    val drift = kotlin.math.abs(localState.positionSec - expectedSec)
                    val now = System.currentTimeMillis()
                    if (drift > 2.4 && now - lastTogetherSeekMs > 3500L) {
                        lastTogetherSeekMs = now
                        withContext(Dispatchers.Main) { seekTo(expectedSec.coerceAtLeast(0.0)) }
                    }
                }
            }
        }
    }

    fun sendTogetherChat(text: String) {
        val clean = text.trim().take(180)
        if (clean.isEmpty() || togetherBaseUrl.isBlank() || togetherCode.isBlank()) return
        val senderName = if (togetherIsHost) "$togetherName (Host)" else togetherName
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject()
                    .put("sender", senderName)
                    .put("text", clean)
                    .toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$togetherBaseUrl/api/together/chat?code=$togetherCode")
                    .post(payload)
                    .build()
                togetherHttp.newCall(req).execute().close()
            }
        }
    }

    fun leaveTogetherRoom() {
        val base = togetherBaseUrl
        val code = togetherCode
        val name = togetherName
        val isHost = togetherIsHost
        val secret = togetherHostSecret
        if (base.isNotBlank() && code.isNotBlank()) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    val payloadObj = JSONObject()
                    if (isHost && secret.isNotBlank()) {
                        payloadObj.put("hostSecret", secret)
                    } else {
                        payloadObj.put("name", name)
                    }
                    val payload = payloadObj
                        .toString()
                        .toRequestBody("application/json; charset=utf-8".toMediaType())
                    val req = Request.Builder()
                        .url("$base/api/together/leave?code=$code")
                        .post(payload)
                        .build()
                    togetherHttp.newCall(req).execute().close()
                }
            }
        }
        togetherJob?.cancel()
        togetherJob = null
        togetherIsHost = false
        togetherHostSecret = ""
        togetherBaseUrl = ""
        togetherCode = ""
        lastTogetherTrackId = null
        _togetherState.value = TogetherUiState()
        showToast(if (isHost) "Room Dengar Bareng ditutup" else "Keluar dari Room Dengar Bareng")
    }
}
