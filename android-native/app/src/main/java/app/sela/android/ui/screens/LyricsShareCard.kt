package app.sela.android.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.sela.android.model.LyricLine
import app.sela.android.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import kotlin.math.min

private data class CardTheme(val id: String, val label: String, val a: Int, val b: Int, val accent: Int)

private val cardThemes = listOf(
    CardTheme("adaptive", "Adaptive Cover", 0xFF161922.toInt(), 0xFF0D0E11.toInt(), 0xFFA8C9F5.toInt()),
    CardTheme("midnight", "Midnight", 0xFF1A1C1E.toInt(), 0xFF0D0E11.toInt(), 0xFFA8C9F5.toInt()),
    CardTheme("ocean", "Ocean", 0xFF0B2948.toInt(), 0xFF081424.toInt(), 0xFF90CAF9.toInt()),
    CardTheme("sunset", "Warm Dusk", 0xFF3D2129.toInt(), 0xFF181016.toInt(), 0xFFF7B5A5.toInt()),
)

private fun textPaint(color: Int, size: Float, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color
    textSize = size
    typeface = if (bold) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
}

private fun wrapText(text: String, paint: Paint, width: Float): List<String> {
    val out = mutableListOf<String>()
    var row = ""
    for (word in text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }) {
        val candidate = if (row.isEmpty()) word else "$row $word"
        if (paint.measureText(candidate) <= width) row = candidate
        else {
            if (row.isNotEmpty()) out += row
            row = word
        }
    }
    if (row.isNotEmpty()) out += row
    return out.ifEmpty { listOf("") }
}

private suspend fun loadCardArtwork(url: String): Bitmap? = withContext(Dispatchers.IO) {
    if (url.isBlank()) return@withContext null
    runCatching {
        val connection = URL(url).openConnection().apply {
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("User-Agent", "Sela/1.0")
        }
        connection.getInputStream().use { BitmapFactory.decodeStream(it) }
    }.getOrNull()
}

/** Draws the same 1080×1350 quote-card layout as the desktop lyric dialog. */
suspend fun renderLyricsCard(context: Context, track: Track, lines: List<String>, themeId: String): Bitmap =
    withContext(Dispatchers.Default) {
        val theme = cardThemes.firstOrNull { it.id == themeId } ?: cardThemes.first()
        val artwork = loadCardArtwork(track.artworkUrl)
        val bitmap = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(theme.b)
        canvas.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 1080f, 1350f, theme.a, theme.b, Shader.TileMode.CLAMP) })
        if (themeId == "adaptive" && artwork != null) {
            val scale = maxOf(1080f / artwork.width, 1350f / artwork.height) * 1.12f
            val w = artwork.width * scale
            val h = artwork.height * scale
            val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 92 }
            canvas.drawBitmap(artwork, null, RectF((1080 - w) / 2, (1350 - h) / 2, (1080 + w) / 2, (1350 + h) / 2), p)
            canvas.drawColor(0xA60D0E11.toInt())
        }
        val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x8F121316.toInt() }
        canvas.drawRoundRect(RectF(72f, 72f, 1008f, 1278f), 38f, 38f, panel)
        canvas.drawRoundRect(RectF(72f, 72f, 1008f, 1278f), 38f, 38f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = 0x20FFFFFF
        })
        val pad = 128f
        val artRect = RectF(pad, 134f, pad + 140f, 274f)
        if (artwork != null) {
            canvas.save()
            canvas.clipRect(artRect)
            val side = min(artwork.width, artwork.height)
            val src = Rect((artwork.width - side) / 2, (artwork.height - side) / 2,
                (artwork.width + side) / 2, (artwork.height + side) / 2)
            canvas.drawBitmap(artwork, src, artRect, Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
        } else {
            canvas.drawRoundRect(artRect, 18f, 18f, Paint().apply { color = 0xFF292A2D.toInt() })
        }
        val titlePaint = textPaint(0xFFF3F4F8.toInt(), 36f, true)
        val titleRows = wrapText(track.title, titlePaint, 1080 - pad - (pad + 174f)).take(2)
        titleRows.forEachIndexed { i, row -> canvas.drawText(row, pad + 174f, 188f + i * 44f, titlePaint) }
        canvas.drawText(track.channel ?: "Sela Music", pad + 174f, 192f + titleRows.size * 44f + 8f,
            textPaint(0xFFC3C6CF.toInt(), 28f))
        canvas.drawRoundRect(RectF(pad, 336f, pad + 76f, 342f), 3f, 3f, Paint().apply { color = theme.accent })
        val lyricPaint = textPaint(0xFFF3F4F8.toInt(), if (lines.joinToString(" ").length > 140) 48f else 58f, true)
        val lineHeight = lyricPaint.textSize * 1.38f
        var y = 430f
        lines.take(4).forEach { line ->
            wrapText(line, lyricPaint, 1080 - pad * 2).forEach { row ->
                if (y < 1110f) {
                    canvas.drawText(row, pad, y, lyricPaint)
                    y += lineHeight
                }
            }
            y += 18f
        }
        canvas.drawRoundRect(RectF(pad, 1164f, pad + 44f, 1208f), 10f, 10f, Paint().apply { color = theme.accent })
        canvas.drawText("S", pad + 14f, 1196f, textPaint(0xFF083256.toInt(), 26f, true))
        canvas.drawText("Sela", pad + 60f, 1195f, textPaint(0xFFF3F4F8.toInt(), 28f, true))
        canvas.drawText("selamusic.rifaldi.my.id", 635f, 1196f, textPaint(0xFFC3C6CF.toInt(), 22f))
        bitmap
    }

fun shareLyricsCard(context: Context, bitmap: Bitmap, title: String) {
    val dir = File(context.cacheDir, "lyric_cards").apply { mkdirs() }
    val file = File(dir, "sela-${System.currentTimeMillis()}.png")
    FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TEXT, title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Bagikan kartu lirik"))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsShareSheet(track: Track, lines: List<LyricLine>, initialIndex: Int, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var themeId by remember { mutableStateOf("adaptive") }
    val selected = remember(track.id, lines.size) {
        mutableStateListOf<Int>().apply {
            val start = initialIndex.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
            for (i in start until min(lines.size, start + 3)) add(i)
        }
    }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    val chosen = selected.sorted().mapNotNull { lines.getOrNull(it)?.text }.filter { it.isNotBlank() }
    LaunchedEffect(track.id, themeId, chosen) {
        preview = renderLyricsCard(context, track, chosen.ifEmpty { listOf("Pilih 1–4 baris lirik") }, themeId)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color(0xFF14161D)) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Bagikan Kartu Lirik", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            preview?.let {
                Image(bitmap = it.asImageBitmap(), contentDescription = "Pratinjau kartu lirik",
                    modifier = Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(18.dp)),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                cardThemes.forEach { theme ->
                    FilterChip(selected = themeId == theme.id, onClick = { themeId = theme.id }, label = { Text(theme.label) })
                }
            }
            Text("Pilih 1–4 baris", color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
            LazyColumn(modifier = Modifier.height(200.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(lines) { index, line ->
                    val checked = index in selected
                    Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(if (checked) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable {
                            if (checked) selected.remove(index)
                            else if (selected.size < 4) selected.add(index)
                        }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (checked) Icons.Rounded.Check else Icons.Rounded.Share,
                            contentDescription = null, tint = if (checked) Color.White else Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(line.text, color = Color.White, maxLines = 2, fontSize = 14.sp)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Button(onClick = {
                if (chosen.isEmpty() || busy) return@Button
                busy = true
                scope.launch {
                    runCatching {
                        val card = renderLyricsCard(context, track, chosen, themeId)
                        shareLyricsCard(context, card, "${track.title} — ${track.channel ?: "Sela"}")
                    }
                    busy = false
                }
            }, enabled = chosen.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Share, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (busy) "Membuat kartu…" else "Bagikan PNG")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}