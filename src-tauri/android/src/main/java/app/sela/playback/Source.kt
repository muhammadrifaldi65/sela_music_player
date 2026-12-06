package app.sela.playback

import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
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
import java.util.concurrent.TimeUnit

internal object Source {
    @Volatile
    var audioQuality: String = "highest"
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()
    init {
        NewPipe.init(object : Downloader() {
            override fun execute(request: Request): Response {
                val builder = okhttp3.Request.Builder().url(request.url())
                    .header("User-Agent", "Mozilla/5.0")
                request.headers().forEach { (name, values) ->
                    builder.removeHeader(name)
                    values.forEach { builder.addHeader(name, it) }
                }
                val body = request.dataToSend()?.toRequestBody()
                    ?: if (request.httpMethod() in listOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody() else null
                builder.method(request.httpMethod(), body)
                client.newCall(builder.build()).execute().use { response ->
                    if (response.code == 429) throw IOException("YouTube membatasi permintaan (HTTP 429). Coba lagi nanti.")
                    val responseBody = response.body
                    val text = if (responseBody == null) "" else {
                        val limit = 8L * 1024 * 1024
                        if (responseBody.contentLength() > limit) throw IOException("Respons sumber melebihi 8 MiB")
                        val source = responseBody.source()
                        if (source.request(limit + 1)) throw IOException("Respons sumber melebihi 8 MiB")
                        source.readString(responseBody.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
                    }
                    return Response(response.code, response.message, response.headers.toMultimap(),
                        text, response.request.url.toString())
                }
            }
        })
    }
    fun track(item: StreamInfoItem): JSONObject? {
        val id = runCatching { ServiceList.YouTube.streamLHFactory.getId(item.url) }.getOrNull() ?: return null
        if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) return null
        return JSONObject().put("id", id).put("title", item.name).put("channel", item.uploaderName)
    }
    fun search(query: String): JSONArray {
        require(query.isNotBlank() && query.length <= 500) { "Pencarian tidak valid" }
        val service = ServiceList.YouTube
        val info = try { SearchInfo.getInfo(service, service.searchQHFactory.fromQuery(query, listOf("videos"), "")) }
            catch (failure: Exception) { throw IOException("Pencarian sumber gagal (${failure.javaClass.simpleName})") }
        return JSONArray().also { rows -> info.relatedItems.filterIsInstance<StreamInfoItem>()
            .take(40).forEach { track(it)?.let(rows::put) } }
    }
    data class Resolved(
        val uri: String,
        val mime: String?,
        val artwork: String?,
        val artworkData: ByteArray?,
        val related: List<JSONObject>,
    )
    private fun fetchArtwork(url: String?): ByteArray? {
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
        val candidates = listOf("$id.audio", "$id.m4a", "$id.webm", "$id.opus")
        for (name in candidates) {
            val file = File(offlineDir, name)
            if (file.isFile && file.length() > 0L) return file
        }
        return null
    }
    fun downloadOffline(track: JSONObject, offlineDir: File): Pair<String, Long> {
        val id = track.getString("id")
        require(id.matches(Regex("[A-Za-z0-9_-]{11}"))) { "ID video tidak valid" }
        if (!offlineDir.exists()) offlineDir.mkdirs()
        findOfflineFile(offlineDir, id)?.let { existing ->
            return Pair(existing.absolutePath, existing.length())
        }
        val info = try { StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id") }
            catch (failure: Exception) { throw IOException("Ekstraksi audio gagal (${failure.javaClass.simpleName})") }
        val candidates = info.audioStreams.filter { it.isUrl && it.content.startsWith("https://") }
        val audio = when (audioQuality) {
            "saver" -> candidates.filter { it.averageBitrate in 1..96 }.maxByOrNull { it.averageBitrate }
                ?: candidates.minByOrNull { it.averageBitrate }
            "standard" -> candidates.filter { it.averageBitrate in 1..160 }.maxByOrNull { it.averageBitrate }
                ?: candidates.maxByOrNull { it.averageBitrate }
            else -> candidates.maxWithOrNull(
                compareBy<org.schabi.newpipe.extractor.stream.AudioStream> {
                    if (it.format?.mimeType?.contains("opus", ignoreCase = true) == true) 1 else 0
                }.thenBy { it.averageBitrate }
            )
        }
            ?: throw IOException("Tidak ada stream audio yang bisa diunduh offline")
        val ext = when {
            audio.format?.suffix?.matches(Regex("[a-z0-9]{2,5}")) == true -> audio.format!!.suffix
            else -> "audio"
        }
        val partFile = File(offlineDir, "$id.$ext.part")
        val finalFile = File(offlineDir, "$id.$ext")
        val req = okhttp3.Request.Builder().url(audio.content)
            .header("User-Agent", "Mozilla/5.0").build()
        val downloadClient = client.newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(240, TimeUnit.SECONDS)
            .build()
        downloadClient.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Gagal mengunduh audio (HTTP ${response.code})")
            val body = response.body ?: throw IOException("Respons audio kosong")
            val maxBytes = 80L * 1024 * 1024
            if (body.contentLength() > maxBytes) throw IOException("Ukuran audio terlalu besar (>80 MB)")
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
                            throw IOException("Ukuran audio melebihi batas 80 MB")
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
    fun resolve(track: JSONObject, offlineDir: File? = null): Resolved {
        val id = track.getString("id")
        if (Uri.parse(id).scheme == "content") return Resolved(id, null, null, null, emptyList())
        require(id.matches(Regex("[A-Za-z0-9_-]{11}"))) { "ID video tidak valid" }
        val fallbackThumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        findOfflineFile(offlineDir, id)?.let { localFile ->
            return Resolved(Uri.fromFile(localFile).toString(), null, fallbackThumb, null, emptyList())
        }
        val info = try { StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id") }
            catch (failure: Exception) { throw IOException("Ekstraksi sumber gagal (${failure.javaClass.simpleName})") }
        val candidates = info.audioStreams.filter { it.isUrl && it.content.startsWith("https://") }
        val audio = when (audioQuality) {
            "saver" -> candidates.filter { it.averageBitrate in 1..96 }.maxByOrNull { it.averageBitrate }
                ?: candidates.minByOrNull { it.averageBitrate }
            "standard" -> candidates.filter { it.averageBitrate in 1..160 }.maxByOrNull { it.averageBitrate }
                ?: candidates.maxByOrNull { it.averageBitrate }
            else -> candidates.maxWithOrNull(
                compareBy<org.schabi.newpipe.extractor.stream.AudioStream> {
                    if (it.format?.mimeType?.contains("opus", ignoreCase = true) == true) 1 else 0
                }.thenBy { it.averageBitrate }
            )
        }
        val uri = audio?.content ?: info.hlsUrl.takeIf { it.startsWith("https://") }
            ?: info.dashMpdUrl.takeIf { it.startsWith("https://") }
            ?: throw IOException("Tidak ada stream audio yang didukung")
        val mime = if (audio != null) audio.format?.mimeType else if (uri == info.hlsUrl) "application/x-mpegURL" else "application/dash+xml"
        val artworkUrl = info.thumbnails
            .filter { it.url.startsWith("https://") }
            .maxByOrNull { it.width * it.height }
            ?.url
            ?: fallbackThumb
        val artworkBytes = fetchArtwork(artworkUrl) ?: if (artworkUrl != fallbackThumb) fetchArtwork(fallbackThumb) else null
        return Resolved(uri, mime, artworkUrl, artworkBytes,
            info.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull(::track))
    }
}
