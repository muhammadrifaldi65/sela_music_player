package app.sela.android.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.SelaArtwork
import app.sela.android.ui.components.formatClockSec
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.theme.LocalSelaTokens

@UnstableApi
@Composable
fun DriveModeScreen(
    vm: SelaViewModel,
    onClose: () -> Unit,
    onOpenSleepTimer: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val playback by vm.playback.collectAsState()
    val palette by vm.artworkPalette.collectAsState()
    val sleepLeft by vm.sleepRemainingSec.collectAsState()
    val sleepEnd by vm.sleepEndOfTrack.collectAsState()
    val track = playback.track ?: return
    var totalDrag by remember(track.id) { mutableFloatStateOf(0f) }

    val aura1 by animateColorAsState(palette.getOrNull(0) ?: tokens.accent, tween(700), label = "dmA1")
    val aura2 by animateColorAsState(palette.getOrNull(1) ?: Color(0xFF1F2433), tween(700), label = "dmA2")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF06070A))
            .pointerInput(track.id) {
                detectHorizontalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onDragEnd = {
                        if (totalDrag < -110f) vm.skipNext()
                        else if (totalDrag > 110f) vm.skipPrevious()
                        totalDrag = 0f
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        totalDrag += amount
                    },
                )
            },
    ) {
        // 120fps pure-Canvas living Album-Art Aurora (replaces heavy live .blur(54.dp)!)
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(aura1.copy(alpha = 0.42f), Color.Transparent),
                    center = Offset(size.width * 0.50f, size.height * 0.28f),
                    radius = size.width * 1.05f,
                ),
                center = Offset(size.width * 0.50f, size.height * 0.28f),
                radius = size.width * 1.05f,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(aura2.copy(alpha = 0.34f), Color.Transparent),
                    center = Offset(size.width * 0.80f, size.height * 0.78f),
                    radius = size.width * 0.90f,
                ),
                center = Offset(size.width * 0.80f, size.height * 0.78f),
                radius = size.width * 0.90f,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = tokens.accent.copy(alpha = 0.18f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, tokens.accent.copy(alpha = 0.4f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mode Fokus & Berkendara", color = tokens.accent, fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                    }
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.1f)),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Tutup", tint = Color.White)
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                SelaArtwork(
                    url = track.artworkUrl,
                    cornerRadius = 26.dp,
                    modifier = Modifier
                        .size(210.dp)
                        .border(1.5.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(26.dp)),
                )
                Spacer(Modifier.height(22.dp))
                Text(
                    text = track.title,
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = track.channel ?: "YouTube Music",
                    color = tokens.accent,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "${formatClockSec(playback.positionSec)} / ${formatClockSec(playback.durationSec)}",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            // Giant accessible controls
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                            .selaClickable(pressedScale = 0.88f) { vm.skipPrevious() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Sebelumnya", tint = Color.White, modifier = Modifier.size(40.dp))
                    }
                    Box(
                        modifier = Modifier
                            .size(96.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .selaClickable(pressedScale = 0.90f) { vm.togglePlayPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (playback.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = "Putar/Jeda",
                            tint = Color(0xFF0E1014),
                            modifier = Modifier.size(52.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                            .selaClickable(pressedScale = 0.88f) { vm.skipNext() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Berikutnya", tint = Color.White, modifier = Modifier.size(40.dp))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val liked = vm.isLiked(track.id)
                    OutlinedButton(
                        onClick = { vm.toggleLike(track) },
                        enabled = !track.isLocal,
                        shape = CircleShape,
                        border = androidx.compose.foundation.BorderStroke(1.dp, if (liked) tokens.accent else Color.White.copy(alpha = 0.2f)),
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) {
                        Icon(
                            if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = null,
                            tint = if (liked) tokens.accent else Color.White,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(if (liked) "Disukai" else "Suka", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onOpenSleepTimer,
                        shape = CircleShape,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (sleepLeft != null || sleepEnd) tokens.accent else Color.White.copy(alpha = 0.2f),
                        ),
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = if (sleepLeft != null || sleepEnd) tokens.accent else Color.White)
                        Spacer(Modifier.width(8.dp))
                        val label = when {
                            sleepLeft != null -> formatClockSec(sleepLeft!!.toDouble())
                            sleepEnd -> "Akhir lagu"
                            else -> "Timer"
                        }
                        Text(label, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun SleepTimerSheet(
    vm: SelaViewModel,
    onDismiss: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val remaining by vm.sleepRemainingSec.collectAsState()
    val endOfTrack by vm.sleepEndOfTrack.collectAsState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = tokens.surface,
        contentColor = tokens.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("Sleep Timer", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tokens.text)
            }
            if (remaining != null || endOfTrack) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tokens.accent.copy(alpha = 0.14f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, tokens.accent.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Timer Aktif", color = tokens.accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text(
                                text = if (endOfTrack) "Berhenti setelah lagu ini selesai"
                                else "Berhenti dalam ${formatClockSec((remaining ?: 0).toDouble())}",
                                color = tokens.text,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                        }
                        TextButton(onClick = { vm.cancelSleepTimer(); onDismiss() }) {
                            Text("Batalkan", color = tokens.danger, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            listOf(10, 15, 30, 45, 60).chunked(3).forEach { rowMins ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    rowMins.forEach { mins ->
                        OutlinedButton(
                            onClick = { vm.startSleepTimer(mins); onDismiss() },
                            shape = CircleShape,
                            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.border),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("$mins mnt", color = tokens.text, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    repeat(3 - rowMins.size) { Spacer(Modifier.weight(1f)) }
                }
            }

            FilledTonalButton(
                onClick = { vm.startSleepEndOfTrack(); onDismiss() },
                shape = CircleShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = tokens.surfaceElevated,
                    contentColor = tokens.text,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.MusicOff, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Berhenti di akhir lagu ini", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
