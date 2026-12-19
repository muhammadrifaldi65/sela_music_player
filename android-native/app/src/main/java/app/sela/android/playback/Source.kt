package app.sela.android.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import app.sela.android.SelaCore
import app.sela.android.model.AudioStreamStats
import app.sela.android.model.Track
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object Source {
    @Volatile
    var wifiQuality: String = "lossless"

    @Volatile
    var mobileQuality: String = "high"

    // Legacy compatibility alias
    var audioQuality: String
        get() = wifiQuality
        set(value) { wifiQuality = value }

    private data class CachedStream(val resolved: Resolved, val atMs: Long)
    private val streamCache = ConcurrentHashMap<String, CachedStream>()
    private val failedFastIds = ConcurrentHashMap<String, Long>()
    private const val STREAM_CACHE_TTL_MS = 15 * 60_000L
    private const val FAILED_FAST_TTL_MS = 10 * 60_000L

    fun evictCache(trackId: String) {
        if (trackId.isBlank()) return
        streamCache.keys.filter { it.startsWith("$trackId|") }.forEach { streamCache.remove(it) }
        failedFastIds[trackId] = System.currentTimeMillis()
    }

    const val DEFAULT_WEB_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

    private const val NEXT_ENDPOINT = "/youtubei/v1/next"
    private const val EMPTY_NEXT_RESPONSE =
        """{"responseContext":{},"contents":{},"currentVideoEndpoint":{},"trackingParams":""}"""

    private const val IOS_USER_AGENT =
        "com.google.ios.youtube/21.29.1 (iPhone16,2; U; CPU iOS 18_5 like Mac OS X;)"
    private const val ANDROID_USER_AGENT =
        "com.google.android.youtube/21.26.364 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip"
    private const val ANDROID_VR_USER_AGENT =
        "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"

    /**
     * Media-fetch headers exactly as the client that minted a URL sent them. googlevideo binds
     * the URL to that identity; guessing from `c=` is only a fallback for URLs nobody minted here.
     */
    private val mintedHeaders = ConcurrentHashMap<String, Map<String, String>>()

    fun rememberHeaders(url: String, headers: Map<String, String>) {
        if (headers.isNotEmpty()) mintedHeaders[url] = headers
    }

    fun mediaHeadersForUrl(url: String): Map<String, String> {
        mintedHeaders[url]?.let { return it }
        val parsed = url.toHttpUrlOrNull() ?: return mapOf("User-Agent" to DEFAULT_WEB_UA)
        if (!parsed.host.endsWith("googlevideo.com")) {
            return mapOf("User-Agent" to DEFAULT_WEB_UA)
        }
        val name = parsed.queryParameter("c")?.uppercase(Locale.ROOT)
            ?: return mapOf("User-Agent" to IOS_USER_AGENT)
        return when {
            name == "ANDROID_VR" -> mapOf("User-Agent" to ANDROID_VR_USER_AGENT)
            name.startsWith("IOS") -> mapOf("User-Agent" to IOS_USER_AGENT)
            name == "ANDROID_MUSIC" -> mapOf(
                "User-Agent" to "com.google.android.apps.youtube.music/8.39.42 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002) gzip",
            )
            name.startsWith("ANDROID") -> mapOf("User-Agent" to ANDROID_USER_AGENT)
            name == "WEB_REMIX" -> mapOf(
                "User-Agent" to DEFAULT_WEB_UA,
                "Origin" to "https://music.youtube.com",
                "Referer" to "https://music.youtube.com/",
            )
            name.startsWith("WEB") || name == "MWEB" -> mapOf(
                "User-Agent" to DEFAULT_WEB_UA,
                "Origin" to "https://www.youtube.com",
                "Referer" to "https://www.youtube.com/",
            )
            else -> mapOf("User-Agent" to IOS_USER_AGENT)
        }
    }

    private val racePool = Executors.newCachedThreadPool()

    private val client = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(4, 30, TimeUnit.SECONDS))
        .pingInterval(15, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    private val fastClient = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(7, TimeUnit.SECONDS)
        .build()

    init {
        NewPipe.init(object : Downloader() {
            override fun execute(request: Request): Response {
                // BitChord optimization: NewPipe unconditionally requests /youtubei/v1/next
                // during StreamInfo.getInfo(), which often stalls 5-7s even though we get our
                // autoplay radio directly from Rust InnerTube. Short-circuiting it makes
                // NewPipe fallback 3-5x faster.
                if (NEXT_ENDPOINT in request.url()) {
                    return Response(200, "OK", emptyMap(), EMPTY_NEXT_RESPONSE, request.url())
                }
                val builder = okhttp3.Request.Builder()
                    .url(request.url())
                    .header("User-Agent", DEFAULT_WEB_UA)
                request.headers().forEach { (name, values) ->
                    builder.removeHeader(name)
                    values.forEach { builder.addHeader(name, it) }
                }
                val body = request.dataToSend()?.toRequestBody()
                    ?: if (request.httpMethod() in listOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody() else null
                builder.method(request.httpMethod(), body)
                fastClient.newCall(builder.build()).execute().use { response ->
                    if (response.code == 429) {
                        throw IOException("YouTube membatasi permintaan (HTTP 429). Coba lagi nanti.")
                    }
                    val responseBody = response.body
                    val text = if (responseBody == null) "" else {
                        val limit = 8L * 1024 * 1024
                        if (responseBody.contentLength() > limit) throw IOException("Respons melebihi 8 MiB")
                        val source = responseBody.source()
                        if (source.request(limit + 1)) throw IOException("Respons melebihi 8 MiB")
                        source.readString(responseBody.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
                    }
                    return Response(
                        response.code,
                        response.message,
                        response.headers.toMultimap(),
                        text,
                        response.request.url.toString(),
                    )
                }
            }
        })
    }

    fun activeNetworkQuality(context: Context): Pair<String, String> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val isWifi = caps == null ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        return if (isWifi) wifiQuality to "Wi-Fi" else mobileQuality to "Seluler"
    }

    fun trackFromItem(item: StreamInfoItem): JSONObject? {
        val id = runCatching { ServiceList.YouTube.streamLHFactory.getId(item.url) }.getOrNull() ?: return null
        if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) return null
        return JSONObject().put("id", id).put("title", item.name).put("channel", item.uploaderName)
    }

    fun searchTracks(query: String): List<Track> {
        require(query.isNotBlank() && query.length <= 500) { "Pencarian tidak valid" }
        val service = ServiceList.YouTube
        val info = try {
            SearchInfo.getInfo(service, service.searchQHFactory.fromQuery(query, listOf("videos"), ""))
        } catch (failure: Exception) {
            throw IOException("Pencarian gagal (${failure.javaClass.simpleName})")
        }
        return info.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .take(40)
            .mapNotNull { item ->
                val obj = trackFromItem(item) ?: return@mapNotNull null
                Track.fromJson(obj)
            }
    }

    data class Resolved(
        val uri: String,
        val mime: String?,
        val artwork: String?,
        val artworkData: ByteArray?,
        val related: List<JSONObject>,
        val stats: AudioStreamStats = AudioStreamStats(),
    )

    fun fetchArtwork(url: String?): ByteArray? {
        if (url.isNullOrBlank() || !url.startsWith("https://")) return null
        return runCatching {
            val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
            client.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                val limit = 2L * 1024 * 1024
                if (body.contentLength() > limit) return@use null
                val source = body.source()
                if (source.request(limit + 1)) return@use null
                val bytes = source.readByteArray()
                bytes.takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    private fun findOfflineFile(offlineDir: File?, id: String): File? {
        if (offlineDir == null || !offlineDir.isDirectory) return null
        for (name in listOf("$id.flac", "$id.audio", "$id.m4a", "$id.webm", "$id.opus")) {
            val file = File(offlineDir, name)
            if (file.isFile && file.length() > 0L) return file
        }
        return null
    }

    fun downloadOffline(track: Track, offlineDir: File): Pair<String, Long> {
        val id = track.id
        require(id.matches(Regex("[A-Za-z0-9_-]{11}"))) { "ID video tidak valid" }
        if (!offlineDir.exists()) offlineDir.mkdirs()
        findOfflineFile(offlineDir, id)?.let { return Pair(it.absolutePath, it.length()) }

        // Prefer real lossless/320kbps upgrade if a non-manifest progressive URL is available from Rust
        val upgraded = tryRustUpgrade(track.title, track.channel ?: "", null, "lossless", "Offline")
            ?.takeIf { it.mime != "application/dash+xml" && it.mime != "application/x-mpegURL" }

        val (targetUrl, ext) = if (upgraded != null) {
            val e = if (upgraded.stats.isLossless) "flac" else "m4a"
            upgraded.uri to e
        } else {
            val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id")
            val candidates = info.audioStreams.filter { it.isUrl && it.content.startsWith("https://") }
            val audio = selectAudioStream(candidates, "lossless")
                ?: throw IOException("Tidak ada stream audio yang bisa diunduh offline")
            val e = audio.format?.suffix?.takeIf { it.matches(Regex("[a-z0-9]{2,5}")) } ?: "audio"
            audio.content to e
        }

        val partFile = File(offlineDir, "$id.$ext.part")
        val finalFile = File(offlineDir, "$id.$ext")
        val reqBuilder = okhttp3.Request.Builder().url(targetUrl)
        mediaHeadersForUrl(targetUrl).forEach { (k, v) -> reqBuilder.header(k, v) }
        val req = reqBuilder.build()
        val downloadClient = client.newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(240, TimeUnit.SECONDS)
            .build()
        downloadClient.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Gagal mengunduh audio (HTTP ${response.code})")
            val body = response.body ?: throw IOException("Respons audio kosong")
            val maxBytes = 140L * 1024 * 1024
            if (body.contentLength() > maxBytes) throw IOException("Ukuran audio melebihi 140 MB")
            var total = 0L
            body.byteStream().use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) {
                            partFile.delete()
                            throw IOException("Ukuran audio melebihi 140 MB")
                        }
                        output.write(buffer, 0, n)
                    }
                }
            }
            if (total <= 0L) {
                partFile.delete()
                throw IOException("File audio offline kosong")
            }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            return Pair(finalFile.absolutePath, total)
        }
    }

    fun tryRustUpgradePublic(
        title: String,
        artist: String,
        durationSec: Int?,
        qualityTier: String,
        networkLabel: String,
    ): Resolved? = tryRustUpgrade(title, artist, durationSec, qualityTier, networkLabel)

    fun isWorthUpgrading(current: AudioStreamStats, candidate: AudioStreamStats): Boolean {
        if (candidate.isLossless && !current.isLossless) return true
        if (!current.isLossless && (candidate.kbps ?: 0) >= 256 && (current.kbps ?: 0) < 256) return true
        return false
    }

    fun cacheResolved(trackId: String, qualityTier: String, resolved: Resolved, isHiFi: Boolean) {
        if (trackId.isBlank()) return
        val key = if (isHiFi) "$trackId|$qualityTier#hifi" else "$trackId|$qualityTier"
        streamCache[key] = CachedStream(resolved, System.currentTimeMillis())
    }

    private fun lookupWarmCache(id: String, qualityTier: String, networkLabel: String): Resolved? {
        val now = System.currentTimeMillis()
        val hifiKey = "$id|$qualityTier#hifi"
        streamCache[hifiKey]?.let { hit ->
            if (now - hit.atMs < STREAM_CACHE_TTL_MS) {
                return hit.resolved.copy(stats = hit.resolved.stats.copy(networkLabel = networkLabel))
            } else {
                streamCache.remove(hifiKey)
            }
        }
        val stdKey = "$id|$qualityTier"
        streamCache[stdKey]?.let { hit ->
            if (now - hit.atMs < STREAM_CACHE_TTL_MS) {
                return hit.resolved.copy(stats = hit.resolved.stats.copy(networkLabel = networkLabel))
            } else {
                streamCache.remove(stdKey)
            }
        }
        return null
    }

    private fun tryRustUpgrade(
        title: String,
        artist: String,
        durationSec: Int?,
        qualityTier: String,
        networkLabel: String,
    ): Resolved? {
        if (qualityTier == "standard" || qualityTier == "saver") return null
        return runCatching {
            val args = JSONObject()
                .put("title", title)
                .put("artist", artist)
                .put("qualityTier", qualityTier)
            if (durationSec != null && durationSec > 0) args.put("durationSec", durationSec)
            val res = SelaCore.invokeSync("resolve_lossless_stream", args) as? JSONObject ?: return null
            val url = res.optString("url").takeIf { it.startsWith("http") } ?: return null
            val manifest = res.optString("manifest").takeIf { it.isNotBlank() && it != "null" }
            val codec = res.optString("codec", "FLAC").uppercase()
            val mime = when (manifest) {
                "dash" -> "application/dash+xml"
                "hls" -> "application/x-mpegURL"
                else -> when {
                    codec.contains("FLAC") -> "audio/flac"
                    codec.contains("ALAC") || codec.contains("AAC") || codec.contains("MP4") -> "audio/mp4"
                    else -> null
                }
            }
            val stats = AudioStreamStats(
                sourceName = res.optString("sourceName", "Addon Lossless"),
                sourceKind = res.optString("sourceKind", "addon"),
                codec = codec,
                kbps = if (res.isNull("kbps")) null else res.optInt("kbps"),
                sampleRate = if (res.isNull("sampleRate")) null else res.optInt("sampleRate"),
                bitDepth = if (res.isNull("bitDepth")) null else res.optInt("bitDepth"),
                isLossless = res.optBoolean("isLossless", false),
                qualityLabel = res.optString("qualityLabel", codec),
                networkLabel = networkLabel,
            )
            Resolved(
                uri = url,
                mime = mime,
                artwork = null,
                artworkData = null,
                related = emptyList(),
                stats = stats,
            )
        }.getOrNull()
    }

    private fun selectAudioStream(
        candidates: List<org.schabi.newpipe.extractor.stream.AudioStream>,
        tier: String,
    ): org.schabi.newpipe.extractor.stream.AudioStream? = when (tier) {
        "saver" -> candidates.filter { it.averageBitrate in 1..96 }.maxByOrNull { it.averageBitrate }
            ?: candidates.minByOrNull { it.averageBitrate }
        "standard" -> candidates.filter { it.averageBitrate in 1..160 }.maxByOrNull { it.averageBitrate }
            ?: candidates.maxByOrNull { it.averageBitrate }
        else -> candidates.maxWithOrNull(
            compareBy<org.schabi.newpipe.extractor.stream.AudioStream> {
                if (it.format?.mimeType?.contains("opus", ignoreCase = true) == true) 1 else 0
            }.thenBy { it.averageBitrate },
        )
    }

    fun resolve(
        track: JSONObject,
        offlineDir: File? = null,
        qualityTier: String = wifiQuality,
        networkLabel: String = "Wi-Fi",
    ): Resolved {
        val id = track.getString("id")
        val title = track.optString("title", "")
        val artist = track.optString("channel", "")
        if (Uri.parse(id).scheme == "content") {
            return Resolved(
                uri = id,
                mime = null,
                artwork = null,
                artworkData = null,
                related = emptyList(),
                stats = AudioStreamStats(
                    sourceName = "File Lokal",
                    sourceKind = "local",
                    codec = "LOCAL",
                    isLossless = title.endsWith(".flac", true) || title.endsWith(".wav", true),
                    qualityLabel = "Lokal",
                    networkLabel = "Perangkat",
                ),
            )
        }
        if (id.startsWith("saavn:") || id.startsWith("addon:")) {
            val res = SelaCore.invokeSync("resolve_external_track", JSONObject().put("id", id)) as? JSONObject
                ?: throw IOException("Gagal memuat stream untuk lagu ini.")
            val url = res.optString("url").takeIf { it.startsWith("http") }
                ?: throw IOException("URL stream tidak tersedia.")
            val manifest = res.optString("manifest").takeIf { it.isNotBlank() && it != "null" }
            val codec = res.optString("codec", "AAC").uppercase()
            val mime = when (manifest) {
                "dash" -> "application/dash+xml"
                "hls" -> "application/x-mpegURL"
                else -> when {
                    codec.contains("FLAC") -> "audio/flac"
                    codec.contains("ALAC") || codec.contains("AAC") || codec.contains("MP4") -> "audio/mp4"
                    else -> null
                }
            }
            val thumb = track.optString("thumbnail").takeIf { it.startsWith("http") }
                ?: app.sela.android.model.ArtworkRegistry.lookup(id)
            return Resolved(
                uri = url,
                mime = mime,
                artwork = thumb,
                artworkData = null,
                related = emptyList(),
                stats = AudioStreamStats(
                    sourceName = res.optString("sourceName", "External Stream"),
                    sourceKind = res.optString("sourceKind", if (id.startsWith("saavn:")) "jiosaavn" else "addon"),
                    codec = codec,
                    kbps = if (res.isNull("kbps")) null else res.optInt("kbps"),
                    sampleRate = if (res.isNull("sampleRate")) null else res.optInt("sampleRate"),
                    bitDepth = if (res.isNull("bitDepth")) null else res.optInt("bitDepth"),
                    isLossless = res.optBoolean("isLossless", false),
                    qualityLabel = res.optString("qualityLabel", codec),
                    networkLabel = networkLabel,
                ),
            )
        }
        require(id.matches(Regex("[A-Za-z0-9_-]{11}"))) { "ID video tidak valid" }
        val fallbackThumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        findOfflineFile(offlineDir, id)?.let { localFile ->
            val isFlac = localFile.name.endsWith(".flac", true)
            return Resolved(
                uri = Uri.fromFile(localFile).toString(),
                mime = if (isFlac) "audio/flac" else null,
                artwork = fallbackThumb,
                artworkData = null,
                related = emptyList(),
                stats = AudioStreamStats(
                    sourceName = "Unduhan Offline",
                    sourceKind = "offline",
                    codec = if (isFlac) "FLAC" else localFile.extension.uppercase(),
                    isLossless = isFlac,
                    qualityLabel = if (isFlac) "LOSSLESS · Offline FLAC" else "Offline",
                    networkLabel = "Offline",
                ),
            )
        }

        // 0. Check 15-minute in-memory stream cache (#hifi first, then standard) for instant skips & replays
        lookupWarmCache(id, qualityTier, networkLabel)?.let { return it }

        // 1. Play-First (BitChord style): if standard YouTube is cached or fast Innertube finishes,
        // wait at most 140ms for an in-flight Rust match so sound begins immediately (<350ms).
        // Background Lossless/Hi-Fi upgrade runs asynchronously while audio plays!
        if (qualityTier == "lossless" || qualityTier == "highest" || qualityTier == "high") {
            val rustTier = if (qualityTier == "lossless" || qualityTier == "highest") "lossless" else "high"
            val ytFuture = racePool.submit<Resolved> {
                resolveYouTubeOnly(id, qualityTier, networkLabel, fallbackThumb)
            }
            val upgradeFuture = racePool.submit<Resolved?> {
                tryRustUpgrade(title, artist, null, rustTier, networkLabel)
            }
            // Whichever source answers first wins, as BitChord does: the addon/lossless source is a
            // direct CDN URL (no watch page, no JS deciphering) and usually lands in a few hundred
            // milliseconds, while the YouTube walk costs 1s warm / 7s cold. Waiting for YouTube
            // first paid that cost even when the addon had already answered.
            val winner = try {
                racePool.invokeAny(
                    listOf(
                        java.util.concurrent.Callable<Resolved> {
                            upgradeFuture.get() ?: throw IOException("Sumber lossless tidak tersedia")
                        },
                        java.util.concurrent.Callable<Resolved> { ytFuture.get() },
                    ),
                )
            } catch (e: java.util.concurrent.ExecutionException) {
                throw (e.cause as? Exception) ?: IOException("Gagal memuat stream audio")
            }
            val result = if (winner.stats.sourceKind == "youtube") {
                winner
            } else {
                ytFuture.cancel(true)
                winner.copy(artwork = fallbackThumb)
            }
            cacheResolved(id, qualityTier, result, isHiFi = result.stats.isLossless)
            return result
        }

        val ytResolved = resolveYouTubeOnly(id, qualityTier, networkLabel, fallbackThumb)
        cacheResolved(id, qualityTier, ytResolved, isHiFi = false)
        return ytResolved
    }

    /**
     * Pays NewPipe's cold cost — watch page, player JS fetch, Rhino parse — off the play path.
     * Measured cold on device: 7.1s for the first extraction, ~0.9s once warm.
     */
    fun warmExtractor() {
        runCatching { StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=dQw4w9WgXcQ") }
    }

    fun resolveYouTubeOnly(
        trackIdOrQuery: String,
        qualityTier: String = wifiQuality,
        networkLabel: String = "Wi-Fi",
        fallbackThumb: String? = null,
    ): Resolved {
        val ytId = if (trackIdOrQuery.matches(Regex("[A-Za-z0-9_-]{11}"))) {
            trackIdOrQuery
        } else {
            searchTracks(trackIdOrQuery).firstOrNull()?.id
                ?: throw IOException("Lagu tidak ditemukan di YouTube Music")
        }
        // InnerTubeX and the NewPipe failsafe run concurrently. Measured on device, InnerTubeX
        // answers in ~300ms once its config is warm; NewPipe is the safety net at ~1s.
        val start = SystemClock.elapsedRealtime()
        val fastFuture = racePool.submit<Resolved?> {
            InnerTubeX.resolve(ytId, networkLabel)
        }
        val npFuture = racePool.submit<Resolved> {
            newPipeResolve(ytId, qualityTier, networkLabel, fallbackThumb)
        }
        val fast = runCatching { fastFuture.get(900, TimeUnit.MILLISECONDS) }.getOrNull()
        if (fast != null) {
            npFuture.cancel(true)
            Log.d("SelaTiming", "resolveYouTubeOnly fast in ${SystemClock.elapsedRealtime() - start}ms")
            return fast
        }
        try {
            return npFuture.get()
        } catch (e: java.util.concurrent.ExecutionException) {
            throw (e.cause as? Exception) ?: IOException("Gagal memuat stream audio")
        } finally {
            Log.d("SelaTiming", "resolveYouTubeOnly newpipe in ${SystemClock.elapsedRealtime() - start}ms")
        }
    }

    private fun newPipeResolve(
        ytId: String,
        qualityTier: String,
        networkLabel: String,
        fallbackThumb: String?,
    ): Resolved {
        val npStart = SystemClock.elapsedRealtime()
        val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$ytId")
        Log.d("SelaTiming", "newpipe fallback in ${SystemClock.elapsedRealtime() - npStart}ms")
        val candidates = info.audioStreams.filter { it.isUrl && it.content.startsWith("https://") }
        val audio = selectAudioStream(candidates, qualityTier)
        val uri = audio?.content
            ?: info.hlsUrl.takeIf { it.startsWith("https://") }
            ?: info.dashMpdUrl.takeIf { it.startsWith("https://") }
            ?: throw IOException("Tidak ada stream audio yang didukung")
        val mime = when {
            audio != null -> audio.format?.mimeType
            uri == info.hlsUrl -> "application/x-mpegURL"
            else -> "application/dash+xml"
        }
        val codec = when {
            mime?.contains("opus", true) == true || mime?.contains("webm", true) == true -> "OPUS"
            mime?.contains("mp4", true) == true || mime?.contains("m4a", true) == true -> "AAC"
            else -> "STREAM"
        }
        val kbps = audio?.averageBitrate?.takeIf { it > 0 }
        val artworkUrl = info.thumbnails
            .filter { it.url.startsWith("https://") }
            .maxByOrNull { it.width * it.height }
            ?.url ?: fallbackThumb ?: "https://i.ytimg.com/vi/$ytId/hqdefault.jpg"
        return Resolved(
            uri = uri,
            mime = mime,
            artwork = artworkUrl,
            artworkData = null,
            related = info.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull(::trackFromItem),
            stats = AudioStreamStats(
                sourceName = "YouTube Music",
                sourceKind = "youtube",
                codec = codec,
                kbps = kbps,
                sampleRate = 48_000,
                bitDepth = 16,
                isLossless = false,
                qualityLabel = if (kbps != null) "$codec · $kbps kbps" else codec,
                networkLabel = networkLabel,
            ),
        )
    }
}
