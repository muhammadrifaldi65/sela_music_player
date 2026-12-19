package app.sela.android.playback

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogEvent
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.models.YouTubeLocale
import app.sela.android.model.AudioStreamStats
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * BitChord's stream extraction, through the same library it uses.
 *
 * The hand-rolled Innertube ladder that used to live in [Source] paid 1.2s to learn that every
 * client it tried either wants a sign-in, answers with SABR only, or hands back a cipher nobody
 * solved — then NewPipe's watch page on top. InnerTubeX carries a benchmarked client catalog and
 * its own cipher service, so one call answers with a playable URL in a few hundred milliseconds.
 *
 * No PoToken provider is installed: the clients that need one are simply skipped by the catalog.
 * Add a BotGuard minter here when the remaining clients matter.
 */
object InnerTubeX {

    private const val TAG = "InnerTubeX"
    private const val CONFIG_URL =
        "https://raw.githubusercontent.com/ZemerTeam/zemer-cipher/master/library/src/main/assets/player_configs.json"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val http by lazy {
        HttpClient(OkHttp) {
            engine { preconfigured = client }
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true })
            }
            install(HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 15_000
            }
            expectSuccess = false
        }
    }

    private val logger = object : InnerTubeLogger {
        override fun log(event: InnerTubeLogEvent) {
            if (event.message.isNotBlank()) Log.d(TAG, "${event.tag}: ${event.message}")
        }
    }

    private var prefs: SharedPreferences? = null

    private val repository = object : PlayerConfigRepository {
        override val enabled: Boolean get() = prefs != null
        override val sourceUrl: String get() = CONFIG_URL
        override val defaultSourceUrl: String get() = CONFIG_URL
        override var cachedJson: String
            get() = prefs?.getString("json", null).orEmpty()
            set(value) { prefs?.edit()?.putString("json", value)?.apply() }
        override var cachedAtMs: Long
            get() = prefs?.getLong("cached_at_ms", 0L) ?: 0L
            set(value) { prefs?.edit()?.putLong("cached_at_ms", value)?.apply() }
        override var cachedSourceUrl: String
            get() = prefs?.getString("source_url", null).orEmpty()
            set(value) { prefs?.edit()?.putString("source_url", value)?.apply() }
        override var cachedEtag: String
            get() = prefs?.getString("etag", null).orEmpty()
            set(value) { prefs?.edit()?.putString("etag", value)?.apply() }
    }

    private val tokenProvider = object : TokenProvider {
        override suspend fun getPoToken(videoId: String, visitorData: String, cookie: String?): PoTokenResult? = null
    }

    private val innerTube by lazy { InnerTube(http, logger = logger) }
    private val remoteStore by lazy { RemotePlayerConfigStore(http, repository, logger) }
    private val cipherService by lazy { YouTubeCipherService(http, remoteStore, logger) }
    private val extractor by lazy {
        InnerTubeExtractor(
            configParser = YtConfigParserImpl(http, innerTube, remoteStore, logger, cipherService),
            cipherService = cipherService,
            innerTube = innerTube,
            tokenProvider = tokenProvider,
            logger = logger,
        )
    }

    private var visitorData: String? = null
    private var warmed = false

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("sela_innertubex", Context.MODE_PRIVATE)
    }

    /** Pays the player-config fetch and the visitor identity before the first tap. */
    fun warm() {
        if (warmed) return
        warmed = true
        runCatching {
            runBlocking {
                innerTube.visitorData = visitorData ?: innerTube.fetchFreshVisitorData().also { visitorData = it }
                innerTube.locale = YouTubeLocale(gl = "US", hl = "en")
                extractor.prewarm()
            }
        }.onFailure { Log.d(TAG, "warm-up failed: ${it.message}") }
    }

    private const val MAX_PASSES = 3

    /**
     * A pass that ends in "no playable clients" names the clients it asked in
     * [StreamResolveException.diagnostics]; the next pass skips them, so one dead client no longer
     * decides the track. Measured on device: VISIONOS answers in ~200ms for most tracks and fails
     * outright on others, which used to end as a 2.9s failure with no second client ever asked.
     */
    private fun extractOnce(videoId: String, excluded: Set<String>) = runBlocking {
        val visitor = visitorData ?: innerTube.fetchFreshVisitorData().also { visitorData = it }
        innerTube.visitorData = visitor
        innerTube.locale = YouTubeLocale(gl = "US", hl = "en")
        extractor.extract(
            videoId = videoId,
            hints = ContentHints().withStreamCapabilities(
                allowHls = false,
                allowSabr = false,
                allowBoundedRange = true,
            ),
            excludedClients = excluded,
            audioQuality = AudioQuality.AUTO,
            clientPlaybackNonce = generateClientPlaybackNonce(),
        )
    }

    /** A playable stream for [videoId], or null when every client in the catalog refused it. */
    fun resolve(videoId: String, networkLabel: String): Source.Resolved? {
        val started = SystemClock.elapsedRealtime()
        val excluded = HashSet<String>()
        var stream: ExtractedStream? = null
        for (pass in 1..MAX_PASSES) {
            val outcome = runCatching { extractOnce(videoId, excluded) }
            stream = outcome.getOrNull()
            if (stream != null) break
            val failure = outcome.exceptionOrNull()
            val asked = ((failure as? StreamResolveException)?.diagnostics?.attempts)
                ?.mapNotNull { it.profileId?.takeIf(String::isNotBlank) }
                .orEmpty()
            Log.d(
                "SelaTiming",
                "innertubex pass $pass failed in ${SystemClock.elapsedRealtime() - started}ms: " +
                    "${failure?.message} clients=$asked",
            )
            if (asked.isEmpty() || !excluded.addAll(asked)) break
        }
        if (stream == null) {
            Log.d("SelaTiming", "innertubex failed after ${SystemClock.elapsedRealtime() - started}ms")
            return null
        }
        Log.d("SelaTiming", "innertubex ok in ${SystemClock.elapsedRealtime() - started}ms via ${stream.clientName}")
        Source.rememberHeaders(stream.audioUrl, stream.headers)
        val mime = stream.mimeType.orEmpty()
        val codec = when {
            mime.contains("opus", true) -> "OPUS"
            mime.contains("mp4", true) || mime.contains("m4a", true) -> "AAC"
            mime.contains("flac", true) -> "FLAC"
            else -> "STREAM"
        }
        val kbps = (stream.bitrate ?: 0).takeIf { it > 0 }?.div(1000)
        return Source.Resolved(
            uri = stream.audioUrl,
            mime = mime.ifBlank { null },
            artwork = null,
            artworkData = null,
            related = emptyList(),
            stats = AudioStreamStats(
                sourceName = "YouTube Music",
                sourceKind = "youtube",
                codec = codec,
                kbps = kbps,
                sampleRate = stream.sampleRate,
                bitDepth = 16,
                isLossless = codec == "FLAC",
                qualityLabel = if (kbps != null) "$codec · $kbps kbps" else codec,
                networkLabel = networkLabel,
            ),
        )
    }
}