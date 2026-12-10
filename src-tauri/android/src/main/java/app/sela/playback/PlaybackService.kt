package app.sela.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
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
    }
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

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId("sela_media_playback")
                .setChannelName(R.string.sela_notification_channel_name)
                .build()
                .apply { setSmallIcon(R.drawable.ic_stat_sela) },
        )
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        val mediaSourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, httpFactory))
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                25_000, // minBufferMs: smooth mobile playback without song #2 underruns
                60_000, // maxBufferMs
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
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) {
                            retries = 0
                            schedulePrefetchNext()
                        } else if (state == Player.STATE_ENDED) {
                            guarded { advance(1, true) }
                        }
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (isPlaying) {
                            session?.let { runCatching { onUpdateNotification(it, true) } }
                            schedulePrefetchNext()
                        }
                        if (isPlaying && !recorded && entryId != null) guarded {
                            store(JSONObject().put("action", "listen").put("entry_id", entryId).put("session", sessionId))
                            recorded = true
                        }
                    }
                    override fun onPlayerError(failure: PlaybackException) {
                        val track = current
                        if (track != null && retries < 2) {
                            retries += 1
                            prepared = null
                            val resumePos = player.currentPosition.coerceAtLeast(0L)
                            main.postDelayed({
                                if (current?.optString("id") == track.optString("id")) {
                                    playInternal(track, entryId, skipCache = true, startMs = resumePos)
                                }
                            }, 450L * retries)
                            return
                        }
                        error = "Pemutaran gagal (${failure.errorCodeName})"
                        resolving = false
                        // During autoplay, skip a broken track cleanly rather than getting stuck
                        if (autoplay && retries >= 2) {
                            main.postDelayed({ guarded { advance(1, true) } }, 600L)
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
            override fun seekToNext() { guarded { advance(1, false) } }
            override fun seekToNextMediaItem() { seekToNext() }
            override fun seekToPrevious() { guarded { advance(-1, false) } }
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

    private fun guarded(action: () -> Unit) {
        try { action() } catch (failure: Exception) { error = failure.message ?: "Pemutaran gagal" }
    }

    fun clearPrefetch() {
        prepared = null
        preparingId = null
    }

    fun sync(snapshot: JSONObject) {
        val mode = snapshot.getString("repeat")
        require(mode in listOf("off", "once", "song", "queue"))
        entries = snapshot.getJSONArray("entries")
        repeat = mode
        autoplay = snapshot.getBoolean("autoplay")
        clearPrefetch()
    }

    private fun nextTrackForPrefetch(): JSONObject? {
        val index = (0 until entries.length()).firstOrNull { entries.getJSONObject(it).getLong("entry_id") == entryId } ?: -1
        val nextIdx = queueIndex(index, 1, entries.length(), repeat)
        if (nextIdx != null) {
            return entries.getJSONObject(nextIdx).getJSONObject("track")
        }
        if (autoplay) {
            val queued = (0 until entries.length()).map { entries.getJSONObject(it).getJSONObject("track").getString("id") }.toSet()
            return related.firstOrNull { it.getString("id") != current?.optString("id") && it.getString("id") !in queued }
        }
        return null
    }

    private fun schedulePrefetchNext() {
        val candidate = nextTrackForPrefetch() ?: return
        val nextId = candidate.optString("id")
        if (!nextId.matches(Regex("[A-Za-z0-9_-]{11}"))) return
        val cached = prepared
        val now = SystemClock.elapsedRealtime()
        if (cached != null && cached.id == nextId && now - cached.atMs < 180_000L) return
        if (preparingId == nextId) return
        preparingId = nextId
        val offlineDir = File(filesDir, "offline")
        prefetcher.execute {
            val resolved = runCatching {
                val base = Source.resolve(candidate, offlineDir)
                val artBytes = base.artwork?.let { Source.fetchArtwork(it) }
                base.copy(artworkData = artBytes)
            }.getOrNull()
            if (resolved != null && preparingId == nextId) {
                prepared = Prepared(nextId, resolved, SystemClock.elapsedRealtime())
            }
            if (preparingId == nextId) preparingId = null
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
        try {
            if (id != null) store(JSONObject().put("action", "select").put("entry_id", id))
            if (source.related.isNotEmpty()) {
                related = source.related
            }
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
            val mediaItem = MediaItem.Builder()
                .setMediaId(trackId)
                .setUri(source.uri)
                .setMimeType(source.mime)
                .setMediaMetadata(metadata.build())
                .build()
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
            complete(error)
        }
    }

    fun play(track: JSONObject, id: Long?, complete: (String?) -> Unit = {}) {
        retries = 0
        playInternal(track, id, skipCache = false, startMs = 0L, complete = complete)
    }

    private fun playInternal(
        track: JSONObject,
        id: Long?,
        skipCache: Boolean = false,
        startMs: Long = 0L,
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

        // Use pre-resolved source immediately if fresh (< 3 minutes) for gapless song #2 autoplay!
        val cached = if (!skipCache) prepared else null
        if (cached != null && cached.id == trackId && SystemClock.elapsedRealtime() - cached.atMs < 180_000L) {
            prepared = null
            applyResolvedSource(track, trackId, id, request, cached.source, startMs, complete)
            return
        }

        player.pause()
        val offlineDir = File(filesDir, "offline")
        extraction.execute {
            val result = runCatching { Source.resolve(track, offlineDir) }
            main.post {
                if (request != generation) {
                    complete("Permintaan pemutaran diganti")
                    return@post
                }
                result.fold({ source ->
                    applyResolvedSource(track, trackId, id, request, source, startMs, complete)
                }, { failure ->
                    error = failure.message ?: "Ekstraksi audio gagal"
                    resolving = false
                    complete(error)
                })
            }
        }
    }

    fun advance(direction: Int, automatic: Boolean) {
        val index = (0 until entries.length()).firstOrNull { entries.getJSONObject(it).getLong("entry_id") == entryId } ?: -1
        if (automatic && index < 0) return
        if (automatic && repeat in listOf("once", "song")) {
            if (repeat == "once") {
                store(JSONObject().put("action", "options").put("repeat", "off").put("autoplay", autoplay))
                repeat = "off"
            }
            current?.let { play(it, entryId) }
            return
        }
        if (automatic && !autoplay && repeat != "queue") return
        if (direction < 0 && player.currentPosition > 3000) {
            player.seekTo(0)
            return
        }
        val next = queueIndex(index, direction, entries.length(), repeat)
        if (next != null) {
            val row = entries.getJSONObject(next)
            play(row.getJSONObject("track"), row.getLong("entry_id"))
        } else if (direction > 0 && autoplay) {
            val queued = (0 until entries.length()).map { entries.getJSONObject(it).getJSONObject("track").getString("id") }.toSet()
            val candidate = related.firstOrNull { it.getString("id") != current?.optString("id") && it.getString("id") !in queued }
            if (candidate != null) {
                val added = store(JSONObject().put("action", "append").put("track", candidate)) as JSONObject
                sync(store(JSONObject().put("action", "snapshot")) as JSONObject)
                play(candidate, added.getLong("entry_id"))
            } else if (entries.length() > 1) {
                // Offline autoplay fallback: if radio candidates are unavailable (e.g. offline),
                // smoothly continue from the start of the queue if the first track is saved offline.
                val first = entries.getJSONObject(0)
                val firstTrack = first.getJSONObject("track")
                val firstId = firstTrack.optString("id")
                val offlineDir = File(filesDir, "offline")
                val hasOfflineFile = firstId.isNotBlank() && offlineDir.listFiles()?.any {
                    it.isFile && it.name.startsWith("$firstId.") && it.length() > 0L
                } == true
                if (hasOfflineFile) {
                    play(firstTrack, first.getLong("entry_id"))
                }
            }
        }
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
    override fun onTaskRemoved(rootIntent: Intent?) { if (!player.playWhenReady) stopSelf() }
    override fun onDestroy() {
        generation++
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
