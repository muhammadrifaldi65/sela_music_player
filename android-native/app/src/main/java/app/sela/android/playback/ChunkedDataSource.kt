package app.sela.android.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Port of BitChord's `ChunkedDataSource` strategy for `googlevideo.com` audio streams.
 *
 * YouTube's fast `ANDROID_VR` direct URLs reject unbounded HTTP `GET` requests with HTTP 403
 * (which previously forced ExoPlayer to error out and fall back to slow 3-4s NewPipe extraction)
 * and throttle long continuous transfers to ~15-40 KB/s.
 *
 * Fetching bounded `&range=start-end` slices returns HTTP 200 at full line rate (~1.8-5 MB/s).
 * The opening slice at offset 0 uses a compact 128 KiB burst so ExoPlayer starts emitting audio
 * in ~150 ms, then switches to 512 KiB chunks for fast background buffering and instant seeks.
 */
@UnstableApi
class ChunkedDataSource(
    private val upstream: DataSource,
    private val chunkBytes: Long = DEFAULT_CHUNK_BYTES,
) : DataSource {

    private var baseSpec: DataSpec? = null
    private var baseUrlWithoutRange: String? = null
    private var position = 0L
    private var bytesRemaining = 0L
    private var chunkRemaining = 0L
    private var chunkOpen = false
    private var passthrough = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        baseSpec = dataSpec
        position = dataSpec.position

        val host = dataSpec.uri.host?.lowercase()
        val total = if (host != null && host.endsWith("googlevideo.com")) {
            dataSpec.uri.getQueryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L }
        } else {
            null
        }

        if (total == null) {
            passthrough = true
            chunkOpen = true
            return upstream.open(dataSpec)
        }

        passthrough = false
        baseUrlWithoutRange = stripRangeParam(dataSpec.uri.toString())
        val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            total
        } else {
            minOf(total, position + dataSpec.length)
        }
        bytesRemaining = (end - position).coerceAtLeast(0L)
        if (bytesRemaining > 0L) openChunk()
        return bytesRemaining
    }

    private fun openChunk() {
        val targetChunk = if (position == 0L) minOf(OPENING_CHUNK_BYTES, chunkBytes) else chunkBytes
        val length = minOf(targetChunk, bytesRemaining)
        val chunkEnd = position + length - 1L
        val base = requireNotNull(baseUrlWithoutRange)
        val sep = if ('?' in base) '&' else '?'
        val rangedUri = Uri.parse("$base${sep}range=$position-$chunkEnd")

        // Use query `&range=start-end` with position=0 / LENGTH_UNSET on the upstream HTTP request
        // so googlevideo serves HTTP 200 at line rate without conflicting Range headers.
        val spec = requireNotNull(baseSpec).buildUpon()
            .setUri(rangedUri)
            .setPosition(0L)
            .setLength(C.LENGTH_UNSET.toLong())
            .build()
        upstream.open(spec)
        chunkRemaining = length
        chunkOpen = true
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (passthrough) return upstream.read(buffer, offset, length)
        if (bytesRemaining <= 0L) return C.RESULT_END_OF_INPUT

        repeat(MAX_EMPTY_RANGES) {
            if (chunkRemaining <= 0L) {
                closeChunk()
                openChunk()
            }
            val toRead = minOf(length.toLong(), chunkRemaining).toInt()
            val read = upstream.read(buffer, offset, toRead)
            if (read != C.RESULT_END_OF_INPUT) {
                position += read
                chunkRemaining -= read
                bytesRemaining -= read
                return read
            }
            chunkRemaining = 0L
        }
        return C.RESULT_END_OF_INPUT
    }

    private fun closeChunk() {
        if (chunkOpen) {
            upstream.close()
            chunkOpen = false
        }
    }

    override fun getUri(): Uri? = baseSpec?.uri ?: upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        closeChunk()
        baseSpec = null
        baseUrlWithoutRange = null
        bytesRemaining = 0L
        chunkRemaining = 0L
    }

    private fun stripRangeParam(url: String): String =
        url.replace(Regex("([?&])range=[^&]*&?"), "$1").trimEnd('&', '?')

    class Factory(
        private val upstream: DataSource.Factory,
        private val chunkBytes: Long = DEFAULT_CHUNK_BYTES,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ChunkedDataSource(upstream.createDataSource(), chunkBytes)
    }

    companion object {
        private const val OPENING_CHUNK_BYTES = 128L * 1024L
        private const val DEFAULT_CHUNK_BYTES = 512L * 1024L
        private const val MAX_EMPTY_RANGES = 3
    }
}
