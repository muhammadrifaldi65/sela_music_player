package app.sela.android.playback

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * BitChord-inspired persistent on-disk audio cache + single-thread lookahead pre-warmer.
 *
 * Keeps audio spans inside `noBackupFilesDir/sela_audio_cache` (up to 512 MB LRU) so the OS
 * never wipes warm tracks under storage pressure, and keys spans by canonical cacheKey (`k=...`)
 * rather than expiring googlevideo URLs. Cache hits read straight off flash storage in <5 ms.
 */
@UnstableApi
object SelaAudioCache {

    private const val TAG = "SelaAudioCache"
    private const val MAX_CACHE_BYTES = 512L * 1024L * 1024L
    const val PRELOAD_BYTES = 768L * 1024L
    const val UPGRADE_WARM_BYTES = 384L * 1024L

    data class StreamTarget(
        val url: String,
        val trackId: String,
        val title: String,
        val artist: String,
        val tier: String,
        val sourceKind: String,
        val codec: String,
        val isHiFiKey: Boolean,
        val headers: Map<String, String>,
        val registeredAtMs: Long = System.currentTimeMillis(),
    )

    private const val CACHE_SCHEMA_VERSION = 2

    @Volatile
    private var cache: SimpleCache? = null

    @Volatile
    private var upstreamFactory: DataSource.Factory? = null

    private val targets = ConcurrentHashMap<String, StreamTarget>()
    private val activePrefetch = ConcurrentHashMap<String, Future<*>>()
    private val prefetchExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SelaCachePrefetch").apply { isDaemon = true }
    }

    val keyFactory = CacheKeyFactory { dataSpec ->
        dataSpec.uri.getQueryParameter("k")
            ?: dataSpec.key
            ?: dataSpec.uri.toString()
    }

    @Synchronized
    fun ensureCache(context: Context): SimpleCache {
        cache?.let { return it }
        val dir = File(context.applicationContext.noBackupFilesDir, "sela_audio_cache")
        if (!dir.exists()) dir.mkdirs()
        val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES)
        val db = StandaloneDatabaseProvider(context.applicationContext)
        val created = SimpleCache(dir, evictor, db)
        // Wipe pre-v2 entries once: earlier builds keyed YouTube WebM/Opus and JioSaavn MP4/AAC
        // under the same `trackId|tier` key, causing MatroskaExtractor crashes & track restarts.
        val prefs = context.applicationContext.getSharedPreferences("sela_cache_meta", Context.MODE_PRIVATE)
        if (prefs.getInt("schema_version", 0) < CACHE_SCHEMA_VERSION) {
            runCatching {
                created.keys.toList().forEach { runCatching { created.removeResource(it) } }
            }
            prefs.edit().putInt("schema_version", CACHE_SCHEMA_VERSION).apply()
            Log.d(TAG, "Cleared legacy audio cache entries for schema v$CACHE_SCHEMA_VERSION")
        }
        return created.also { cache = it }
    }

    fun buildCacheKey(
        trackId: String,
        tier: String,
        isHiFi: Boolean,
        sourceKind: String = "youtube",
        codec: String = "opus",
    ): String {
        val normSrc = sourceKind.lowercase().replace(Regex("[^a-z0-9]+"), "").ifBlank { "src" }
        val normCodec = codec.lowercase().replace(Regex("[^a-z0-9]+"), "").ifBlank { "audio" }
        return if (isHiFi) "$trackId|$tier|$normSrc|$normCodec#hifi" else "$trackId|$tier|$normSrc|$normCodec"
    }

    fun buildSyntheticUri(cacheKey: String, trackId: String): Uri =
        Uri.Builder()
            .scheme("sela")
            .authority("stream")
            .appendQueryParameter("id", trackId)
            .appendQueryParameter("k", cacheKey)
            .build()

    fun registerTarget(cacheKey: String, target: StreamTarget) {
        targets[cacheKey] = target
    }

    fun isProgressiveCacheable(resolved: Source.Resolved): Boolean {
        val u = resolved.uri
        if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) {
            return false
        }
        val m = resolved.mime?.lowercase().orEmpty()
        if (m.contains("dash") || m.contains("mpegurl") || u.contains(".mpd", true) || u.contains(".m3u8", true)) {
            return false
        }
        return true
    }

    fun createPlaybackFactory(context: Context, httpUpstream: DataSource.Factory): DataSource.Factory {
        val simpleCache = ensureCache(context)
        val resolver = ResolvingDataSource.Resolver { dataSpec ->
            if (dataSpec.uri.scheme == "sela" && dataSpec.uri.authority == "stream") {
                val k = dataSpec.uri.getQueryParameter("k")
                    ?: throw IOException("Missing Sela stream key")
                val entry = targets[k]
                val freshUrl = if (entry != null && System.currentTimeMillis() - entry.registeredAtMs < 20 * 60_000L) {
                    entry.url
                } else {
                    resolveMissingUrl(k, entry)
                        ?: throw IOException("Stream target expired for $k")
                }
                val builder = dataSpec.buildUpon()
                    .setUri(Uri.parse(freshUrl))
                    .setKey(k)
                if (entry != null && entry.headers.isNotEmpty()) {
                    builder.setHttpRequestHeaders(entry.headers)
                }
                builder.build()
            } else {
                dataSpec
            }
        }
        val resolvingUpstream = ResolvingDataSource.Factory(
            DefaultDataSource.Factory(context.applicationContext, httpUpstream),
            resolver,
        )
        upstreamFactory = resolvingUpstream

        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setCacheKeyFactory(keyFactory)
            .setUpstreamDataSourceFactory(resolvingUpstream)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(simpleCache)
                    .setFragmentSize(2L * 1024L * 1024L),
            )
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    private fun resolveMissingUrl(cacheKey: String, old: StreamTarget?): String? {
        val trackId = old?.trackId ?: cacheKey.substringBefore('|')
        val tier = old?.tier ?: Source.wifiQuality
        val wantSource = old?.sourceKind ?: "youtube"
        if (trackId.isBlank()) return null
        return runCatching {
            val resolved = if (wantSource != "youtube" && !trackId.startsWith("saavn:") && !trackId.startsWith("addon:")) {
                Source.tryRustUpgradePublic(old?.title ?: "", old?.artist ?: "", null, tier, "Cache")
                    ?.takeIf { it.stats.sourceKind.equals(wantSource, ignoreCase = true) }
                    ?: return null
            } else {
                Source.resolveYouTubeOnly(trackId, tier, "Cache")
            }
            val updated = StreamTarget(
                url = resolved.uri,
                trackId = trackId,
                title = old?.title ?: "",
                artist = old?.artist ?: "",
                tier = tier,
                sourceKind = resolved.stats.sourceKind,
                codec = resolved.stats.codec,
                isHiFiKey = old?.isHiFiKey ?: resolved.stats.isLossless,
                headers = Source.mediaHeadersForUrl(resolved.uri),
            )
            targets[cacheKey] = updated
            resolved.uri
        }.getOrNull()
    }

    fun hasCachedBytes(context: Context, cacheKey: String, minBytes: Long = 64L * 1024L): Boolean {
        val c = runCatching { ensureCache(context) }.getOrNull() ?: return false
        return runCatching { c.getCachedBytes(cacheKey, 0L, minBytes) >= minBytes }.getOrDefault(false)
    }

    fun warmPrefixAsync(
        context: Context,
        cacheKey: String,
        trackId: String,
        bytesToWarm: Long = PRELOAD_BYTES,
    ) {
        if (hasCachedBytes(context, cacheKey, bytesToWarm / 2)) return
        if (activePrefetch[cacheKey]?.isDone == false) return
        val factory = upstreamFactory ?: return
        val c = runCatching { ensureCache(context) }.getOrNull() ?: return

        val future = prefetchExecutor.submit {
            try {
                val readOnlyCacheDs = CacheDataSource.Factory()
                    .setCache(c)
                    .setCacheKeyFactory(keyFactory)
                    .setUpstreamDataSourceFactory(factory)
                    .setCacheWriteDataSinkFactory(
                        CacheDataSink.Factory()
                            .setCache(c)
                            .setFragmentSize(2L * 1024L * 1024L),
                    )
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                    .createDataSource()

                val uri = buildSyntheticUri(cacheKey, trackId)
                val spec = DataSpec.Builder()
                    .setUri(uri)
                    .setKey(cacheKey)
                    .setPosition(0L)
                    .setLength(bytesToWarm)
                    .build()
                CacheWriter(readOnlyCacheDs, spec, null, null).cache()
            } catch (t: Throwable) {
                Log.d(TAG, "Warm prefix skipped for $cacheKey: ${t.message}")
            } finally {
                activePrefetch.remove(cacheKey)
            }
        }
        activePrefetch[cacheKey] = future
    }

    fun warmPrefixBlocking(
        context: Context,
        cacheKey: String,
        trackId: String,
        bytesToWarm: Long = UPGRADE_WARM_BYTES,
    ): Boolean {
        if (hasCachedBytes(context, cacheKey, bytesToWarm / 2)) return true
        val factory = upstreamFactory ?: return false
        val c = runCatching { ensureCache(context) }.getOrNull() ?: return false
        return runCatching {
            val ds = CacheDataSource.Factory()
                .setCache(c)
                .setCacheKeyFactory(keyFactory)
                .setUpstreamDataSourceFactory(factory)
                .setCacheWriteDataSinkFactory(
                    CacheDataSink.Factory()
                        .setCache(c)
                        .setFragmentSize(2L * 1024L * 1024L),
                )
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource()
            val spec = DataSpec.Builder()
                .setUri(buildSyntheticUri(cacheKey, trackId))
                .setKey(cacheKey)
                .setPosition(0L)
                .setLength(bytesToWarm)
                .build()
            CacheWriter(ds, spec, null, null).cache()
            true
        }.getOrElse { false }
    }

    fun discard(context: Context, cacheKey: String) {
        activePrefetch.remove(cacheKey)?.cancel(true)
        targets.remove(cacheKey)
        runCatching { ensureCache(context).removeResource(cacheKey) }
    }

    fun cancelAllPrefetches() {
        activePrefetch.values.forEach { it.cancel(true) }
        activePrefetch.clear()
    }
}
