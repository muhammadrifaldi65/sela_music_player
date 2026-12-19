package app.sela.android.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.sela.android.MainActivity
import app.sela.android.R
import app.sela.android.SelaCore
import app.sela.android.island.DynamicIslandManager
import app.sela.android.model.AudioStreamStats
import app.sela.android.model.PlaybackUiState
import app.sela.android.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@UnstableApi
class SelaPlaybackService : MediaSessionService() {
    companion object {
        @Volatile
        var instance: SelaPlaybackService? = null
            private set

        private val waiting = mutableListOf<(SelaPlaybackService) -> Unit>()
        private val mainHandler = Handler(Looper.getMainLooper())

        private val _uiState = MutableStateFlow(PlaybackUiState())
        val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

        fun withService(context: Context, foreground: Boolean = false, action: (SelaPlaybackService) -> Unit) {
            mainHandler.post {
                instance?.let(action) ?: run {
                    waiting.add(action)
                    val appCtx = context.applicationContext
                    val intent = Intent(appCtx, SelaPlaybackService::class.java)
                    // Always prefer startService when app is visible; Media3 MediaSessionService
                    // automatically promotes itself to foreground once playback begins, avoiding
                    // Android 12+ ForegroundServiceDidNotStartInTimeException crashes!
                    runCatching {
                        appCtx.startService(intent)
                    }.onFailure {
                        if (foreground) {
                            runCatching { ContextCompat.startForegroundService(appCtx, intent) }
                        }
                    }
                }
            }
        }
    }

    private data class QueuedMeta(
        val track: JSONObject,
        val entryId: Long?,
        val related: List<JSONObject>,
        val isAutoplay: Boolean,
        val isRepeatSame: Boolean = false,
        val stats: AudioStreamStats? = null,
        val queuedAtMs: Long = SystemClock.elapsedRealtime(),
    )

    private data class NextCandidate(
        val track: JSONObject,
        val entryId: Long?,
        val isAutoplay: Boolean,
        val isRepeatSame: Boolean = false,
    )

    private data class Prepared(
        val id: String,
        val source: Source.Resolved,
        val atMs: Long,
    )

    lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private val spatialProcessor = SpatialAudioProcessor()
    private var eqEnabled: Boolean = false
    private var currentEqPreset: String = "flat"
    private var currentEqBands: FloatArray = floatArrayOf(0f, 0f, 0f, 0f, 0f)
    private var currentBassStrength: Int = 0
    private var normalizeLoudness: Boolean = false
    private var crossfadeSec: Int = 0
    private var automix: Boolean = false
    private var currentSpeed: Float = 1.0f
    private var currentPitch: Float = 1.0f
    private var skipSilence: Boolean = false
    private var activeStreamStats: AudioStreamStats? = null
    private val main = Handler(Looper.getMainLooper())
    private val extraction = Executors.newSingleThreadExecutor()
    private val prefetcher = Executors.newSingleThreadExecutor()
    private val upgrader = Executors.newSingleThreadExecutor()
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var preUpgradeTrackId: String? = null
    private var preUpgradeStream: Source.Resolved? = null
    private var preUpgradeAtMs: Long = 0L
    private var activeCacheTier: String = "lossless"
    private var activeCacheKey: String = ""

    private var playStartedAt = 0L
    private var generation = 0
    private var entries = JSONArray()
    var repeat = "off"
    var autoplay = true
    private var current: JSONObject? = null
    private var entryId: Long? = null
    private var related = emptyList<JSONObject>()
    private var error: String? = null
    private var resolving = false
    private var sessionId = ""
    private var recorded = false
    private var retries = 0

    @Volatile private var prepared: Prepared? = null
    @Volatile private var preparingId: String? = null
    @Volatile private var radioSeedId: String? = null
    @Volatile private var ytmRadioTracks: List<JSONObject> = emptyList()
    private val recentPlayedIds = ArrayDeque<String>()
    private val recentPlayedTitles = ArrayDeque<String>()

    private fun normalizeTitleKey(title: String): String =
        title.lowercase()
            .replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    private fun recordPlayedTrack(track: JSONObject) {
        val id = track.optString("id").trim()
        if (id.isNotEmpty()) {
            recentPlayedIds.remove(id)
            recentPlayedIds.addLast(id)
            while (recentPlayedIds.size > 40) recentPlayedIds.removeFirst()
        }
        val titleKey = normalizeTitleKey(track.optString("title"))
        if (titleKey.length >= 3) {
            recentPlayedTitles.remove(titleKey)
            recentPlayedTitles.addLast(titleKey)
            while (recentPlayedTitles.size > 20) recentPlayedTitles.removeFirst()
        }
    }

    private fun selectOrAppendInStore(track: JSONObject): Long? {
        val primary = runCatching {
            val res = SelaCore.storeSync(
                JSONObject().put("action", "select_or_append").put("track", track),
            ) as? JSONObject
            res?.optLong("entry_id")?.takeIf { it > 0L }
        }.getOrNull()
        if (primary != null) return primary

        // Fallback for older native .so before rebuild: append + select explicitly.
        return runCatching {
            val appended = SelaCore.storeSync(
                JSONObject().put("action", "append").put("track", track),
            ) as? JSONObject
            val newId = appended?.optLong("entry_id")?.takeIf { it > 0L } ?: return@runCatching null
            SelaCore.storeSync(JSONObject().put("action", "select").put("entry_id", newId))
            newId
        }.getOrNull()
    }

    private val progressTicker = object : Runnable {
        override fun run() {
            applyCrossfadeEnvelope()
            publishState()
            if (::player.isInitialized && player.isPlaying) {
                main.postDelayed(this, 220L)
            }
        }
    }

    private fun applyCrossfadeEnvelope() {
        if (!::player.isInitialized || (crossfadeSec <= 0 && !automix)) {
            if (::player.isInitialized && player.volume < 0.99f) player.volume = 1f
            return
        }
        val dur = player.duration
        val pos = player.currentPosition
        if (dur <= 0 || dur == C.TIME_UNSET) {
            player.volume = 1f
            return
        }
        val effectiveSec = when {
            crossfadeSec > 0 -> crossfadeSec
            automix -> if (dur > 90_000L) 6 else 3
            else -> 0
        }
        if (effectiveSec <= 0) {
            player.volume = 1f
            return
        }
        val fadeMs = (effectiveSec * 1000L).coerceAtMost(dur / 3)
        val remaining = dur - pos
        val vol = when {
            pos < fadeMs -> {
                val p = (pos.toFloat() / fadeMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                val gain = if (automix) sin(p * PI / 2.0).toFloat() else p
                gain.coerceIn(0.10f, 1f)
            }
            remaining < fadeMs -> {
                val p = (1f - remaining.toFloat() / fadeMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                val gain = if (automix) cos(p * PI / 2.0).toFloat() else (1f - p)
                gain.coerceIn(0.06f, 1f)
            }
            else -> 1f
        }
        player.volume = vol
    }

    override fun onCreate() {
        super.onCreate()
        SelaCore.ensureInitialized(this)

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Sela:TrackTransition")?.apply {
            setReferenceCounted(false)
        }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wm?.createWifiLock(wifiMode, "Sela:TrackWifi")?.apply {
            setReferenceCounted(false)
        }

        // Ensure Media Playback NotificationChannel exists with public lockscreen visibility
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val ch = NotificationChannel(
                "sela_media_playback",
                getString(R.string.sela_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Kontrol pemutaran musik Sela"
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            nm?.createNotificationChannel(ch)
        }

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId("sela_media_playback")
                .setChannelName(R.string.sela_notification_channel_name)
                .build()
                .apply { setSmallIcon(R.drawable.ic_stat_sela) },
        )

        // Dress every googlevideo media fetch with the exact client User-Agent/Origin/Referer
        // that minted the URL (BitChord PlayerClient.forStreamUrl strategy) so YouTube never
        // throttles or returns HTTP 403 on fast Innertube streams.
        val dynamicHttpFactory = DataSource.Factory {
            object : DataSource {
                private var delegate: DefaultHttpDataSource? = null
                private val listeners = mutableListOf<TransferListener>()
                override fun addTransferListener(transferListener: TransferListener) {
                    listeners.add(transferListener)
                    delegate?.addTransferListener(transferListener)
                }
                override fun open(dataSpec: DataSpec): Long {
                    val headers = Source.mediaHeadersForUrl(dataSpec.uri.toString())
                    val ua = headers["User-Agent"] ?: Source.DEFAULT_WEB_UA
                    val extra = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
                    val ds = DefaultHttpDataSource.Factory()
                        .setUserAgent(ua)
                        .setAllowCrossProtocolRedirects(true)
                        .setConnectTimeoutMs(12_000)
                        .setReadTimeoutMs(25_000)
                        .apply { if (extra.isNotEmpty()) setDefaultRequestProperties(extra) }
                        .createDataSource()
                    listeners.forEach { ds.addTransferListener(it) }
                    delegate = ds
                    return ds.open(dataSpec)
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
                override fun getUri(): Uri? = delegate?.uri
                override fun getResponseHeaders(): Map<String, List<String>> =
                    delegate?.responseHeaders ?: emptyMap()
                override fun close() {
                    delegate?.close()
                    delegate = null
                }
            }
        }
        val chunkedHttpFactory = ChunkedDataSource.Factory(dynamicHttpFactory, 512L * 1024L)
        val cachedFactory = SelaAudioCache.createPlaybackFactory(this, chunkedHttpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(cachedFactory)
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(4))
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 60_000, 150, 450)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        // Warm both extractors in the background: their cold costs would otherwise land on the
        // first tap (7s for NewPipe's watch page + player JS, ~1s for InnerTubeX's config fetch).
        Executors.newSingleThreadExecutor { r -> Thread(r, "SelaExtractorWarm").apply { isDaemon = true } }
            .execute {
                InnerTubeX.init(this)
                InnerTubeX.warm()
                Source.warmExtractor()
            }

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(spatialProcessor))
                    .build()
            }
        }
        player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()
            .apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true,
                )
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_NETWORK)
                // We manage repeat modes explicitly in pickNextCandidate so single-track timelines
                // never silently loop before advancing to queue/radio autoplay.
                repeatMode = Player.REPEAT_MODE_OFF
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                    .build()
                addListener(object : Player.Listener {
                    override fun onTracksChanged(tracks: Tracks) {
                        for (group in tracks.groups) {
                            if (group.type != C.TRACK_TYPE_AUDIO || !group.isSelected) continue
                            val fmt = group.getTrackFormat(0)
                            val prev = activeStreamStats ?: AudioStreamStats()
                            val sr = fmt.sampleRate.takeIf { it > 0 } ?: prev.sampleRate
                            val br = fmt.bitrate.takeIf { it > 0 }?.div(1000) ?: prev.kbps
                            val bd = when (fmt.pcmEncoding) {
                                C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
                                C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 32
                                C.ENCODING_PCM_16BIT -> 16
                                else -> prev.bitDepth
                            }
                            val codec = when {
                                fmt.sampleMimeType?.contains("flac", true) == true -> "FLAC"
                                fmt.sampleMimeType?.contains("alac", true) == true -> "ALAC"
                                fmt.sampleMimeType?.contains("opus", true) == true -> "OPUS"
                                fmt.sampleMimeType?.contains("mp4a", true) == true -> "AAC"
                                else -> prev.codec
                            }
                            val lossless = prev.isLossless || codec == "FLAC" || codec == "ALAC"
                            activeStreamStats = prev.copy(
                                codec = codec,
                                kbps = br,
                                sampleRate = sr,
                                bitDepth = bd,
                                isLossless = lossless,
                            )
                            publishState()
                            break
                        }
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return
                        val meta = mediaItem?.localConfiguration?.tag as? QueuedMeta ?: return
                        Log.d("SelaTiming", "auto transition -> ${meta.track.optString("id")} (${meta.track.optString("title")})")
                        handleGaplessAutoTransition(meta)
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) {
                            Log.d("SelaTiming", "player READY after ${SystemClock.elapsedRealtime() - playStartedAt}ms")
                            retries = 0
                            resolving = false
                            releaseLocks()
                            ensureAudioEffectsAttached()
                            schedulePrefetchNext()
                        } else if (state == Player.STATE_ENDED) {
                            Log.d("SelaTiming", "STATE_ENDED id=${current?.optString("id")} repeat=$repeat autoplay=$autoplay")
                            acquireLocks(45_000L)
                            session?.let { runCatching { onUpdateNotification(it, true) } }
                            advance(1, true)
                        }
                        publishState()
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) {
                            Log.d("SelaTiming", "audio playing after ${SystemClock.elapsedRealtime() - playStartedAt}ms")
                            session?.let { runCatching { onUpdateNotification(it, true) } }
                            schedulePrefetchNext()
                            main.removeCallbacks(progressTicker)
                            main.post(progressTicker)
                            if (!recorded && entryId != null) {
                                runCatching {
                                    SelaCore.storeSync(
                                        JSONObject()
                                            .put("action", "listen")
                                            .put("entry_id", entryId)
                                            .put("session", sessionId),
                                    )
                                    recorded = true
                                }
                            }
                        } else {
                            main.removeCallbacks(progressTicker)
                        }
                        publishState()
                    }

                    override fun onPlayerError(playbackError: PlaybackException) {
                        val active = current
                        val activeId = active?.optString("id").orEmpty()
                        val posMs = player.currentPosition.coerceAtLeast(0L)
                        val durMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
                        Log.w("SelaTiming", "onPlayerError id=$activeId pos=$posMs/$durMs msg=${playbackError.message}")
                        // Evict the failing rendition's cache entry so corrupt/mixed bytes can never poison retries.
                        val failingKey = activeCacheKey
                        if (failingKey.isNotBlank()) {
                            SelaAudioCache.discard(applicationContext, failingKey)
                        }
                        // If a newly-upgraded FLAC/Hi-Fi source stalled or failed within 15s, silently
                        // revert back to the reliable YouTube stream at the exact current position.
                        val fallback = preUpgradeStream
                        if (fallback != null && preUpgradeTrackId == activeId &&
                            SystemClock.elapsedRealtime() - preUpgradeAtMs < 15_000L
                        ) {
                            preUpgradeStream = null
                            preUpgradeTrackId = null
                            if (active != null) {
                                val item = buildMediaItem(
                                    active,
                                    fallback,
                                    QueuedMeta(active, entryId, fallback.related, false, stats = fallback.stats),
                                    activeCacheTier,
                                )
                                activeStreamStats = fallback.stats
                                player.setMediaItem(item, posMs)
                                player.prepare()
                                player.play()
                                schedulePrefetchNext()
                                publishState()
                                return
                            }
                        }
                        // If playback failed near the very end of the track, advance straight to the next song
                        // instead of replaying the current song from 0:00!
                        if (durMs > 0L && posMs >= durMs - 12_000L) {
                            retries = 0
                            advance(1, true)
                            return
                        }
                        if (active != null && retries < 2 && !resolving) {
                            retries++
                            Source.evictCache(activeId)
                            if (posMs > 4_000L) {
                                // Resume mid-song from the failing position instead of restarting from 0:00
                                val gen = generation
                                resolving = true
                                publishState()
                                val (tier, netLabel) = Source.activeNetworkQuality(applicationContext)
                                extraction.execute {
                                    runCatching {
                                        Source.resolveYouTubeOnly(activeId, tier, netLabel)
                                    }.onSuccess { ytFallback ->
                                        main.post {
                                            if (gen != generation) return@post
                                            activeStreamStats = ytFallback.stats
                                            val item = buildMediaItem(
                                                active,
                                                ytFallback,
                                                QueuedMeta(active, entryId, ytFallback.related, false, stats = ytFallback.stats),
                                                tier,
                                            )
                                            player.setMediaItem(item, posMs)
                                            player.prepare()
                                            player.play()
                                            resolving = false
                                            schedulePrefetchNext()
                                            publishState()
                                        }
                                    }.onFailure {
                                        main.post {
                                            if (gen != generation) return@post
                                            resolving = false
                                            error = playbackError.message ?: "Pemutaran gagal"
                                            releaseLocks()
                                            publishState()
                                        }
                                    }
                                }
                            } else {
                                play(active, entryId, resetRetries = false)
                            }
                        } else {
                            resolving = false
                            error = playbackError.message ?: "Pemutaran gagal"
                            releaseLocks()
                            publishState()
                        }
                    }
                })
            }

        val forwarding = object : ForwardingPlayer(player) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .addAll(
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    )
                    .build()

            override fun isCommandAvailable(command: Int): Boolean =
                command in setOf(
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                ) || super.isCommandAvailable(command)

            override fun hasNextMediaItem(): Boolean = true
            override fun hasPreviousMediaItem(): Boolean = true
            override fun seekToNext() = advance(1, false)
            override fun seekToNextMediaItem() = advance(1, false)
            override fun seekToPrevious() = advance(-1, false)
            override fun seekToPreviousMediaItem() = advance(-1, false)
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val mediaSession = MediaSession.Builder(this, forwarding)
            .setSessionActivity(pi)
            .build()
        session = mediaSession
        // CRITICAL: Register session with MediaSessionService so Android & HyperOS/MIUI
        // immediately display the rich Now Playing MediaStyle notification card & lockscreen controls!
        addSession(mediaSession)

        syncFromStore()
        instance = this
        val pending = waiting.toList()
        waiting.clear()
        pending.forEach { it(this) }
        publishState()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!::player.isInitialized || !player.isPlaying) {
            DynamicIslandManager.hide(this)
            stopSelf()
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(progressTicker)
        releaseLocks()
        releaseAudioEffects()
        DynamicIslandManager.hide(this)
        instance = null
        session?.let {
            runCatching { removeSession(it) }
            it.release()
        }
        if (::player.isInitialized) player.release()
        SelaAudioCache.cancelAllPrefetches()
        extraction.shutdownNow()
        prefetcher.shutdownNow()
        upgrader.shutdownNow()
        super.onDestroy()
    }

    private fun releaseAudioEffects() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { loudnessEnhancer?.release() }
        equalizer = null
        bassBoost = null
        loudnessEnhancer = null
    }

    private fun ensureAudioEffectsAttached() {
        if (!::player.isInitialized) return
        val sid = player.audioSessionId
        if (sid == C.AUDIO_SESSION_ID_UNSET || sid <= 0) return
        if (equalizer == null) {
            runCatching {
                equalizer = Equalizer(0, sid).apply { enabled = eqEnabled }
            }
        }
        if (bassBoost == null) {
            runCatching {
                bassBoost = BassBoost(0, sid).apply { enabled = currentBassStrength > 0 }
            }
        }
        if (loudnessEnhancer == null) {
            runCatching {
                loudnessEnhancer = LoudnessEnhancer(sid).apply {
                    setTargetGain(if (normalizeLoudness) 350 else 0)
                    enabled = normalizeLoudness
                }
            }
        }
        applyEqBands(eqEnabled, currentEqPreset, currentEqBands)
        applyBassBoost(currentBassStrength)
        setNormalizeLoudness(normalizeLoudness)
    }

    /** Enables the stereo spatial effect; multichannel/Atmos streams bypass it in the processor. */
    fun setSpatialAudioEnabled(enabled: Boolean) {
        spatialProcessor.enabled = enabled
    }

    fun isSpatialAudioEnabled(): Boolean = spatialProcessor.enabled

    fun applyEqPreset(presetId: String) {
        val curve = when (presetId) {
            "bass" -> floatArrayOf(5.5f, 3.8f, 0.5f, 0.0f, 1.2f)
            "vocal" -> floatArrayOf(-1.5f, 0.5f, 3.8f, 3.2f, 1.0f)
            "pop" -> floatArrayOf(1.5f, 2.8f, 0.8f, 2.2f, 3.0f)
            "rock" -> floatArrayOf(4.0f, 2.0f, -1.0f, 2.5f, 4.2f)
            "lofi" -> floatArrayOf(3.0f, 1.8f, 0.5f, -2.5f, -4.5f)
            "concert" -> floatArrayOf(3.2f, 1.5f, -0.5f, 2.2f, 3.8f)
            "studio" -> floatArrayOf(2.0f, 0.8f, 0.5f, 2.2f, 3.0f)
            "acoustic" -> floatArrayOf(3.0f, 2.0f, 1.5f, 2.5f, 2.2f)
            else -> floatArrayOf(0f, 0f, 0f, 0f, 0f)
        }
        applyEqBands(presetId != "flat", presetId, curve)
    }

    fun applyEqBands(enabled: Boolean, presetId: String, bandsDb: FloatArray) {
        eqEnabled = enabled
        currentEqPreset = presetId
        if (bandsDb.size >= 5) {
            currentEqBands = bandsDb.copyOf(5)
        }
        val eq = equalizer ?: return
        runCatching {
            if (!enabled) {
                eq.enabled = false
                return
            }
            val bands = eq.numberOfBands.toInt().coerceAtLeast(1)
            val range = eq.bandLevelRange
            val minLv = range[0].toInt()
            val maxLv = range[1].toInt()
            val curve = currentEqBands
            for (b in 0 until bands) {
                val normIdx = if (bands == 1) 0f else (b.toFloat() / (bands - 1)) * (curve.size - 1)
                val lo = normIdx.toInt().coerceIn(0, curve.size - 1)
                val hi = (lo + 1).coerceIn(0, curve.size - 1)
                val frac = normIdx - lo
                val db = curve[lo] + (curve[hi] - curve[lo]) * frac
                val mb = (db * 100f).toInt().coerceIn(minLv, maxLv).toShort()
                eq.setBandLevel(b.toShort(), mb)
            }
            eq.enabled = true
        }
    }

    fun applyBassBoost(percent: Int) {
        currentBassStrength = percent.coerceIn(0, 100)
        val bb = bassBoost ?: return
        runCatching {
            if (currentBassStrength <= 0) {
                bb.setStrength(0)
                bb.enabled = false
            } else {
                bb.enabled = true
                bb.setStrength((currentBassStrength * 10).coerceIn(0, 1000).toShort())
            }
        }
    }

    fun setNormalizeLoudness(enabled: Boolean) {
        normalizeLoudness = enabled
        val le = loudnessEnhancer ?: return
        runCatching {
            le.setTargetGain(if (enabled) 350 else 0)
            le.enabled = enabled
        }
    }

    fun setCrossfadeSec(secs: Int) {
        crossfadeSec = secs.coerceIn(0, 12)
        if (crossfadeSec == 0 && !automix && ::player.isInitialized) player.volume = 1f
    }

    fun setAutoMix(enabled: Boolean) {
        automix = enabled
        if (crossfadeSec == 0 && !automix && ::player.isInitialized) player.volume = 1f
    }

    fun setPlaybackSpeedAndPitch(speed: Float, pitch: Float = 1.0f) {
        currentSpeed = speed.coerceIn(0.5f, 2.0f)
        currentPitch = pitch.coerceIn(0.6f, 1.5f)
        if (::player.isInitialized) {
            player.playbackParameters = PlaybackParameters(currentSpeed, currentPitch)
        }
    }

    fun setSkipSilence(enabled: Boolean) {
        skipSilence = enabled
        if (::player.isInitialized) {
            player.skipSilenceEnabled = enabled
        }
    }

    private fun acquireLocks(timeoutMs: Long) {
        runCatching { wakeLock?.acquire(timeoutMs) }
        runCatching { if (wifiLock?.isHeld == false) wifiLock?.acquire() }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
    }

    fun syncFromStore() {
        runCatching {
            val snap = SelaCore.storeSync(JSONObject().put("action", "snapshot")) as? JSONObject ?: return
            entries = snap.optJSONArray("entries") ?: JSONArray()
            repeat = snap.optString("repeat", "off")
            autoplay = snap.optBoolean("autoplay", true)
            val curField = when {
                !snap.isNull("current_entry") -> snap.optLong("current_entry")
                !snap.isNull("current") -> snap.optLong("current")
                else -> -1L
            }
            if (current == null && curField > 0L) {
                for (i in 0 until entries.length()) {
                    val e = entries.optJSONObject(i) ?: continue
                    if (e.optLong("entry_id") == curField) {
                        entryId = curField
                        current = e.optJSONObject("track")
                        break
                    }
                }
            }
            publishState()
        }
    }

    fun clearPrefetch() {
        prepared = null
        preparingId = null
        if (::player.isInitialized && player.mediaItemCount > 1) {
            val cur = player.currentMediaItemIndex
            if (cur + 1 < player.mediaItemCount) {
                player.removeMediaItems(cur + 1, player.mediaItemCount)
            }
        }
    }

    private fun offlineDir(): File = File(filesDir, "offline")

    fun playTrack(track: Track, explicitEntryId: Long? = null) {
        play(track.toJson(), explicitEntryId, resetRetries = true)
    }

    fun switchActiveStream(option: app.sela.android.model.StreamOption) {
        val track = current ?: return
        val entry = entryId
        val resumePosMs = player.currentPosition.coerceAtLeast(0L)
        val shouldPlay = player.playWhenReady || player.isPlaying
        val gen = ++generation
        resolving = true
        error = null
        publishState()
        val (tier, netLabel) = Source.activeNetworkQuality(applicationContext)
        extraction.execute {
            try {
                val resolved = if (option.sourceKind == "youtube") {
                    val id = track.optString("id")
                    val target = if (id.length == 11 && id.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                        id
                    } else {
                        "${track.optString("channel", "")} ${track.optString("title", "")}".trim()
                    }
                    Source.resolveYouTubeOnly(target, tier, netLabel)
                } else {
                    val url = option.url ?: throw IllegalStateException("URL stream tidak tersedia")
                    val mime = when {
                        url.contains(".mpd", true) -> "application/dash+xml"
                        url.contains(".m3u8", true) -> "application/x-mpegURL"
                        option.codec.contains("FLAC", true) -> "audio/flac"
                        option.codec.contains("AAC", true) || option.codec.contains("ALAC", true) -> "audio/mp4"
                        else -> null
                    }
                    val thumb = track.optString("thumbnail").takeIf { it.startsWith("http") }
                        ?: app.sela.android.model.ArtworkRegistry.lookup(track.optString("id"))
                        ?: track.optString("id").takeIf { it.length == 11 }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
                    Source.Resolved(
                        uri = url,
                        mime = mime,
                        artwork = thumb,
                        artworkData = null,
                        related = related,
                        stats = AudioStreamStats(
                            sourceName = option.sourceName,
                            sourceKind = option.sourceKind,
                            codec = option.codec,
                            kbps = option.kbps,
                            sampleRate = option.sampleRate,
                            bitDepth = option.bitDepth,
                            isLossless = option.isLossless,
                            qualityLabel = option.qualityLabel,
                            networkLabel = netLabel,
                        ),
                    )
                }
                main.post {
                    if (gen != generation) return@post
                    activeStreamStats = resolved.stats
                    val item = buildMediaItem(track, resolved, QueuedMeta(track, entry, resolved.related, false, stats = resolved.stats), tier)
                    player.setMediaItem(item, resumePosMs)
                    player.playbackParameters = PlaybackParameters(currentSpeed, currentPitch)
                    player.skipSilenceEnabled = skipSilence
                    player.prepare()
                    player.playWhenReady = shouldPlay
                    resolving = false
                    publishState()
                }
            } catch (failure: Exception) {
                main.post {
                    if (gen != generation) return@post
                    resolving = false
                    error = failure.message ?: "Gagal mengganti sumber audio"
                    publishState()
                }
            }
        }
    }

    fun play(track: JSONObject, explicitEntryId: Long?, resetRetries: Boolean = true) {
        if (resetRetries) retries = 0
        val id = track.optString("id")
        if (id.isBlank()) return

        val storeStart = SystemClock.elapsedRealtime()
        var resolvedEntryId = explicitEntryId
        if (resolvedEntryId == null) {
            resolvedEntryId = selectOrAppendInStore(track)
            if (resolvedEntryId != null) {
                syncFromStore()
            }
        } else {
            runCatching {
                SelaCore.storeSync(JSONObject().put("action", "select").put("entry_id", resolvedEntryId))
                syncFromStore()
            }
        }

        Log.d("SelaTiming", "store sync took ${SystemClock.elapsedRealtime() - storeStart}ms")
        val gen = ++generation
        playStartedAt = SystemClock.elapsedRealtime()
        current = track
        entryId = resolvedEntryId
        preUpgradeStream = null
        preUpgradeTrackId = null
        recordPlayedTrack(track)
        resolving = true
        error = null
        sessionId = UUID.randomUUID().toString()
        recorded = false
        clearPrefetch()
        publishState()

        val (tier, netLabel) = Source.activeNetworkQuality(applicationContext)
        activeCacheTier = tier
        Log.d("SelaTiming", "play() id=$id tier=$tier")

        val cached = prepared?.takeIf { it.id == id && SystemClock.elapsedRealtime() - it.atMs < 25 * 60_000L }
        if (cached != null) {
            prepared = null
            startResolved(gen, track, resolvedEntryId, cached.source, tier, netLabel)
            return
        }

        acquireLocks(45_000L)
        extraction.execute {
            try {
                // Play-First: Start audio immediately via fast Innertube/Cache without waiting
                // for slower Lossless/Hi-Fi sources; Lossless upgrade runs asynchronously below.
                val resolved = Source.resolve(track, offlineDir(), tier, netLabel)
                Log.d("SelaTiming", "resolved after ${SystemClock.elapsedRealtime() - playStartedAt}ms uri=${resolved.uri.take(60)}")
                main.post {
                    if (gen != generation) return@post
                    startResolved(gen, track, resolvedEntryId, resolved, tier, netLabel)
                }
            } catch (failure: Exception) {
                main.post {
                    if (gen != generation) return@post
                    resolving = false
                    error = failure.message ?: "Gagal memuat lagu"
                    releaseLocks()
                    publishState()
                }
            }
        }
    }

    private fun startResolved(
        gen: Int,
        track: JSONObject,
        entry: Long?,
        resolved: Source.Resolved,
        tier: String = activeCacheTier,
        netLabel: String = "Wi-Fi",
    ) {
        if (gen != generation) return
        related = resolved.related
        activeStreamStats = resolved.stats
        val item = buildMediaItem(track, resolved, QueuedMeta(track, entry, resolved.related, false, stats = resolved.stats), tier)
        player.setMediaItem(item)
        player.playbackParameters = PlaybackParameters(currentSpeed, currentPitch)
        player.skipSilenceEnabled = skipSilence
        player.prepare()
        player.play()
        // Ensure foreground service notification appears reliably on Android 13/14 & HyperOS
        runCatching {
            ContextCompat.startForegroundService(
                applicationContext,
                Intent(applicationContext, SelaPlaybackService::class.java),
            )
        }
        session?.let { runCatching { onUpdateNotification(it, true) } }
        fetchRadioForSeed(track.optString("id"))
        schedulePrefetchNext()
        launchBackgroundQualityUpgrade(gen, track, entry, resolved, tier, netLabel)
        publishState()
    }

    private fun launchBackgroundQualityUpgrade(
        gen: Int,
        track: JSONObject,
        entry: Long?,
        currentResolved: Source.Resolved,
        tier: String,
        netLabel: String,
    ) {
        if (tier != "lossless" && tier != "highest" && tier != "high") return
        if (currentResolved.stats.isLossless) return
        val id = track.optString("id")
        if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) return
        val title = track.optString("title", "")
        val artist = track.optString("channel", "")
        if (title.isBlank()) return
        val rustTier = if (tier == "lossless" || tier == "highest") "lossless" else "high"

        upgrader.execute {
            val upgraded = runCatching {
                Source.tryRustUpgradePublic(title, artist, null, rustTier, netLabel)
            }.getOrNull() ?: return@execute
            if (gen != generation) return@execute
            if (!Source.isWorthUpgrading(currentResolved.stats, upgraded.stats)) return@execute

            val finalUpgraded = upgraded.copy(artwork = currentResolved.artwork ?: upgraded.artwork)
            Source.cacheResolved(id, tier, finalUpgraded, isHiFi = true)

            val hifiKey = SelaAudioCache.buildCacheKey(
                id,
                tier,
                isHiFi = finalUpgraded.stats.isLossless,
                sourceKind = finalUpgraded.stats.sourceKind,
                codec = finalUpgraded.stats.codec,
            )
            if (SelaAudioCache.isProgressiveCacheable(finalUpgraded)) {
                SelaAudioCache.registerTarget(
                    hifiKey,
                    SelaAudioCache.StreamTarget(
                        url = finalUpgraded.uri,
                        trackId = id,
                        title = title,
                        artist = artist,
                        tier = tier,
                        sourceKind = finalUpgraded.stats.sourceKind,
                        codec = finalUpgraded.stats.codec,
                        isHiFiKey = finalUpgraded.stats.isLossless,
                        headers = Source.mediaHeadersForUrl(finalUpgraded.uri),
                    ),
                )
                // Pre-warm opening 384 KB before swapping so transition is instant and never stalls
                SelaAudioCache.warmPrefixBlocking(applicationContext, hifiKey, id)
            }

            main.post {
                if (gen != generation || !::player.isInitialized) return@post
                if (current?.optString("id") != id) return@post
                val dur = player.duration
                val pos = player.currentPosition.coerceAtLeast(0L)
                // Do not interrupt final 12 seconds of a song (or swap if player hasn't even reported a valid duration yet)
                if (dur > 0 && dur != C.TIME_UNSET && pos > dur - 12_000L) return@post
                val wasPlaying = player.playWhenReady || player.isPlaying

                preUpgradeTrackId = id
                preUpgradeStream = currentResolved
                preUpgradeAtMs = SystemClock.elapsedRealtime()
                activeStreamStats = finalUpgraded.stats

                val upgradedItem = buildMediaItem(
                    track,
                    finalUpgraded,
                    QueuedMeta(track, entry, currentResolved.related, false, stats = finalUpgraded.stats),
                    tier,
                )
                player.setMediaItem(upgradedItem, pos)
                player.prepare()
                if (wasPlaying) player.play()
                // Re-attach the prefetched next song because setMediaItem replaced the ExoPlayer timeline!
                schedulePrefetchNext()
                publishState()
            }
        }
    }

    private fun buildMediaItem(
        track: JSONObject,
        resolved: Source.Resolved,
        meta: QueuedMeta,
        tier: String = activeCacheTier,
    ): MediaItem {
        val mdBuilder = MediaMetadata.Builder()
            .setTitle(track.optString("title", "Sela"))
            .setArtist(track.optString("channel", ""))
        resolved.artwork?.let { mdBuilder.setArtworkUri(Uri.parse(it)) }
        resolved.artworkData?.let { mdBuilder.setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }

        val id = track.optString("id")
        val cacheKey = SelaAudioCache.buildCacheKey(
            id,
            tier,
            isHiFi = resolved.stats.isLossless,
            sourceKind = resolved.stats.sourceKind,
            codec = resolved.stats.codec,
        )
        if (meta.track.optString("id") == current?.optString("id")) {
            activeCacheKey = cacheKey
        }
        val targetUri = if (id.isNotBlank() && SelaAudioCache.isProgressiveCacheable(resolved)) {
            SelaAudioCache.registerTarget(
                cacheKey,
                SelaAudioCache.StreamTarget(
                    url = resolved.uri,
                    trackId = id,
                    title = track.optString("title", ""),
                    artist = track.optString("channel", ""),
                    tier = tier,
                    sourceKind = resolved.stats.sourceKind,
                    codec = resolved.stats.codec,
                    isHiFiKey = resolved.stats.isLossless,
                    headers = Source.mediaHeadersForUrl(resolved.uri),
                ),
            )
            SelaAudioCache.buildSyntheticUri(cacheKey, id)
        } else {
            Uri.parse(resolved.uri)
        }

        val builder = MediaItem.Builder()
            .setMediaId(cacheKey)
            .setUri(targetUri)
            .setMediaMetadata(mdBuilder.build())
            .setTag(meta)
        resolved.mime?.let { builder.setMimeType(it) }
        return builder.build()
    }

    fun togglePlayPause() {
        if (!::player.isInitialized) return
        if (player.playbackState == Player.STATE_IDLE && current != null) {
            play(current!!, entryId)
            return
        }
        if (player.isPlaying) player.pause() else player.play()
        publishState()
    }

    fun seekToSec(seconds: Double) {
        if (!::player.isInitialized || !seconds.isFinite()) return
        player.seekTo((seconds.coerceAtLeast(0.0) * 1000.0).toLong())
        publishState()
    }

    fun advance(direction: Int, automatic: Boolean) {
        if (direction == -1 && ::player.isInitialized && player.currentPosition > 3_000L) {
            player.seekTo(0L)
            publishState()
            return
        }
        val cand = pickNextCandidate(direction, automatic)
        if (cand == null) {
            // If user pressed Next or track ended before radio arrived, fetch radio on-demand now
            val activeId = current?.optString("id") ?: ""
            if (direction == 1 && autoplay && activeId.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                val gen = generation
                resolving = true
                publishState()
                extraction.execute {
                    val list = runCatching { SelaCore.radioSync(activeId) }.getOrDefault(emptyList())
                    main.post {
                        if (gen != generation) return@post
                        if (list.isNotEmpty()) {
                            val seen = LinkedHashSet<String>()
                            val merged = ArrayList<JSONObject>(list.size + ytmRadioTracks.size)
                            for (item in list) {
                                val tid = item.optString("id")
                                if (tid.matches(Regex("[A-Za-z0-9_-]{11}")) && seen.add(tid)) merged.add(item)
                            }
                            for (item in ytmRadioTracks) {
                                val tid = item.optString("id")
                                if (tid.matches(Regex("[A-Za-z0-9_-]{11}")) && seen.add(tid)) merged.add(item)
                            }
                            ytmRadioTracks = merged.take(60)
                        }
                        resolving = false
                        val nextCand = pickNextCandidate(1, automatic)
                        if (nextCand != null) {
                            play(nextCand.track, nextCand.entryId, resetRetries = true)
                        } else {
                            publishState()
                        }
                    }
                }
            }
            return
        }
        if (cand.isRepeatSame && ::player.isInitialized) {
            if (repeat == "once") {
                repeat = "off"
                runCatching {
                    SelaCore.storeSync(
                        JSONObject().put("action", "options").put("repeat", "off").put("autoplay", autoplay),
                    )
                }
            }
            sessionId = UUID.randomUUID().toString()
            recorded = false
            player.seekTo(0L)
            player.play()
            publishState()
            return
        }
        play(cand.track, cand.entryId, resetRetries = true)
    }

    private fun pickNextCandidate(direction: Int, automatic: Boolean): NextCandidate? {
        val activeTrack = current
        if (automatic && (repeat == "once" || repeat == "song") && activeTrack != null) {
            return NextCandidate(activeTrack, entryId, isAutoplay = false, isRepeatSame = true)
        }
        val curIdx = (0 until entries.length()).firstOrNull {
            entries.optJSONObject(it)?.optLong("entry_id") == entryId
        } ?: -1
        val nextIdx = if (curIdx >= 0) queueIndex(curIdx, direction, entries.length(), repeat) else null
        if (nextIdx != null && !(repeat == "queue" && entries.length() == 1 && autoplay && direction == 1)) {
            val nextEntry = entries.optJSONObject(nextIdx)
            val nextTrack = nextEntry?.optJSONObject("track")
            if (nextEntry != null && nextTrack != null) {
                return NextCandidate(nextTrack, nextEntry.optLong("entry_id"), isAutoplay = false)
            }
        }
        if (direction == 1 && autoplay) {
            val activeId = activeTrack?.optString("id") ?: ""
            val activeTitleKey = activeTrack?.optString("title")?.let { normalizeTitleKey(it) }.orEmpty()
            val queuedIds = HashSet<String>(entries.length() + recentPlayedIds.size + 4)
            if (activeId.isNotBlank()) queuedIds.add(activeId)
            queuedIds.addAll(recentPlayedIds)
            for (i in 0 until entries.length()) {
                val tid = entries.optJSONObject(i)?.optJSONObject("track")?.optString("id")
                if (!tid.isNullOrBlank()) queuedIds.add(tid)
            }
            val blockedTitles = HashSet<String>(recentPlayedTitles.size + 2)
            blockedTitles.addAll(recentPlayedTitles)
            if (activeTitleKey.length >= 3) blockedTitles.add(activeTitleKey)

            val combined = ytmRadioTracks + related
            // Pass 1: strictly new track (not active, not in recent history, not already in queue, not duplicate title)
            val fresh = combined.firstOrNull { cand ->
                val tid = cand.optString("id")
                val tk = normalizeTitleKey(cand.optString("title"))
                tid.matches(Regex("[A-Za-z0-9_-]{11}")) &&
                    tid !in queuedIds &&
                    (tk.length < 3 || tk !in blockedTitles)
            }
            if (fresh != null) {
                return NextCandidate(fresh, null, isAutoplay = true)
            }
            // Pass 2: if queue was long, still strictly exclude activeId + last 10 recently played tracks so we NEVER loop Song 1 -> Song 2 -> Song 1
            val veryRecent = recentPlayedIds.takeLast(10).toSet() + activeId
            val fallback = combined.firstOrNull { cand ->
                val tid = cand.optString("id")
                tid.matches(Regex("[A-Za-z0-9_-]{11}")) && tid !in veryRecent
            }
            if (fallback != null) {
                return NextCandidate(fallback, null, isAutoplay = true)
            }
            return null
        }
        return null
    }

    private fun handleGaplessAutoTransition(meta: QueuedMeta) {
        current = meta.track
        preUpgradeStream = null
        preUpgradeTrackId = null
        recordPlayedTrack(meta.track)
        if (meta.related.isNotEmpty()) related = meta.related
        if (meta.stats != null) activeStreamStats = meta.stats
        activeCacheKey = SelaAudioCache.buildCacheKey(
            meta.track.optString("id"),
            activeCacheTier,
            isHiFi = meta.stats?.isLossless == true,
            sourceKind = meta.stats?.sourceKind ?: "youtube",
            codec = meta.stats?.codec ?: "opus",
        )
        sessionId = UUID.randomUUID().toString()
        recorded = false
        retries = 0
        if (meta.isRepeatSame && repeat == "once") {
            repeat = "off"
            runCatching {
                SelaCore.storeSync(JSONObject().put("action", "options").put("repeat", "off").put("autoplay", autoplay))
            }
        }
        if (meta.entryId != null) {
            entryId = meta.entryId
            runCatching {
                SelaCore.storeSync(JSONObject().put("action", "select").put("entry_id", meta.entryId))
                syncFromStore()
            }
        } else if (meta.isAutoplay) {
            val newId = selectOrAppendInStore(meta.track)
            if (newId != null) {
                entryId = newId
                syncFromStore()
            }
        }
        if (entryId != null) {
            runCatching {
                SelaCore.storeSync(
                    JSONObject().put("action", "listen").put("entry_id", entryId).put("session", sessionId),
                )
                recorded = true
            }
        }
        fetchRadioForSeed(meta.track.optString("id"))
        schedulePrefetchNext()
        publishState()
    }

    private fun fetchRadioForSeed(videoId: String) {
        if (!videoId.matches(Regex("[A-Za-z0-9_-]{11}")) || radioSeedId == videoId) return
        radioSeedId = videoId
        prefetcher.execute {
            val list = SelaCore.radioSync(videoId)
            if (radioSeedId == videoId && list.isNotEmpty()) {
                // Keep existing unplayed radio items as fallback while prioritizing fresh recommendations
                // from the current track, deduplicated by track ID so earlier songs never creep back to index 0.
                val seen = LinkedHashSet<String>()
                val merged = ArrayList<JSONObject>(list.size + ytmRadioTracks.size)
                for (item in list) {
                    val tid = item.optString("id")
                    if (tid.matches(Regex("[A-Za-z0-9_-]{11}")) && seen.add(tid)) {
                        merged.add(item)
                    }
                }
                for (item in ytmRadioTracks) {
                    val tid = item.optString("id")
                    if (tid.matches(Regex("[A-Za-z0-9_-]{11}")) && seen.add(tid)) {
                        merged.add(item)
                    }
                }
                ytmRadioTracks = merged.take(60)
                main.post { schedulePrefetchNext() }
            }
        }
    }

    private fun schedulePrefetchNext() {
        if (!::player.isInitialized || resolving) return
        val cand = pickNextCandidate(1, automatic = true) ?: return
        val nextId = cand.track.optString("id")
        if (nextId.isBlank() || preparingId == nextId) return
        // Never queue the exact same track behind itself unless repeat is explicitly enabled
        if (!cand.isRepeatSame && repeat != "song" && repeat != "once" && nextId == current?.optString("id")) return
        val curIdx = player.currentMediaItemIndex
        if (curIdx + 1 < player.mediaItemCount) {
            val existingMeta = player.getMediaItemAt(curIdx + 1).localConfiguration?.tag as? QueuedMeta
            if (existingMeta?.track?.optString("id") == nextId) return
        }
        preparingId = nextId
        val gen = generation
        val (tier, netLabel) = Source.activeNetworkQuality(applicationContext)
        prefetcher.execute {
            try {
                val resolved = Source.resolve(cand.track, offlineDir(), tier, netLabel)
                val nextKey = if (SelaAudioCache.isProgressiveCacheable(resolved)) {
                    SelaAudioCache.buildCacheKey(
                        nextId,
                        tier,
                        isHiFi = resolved.stats.isLossless,
                        sourceKind = resolved.stats.sourceKind,
                        codec = resolved.stats.codec,
                    )
                } else null
                main.post {
                    preparingId = null
                    if (gen != generation) return@post
                    prepared = Prepared(nextId, resolved, SystemClock.elapsedRealtime())
                    val cur = player.currentMediaItemIndex
                    if (cur + 1 < player.mediaItemCount) {
                        player.removeMediaItems(cur + 1, player.mediaItemCount)
                    }
                    player.addMediaItem(
                        buildMediaItem(
                            cand.track,
                            resolved,
                            QueuedMeta(cand.track, cand.entryId, resolved.related, cand.isAutoplay, cand.isRepeatSame, stats = resolved.stats),
                            tier,
                        ),
                    )
                    if (nextKey != null) {
                        // Grace period (2s) so opening buffer of active track finishes uncontested,
                        // then warm 768 KB of the upcoming track on disk for 0ms next-song start!
                        main.postDelayed({
                            if (gen == generation) {
                                SelaAudioCache.warmPrefixAsync(applicationContext, nextKey, nextId)
                            }
                        }, 2_000L)
                    }
                }
            } catch (_: Exception) {
                preparingId = null
            }
        }
    }

    private fun publishState() {
        val activeTrack = current?.let { Track.fromJson(it) }
        val durMs = if (::player.isInitialized) player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L else 0L
        val posMs = if (::player.isInitialized) player.currentPosition.coerceAtLeast(0L) else 0L
        val isPaused = if (::player.isInitialized) !player.isPlaying else true

        val state = PlaybackUiState(
            track = activeTrack,
            entryId = entryId,
            paused = isPaused,
            loading = resolving,
            positionSec = posMs / 1000.0,
            durationSec = durMs / 1000.0,
            repeat = repeat,
            autoplay = autoplay,
            error = error,
            streamStats = activeStreamStats,
        )
        _uiState.value = state
        DynamicIslandManager.onPlaybackStateChanged(this, state)
    }
}
