package app.sela.android.model

import org.json.JSONArray
import org.json.JSONObject

object ArtworkRegistry {
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun remember(id: String, url: String?) {
        val clean = url?.trim()
        if (id.isNotBlank() && !clean.isNullOrBlank() && (clean.startsWith("https://") || clean.startsWith("http://"))) {
            map[id] = clean
        }
    }
    fun lookup(id: String): String? = map[id]
}

private val YT_THUMB_NAME = Regex("/(default|mqdefault|hqdefault|sddefault|hq720|maxresdefault)\\.([a-zA-Z0-9]+)")
private val YT_LARGE_RENDITIONS = setOf("sddefault", "hq720", "maxresdefault")

/** Uses YouTube's large cover where it exists; the renderer falls back on 404. */
fun upgradeYouTubeThumbnail(url: String, px: Int): String {
    val match = YT_THUMB_NAME.find(url) ?: return url
    val current = match.groupValues[1]
    val target = when {
        px >= 480 -> "maxresdefault"
        px >= 240 -> "sddefault"
        current in YT_LARGE_RENDITIONS -> "hqdefault"
        else -> return url
    }
    if (target == current) return url
    return (url.substring(0, match.range.first) + "/$target.${match.groupValues[2]}" +
        url.substring(match.range.last + 1)).substringBefore('?')
}

fun youTubeThumbnailFallback(url: String): String? {
    val match = YT_THUMB_NAME.find(url) ?: return null
    if (match.groupValues[1] !in YT_LARGE_RENDITIONS) return null
    return (url.substring(0, match.range.first) + "/hqdefault.${match.groupValues[2]}" +
        url.substring(match.range.last + 1)).substringBefore('?')
}

data class Track(
    val id: String,
    val title: String,
    val channel: String? = null,
    val thumbnailUrl: String? = null,
) {
    val isLocal: Boolean get() = id.startsWith("local:") || id.startsWith("content:")
    val isExternal: Boolean get() = id.startsWith("saavn:") || id.startsWith("addon:")
    val artworkUrl: String
        get() {
            if (isLocal) return ""
            thumbnailUrl?.takeIf { it.startsWith("http") }?.let {
                ArtworkRegistry.remember(id, it)
                return upgradeYouTubeThumbnail(it, 1280)
            }
            ArtworkRegistry.lookup(id)?.let { return upgradeYouTubeThumbnail(it, 1280) }
            return if (id.length == 11) "https://i.ytimg.com/vi/$id/maxresdefault.jpg" else ""
        }
    val thumbUrl: String
        get() {
            if (isLocal) return ""
            thumbnailUrl?.takeIf { it.startsWith("http") }?.let {
                ArtworkRegistry.remember(id, it)
                return upgradeYouTubeThumbnail(it, 240)
            }
            ArtworkRegistry.lookup(id)?.let { return upgradeYouTubeThumbnail(it, 240) }
            return if (id.length == 11) "https://i.ytimg.com/vi/$id/mqdefault.jpg" else ""
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        if (channel != null) put("channel", channel) else put("channel", JSONObject.NULL)
        if (thumbnailUrl != null) put("thumbnail", thumbnailUrl)
    }

    companion object {
        fun fromJson(o: JSONObject): Track {
            val id = o.optString("id")
            val thumb = o.optString("thumbnail").takeIf { it.startsWith("http") }
            if (thumb != null) ArtworkRegistry.remember(id, thumb)
            return Track(
                id = id,
                title = o.optString("title", "Tanpa judul"),
                channel = o.optString("channel").takeIf { it.isNotBlank() && it != "null" },
                thumbnailUrl = thumb,
            )
        }
    }
}

data class QueueEntry(
    val entryId: Long,
    val track: Track,
) {
    companion object {
        fun fromJson(o: JSONObject): QueueEntry = QueueEntry(
            entryId = o.optLong("entry_id", o.optLong("entryId")),
            track = Track.fromJson(o.optJSONObject("track") ?: JSONObject()),
        )
    }
}

data class PlaylistSummary(
    val id: Long,
    val name: String,
    val coverVideoId: String?,
    val trackCount: Int,
) {
    val coverUrl: String?
        get() = coverVideoId?.takeIf { it.length == 11 }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

    companion object {
        fun fromJson(o: JSONObject): PlaylistSummary = PlaylistSummary(
            id = o.optLong("id"),
            name = o.optString("name"),
            coverVideoId = o.optString("cover_video_id").takeIf { it.isNotBlank() && it != "null" },
            trackCount = o.optInt("track_count", 0),
        )
    }
}

data class HomeShelf(
    val id: String,
    val title: String,
    val items: List<Track>,
    val error: String? = null,
) {
    companion object {
        fun fromJson(o: JSONObject): HomeShelf = HomeShelf(
            id = o.optString("id"),
            title = o.optString("title"),
            items = o.optJSONArray("items").toTrackList(),
            error = o.optString("error").takeIf { it.isNotBlank() && it != "null" },
        )
    }
}

data class RegionOption(
    val code: String,
    val label: String,
    val labelEn: String,
)

data class VibeChip(
    val id: String,
    val label: String,
    val share: Int,
)

data class DiscoveryProfile(
    val region: String = "ID",
    val regionLabel: String = "Indonesia",
    val regions: List<RegionOption> = emptyList(),
    val personalized: Boolean = false,
    val likedCount: Int = 0,
    val topVibes: List<VibeChip> = emptyList(),
    val feedback: Map<String, Int> = emptyMap(),
) {
    companion object {
        fun fromJson(o: JSONObject): DiscoveryProfile {
            val regArr = o.optJSONArray("regions") ?: JSONArray()
            val regions = (0 until regArr.length()).mapNotNull { i ->
                val r = regArr.optJSONObject(i) ?: return@mapNotNull null
                RegionOption(
                    code = r.optString("code"),
                    label = r.optString("label"),
                    labelEn = r.optString("label_en", r.optString("label")),
                )
            }
            val vibeArr = o.optJSONArray("topVibes") ?: JSONArray()
            val vibes = (0 until vibeArr.length()).mapNotNull { i ->
                val v = vibeArr.optJSONObject(i) ?: return@mapNotNull null
                VibeChip(v.optString("id"), v.optString("label"), v.optInt("share"))
            }
            val fbObj = o.optJSONObject("feedback") ?: JSONObject()
            val fbMap = buildMap<String, Int> {
                val keys = fbObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    put(k, fbObj.optInt(k, 0))
                }
            }
            return DiscoveryProfile(
                region = o.optString("region", "ID"),
                regionLabel = o.optString("regionLabel", "Indonesia"),
                regions = regions,
                personalized = o.optBoolean("personalized", false),
                likedCount = o.optInt("likedCount", 0),
                topVibes = vibes,
                feedback = fbMap,
            )
        }
    }
}

data class DiscoveryFeedResult(
    val items: List<Track> = emptyList(),
    val coreLabel: String = "",
    val exploreLabel: String = "",
    val ytmAccount: String? = null,
    val profile: DiscoveryProfile = DiscoveryProfile(),
) {
    companion object {
        fun fromJson(o: JSONObject): DiscoveryFeedResult = DiscoveryFeedResult(
            items = o.optJSONArray("items").toTrackList(),
            coreLabel = o.optString("coreLabel", ""),
            exploreLabel = o.optString("exploreLabel", ""),
            ytmAccount = o.optString("ytmAccount").takeIf { it.isNotBlank() && it != "null" },
            profile = o.optJSONObject("profile")?.let { DiscoveryProfile.fromJson(it) } ?: DiscoveryProfile(),
        )
    }
}

data class YtmStatus(
    val connected: Boolean = false,
    val name: String? = null,
    val handle: String? = null,
    val avatar: String? = null,
    val syncedAt: Long? = null,
) {
    companion object {
        fun fromJson(o: JSONObject): YtmStatus = YtmStatus(
            connected = o.optBoolean("connected", false),
            name = o.optString("name").takeIf { it.isNotBlank() && it != "null" },
            handle = o.optString("handle").takeIf { it.isNotBlank() && it != "null" },
            avatar = o.optString("avatar").takeIf { it.isNotBlank() && it != "null" },
            syncedAt = if (o.isNull("syncedAt")) null else o.optLong("syncedAt"),
        )
    }
}

data class AppearanceSettings(
    val accent: String = "#a8c9f5",
    val background: String = "#121316",
    val blur: Double = 24.0,
    val opacity: Double = 0.9,
    val radius: Double = 12.0,
    val glow: Double = 14.0,
    val textSize: Double = 16.0,
    val animations: Boolean = true,
    val ambientGlow: Boolean = false,
    val adaptiveAccent: Boolean = false,
    val liteGlass: Boolean = false,
    val themePreset: String = "obsidian",
    val layoutStyle: String = "classic",
    val cardStyle: String = "soft",
    val scrubberStyle: String = "minimal",
    val fontPreset: String = "modern",
    val coverStyle: String = "rounded",
    val studioGrain: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("accent", accent)
        put("background", background)
        put("blur", blur)
        put("opacity", opacity)
        put("radius", radius)
        put("glow", glow)
        put("textSize", textSize)
        put("animations", animations)
        put("ambientGlow", ambientGlow)
        put("adaptiveAccent", adaptiveAccent)
        put("liteGlass", liteGlass)
        put("themePreset", themePreset)
        put("layoutStyle", layoutStyle)
        put("cardStyle", cardStyle)
        put("scrubberStyle", scrubberStyle)
        put("fontPreset", fontPreset)
        put("coverStyle", coverStyle)
        put("studioGrain", studioGrain)
    }

    companion object {
        fun fromJson(o: JSONObject): AppearanceSettings = AppearanceSettings(
            accent = o.optString("accent", "#a8c9f5"),
            background = o.optString("background", "#121316"),
            blur = o.optDouble("blur", 24.0),
            opacity = o.optDouble("opacity", 0.9),
            radius = o.optDouble("radius", 12.0),
            glow = o.optDouble("glow", 14.0),
            textSize = o.optDouble("textSize", 16.0),
            animations = o.optBoolean("animations", true),
            ambientGlow = o.optBoolean("ambientGlow", false),
            adaptiveAccent = o.optBoolean("adaptiveAccent", false),
            liteGlass = o.optBoolean("liteGlass", false),
            themePreset = o.optString("themePreset", "obsidian"),
            layoutStyle = o.optString("layoutStyle", "classic"),
            cardStyle = o.optString("cardStyle", "soft"),
            scrubberStyle = o.optString("scrubberStyle", "minimal"),
            fontPreset = o.optString("fontPreset", "modern"),
            coverStyle = o.optString("coverStyle", "rounded"),
            studioGrain = o.optBoolean("studioGrain", false),
        )
    }
}

data class AppSettings(
    val language: String = "system",
    val startup: Boolean = false,
    val notifications: Boolean = false,
    val closeToTray: Boolean = true,
    val recordHistory: Boolean = true,
    val initialMode: String = "audio",
    val initialVolume: Double = 80.0,
    val preventSleep: Boolean = true,
    val autoPauseOtherApps: Boolean = false,
    val dynamicIsland: Boolean = true,
    val wifiQuality: String = "lossless",
    val mobileQuality: String = "high",
    val crossfadeSec: Int = 0,
    val automix: Boolean = false,
    val playbackSpeed: Double = 1.0,
    val skipSilence: Boolean = false,
    val normalizeLoudness: Boolean = false,
    val animatedCanvas: Boolean = true,
    val eqEnabled: Boolean = false,
    val eqPreset: String = "flat",
    val eqBands: List<Double> = listOf(0.0, 0.0, 0.0, 0.0, 0.0),
    val bassBoost: Int = 0,
    val appearance: AppearanceSettings = AppearanceSettings(),
    val hotkeysJson: JSONObject = JSONObject().apply {
        put("enabled", false)
        put("playPause", "Ctrl+Alt+Space")
        put("next", "Ctrl+Alt+ArrowRight")
        put("previous", "Ctrl+Alt+ArrowLeft")
        put("volumeUp", "Ctrl+Alt+ArrowUp")
        put("volumeDown", "Ctrl+Alt+ArrowDown")
    },
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("language", language)
        put("startup", startup)
        put("notifications", notifications)
        put("closeToTray", closeToTray)
        put("recordHistory", recordHistory)
        put("initialMode", initialMode)
        put("initialVolume", initialVolume)
        put("preventSleep", preventSleep)
        put("autoPauseOtherApps", autoPauseOtherApps)
        put("dynamicIsland", dynamicIsland)
        put("wifiQuality", wifiQuality)
        put("mobileQuality", mobileQuality)
        put("crossfadeSec", crossfadeSec)
        put("automix", automix)
        put("playbackSpeed", playbackSpeed)
        put("skipSilence", skipSilence)
        put("normalizeLoudness", normalizeLoudness)
        put("animatedCanvas", animatedCanvas)
        put("eqEnabled", eqEnabled)
        put("eqPreset", eqPreset)
        put("eqBands", JSONArray().apply { eqBands.forEach { put(it) } })
        put("bassBoost", bassBoost)
        put("appearance", appearance.toJson())
        put("hotkeys", hotkeysJson)
    }

    companion object {
        fun fromJson(o: JSONObject): AppSettings {
            val bandsArr = o.optJSONArray("eqBands")
            val bands = if (bandsArr != null && bandsArr.length() >= 5) {
                (0 until 5).map { bandsArr.optDouble(it, 0.0).coerceIn(-12.0, 12.0) }
            } else {
                listOf(0.0, 0.0, 0.0, 0.0, 0.0)
            }
            return AppSettings(
                language = o.optString("language", "system"),
                startup = o.optBoolean("startup", false),
                notifications = o.optBoolean("notifications", false),
                closeToTray = o.optBoolean("closeToTray", true),
                recordHistory = o.optBoolean("recordHistory", true),
                initialMode = o.optString("initialMode", "audio"),
                initialVolume = o.optDouble("initialVolume", 80.0),
                preventSleep = o.optBoolean("preventSleep", true),
                autoPauseOtherApps = o.optBoolean("autoPauseOtherApps", false),
                dynamicIsland = o.optBoolean("dynamicIsland", true),
                wifiQuality = o.optString("wifiQuality", "lossless"),
                mobileQuality = o.optString("mobileQuality", "high"),
                crossfadeSec = o.optInt("crossfadeSec", 0).coerceIn(0, 12),
                automix = o.optBoolean("automix", false),
                playbackSpeed = o.optDouble("playbackSpeed", 1.0).coerceIn(0.5, 2.0),
                skipSilence = o.optBoolean("skipSilence", false),
                normalizeLoudness = o.optBoolean("normalizeLoudness", false),
                animatedCanvas = o.optBoolean("animatedCanvas", true),
                eqEnabled = o.optBoolean("eqEnabled", false),
                eqPreset = o.optString("eqPreset", "flat"),
                eqBands = bands,
                bassBoost = o.optInt("bassBoost", 0).coerceIn(0, 100),
                appearance = o.optJSONObject("appearance")?.let { AppearanceSettings.fromJson(it) }
                    ?: AppearanceSettings(),
                hotkeysJson = o.optJSONObject("hotkeys") ?: JSONObject().apply {
                    put("enabled", false)
                    put("playPause", "Ctrl+Alt+Space")
                    put("next", "Ctrl+Alt+ArrowRight")
                    put("previous", "Ctrl+Alt+ArrowLeft")
                    put("volumeUp", "Ctrl+Alt+ArrowUp")
                    put("volumeDown", "Ctrl+Alt+ArrowDown")
                },
            )
        }
    }
}

data class LyricWord(
    val text: String,
    val time: Double,
    val end: Double,
)

data class LyricLine(
    val time: Double?,
    val end: Double?,
    val text: String,
    val words: List<LyricWord> = emptyList(),
)

data class LyricProviderStatus(
    val id: String,
    val label: String,
    val state: String,
    val synced: Boolean,
)

data class LyricState(
    val status: String = "idle",
    val synced: Boolean = false,
    val wordSynced: Boolean = false,
    val provider: String? = null,
    val providerLabel: String? = null,
    val lines: List<LyricLine> = emptyList(),
    val providers: List<LyricProviderStatus> = emptyList(),
    val error: String? = null,
) {
    companion object {
        private val LRC_TAG = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")

        private fun parseLrc(raw: String): List<LyricLine> {
            val out = mutableListOf<LyricLine>()
            raw.lines().forEach { line ->
                val matches = LRC_TAG.findAll(line).toList()
                if (matches.isEmpty()) return@forEach
                val text = LRC_TAG.replace(line, "").trim()
                if (text.isEmpty()) return@forEach
                matches.forEach { m ->
                    val min = m.groupValues[1].toIntOrNull() ?: 0
                    val sec = m.groupValues[2].toIntOrNull() ?: 0
                    val fracStr = m.groupValues[3]
                    val frac = when (fracStr.length) {
                        1 -> (fracStr.toIntOrNull() ?: 0) / 10.0
                        2 -> (fracStr.toIntOrNull() ?: 0) / 100.0
                        3 -> (fracStr.toIntOrNull() ?: 0) / 1000.0
                        else -> 0.0
                    }
                    out.add(LyricLine(time = min * 60.0 + sec + frac, end = null, text = text))
                }
            }
            out.sortBy { it.time ?: Double.MAX_VALUE }
            return out
        }

        fun fromJson(o: JSONObject): LyricState {
            val provArr = o.optJSONArray("providers") ?: JSONArray()
            val providers = (0 until provArr.length()).mapNotNull { i ->
                val p = provArr.optJSONObject(i) ?: return@mapNotNull null
                LyricProviderStatus(
                    id = p.optString("id"),
                    label = p.optString("name", p.optString("label", p.optString("id"))),
                    state = p.optString("status", p.optString("state", "idle")),
                    synced = p.optBoolean("synced", false),
                )
            }

            val res = o.optJSONObject("result")
            var lines = emptyList<LyricLine>()
            var synced = false
            var wordSynced = false

            if (res != null) {
                val wordArr = res.optJSONArray("wordLines")
                if (wordArr != null && wordArr.length() > 0) {
                    val parsedWords = (0 until wordArr.length()).mapNotNull { i ->
                        val l = wordArr.optJSONObject(i) ?: return@mapNotNull null
                        val wArr = l.optJSONArray("words") ?: JSONArray()
                        val words = (0 until wArr.length()).mapNotNull { j ->
                            val w = wArr.optJSONObject(j) ?: return@mapNotNull null
                            val start = w.optDouble("start", w.optDouble("time", 0.0))
                            LyricWord(
                                text = w.optString("text"),
                                time = start,
                                end = w.optDouble("end", start + 0.35),
                            )
                        }
                        LyricLine(
                            time = if (l.isNull("time")) null else l.optDouble("time"),
                            end = if (l.isNull("end")) null else l.optDouble("end"),
                            text = l.optString("text"),
                            words = words,
                        )
                    }
                    if (parsedWords.isNotEmpty()) {
                        lines = parsedWords
                        synced = true
                        wordSynced = true
                    }
                }
                if (lines.isEmpty()) {
                    val syncedRaw = res.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
                    if (!syncedRaw.isNullOrBlank()) {
                        val parsedLrc = parseLrc(syncedRaw)
                        if (parsedLrc.isNotEmpty()) {
                            lines = parsedLrc
                            synced = true
                        }
                    }
                }
                if (lines.isEmpty()) {
                    val plainRaw = res.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
                    if (!plainRaw.isNullOrBlank()) {
                        lines = plainRaw.lines()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .map { LyricLine(time = null, end = null, text = it) }
                    }
                }
            }

            val resolvedProv = o.optString("resolvedProvider").takeIf { it.isNotBlank() && it != "null" }
                ?: res?.optString("provider")?.takeIf { it.isNotBlank() && it != "null" }
            val resolvedLabel = providers.firstOrNull { it.id == resolvedProv }?.label ?: resolvedProv

            return LyricState(
                status = o.optString("status", "idle"),
                synced = synced,
                wordSynced = wordSynced,
                provider = resolvedProv,
                providerLabel = resolvedLabel,
                lines = lines,
                providers = providers,
                error = o.optString("error").takeIf { it.isNotBlank() && it != "null" },
            )
        }
    }
}

data class CommentAuthor(
    val name: String,
    val channelId: String?,
    val avatar: String?,
    val verified: Boolean,
    val isCreator: Boolean,
    val isArtist: Boolean = false,
)

data class CommentItem(
    val id: String,
    val text: String,
    val author: CommentAuthor,
    val published: String?,
    val likeCount: String?,
    val replyCount: String?,
    val pinned: Boolean,
    val hearted: Boolean,
    val replyParams: String?,
) {
    companion object {
        fun fromJson(o: JSONObject): CommentItem {
            val a = o.optJSONObject("author") ?: JSONObject()
            return CommentItem(
                id = o.optString("id"),
                text = o.optString("text"),
                author = CommentAuthor(
                    name = a.optString("name", "User"),
                    channelId = a.optString("channelId").takeIf { it.isNotBlank() && it != "null" },
                    avatar = a.optString("avatar").takeIf { it.isNotBlank() && it != "null" },
                    verified = a.optBoolean("verified", false),
                    isCreator = a.optBoolean("isCreator", false),
                    isArtist = a.optBoolean("isArtist", false),
                ),
                published = o.optString("published").takeIf { it.isNotBlank() && it != "null" },
                likeCount = o.optString("likeCount").takeIf { it.isNotBlank() && it != "null" },
                replyCount = o.optString("replyCount").takeIf { it.isNotBlank() && it != "null" },
                pinned = o.optBoolean("pinned", false),
                hearted = o.optBoolean("hearted", false),
                replyParams = o.optString("replyParams").takeIf { it.isNotBlank() && it != "null" },
            )
        }
    }
}

data class CommentThread(
    val comment: CommentItem,
    val repliesToken: String?,
    val repliesLabel: String?,
    val replies: List<CommentItem> = emptyList(),
    val repliesLoading: Boolean = false,
)

data class CommentRepliesPage(
    val replies: List<CommentItem> = emptyList(),
    val continuation: String? = null,
) {
    companion object {
        fun fromJson(o: JSONObject): CommentRepliesPage {
            val arr = o.optJSONArray("replies") ?: JSONArray()
            val list = (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { CommentItem.fromJson(it) }
            }
            return CommentRepliesPage(
                replies = list,
                continuation = o.optString("continuation").takeIf { it.isNotBlank() && it != "null" },
            )
        }
    }
}

data class CommentSort(
    val label: String,
    val token: String,
    val selected: Boolean,
)

data class CommentsPage(
    val countText: String? = null,
    val sorts: List<CommentSort> = emptyList(),
    val threads: List<CommentThread> = emptyList(),
    val continuation: String? = null,
    val state: String = "idle",
    val endpoint: String = "web",
    val createParams: String? = null,
    val signedIn: Boolean = false,
) {
    companion object {
        fun fromJson(o: JSONObject): CommentsPage {
            val sArr = o.optJSONArray("sorts") ?: JSONArray()
            val sorts = (0 until sArr.length()).mapNotNull { i ->
                val s = sArr.optJSONObject(i) ?: return@mapNotNull null
                CommentSort(s.optString("label"), s.optString("token"), s.optBoolean("selected"))
            }
            val tArr = o.optJSONArray("threads") ?: JSONArray()
            val threads = (0 until tArr.length()).mapNotNull { i ->
                val th = tArr.optJSONObject(i) ?: return@mapNotNull null
                val c = th.optJSONObject("comment") ?: return@mapNotNull null
                val rArr = th.optJSONArray("replies") ?: JSONArray()
                val initialReplies = (0 until rArr.length()).mapNotNull { j ->
                    rArr.optJSONObject(j)?.let { CommentItem.fromJson(it) }
                }
                CommentThread(
                    comment = CommentItem.fromJson(c),
                    repliesToken = th.optString("repliesToken").takeIf { it.isNotBlank() && it != "null" },
                    repliesLabel = th.optString("repliesLabel").takeIf { it.isNotBlank() && it != "null" },
                    replies = initialReplies,
                )
            }
            return CommentsPage(
                countText = o.optString("countText").takeIf { it.isNotBlank() && it != "null" },
                sorts = sorts,
                threads = threads,
                continuation = o.optString("continuation").takeIf { it.isNotBlank() && it != "null" },
                state = o.optString("state", "ok"),
                endpoint = o.optString("endpoint", "web"),
                createParams = o.optString("createParams").takeIf { it.isNotBlank() && it != "null" },
                signedIn = o.optBoolean("signedIn", false),
            )
        }
    }
}

data class ChannelRelease(
    val browseId: String,
    val title: String,
    val subtitle: String?,
    val thumbnail: String?,
    val kind: String,
)

data class ChannelVideo(
    val id: String,
    val title: String,
    val channel: String?,
    val subtitle: String?,
    val thumbnail: String,
)

data class RelatedArtist(
    val channelId: String,
    val name: String,
    val subtitle: String?,
    val thumbnail: String?,
)

data class ChannelProfile(
    val name: String,
    val channelId: String?,
    val channelUrl: String?,
    val avatar: String?,
    val banner: String?,
    val subscriberCount: String?,
    val monthlyAudience: String?,
    val description: String?,
    val subscribed: Boolean,
    val canSubscribe: Boolean,
    val tracks: List<Track>,
    val albums: List<ChannelRelease>,
    val singles: List<ChannelRelease>,
    val videos: List<ChannelVideo>,
    val relatedArtists: List<RelatedArtist>,
) {
    companion object {
        private fun parseReleases(arr: JSONArray?): List<ChannelRelease> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ChannelRelease(
                    browseId = o.optString("browseId"),
                    title = o.optString("title"),
                    subtitle = o.optString("subtitle").takeIf { it.isNotBlank() && it != "null" },
                    thumbnail = o.optString("thumbnail").takeIf { it.isNotBlank() && it != "null" },
                    kind = o.optString("kind", "album"),
                )
            }
        }

        fun fromJson(o: JSONObject): ChannelProfile {
            val vArr = o.optJSONArray("videos") ?: JSONArray()
            val videos = (0 until vArr.length()).mapNotNull { i ->
                val v = vArr.optJSONObject(i) ?: return@mapNotNull null
                ChannelVideo(
                    id = v.optString("id"),
                    title = v.optString("title"),
                    channel = v.optString("channel").takeIf { it.isNotBlank() && it != "null" },
                    subtitle = v.optString("subtitle").takeIf { it.isNotBlank() && it != "null" },
                    thumbnail = v.optString("thumbnail"),
                )
            }
            val rArr = o.optJSONArray("relatedArtists") ?: JSONArray()
            val related = (0 until rArr.length()).mapNotNull { i ->
                val r = rArr.optJSONObject(i) ?: return@mapNotNull null
                RelatedArtist(
                    channelId = r.optString("channelId"),
                    name = r.optString("name"),
                    subtitle = r.optString("subtitle").takeIf { it.isNotBlank() && it != "null" },
                    thumbnail = r.optString("avatar").takeIf { it.isNotBlank() && it != "null" }
                        ?: r.optString("thumbnail").takeIf { it.isNotBlank() && it != "null" },
                )
            }
            return ChannelProfile(
                name = o.optString("name"),
                channelId = o.optString("channelId").takeIf { it.isNotBlank() && it != "null" },
                channelUrl = o.optString("channelUrl").takeIf { it.isNotBlank() && it != "null" },
                avatar = o.optString("avatarUrl").takeIf { it.isNotBlank() && it != "null" }
                    ?: o.optString("avatar").takeIf { it.isNotBlank() && it != "null" },
                banner = o.optString("bannerUrl").takeIf { it.isNotBlank() && it != "null" }
                    ?: o.optString("banner").takeIf { it.isNotBlank() && it != "null" },
                subscriberCount = o.optString("subscriberText").takeIf { it.isNotBlank() && it != "null" }
                    ?: o.optString("subscriberCount").takeIf { it.isNotBlank() && it != "null" },
                monthlyAudience = o.optString("monthlyListeners").takeIf { it.isNotBlank() && it != "null" }
                    ?: o.optString("monthlyAudience").takeIf { it.isNotBlank() && it != "null" },
                description = o.optString("description").takeIf { it.isNotBlank() && it != "null" },
                subscribed = o.optBoolean("subscribed", false),
                canSubscribe = o.optBoolean("signedIn", o.optBoolean("canSubscribe", false)),
                tracks = o.optJSONArray("tracks").toTrackList(),
                albums = parseReleases(o.optJSONArray("albums")),
                singles = parseReleases(o.optJSONArray("singles")),
                videos = videos,
                relatedArtists = related,
            )
        }
    }
}

data class ChannelCollection(
    val browseId: String,
    val title: String,
    val subtitle: String?,
    val thumbnail: String?,
    val tracks: List<Track>,
) {
    companion object {
        fun fromJson(o: JSONObject): ChannelCollection = ChannelCollection(
            browseId = o.optString("browseId"),
            title = o.optString("title"),
            subtitle = o.optString("subtitle").takeIf { it.isNotBlank() && it != "null" },
            thumbnail = o.optString("thumbnail").takeIf { it.isNotBlank() && it != "null" },
            tracks = o.optJSONArray("tracks").toTrackList(),
        )
    }
}

data class CommunityPlaylist(
    val id: String,
    val title: String,
    val author: String?,
    val thumbnail: String?,
    val count: String?,
)

data class ListenEntry(
    val id: Long,
    val videoId: String,
    val title: String,
    val artist: String?,
    val playedAt: Long,
)

data class SmartMix(
    val id: String,
    val title: String,
    val subtitle: String,
    val tracks: List<Track>,
)

data class OfflineTrack(
    val id: String,
    val title: String,
    val channel: String?,
    val sizeBytes: Long,
    val savedAt: Long,
)

data class UpdateCheckResult(
    val currentVersion: String,
    val latestVersion: String,
    val updateAvailable: Boolean,
    val releaseName: String,
    val releaseUrl: String,
    val downloadUrl: String?,
    val assetSizeBytes: Long?,
    val notes: String?,
) {
    companion object {
        fun fromJson(o: JSONObject): UpdateCheckResult = UpdateCheckResult(
            currentVersion = o.optString("currentVersion"),
            latestVersion = o.optString("latestVersion"),
            updateAvailable = o.optBoolean("updateAvailable", false),
            releaseName = o.optString("releaseName"),
            releaseUrl = o.optString("releaseUrl"),
            downloadUrl = o.optString("downloadUrl").takeIf { it.isNotBlank() && it != "null" },
            assetSizeBytes = if (o.isNull("assetSizeBytes")) null else o.optLong("assetSizeBytes"),
            notes = o.optString("notes").takeIf { it.isNotBlank() && it != "null" },
        )
    }
}

data class AudioSourceConfig(
    val id: String,
    val kind: String,
    val label: String,
    val baseUrl: String,
    val enabled: Boolean,
    val pickedQuality: String? = null,
    val priority: Int = 50,
) {
    companion object {
        fun fromJson(o: JSONObject): AudioSourceConfig = AudioSourceConfig(
            id = o.optString("id"),
            kind = o.optString("kind", "addon"),
            label = o.optString("label"),
            baseUrl = o.optString("baseUrl"),
            enabled = o.optBoolean("enabled", true),
            pickedQuality = o.optString("pickedQuality").takeIf { it.isNotBlank() && it != "null" },
            priority = o.optInt("priority", 50),
        )
    }
}

data class SourceHealthResult(
    val ok: Boolean,
    val name: String,
    val message: String,
    val qualities: List<String> = emptyList(),
) {
    companion object {
        fun fromJson(o: JSONObject): SourceHealthResult {
            val qArr = o.optJSONArray("qualities") ?: JSONArray()
            val qs = (0 until qArr.length()).mapNotNull { qArr.optString(it).takeIf { s -> s.isNotBlank() } }
            return SourceHealthResult(
                ok = o.optBoolean("ok", false),
                name = o.optString("name"),
                message = o.optString("message"),
                qualities = qs,
            )
        }
    }
}

data class AudioStreamStats(
    val sourceName: String = "YouTube Music",
    val sourceKind: String = "youtube",
    val codec: String = "OPUS",
    val kbps: Int? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val isLossless: Boolean = false,
    val qualityLabel: String = "OPUS",
    val networkLabel: String = "Wi-Fi",
) {
    val shortBadge: String
        get() = when {
            isLossless && (bitDepth ?: 16) >= 24 -> "HI-RES LOSSLESS"
            isLossless -> "LOSSLESS · $codec"
            (kbps ?: 0) >= 256 -> "HI-FI · ${kbps}k $codec"
            kbps != null -> "$codec · ${kbps}k"
            else -> codec
        }
}

data class CanvasInfo(
    val videoUrl: String,
    val tallVideoUrl: String? = null,
    val artworkUrl: String? = null,
    val source: String = "Apple Music",
) {
    companion object {
        fun fromJson(o: JSONObject): CanvasInfo? {
            val v = o.optString("videoUrl").takeIf { it.startsWith("http") } ?: return null
            return CanvasInfo(
                videoUrl = v,
                tallVideoUrl = o.optString("tallVideoUrl").takeIf { it.startsWith("http") },
                artworkUrl = o.optString("artworkUrl").takeIf { it.startsWith("http") },
                source = o.optString("source", "Apple Music"),
            )
        }
    }
}

data class PlaybackUiState(
    val track: Track? = null,
    val entryId: Long? = null,
    val paused: Boolean = true,
    val loading: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val repeat: String = "off",
    val autoplay: Boolean = true,
    val error: String? = null,
    val streamStats: AudioStreamStats? = null,
) {
    val isPlaying: Boolean get() = track != null && !paused && !loading
}

fun JSONArray?.toTrackList(): List<Track> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { i ->
        optJSONObject(i)?.let { Track.fromJson(it) }?.takeIf { it.id.isNotBlank() }
    }
}

data class TranslatedLyricLine(
    val original: String,
    val translated: String,
    val romanized: String?,
) {
    companion object {
        fun fromJson(o: JSONObject): TranslatedLyricLine = TranslatedLyricLine(
            original = o.optString("original"),
            translated = o.optString("translated"),
            romanized = o.optString("romanized").takeIf { it.isNotBlank() && it != "null" },
        )
    }
}

data class TopTrackStat(
    val videoId: String,
    val title: String,
    val artist: String?,
    val plays: Int,
) {
    fun toTrack(): Track = Track(id = videoId, title = title, channel = artist)
}

data class TopArtistStat(
    val artist: String,
    val plays: Int,
    val coverVideoId: String,
) {
    val coverUrl: String get() = if (coverVideoId.length == 11) "https://i.ytimg.com/vi/$coverVideoId/hqdefault.jpg" else ""
}

data class ReplayStats(
    val range: String = "month",
    val totalPlays: Int = 0,
    val uniqueTracks: Int = 0,
    val uniqueArtists: Int = 0,
    val estimatedMinutes: Int = 0,
    val peakHour: Int? = null,
    val topTracks: List<TopTrackStat> = emptyList(),
    val topArtists: List<TopArtistStat> = emptyList(),
) {
    companion object {
        fun fromJson(o: JSONObject): ReplayStats {
            val ttArr = o.optJSONArray("topTracks") ?: JSONArray()
            val topTracks = (0 until ttArr.length()).mapNotNull { i ->
                val t = ttArr.optJSONObject(i) ?: return@mapNotNull null
                TopTrackStat(
                    videoId = t.optString("videoId"),
                    title = t.optString("title"),
                    artist = t.optString("artist").takeIf { it.isNotBlank() && it != "null" },
                    plays = t.optInt("plays", 0),
                )
            }
            val taArr = o.optJSONArray("topArtists") ?: JSONArray()
            val topArtists = (0 until taArr.length()).mapNotNull { i ->
                val a = taArr.optJSONObject(i) ?: return@mapNotNull null
                TopArtistStat(
                    artist = a.optString("artist"),
                    plays = a.optInt("plays", 0),
                    coverVideoId = a.optString("coverVideoId"),
                )
            }
            return ReplayStats(
                range = o.optString("range", "month"),
                totalPlays = o.optInt("totalPlays", 0),
                uniqueTracks = o.optInt("uniqueTracks", 0),
                uniqueArtists = o.optInt("uniqueArtists", 0),
                estimatedMinutes = o.optInt("estimatedMinutes", 0),
                peakHour = if (o.isNull("peakHour")) null else o.optInt("peakHour"),
                topTracks = topTracks,
                topArtists = topArtists,
            )
        }
    }
}

data class GenreOption(
    val id: String,
    val label: String,
)

data class BlockedItem(
    val kind: String,
    val key: String,
    val label: String,
    val createdAt: Long,
) {
    companion object {
        fun fromJson(o: JSONObject): BlockedItem = BlockedItem(
            kind = o.optString("kind"),
            key = o.optString("key"),
            label = o.optString("label"),
            createdAt = o.optLong("createdAt"),
        )
    }
}

data class BackupEntry(
    val filename: String,
    val createdAt: Long,
    val sizeBytes: Long,
    val playlistCount: Int,
    val likedCount: Int,
) {
    companion object {
        fun fromJson(o: JSONObject): BackupEntry = BackupEntry(
            filename = o.optString("filename"),
            createdAt = o.optLong("createdAt"),
            sizeBytes = o.optLong("sizeBytes"),
            playlistCount = o.optInt("playlistCount"),
            likedCount = o.optInt("likedCount"),
        )
    }
}

data class SyncHostInfo(
    val address: String,
    val pin: String,
    val uri: String,
    val playlistCount: Int,
    val likedCount: Int,
) {
    companion object {
        fun fromJson(o: JSONObject): SyncHostInfo = SyncHostInfo(
            address = o.optString("address"),
            pin = o.optString("pin"),
            uri = o.optString("uri"),
            playlistCount = o.optInt("playlistCount"),
            likedCount = o.optInt("likedCount"),
        )
    }
}

data class MultiSourceTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val thumbnail: String? = null,
    val durationSec: Int? = null,
    val sourceId: String,
    val sourceName: String,
    val sourceKind: String,
    val qualityBadge: String? = null,
    val isLossless: Boolean = false,
    val directUrl: String? = null,
    val codec: String? = null,
    val kbps: Int? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
) {
    fun toTrack(): Track {
        ArtworkRegistry.remember(id, thumbnail)
        return Track(id = id, title = title, channel = artist, thumbnailUrl = thumbnail)
    }

    companion object {
        fun fromJson(o: JSONObject): MultiSourceTrack {
            val id = o.optString("id")
            val thumb = o.optString("thumbnail").takeIf { it.startsWith("http") }
            if (thumb != null) ArtworkRegistry.remember(id, thumb)
            return MultiSourceTrack(
                id = id,
                title = o.optString("title", "Tanpa judul"),
                artist = o.optString("artist", ""),
                album = o.optString("album").takeIf { it.isNotBlank() && it != "null" },
                thumbnail = thumb,
                durationSec = if (o.isNull("durationSec")) null else o.optInt("durationSec"),
                sourceId = o.optString("sourceId"),
                sourceName = o.optString("sourceName"),
                sourceKind = o.optString("sourceKind"),
                qualityBadge = o.optString("qualityBadge").takeIf { it.isNotBlank() && it != "null" },
                isLossless = o.optBoolean("isLossless", false),
                directUrl = o.optString("directUrl").takeIf { it.startsWith("http") },
                codec = o.optString("codec").takeIf { it.isNotBlank() && it != "null" },
                kbps = if (o.isNull("kbps")) null else o.optInt("kbps"),
                sampleRate = if (o.isNull("sampleRate")) null else o.optInt("sampleRate"),
                bitDepth = if (o.isNull("bitDepth")) null else o.optInt("bitDepth"),
            )
        }
    }
}

data class MultiSourceShelf(
    val id: String,
    val title: String,
    val subtitle: String,
    val sourceKind: String,
    val items: List<MultiSourceTrack>,
) {
    companion object {
        fun fromJson(o: JSONObject): MultiSourceShelf {
            val arr = o.optJSONArray("items") ?: JSONArray()
            val list = (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { MultiSourceTrack.fromJson(it) }
            }
            return MultiSourceShelf(
                id = o.optString("id"),
                title = o.optString("title"),
                subtitle = o.optString("subtitle"),
                sourceKind = o.optString("sourceKind"),
                items = list,
            )
        }
    }
}

data class StreamOption(
    val id: String,
    val sourceId: String,
    val sourceName: String,
    val sourceKind: String,
    val codec: String,
    val kbps: Int? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val isLossless: Boolean = false,
    val qualityLabel: String,
    val available: Boolean = true,
    val note: String? = null,
    val url: String? = null,
) {
    companion object {
        fun fromJson(o: JSONObject): StreamOption = StreamOption(
            id = o.optString("id"),
            sourceId = o.optString("sourceId"),
            sourceName = o.optString("sourceName"),
            sourceKind = o.optString("sourceKind"),
            codec = o.optString("codec", "OPUS"),
            kbps = if (o.isNull("kbps")) null else o.optInt("kbps"),
            sampleRate = if (o.isNull("sampleRate")) null else o.optInt("sampleRate"),
            bitDepth = if (o.isNull("bitDepth")) null else o.optInt("bitDepth"),
            isLossless = o.optBoolean("isLossless", false),
            qualityLabel = o.optString("qualityLabel"),
            available = o.optBoolean("available", true),
            note = o.optString("note").takeIf { it.isNotBlank() && it != "null" },
            url = o.optString("url").takeIf { it.startsWith("http") },
        )
    }
}
