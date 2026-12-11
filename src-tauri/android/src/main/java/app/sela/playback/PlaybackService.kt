package app.sela.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

@UnstableApi
class PlaybackService : MediaSessionService() {
    companion object {
        var instance: PlaybackService? = null
        val waiting = mutableListOf<(PlaybackService) -> Unit>()
        fun store(request: JSONObject): Any? {
            val response = try { SelaPlugin.nativeStore(request.toString()) }
                catch (failure: UnsatisfiedLinkError) { throw IllegalStateException("Buka aplikasi untuk mengaktifkan penyimpanan", failure) }
            val result = JSONObject(response)
            check(result.getBoolean("ok")) { result.optString("error", "Penyimpanan gagal") }
            return result.opt("value")
        }
        fun fetchYtmRadio(videoId: String): List<JSONObject> {
            return runCatching {
                val raw = SelaPlugin.nativeRadio(videoId)
                val obj = JSONObject(raw)
                if (!obj.optBoolean("ok", false)) return emptyList()
                val arr = obj.optJSONArray("value") ?: return emptyList()
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.takeIf { it.optString("id").matches(Regex("[A-Za-z0-9_-]{11}")) }
                }
            }.getOrDefault(emptyList())
        }
    }

    private data class QueuedMeta(
        val track: JSONObject,
        val entryId: Long?,
        val related: List<JSONObject>,
        val isAutoplay: Boolean,
        val isRepeatSame: Boolean = false,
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
    private val main = Handler(Looper.getMainLooper())
    private val extraction = Executors.newSingleThreadExecutor()
    private val prefetcher = Executors.newSingleThreadExecutor()
    private var transitionWakeLock: PowerManager.WakeLock? = null
    private var transitionWifiLock: WifiManager.WifiLock? = null
    private var endPrefetchRunnable: Runnable? = null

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

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        transitionWakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Sela:TrackTransition")?.apply {
            setReferenceCounted(false)
        }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        transitionWifiLock = wm?.createWifiLock(wifiMode, "Sela:TrackWifi")?.apply {
            setReferenceCounted(false)
        }

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId("sela_media_playback")
                .setChannelName(R.string.sela_notification_channel_name)
                .build()
                .apply { setSmallIcon(R.drawable.ic_stat_sela) },
        )
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
        val mediaSourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, httpFactory))
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(5))
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                30_000, // minBufferMs: deep buffer to survive mobile signal drops while screen is off
                75_000, // maxBufferMs
                2_000,  // bufferForPlaybackMs
                4_000,  // bufferForPlaybackAfterRebufferMs
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        player = ExoPlayer.Builder(this)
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
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                    .build()
                addListener(object : Player.Listener {
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return
                        val meta = mediaItem?.localConfiguration?.tag as? QueuedMeta ?: return
                        handleGaplessAutoTransition(meta)
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) {
                            retries = 0
                            resolving = false
                            releaseTransitionLocks()
                            schedulePrefetchNext()
                            scheduleNearEndPrefetch()
                        } else if (state == Player.STATE_ENDED) {
                            // Safety fallback if next item wasn't pre-attached in time
                            acquireTransitionLocks(45_000L)
                            session?.let { runCatching { onUpdateNotification(it, true) } }
                            guarded { advance(1, true) }
                        }
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) {
                            session?.let { runCatching { onUpdateNotification(it, true) } }
                            schedulePrefetchNext()
                            scheduleNearEndPrefetch()
                        } else {
                            cancelNearEndPrefetch()
                        }
                        if (isPlaying && !recorded && entryId != null) guarded {
                            store(JSONObject().put("action", "listen").put("entry_id", entryId).put("session", sessionId))
                            recorded = true
                        }
                    }

                    override fun onPlayerError(failure: PlaybackException) {
                        val track = current
                        if (track != null && retries < 4) {
                            retries += 1
                            prepared = null
                            clearUpcomingExoItems()
                            acquireTransitionLocks(45_000L)
                            val resumePos = player.currentPosition.coerceAtLeast(0L)
                            val backoffMs = when (retries) {
                                1 -> 600L
                                2 -> 1_500L
                                3 -> 3_000L
                                else -> 5_000L
                            }
                            main.postDelayed({
                                if (current?.optString("id") == track.optString("id")) {
                                    playInternal(track, entryId, skipCache = true, startMs = resumePos, automatic = true)
                                }
                            }, backoffMs)
                            return
                        }
                        error = "Pemutaran gagal (${failure.errorCodeName})"
                        resolving = false
                        releaseTransitionLocks()
                        if (autoplay && retries >= 4) {
                            acquireTransitionLocks(45_000L)
                            main.postDelayed({ guarded { advance(1, true) } }, 800L)
                        }
                    }
                })
            }

        val controls = object : ForwardingPlayer(player) {
            override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_PLAY_PAUSE)
                .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS).add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM).build()
            override fun isCommandAvailable(command: Int) = availableCommands.contains(command)
            override fun seekToNext() {
                acquireTransitionLocks(45_000L)
                guarded { advance(1, false) }
            }
            override fun seekToNextMediaItem() { seekToNext() }
            override fun seekToPrevious() {
                acquireTransitionLocks(45_000L)
                guarded { advance(-1, false) }
            }
            override fun seekToPreviousMediaItem() { seekToPrevious() }
        }
        val builder = MediaSession.Builder(this, controls)
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            builder.setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    launch,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        val created = builder.build()
        session = created
        addSession(created)
        guarded { sync(store(JSONObject().put("action", "snapshot")) as JSONObject) }
        instance = this
        waiting.toList().also { waiting.clear() }.forEach { it(this) }
    }

    private fun handleGaplessAutoTransition(meta: QueuedMeta) {
        guarded {
            if (meta.isRepeatSame && repeat == "once") {
                store(JSONObject().put("action", "options").put("repeat", "off").put("autoplay", autoplay))
                repeat = "off"
            }
            current = meta.track
            if (meta.related.isNotEmpty()) {
                related = meta.related
            }
            error = null
            resolving = false
            retries = 0
            recorded = false
            sessionId = UUID.randomUUID().toString()

            var activeEntryId = meta.entryId
            if (meta.isAutoplay && activeEntryId == null) {
                val added = store(JSONObject().put("action", "append").put("track", meta.track)) as JSONObject
                activeEntryId = added.getLong("entry_id")
                val snap = store(JSONObject().put("action", "snapshot")) as JSONObject
                entries = snap.getJSONArray("entries")
            }
            entryId = activeEntryId
            if (activeEntryId != null) {
                store(JSONObject().put("action", "select").put("entry_id", activeEntryId))
                if (player.isPlaying) {
                    store(JSONObject().put("action", "listen").put("entry_id", activeEntryId).put("session", sessionId))
                    recorded = true
                }
            }

            // Trim finished previous items so ExoPlayer stays lightweight (only current + next)
            val curIdx = player.currentMediaItemIndex
            if (curIdx > 0) {
                player.removeMediaItems(0, curIdx)
            }

            session?.let { runCatching { onUpdateNotification(it, true) } }
            schedulePrefetchNext()
            scheduleNearEndPrefetch()
        }
    }

    private fun acquireTransitionLocks(timeoutMs: Long = 45_000L) {
        runCatching { transitionWakeLock?.acquire(timeoutMs) }
        runCatching {
            val wl = transitionWifiLock
            if (wl != null && !wl.isHeld) wl.acquire()
        }
    }

    private fun releaseTransitionLocks() {
        runCatching {
            val wl = transitionWakeLock
            if (wl != null && wl.isHeld) wl.release()
        }
        runCatching {
            val wfl = transitionWifiLock
            if (wfl != null && wfl.isHeld) wfl.release()
        }
    }

    private fun clearUpcomingExoItems() {
        val curIdx = player.currentMediaItemIndex
        if (curIdx >= 0 && player.mediaItemCount > curIdx + 1) {
            player.removeMediaItems(curIdx + 1, player.mediaItemCount)
        }
    }

    private fun buildMediaItem(
        track: JSONObject,
        trackId: String,
        source: Source.Resolved,
        meta: QueuedMeta,
    ): MediaItem {
        val title = track.getString("title")
        val artist = track.optString("channel", "")
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setDisplayTitle(title)
            .setArtist(artist)
            .setSubtitle(artist)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setIsPlayable(true)
        source.artworkData?.let { metadata.setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
        source.artwork?.let { metadata.setArtworkUri(Uri.parse(it)) }
        return MediaItem.Builder()
            .setMediaId(trackId)
            .setUri(source.uri)
            .setMimeType(source.mime)
            .setMediaMetadata(metadata.build())
            .setTag(meta)
            .build()
    }

    private fun cancelNearEndPrefetch() {
        endPrefetchRunnable?.let { main.removeCallbacks(it) }
        endPrefetchRunnable = null
    }

    private fun scheduleNearEndPrefetch() {
        cancelNearEndPrefetch()
        val dur = player.duration
        if (dur == C.TIME_UNSET || dur <= 35_000L) return
        val remaining = dur - player.currentPosition
        if (remaining <= 28_000L) {
            schedulePrefetchNext(forceRefresh = true)
            return
        }
        val delayMs = (remaining - 25_000L).coerceAtLeast(3_000L)
        val task = Runnable {
            endPrefetchRunnable = null
            if (player.playWhenReady) {
                acquireTransitionLocks(25_000L)
                schedulePrefetchNext(forceRefresh = true)
            }
        }
        endPrefetchRunnable = task
        main.postDelayed(task, delayMs)
    }

    private fun guarded(action: () -> Unit) {
        try { action() } catch (failure: Exception) {
            error = failure.message ?: "Pemutaran gagal"
            releaseTransitionLocks()
        }
    }

    fun clearPrefetch() {
        prepared = null
        preparingId = null
        if (Looper.myLooper() == Looper.getMainLooper()) {
            clearUpcomingExoItems()
        } else {
            main.post { clearUpcomingExoItems() }
        }
    }

    fun sync(snapshot: JSONObject, preservePrepared: Boolean = false) {
        val mode = snapshot.getString("repeat")
        require(mode in listOf("off", "once", "song", "queue"))
        entries = snapshot.getJSONArray("entries")
        repeat = mode
        autoplay = snapshot.getBoolean("autoplay")
        if (current == null && !snapshot.isNull("current_entry")) {
            val savedEntryId = snapshot.optLong("current_entry", -1L)
            if (savedEntryId > 0L) {
                for (i in 0 until entries.length()) {
                    val row = entries.optJSONObject(i) ?: continue
                    if (row.optLong("entry_id", -1L) == savedEntryId) {
                        current = row.optJSONObject("track")
                        entryId = savedEntryId
                        break
                    }
                }
            }
        }
        if (!preservePrepared) {
            val upcomingId = nextCandidateForPrefetch()?.track?.optString("id")
            if (upcomingId.isNullOrBlank() || prepared?.id != upcomingId) {
                clearPrefetch()
            }
            if (current != null && player.playWhenReady) {
                schedulePrefetchNext()
            }
        }
    }

    private fun pickAutoplayCandidate(): JSONObject? {
        val queued = (0 until entries.length()).map {
            entries.getJSONObject(it).getJSONObject("track").getString("id")
        }.toSet()
        val curId = current?.optString("id")
        val pool = if (ytmRadioTracks.isNotEmpty()) ytmRadioTracks + related else related
        return pool.firstOrNull {
            val cid = it.optString("id")
            cid.matches(Regex("[A-Za-z0-9_-]{11}")) && cid != curId && cid !in queued
        }
    }

    private fun nextCandidateForPrefetch(): NextCandidate? {
        if (repeat in listOf("once", "song")) {
            val cur = current ?: return null
            return NextCandidate(cur, entryId, isAutoplay = false, isRepeatSame = true)
        }
        val index = (0 until entries.length()).firstOrNull {
            entries.getJSONObject(it).getLong("entry_id") == entryId
        } ?: -1
        val nextIdx = queueIndex(index, 1, entries.length(), repeat)
        if (nextIdx != null) {
            val row = entries.getJSONObject(nextIdx)
            return NextCandidate(row.getJSONObject("track"), row.getLong("entry_id"), isAutoplay = false)
        }
        if (autoplay) {
            val auto = pickAutoplayCandidate()
            if (auto != null) {
                return NextCandidate(auto, null, isAutoplay = true)
            }
        }
        return null
    }

    private fun hasFreshQueuedExoItem(expectedId: String): Boolean {
        val curIdx = player.currentMediaItemIndex
        if (curIdx < 0 || player.mediaItemCount <= curIdx + 1) return false
        val nextItem = player.getMediaItemAt(curIdx + 1)
        if (nextItem.mediaId != expectedId) return false
        val meta = nextItem.localConfiguration?.tag as? QueuedMeta ?: return false
        return SystemClock.elapsedRealtime() - meta.queuedAtMs < 240_000L
    }

    private fun attachNextExoItem(candidate: NextCandidate, nextId: String, source: Source.Resolved) {
        val curIdx = player.currentMediaItemIndex
        if (curIdx < 0) return
        val meta = QueuedMeta(
            track = candidate.track,
            entryId = candidate.entryId,
            related = source.related,
            isAutoplay = candidate.isAutoplay,
            isRepeatSame = candidate.isRepeatSame,
        )
        val item = buildMediaItem(candidate.track, nextId, source, meta)
        if (player.mediaItemCount > curIdx + 1) {
            player.removeMediaItems(curIdx + 1, player.mediaItemCount)
        }
        player.addMediaItem(item)
    }

    private fun schedulePrefetchNext(forceRefresh: Boolean = false) {
        val curId = current?.optString("id")
        if (autoplay && !curId.isNullOrBlank() && curId.matches(Regex("[A-Za-z0-9_-]{11}")) && radioSeedId != curId) {
            radioSeedId = curId
            prefetcher.execute {
                val radio = fetchYtmRadio(curId)
                if (radio.isNotEmpty() && radioSeedId == curId) {
                    ytmRadioTracks = radio
                    main.post { schedulePrefetchNext(forceRefresh = false) }
                }
            }
        }
        val candidate = nextCandidateForPrefetch() ?: return
        val nextId = candidate.track.optString("id")
        if (!nextId.matches(Regex("[A-Za-z0-9_-]{11}"))) return

        if (!forceRefresh && hasFreshQueuedExoItem(nextId)) return

        val cached = prepared
        val now = SystemClock.elapsedRealtime()
        if (!forceRefresh && cached != null && cached.id == nextId && now - cached.atMs < 240_000L) {
            attachNextExoItem(candidate, nextId, cached.source)
            return
        }
        if (preparingId == nextId) return
        preparingId = nextId
        val reqGen = generation
        val offlineDir = File(filesDir, "offline")
        prefetcher.execute {
            try {
                val resolved = runCatching {
                    val base = Source.resolve(candidate.track, offlineDir)
                    val artBytes = base.artwork?.let { Source.fetchArtwork(it) }
                    base.copy(artworkData = artBytes)
                }.getOrNull()
                if (resolved != null && preparingId == nextId) {
                    prepared = Prepared(nextId, resolved, SystemClock.elapsedRealtime())
                    main.post {
                        if (reqGen == generation && nextCandidateForPrefetch()?.track?.optString("id") == nextId) {
                            attachNextExoItem(candidate, nextId, resolved)
                        }
                    }
                }
            } finally {
                if (preparingId == nextId) preparingId = null
                main.post {
                    if (!resolving && player.playbackState == Player.STATE_READY) {
                        releaseTransitionLocks()
                    }
                }
            }
        }
    }

    private fun applyResolvedSource(
        track: JSONObject,
        trackId: String,
        id: Long?,
        request: Int,
        source: Source.Resolved,
        startMs: Long,
        complete: (String?) -> Unit,
    ) {
        if (request != generation) {
            complete("Permintaan pemutaran diganti")
            return
        }
        try {
            if (id != null) store(JSONObject().put("action", "select").put("entry_id", id))
            if (source.related.isNotEmpty()) {
                related = source.related
            }
            val meta = QueuedMeta(
                track = track,
                entryId = id,
                related = source.related,
                isAutoplay = false,
            )
            val mediaItem = buildMediaItem(track, trackId, source, meta)
            player.setMediaItem(mediaItem, startMs)
            player.prepare()
            player.play()
            session?.let { runCatching { onUpdateNotification(it, true) } }
            resolving = false
            complete(null)
            schedulePrefetchNext()
        } catch (failure: Exception) {
            error = "Pemutaran gagal (${failure.javaClass.simpleName})"
            resolving = false
            releaseTransitionLocks()
            complete(error)
        }
    }

    fun play(track: JSONObject, id: Long?, complete: (String?) -> Unit = {}) {
        retries = 0
        playInternal(track, id, skipCache = false, startMs = 0L, automatic = false, complete = complete)
    }

    private fun playInternal(
        track: JSONObject,
        id: Long?,
        skipCache: Boolean = false,
        startMs: Long = 0L,
        automatic: Boolean = false,
        extractAttempt: Int = 0,
        complete: (String?) -> Unit = {},
    ) {
        val trackId = track.getString("id")
        require(trackId.matches(Regex("[A-Za-z0-9_-]{11}")) || Uri.parse(trackId).scheme == "content")
        require(track.getString("title").isNotBlank())
        val request = ++generation
        error = null
        resolving = true
        current = track
        entryId = id
        recorded = false
        sessionId = UUID.randomUUID().toString()
        cancelNearEndPrefetch()
        acquireTransitionLocks(45_000L)
        session?.let { runCatching { onUpdateNotification(it, true) } }

        val cached = if (!skipCache) prepared else null
        if (cached != null && cached.id == trackId && SystemClock.elapsedRealtime() - cached.atMs < 240_000L) {
            prepared = null
            applyResolvedSource(track, trackId, id, request, cached.source, startMs, complete)
            return
        }

        if (!automatic && player.isPlaying) {
            player.stop()
        }
        val offlineDir = File(filesDir, "offline")
        extraction.execute {
            val result = runCatching {
                val resolved = Source.resolve(track, offlineDir)
                val artBytes = resolved.artwork?.let { Source.fetchArtwork(it) }
                resolved.copy(artworkData = artBytes)
            }
            main.post {
                if (request != generation) {
                    complete("Permintaan pemutaran diganti")
                    return@post
                }
                result.fold({ source ->
                    applyResolvedSource(track, trackId, id, request, source, startMs, complete)
                }, { failure ->
                    if (extractAttempt < 2) {
                        val nextAttempt = extractAttempt + 1
                        val backoffMs = if (nextAttempt == 1) 900L else 2_000L
                        main.postDelayed({
                            if (request == generation) {
                                playInternal(
                                    track,
                                    id,
                                    skipCache = true,
                                    startMs = startMs,
                                    automatic = automatic,
                                    extractAttempt = nextAttempt,
                                    complete = complete,
                                )
                            }
                        }, backoffMs)
                        return@fold
                    }
                    error = failure.message ?: "Ekstraksi audio gagal"
                    resolving = false
                    releaseTransitionLocks()
                    complete(error)
                    if (automatic && autoplay) {
                        acquireTransitionLocks(45_000L)
                        main.postDelayed({ guarded { advance(1, true) } }, 800L)
                    }
                })
            }
        }
    }

    fun advance(direction: Int, automatic: Boolean) {
        runCatching {
            sync(store(JSONObject().put("action", "snapshot")) as JSONObject, preservePrepared = true)
        }
        val index = (0 until entries.length()).firstOrNull {
            entries.getJSONObject(it).getLong("entry_id") == entryId
        } ?: -1
        if (automatic && index < 0) {
            releaseTransitionLocks()
            return
        }
        if (automatic && repeat in listOf("once", "song")) {
            if (repeat == "once") {
                store(JSONObject().put("action", "options").put("repeat", "off").put("autoplay", autoplay))
                repeat = "off"
            }
            current?.let { playInternal(it, entryId, skipCache = false, startMs = 0L, automatic = true) }
            return
        }
        if (automatic && !autoplay && repeat != "queue") {
            releaseTransitionLocks()
            return
        }
        if (direction < 0 && player.currentPosition > 3000) {
            player.seekTo(0)
            releaseTransitionLocks()
            return
        }
        val next = queueIndex(index, direction, entries.length(), repeat)
        if (next != null) {
            val row = entries.getJSONObject(next)
            playInternal(row.getJSONObject("track"), row.getLong("entry_id"), skipCache = false, startMs = 0L, automatic = automatic)
        } else if (direction > 0 && autoplay) {
            val candidate = pickAutoplayCandidate()
            if (candidate != null) {
                val added = store(JSONObject().put("action", "append").put("track", candidate)) as JSONObject
                sync(store(JSONObject().put("action", "snapshot")) as JSONObject, preservePrepared = true)
                playInternal(candidate, added.getLong("entry_id"), skipCache = false, startMs = 0L, automatic = automatic)
            } else {
                val curId = current?.optString("id")
                if (!curId.isNullOrBlank() && curId.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                    acquireTransitionLocks(45_000L)
                    extraction.execute {
                        val radio = fetchYtmRadio(curId)
                        main.post {
                            if (radio.isNotEmpty()) {
                                ytmRadioTracks = radio
                                val picked = pickAutoplayCandidate()
                                if (picked != null) {
                                    guarded {
                                        val added = store(JSONObject().put("action", "append").put("track", picked)) as JSONObject
                                        sync(store(JSONObject().put("action", "snapshot")) as JSONObject, preservePrepared = true)
                                        playInternal(picked, added.getLong("entry_id"), skipCache = false, startMs = 0L, automatic = automatic)
                                    }
                                    return@post
                                }
                            }
                            tryOfflineQueueLoop()
                        }
                    }
                } else {
                    tryOfflineQueueLoop()
                }
            }
        } else {
            releaseTransitionLocks()
        }
    }

    private fun tryOfflineQueueLoop() {
        if (entries.length() > 1) {
            val first = entries.getJSONObject(0)
            val firstTrack = first.getJSONObject("track")
            val firstId = firstTrack.optString("id")
            val offlineDir = File(filesDir, "offline")
            val hasOfflineFile = firstId.isNotBlank() && offlineDir.listFiles()?.any {
                it.isFile && it.name.startsWith("$firstId.") && it.length() > 0L
            } == true
            if (hasOfflineFile) {
                playInternal(firstTrack, first.getLong("entry_id"), skipCache = false, startMs = 0L, automatic = true)
                return
            }
        }
        releaseTransitionLocks()
    }

    private fun audioInfoJson(): Any {
        val fmt = player.audioFormat ?: return JSONObject.NULL
        val mime = fmt.sampleMimeType ?: return JSONObject.NULL
        val codec = when {
            mime.contains("flac", ignoreCase = true) -> "FLAC"
            mime.contains("alac", ignoreCase = true) -> "ALAC"
            mime.contains("raw", ignoreCase = true) || mime.contains("wav", ignoreCase = true) -> "PCM"
            mime.contains("opus", ignoreCase = true) -> "OPUS"
            mime.contains("mp4a", ignoreCase = true) || mime.contains("aac", ignoreCase = true) -> "AAC"
            mime.contains("mpeg", ignoreCase = true) -> "MP3"
            mime.contains("vorbis", ignoreCase = true) -> "VORBIS"
            else -> mime.substringAfter('/').uppercase()
        }
        val lossless = codec in listOf("FLAC", "ALAC", "PCM")
        val sampleRate = fmt.sampleRate.takeIf { it > 0 }
        val bitrateKbps = fmt.bitrate.takeIf { it > 0 }?.div(1000)
        return JSONObject()
            .put("codec", codec)
            .put("sampleRate", sampleRate ?: JSONObject.NULL)
            .put("bitrateKbps", bitrateKbps ?: JSONObject.NULL)
            .put("lossless", lossless)
    }

    fun state(): JSONObject = JSONObject().put("position", player.currentPosition / 1000.0)
        .put("duration", if (player.duration == C.TIME_UNSET) 0.0 else player.duration / 1000.0)
        .put("paused", !player.playWhenReady).put("ended", player.playbackState == Player.STATE_ENDED)
        .put("loading", resolving || player.playbackState == Player.STATE_BUFFERING)
        .put("volume", player.volume * 100.0).put("track", current ?: JSONObject.NULL)
        .put("entryId", entryId ?: JSONObject.NULL).put("error", error ?: JSONObject.NULL)
        .put("repeat", repeat).put("autoplay", autoplay)
        .put("audioInfo", audioInfoJson())

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session
    override fun onTaskRemoved(rootIntent: Intent?) { if (!player.playWhenReady && !resolving) stopSelf() }
    override fun onDestroy() {
        generation++
        cancelNearEndPrefetch()
        releaseTransitionLocks()
        instance = null
        extraction.shutdownNow()
        prefetcher.shutdownNow()
        session?.let {
            runCatching { removeSession(it) }
            it.release()
        }
        player.release()
        super.onDestroy()
    }
}
