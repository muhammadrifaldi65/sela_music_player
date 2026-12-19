package app.sela.android.ui.screens

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import app.sela.android.model.CommentItem
import app.sela.android.model.Track
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.ContinuousCornerShape
import app.sela.android.ui.components.LocalSelaBackdrop
import app.sela.android.ui.components.MiniEqualizerBars
import app.sela.android.ui.components.SelaArtwork
import app.sela.android.ui.components.SelaEaseOut
import app.sela.android.ui.components.SelaScrubber
import app.sela.android.ui.components.SelaVinylDisc
import app.sela.android.ui.components.SelaVinylSleeve
import app.sela.android.ui.components.backdrop.backdrops.layerBackdrop
import app.sela.android.ui.components.backdrop.backdrops.rememberLayerBackdrop
import app.sela.android.ui.components.formatClockSec
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.components.selaGlowGlass
import app.sela.android.ui.theme.LocalSelaTokens
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class MobileNpTab(val label: String, val icon: ImageVector) {
    PLAYER("Pemutar", Icons.Rounded.PlayCircle),
    LYRICS("Lirik", Icons.Rounded.Mic),
    COMMENTS("Komentar", Icons.Rounded.ChatBubbleOutline),
    QUEUE("Antrean", Icons.AutoMirrored.Rounded.QueueMusic),
}

@UnstableApi
@Composable
fun NowPlayingScreen(
    vm: SelaViewModel,
    onClose: () -> Unit,
    onOpenChannel: (name: String, videoId: String?) -> Unit,
    onOpenDriveMode: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onTrackMenu: (Track) -> Unit,
    onSheetDragDelta: ((Float) -> Unit)? = null,
    onSheetDragEnd: ((Float) -> Unit)? = null,
) {
    val tokens = LocalSelaTokens.current
    val playback by vm.playback.collectAsState()
    val lyrics by vm.lyrics.collectAsState()
    val comments by vm.comments.collectAsState()
    val commentsLoading by vm.commentsLoading.collectAsState()
    val queue by vm.queue.collectAsState()
    val paletteColors by vm.artworkPalette.collectAsState()
    val track = playback.track ?: return
    val scope = rememberCoroutineScope()

    val auraPrimary by animateColorAsState(
        targetValue = paletteColors.getOrNull(0) ?: tokens.accent,
        animationSpec = tween(850),
        label = "npAura0",
    )
    val auraSecondary by animateColorAsState(
        targetValue = paletteColors.getOrNull(1) ?: Color(0xFF282E40),
        animationSpec = tween(850),
        label = "npAura1",
    )
    val auraTertiary by animateColorAsState(
        targetValue = paletteColors.getOrNull(2) ?: auraPrimary.copy(alpha = 0.7f),
        animationSpec = tween(850),
        label = "npAura2",
    )

    // Living organic mesh drift phase — keep as State<Float> and read ONLY inside Canvas draw phase
    // so NowPlayingScreen does ZERO recompositions per frame!
    val meshPhaseState: State<Float> = if (tokens.appearance.animations && !tokens.appearance.liteGlass && playback.isPlaying) {
        val inf = rememberInfiniteTransition(label = "npMesh")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 18_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "npMeshPhase",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    val npBackdrop = rememberLayerBackdrop {
        drawRect(Color(0xFF0A0B0F))
        drawContent()
    }

    var activeTab by remember { mutableStateOf(MobileNpTab.PLAYER) }
    var lyricsZoomed by remember { mutableStateOf(false) }
    var showAudioFxSheet by remember { mutableStateOf(false) }
    var showStatsSheet by remember { mutableStateOf(false) }
    var showOptionsSheet by remember { mutableStateOf(false) }
    var showTogetherSheet by remember { mutableStateOf(false) }
    val dragOffsetY = remember { Animatable(0f) }
    val swipeX = remember(track.id) { Animatable(0f) }
    val canvasInfo by vm.canvasInfo.collectAsState()
    val settings by vm.settings.collectAsState()
    val isEn = settings.language == "en"
    val coverStyle = tokens.appearance.coverStyle
    val isFullBleedArt = activeTab == MobileNpTab.PLAYER && coverStyle == "rounded"
    val isLyricsZoomed = activeTab == MobileNpTab.LYRICS && lyricsZoomed

    LaunchedEffect(activeTab) {
        if (activeTab != MobileNpTab.LYRICS && lyricsZoomed) {
            lyricsZoomed = false
        }
    }

    BackHandler(enabled = isLyricsZoomed) {
        lyricsZoomed = false
    }

    val ambientArtAlpha by animateFloatAsState(
        targetValue = when {
            isLyricsZoomed -> 0.62f
            activeTab == MobileNpTab.LYRICS -> 0.54f
            activeTab == MobileNpTab.PLAYER -> 0.42f
            else -> 0.46f
        },
        animationSpec = tween(420, easing = SelaEaseOut),
        label = "ambientArtAlpha",
    )
    val ambientArtScale by animateFloatAsState(
        targetValue = when {
            isLyricsZoomed -> 1.52f
            activeTab == MobileNpTab.LYRICS -> 1.48f
            else -> 1.42f
        },
        animationSpec = tween(520, easing = SelaEaseOut),
        label = "ambientArtScale",
    )

    val artBreath by animateFloatAsState(
        targetValue = if (playback.isPlaying || !tokens.appearance.animations) 1.04f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessVeryLow),
        label = "fullArtBreath",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { translationY = dragOffsetY.value }
            .background(Color(0xFF0A0B0F)),
    ) {
        // Recorded backdrop layer containing ambient artwork + living drifting mesh gradient
        Box(modifier = Modifier.fillMaxSize().layerBackdrop(npBackdrop)) {
            // --- 1. Ambient Full-Screen Blurred Artwork Glow (Always active for rich Liquid Glass refraction!) ---
            if (track.artworkUrl.isNotBlank() && !tokens.appearance.liteGlass) {
                AsyncImage(
                    model = track.artworkUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = ambientArtScale
                            scaleY = ambientArtScale
                            alpha = ambientArtAlpha
                        }
                        .then(
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Modifier.blur(56.dp, BlurredEdgeTreatment.Unbounded)
                            } else {
                                Modifier
                            },
                        ),
                )
            }

            // --- 2. Album-Tinted Living Drifting Mesh Backdrop ---
            Canvas(modifier = Modifier.fillMaxSize()) {
                val mp = meshPhaseState.value
                val dx1 = sin(mp) * 0.10f
                val dy1 = cos(mp * 0.8f) * 0.08f
                val dx2 = cos(mp * 0.7f) * 0.11f
                val dy2 = sin(mp * 1.1f) * 0.09f
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            auraPrimary.copy(alpha = 0.42f),
                            auraSecondary.copy(alpha = 0.48f),
                            Color(0xF0090A0E),
                        ),
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            auraPrimary.copy(alpha = 0.36f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * (0.26f + dx1), size.height * (0.24f + dy1)),
                        radius = size.width * 0.98f,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            auraSecondary.copy(alpha = 0.34f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * (0.82f + dx2), size.height * (0.76f + dy2)),
                        radius = size.width * 0.92f,
                    ),
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            auraTertiary.copy(alpha = 0.22f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width * (0.55f - dx1 * 0.8f), size.height * (0.48f + dy2 * 0.7f)),
                        radius = size.width * 0.80f,
                    ),
                )
            }

            // --- 3. BitChord / Apple Music Full-Bleed Edge-to-Edge Hero Artwork with Soft Blurred Mist Seam ---
            AnimatedVisibility(
                visible = isFullBleedArt,
                enter = fadeIn(tween(260, easing = SelaEaseOut)),
                exit = fadeOut(tween(180)),
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.67f)
                    .align(Alignment.TopCenter),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                        .drawWithContent {
                            drawContent()
                            // BitChord 16-stop cubic smootherStep feather so cover dissolves into blurred mesh with zero banding!
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colorStops = Array(16) { i ->
                                        val t = i / 15f
                                        val smooth = t * t * t * (t * (t * 6f - 15f) + 10f)
                                        t to Color.Black.copy(alpha = 1f - smooth)
                                    },
                                    startY = size.height * 0.44f,
                                    endY = size.height,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                        .graphicsLayer {
                            val dragProgress = (abs(swipeX.value) / 420f).coerceIn(0f, 1f)
                            translationX = swipeX.value * 0.65f
                            scaleX = artBreath * (1f - dragProgress * 0.06f)
                            scaleY = artBreath * (1f - dragProgress * 0.06f)
                            alpha = 1f - dragProgress * 0.35f
                        },
                ) {
                    SelaArtwork(
                        url = track.artworkUrl,
                        cornerRadius = 0.dp,
                        cropYoutubeBars = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                    val cUrl = canvasInfo?.videoUrl
                    if (settings.animatedCanvas && !cUrl.isNullOrBlank()) {
                        AnimatedCanvasVideo(
                            videoUrl = cUrl,
                            isPlaying = playback.isPlaying,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    // Soft blurred lower cover mist veil so the transition looks silky & atmospheric (never raw!)
                    if (track.artworkUrl.isNotBlank() && !tokens.appearance.liteGlass && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        AsyncImage(
                            model = track.artworkUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(0.42f)
                                .align(Alignment.BottomCenter)
                                .blur(26.dp, BlurredEdgeTreatment.Unbounded)
                                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                .drawWithContent {
                                    drawContent()
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            0.0f to Color.Transparent,
                                            0.55f to Color.Black.copy(alpha = 0.85f),
                                            1.0f to Color.Transparent,
                                        ),
                                        blendMode = BlendMode.DstIn,
                                    )
                                },
                        )
                    }
                    // Subtle top scrim for status bar & minimal glass header readability
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0x8807080C), Color.Transparent),
                                ),
                            ),
                    )
                }
            }

            // Ultra-smooth blurred-tint atmospheric veil behind lower control deck
            if (isFullBleedArt) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.50f)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.28f to Color(0x9A0A0B10),
                                0.62f to Color(0xDC0A0B10),
                                1.0f to Color(0xF5090A0E),
                            ),
                        ),
                )
            }
        }

        CompositionLocalProvider(LocalSelaBackdrop provides npBackdrop) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
        ) {
            // --- Swipe-Down Dismiss Zone: Top Grabber + Apple Liquid Glass Header ---
            AnimatedVisibility(
                visible = !isLyricsZoomed,
                enter = expandVertically(tween(240, easing = SelaEaseOut)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(200, easing = SelaEaseOut)) + fadeOut(tween(140)),
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
                    .pointerInput(onSheetDragDelta != null) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var lastY = down.position.y
                            var totalDy = 0f
                            var dragging = false
                            val tracker = VelocityTracker()
                            tracker.addPointerInputChange(down)

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (dragging) {
                                        val vy = tracker.calculateVelocity().y
                                        if (onSheetDragEnd != null) {
                                            onSheetDragEnd(vy)
                                        } else {
                                            if (dragOffsetY.value > 150f || vy > 700f) {
                                                onClose()
                                            } else {
                                                scope.launch {
                                                    dragOffsetY.animateTo(
                                                        0f,
                                                        spring(dampingRatio = 0.88f, stiffness = 260f),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    break
                                }
                                tracker.addPointerInputChange(change)
                                val dy = change.position.y - lastY
                                lastY = change.position.y
                                totalDy += dy
                                if (!dragging && totalDy > 14f) {
                                    dragging = true
                                }
                                if (dragging) {
                                    change.consume()
                                    if (onSheetDragDelta != null) {
                                        onSheetDragDelta(dy)
                                    } else if (dragOffsetY.value + dy >= 0f) {
                                        scope.launch {
                                            dragOffsetY.snapTo((dragOffsetY.value + dy).coerceAtLeast(0f))
                                        }
                                    }
                                }
                            }
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.46f)),
                )
                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Circular 40dp Liquid Glass Back button
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .selaGlowGlass(shape = CircleShape, accentGlow = true, alpha = 0.54f, backdropBlur = true)
                            .selaClickable(pressedScale = 0.88f, onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Tutup",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    // Minimal aesthetic header right: ONLY the clean Liquid Glass 3-Dot Menu button!
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .selaGlowGlass(shape = CircleShape, accentGlow = true, alpha = 0.54f, backdropBlur = true)
                            .selaClickable(pressedScale = 0.88f) { showOptionsSheet = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Menu",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            }

            // --- Compact Liquid Glass Track Mini Bar when viewing Lyrics / Comments / Queue ---
            AnimatedVisibility(
                visible = activeTab != MobileNpTab.PLAYER,
                enter = expandVertically(tween(240, easing = SelaEaseOut)) + fadeIn(tween(220)),
                exit = shrinkVertically(tween(200, easing = SelaEaseOut)) + fadeOut(tween(160)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .selaGlowGlass(shape = RoundedCornerShape(16.dp), accentGlow = true, alpha = 0.52f, backdropBlur = true)
                        .selaClickable(pressedScale = 0.985f, enabled = !isLyricsZoomed) { activeTab = MobileNpTab.PLAYER }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SelaArtwork(
                        url = track.thumbUrl,
                        cornerRadius = 10.dp,
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.width(11.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = track.channel ?: "Sela",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (isLyricsZoomed) Color.White.copy(alpha = 0.16f) else Color.White)
                            .then(
                                if (isLyricsZoomed) {
                                    Modifier.border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                                } else {
                                    Modifier
                                },
                            )
                            .selaClickable(pressedScale = 0.88f) {
                                if (isLyricsZoomed) {
                                    lyricsZoomed = false
                                } else {
                                    vm.togglePlayPause()
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        AnimatedContent(
                            targetState = if (isLyricsZoomed) 2 else if (playback.paused) 0 else 1,
                            transitionSpec = {
                                (fadeIn(tween(150)) + scaleIn(
                                    spring(dampingRatio = 0.72f, stiffness = 420f),
                                    initialScale = 0.72f,
                                )).togetherWith(
                                    fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.78f),
                                )
                            },
                            label = "npMiniAction",
                        ) { mode ->
                            when (mode) {
                                2 -> Icon(
                                    imageVector = Icons.Rounded.CloseFullscreen,
                                    contentDescription = if (isEn) "Exit full lyrics" else "Keluar layar penuh",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                                0 -> Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Putar",
                                    tint = Color(0xFF0E1014),
                                    modifier = Modifier.size(20.dp),
                                )
                                else -> Icon(
                                    imageVector = Icons.Rounded.Pause,
                                    contentDescription = "Jeda",
                                    tint = Color(0xFF0E1014),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }

            // --- Smooth Animated Tab Content ---
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val enterSlide = slideInHorizontally(tween(260, easing = SelaEaseOut)) { w ->
                        if (forward) w / 10 else -w / 10
                    }
                    val exitSlide = slideOutHorizontally(tween(190, easing = SelaEaseOut)) { w ->
                        if (forward) -w / 14 else w / 14
                    }
                    (fadeIn(tween(230, easing = SelaEaseOut)) + enterSlide)
                        .togetherWith(fadeOut(tween(160)) + exitSlide)
                },
                label = "npTabTransition",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { tab ->
                when (tab) {
                    MobileNpTab.PLAYER -> PlayerTabContent(
                        vm = vm,
                        track = track,
                        smoothSec = playback.positionSec,
                        swipeX = swipeX,
                        isFullBleedArt = isFullBleedArt,
                        onOpenChannel = onOpenChannel,
                        onOpenSleepTimer = onOpenSleepTimer,
                        onOpenStats = { showStatsSheet = true },
                    )
                    MobileNpTab.LYRICS -> LyricsTabContent(
                        vm = vm,
                        track = track,
                        lyrics = lyrics,
                        isZoomed = isLyricsZoomed,
                        onToggleZoom = { lyricsZoomed = !lyricsZoomed },
                    )
                    MobileNpTab.COMMENTS -> CommentsTabContent(
                        vm = vm,
                        comments = comments,
                        loading = commentsLoading,
                    )
                    MobileNpTab.QUEUE -> QueueTabContent(
                        vm = vm,
                        queue = queue,
                        activeEntryId = playback.entryId,
                        isPlaying = playback.isPlaying,
                        autoplay = playback.autoplay,
                        repeat = playback.repeat,
                    )
                }
            }

            // --- BOTTOM 4-Tab Draggable Liquid Glass Capsule Pill ---
            AnimatedVisibility(
                visible = !isLyricsZoomed,
                enter = expandVertically(tween(240, easing = SelaEaseOut)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(200, easing = SelaEaseOut)) + fadeOut(tween(140)),
            ) {
                Box(modifier = Modifier.padding(top = 10.dp)) {
                    NowPlayingLiquidTabBar(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                    )
                }
            }
        }
        }
    }

    if (showOptionsSheet) {
        NowPlayingOptionsSheet(
            vm = vm,
            track = track,
            isEn = isEn,
            onDismiss = { showOptionsSheet = false },
            onOpenStats = {
                showOptionsSheet = false
                showStatsSheet = true
            },
            onOpenAudioFx = {
                showOptionsSheet = false
                showAudioFxSheet = true
            },
            onOpenDriveMode = {
                showOptionsSheet = false
                onOpenDriveMode()
            },
            onOpenTogether = {
                showOptionsSheet = false
                showTogetherSheet = true
            },
            onOpenFullTrackMenu = {
                showOptionsSheet = false
                onTrackMenu(track)
            },
        )
    }

    if (showTogetherSheet) {
        ListenTogetherSheet(
            vm = vm,
            isEn = isEn,
            onDismiss = { showTogetherSheet = false },
        )
    }

    if (showStatsSheet) {
        playback.streamStats?.let { st ->
            StatsForNerdsSheet(
                stats = st,
                isEn = isEn,
                vm = vm,
                track = track,
                durationSec = playback.durationSec.toInt().takeIf { it > 0 },
                onDismiss = { showStatsSheet = false },
            )
        }
    }

    if (showAudioFxSheet) {
        AudioFxBottomSheet(
            vm = vm,
            onDismiss = { showAudioFxSheet = false },
        )
    }
}

@Composable
private fun NowPlayingLiquidTabBar(
    activeTab: MobileNpTab,
    onSelectTab: (MobileNpTab) -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val tabs = MobileNpTab.entries
    val tabCount = tabs.size
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val viewConfig = LocalViewConfiguration.current

    val latestTab by rememberUpdatedState(activeTab)
    val latestOnSelect by rememberUpdatedState(onSelectTab)

    val pillPos = remember { Animatable(activeTab.ordinal.toFloat()) }
    var isDragging by remember { mutableStateOf(false) }
    var isSettling by remember { mutableStateOf(false) }
    var barWidthPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(activeTab.ordinal) {
        if (!isDragging && !isSettling) {
            pillPos.animateTo(
                targetValue = activeTab.ordinal.toFloat(),
                animationSpec = spring(dampingRatio = 0.74f, stiffness = 480f),
            )
        }
    }

    val liftScale by animateFloatAsState(
        targetValue = if (isDragging) 1.07f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
        label = "npPillLift",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .selaGlowGlass(shape = remember { ContinuousCornerShape(percent = 50) }, accentGlow = true, alpha = 0.58f, backdropBlur = true)
            .padding(4.dp)
            .onSizeChanged { barWidthPx = it.width.toFloat() }
            .pointerInput(Unit) {
                val touchSlop = viewConfig.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = barWidthPx
                    if (w <= 0f) return@awaitEachGesture
                    val slotWidth = w / tabCount
                    var draggingNow = false
                    var totalDx = 0f
                    var lastX = down.position.x
                    var lastHaptic = (down.position.x / slotWidth).toInt().coerceIn(0, tabCount - 1)
                    var lastDeltaX = 0f

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            val target = if (draggingNow) {
                                val rawSlot = pillPos.value + (lastDeltaX / slotWidth * 0.45f).coerceIn(-0.45f, 0.45f)
                                rawSlot.roundToInt().coerceIn(0, tabCount - 1)
                            } else {
                                (down.position.x / slotWidth).toInt().coerceIn(0, tabCount - 1)
                            }
                            isDragging = false
                            isSettling = true
                            scope.launch {
                                try {
                                    pillPos.animateTo(
                                        targetValue = target.toFloat(),
                                        animationSpec = spring(dampingRatio = 0.74f, stiffness = 520f),
                                    )
                                    if (tabs[target] != latestTab) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        latestOnSelect(tabs[target])
                                    }
                                } finally {
                                    isSettling = false
                                }
                            }
                            break
                        }

                        val dx = change.position.x - lastX
                        lastX = change.position.x
                        totalDx += dx
                        lastDeltaX = dx

                        if (!draggingNow && abs(totalDx) > touchSlop * 0.65f) {
                            draggingNow = true
                            isDragging = true
                            isSettling = false
                            val startSlot = ((change.position.x / slotWidth) - 0.5f).coerceIn(0f, (tabCount - 1).toFloat())
                            lastHaptic = startSlot.roundToInt().coerceIn(0, tabCount - 1)
                            scope.launch { pillPos.snapTo(startSlot) }
                        }

                        if (draggingNow) {
                            change.consume()
                            val nextPos = ((change.position.x / slotWidth) - 0.5f)
                                .coerceIn(0f, (tabCount - 1).toFloat())
                            val hovered = nextPos.roundToInt().coerceIn(0, tabCount - 1)
                            if (hovered != lastHaptic) {
                                lastHaptic = hovered
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            scope.launch { pillPos.snapTo(nextPos) }
                        }
                    }
                }
            },
    ) {
        if (barWidthPx > 0f) {
            val slotWidthPx = barWidthPx / tabCount
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(1f / tabCount)
                    .graphicsLayer {
                        translationX = pillPos.value * slotWidthPx
                        scaleX = liftScale
                        scaleY = liftScale
                    }
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = if (isDragging) 0.42f else 0.28f),
                                Color.White.copy(alpha = if (isDragging) 0.18f else 0.12f),
                                tokens.accent.copy(alpha = 0.16f),
                            ),
                        ),
                    )
                    .border(
                        1.1.dp,
                        Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = if (isDragging) 0.76f else 0.54f),
                                Color.White.copy(alpha = 0.18f),
                            ),
                        ),
                        CircleShape,
                    ),
            )
        }

        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { idx, tab ->
                val proximity = (1f - abs(pillPos.value - idx)).coerceIn(0f, 1f)
                val active = proximity > 0.55f || (!isDragging && !isSettling && activeTab == tab)
                val fg by animateColorAsState(
                    targetValue = if (active) Color.White else Color.White.copy(alpha = 0.64f),
                    animationSpec = tween(140),
                    label = "npTabFg_$idx",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = fg,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = tab.label,
                        color = fg,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@UnstableApi
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NowPlayingOptionsSheet(
    vm: SelaViewModel,
    track: Track,
    isEn: Boolean,
    onDismiss: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenAudioFx: () -> Unit,
    onOpenDriveMode: () -> Unit,
    onOpenTogether: () -> Unit,
    onOpenFullTrackMenu: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val playback by vm.playback.collectAsState()
    val together by vm.togetherState.collectAsState()
    val loopA by vm.abLoopA.collectAsState()
    val loopB by vm.abLoopB.collectAsState()
    val eqPreset by vm.eqPreset.collectAsState()
    val audioVibe by vm.audioVibe.collectAsState()
    val playbackSpeed by vm.playbackSpeed.collectAsState()
    val disliked = !track.isLocal && vm.isDisliked(track.id)

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF511131A),
        contentColor = Color.White,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (isEn) "Playback & Audio Options" else "Opsi Pemutaran & Audio",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )

            // 1. Listen Together (Dengar Bareng)
            NpOptionRow(
                icon = Icons.Rounded.Groups,
                title = if (isEn) "Listen Together" else "Dengar Bareng",
                subtitle = if (together.active) {
                    "${together.roomCode} · ${together.listeners.size} ${if (isEn) "listeners" else "pendengar"}"
                } else {
                    if (isEn) "Join a Sela Desktop room in real time" else "Gabung room Sela Desktop secara real-time"
                },
                accent = if (together.active) Color(0xFF6EE7B7) else tokens.accent,
                onClick = onOpenTogether,
            )

            // 2. Quality / Lossless Stream Switcher
            playback.streamStats?.let { st ->
                NpOptionRow(
                    icon = Icons.Rounded.HighQuality,
                    title = if (isEn) "Audio Quality & Stream Source" else "Kualitas Audio & Sumber Stream",
                    subtitle = "${st.shortBadge} · ${st.sourceName}",
                    accent = if (st.isLossless) Color(0xFF6EE7B7) else tokens.accent,
                    onClick = onOpenStats,
                )
            }

            // 3. Audio FX / EQ / Speed
            val fxSummary = buildList {
                if (eqPreset != "flat") add("EQ: $eqPreset")
                if (audioVibe != "normal") add(audioVibe)
                if (playbackSpeed != 1.0f) add(String.format(Locale.US, "%.2gx", playbackSpeed))
            }.joinToString(" · ").ifBlank { if (isEn) "Equalizer, Bass, Speed & Vibes" else "Equalizer, Bass, Kecepatan & Nuansa" }
            NpOptionRow(
                icon = Icons.Rounded.Tune,
                title = "Audio FX & Equalizer",
                subtitle = fxSummary,
                accent = tokens.accent,
                onClick = onOpenAudioFx,
            )

            // 4. Focus Mode Quick Tile
            NpOptionRow(
                icon = Icons.Rounded.DirectionsCar,
                title = if (isEn) "Focus Mode" else "Mode Fokus",
                subtitle = if (isEn) "Simplified large controls for driving or focus" else "Kontrol besar sederhana saat berkendara atau fokus",
                accent = tokens.accent,
                onClick = onOpenDriveMode,
            )

            // 5. A-B Loop Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selaGlowGlass(shape = RoundedCornerShape(16.dp), accentGlow = false, alpha = 0.58f)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Repeat, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(20.dp))
                    Column {
                        Text("A–B Loop", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            text = if (loopA != null || loopB != null) {
                                "${loopA?.let { formatClockSec(it) } ?: "--"} → ${loopB?.let { formatClockSec(it) } ?: "--"}"
                            } else {
                                if (isEn) "Repeat a section of the song" else "Ulangi bagian tertentu lagu"
                            },
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 11.5.sp,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    AbLoopChip(
                        label = if (loopA != null) "A" else "Set A",
                        active = loopA != null,
                        onClick = { vm.setLoopA() },
                    )
                    AbLoopChip(
                        label = if (loopB != null) "B" else "Set B",
                        active = loopB != null,
                        onClick = { vm.setLoopB() },
                    )
                    if (loopA != null || loopB != null) {
                        AbLoopChip(
                            label = "Reset",
                            active = false,
                            onClick = { vm.clearAbLoop() },
                        )
                    }
                }
            }

            // 6. Quick Actions Grid: Radio + Offline + Dislike
            if (!track.isLocal) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NpQuickTile(
                        icon = Icons.Rounded.Radio,
                        label = "Radio",
                        active = false,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onDismiss()
                            vm.startSongRadio(track)
                        },
                    )
                    NpQuickTile(
                        icon = Icons.Rounded.DownloadForOffline,
                        label = "Offline",
                        active = false,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onDismiss()
                            vm.saveOffline(track)
                        },
                    )
                    NpQuickTile(
                        icon = if (disliked) Icons.Rounded.ThumbDown else Icons.Rounded.ThumbDownOffAlt,
                        label = if (isEn) "Dislike" else "Kurangi",
                        active = disliked,
                        modifier = Modifier.weight(1f),
                        onClick = { vm.toggleDislike(track) },
                    )
                }
            }

            // 7. Full Track Menu (Add to Playlist, Channel, Queue, Block)
            NpOptionRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                title = if (isEn) "More Song Actions" else "Menu Lagu Lainnya",
                subtitle = if (isEn) "Add to playlist, view artist channel, queue & block" else "Tambah ke playlist, lihat channel, antrean & blokir",
                accent = Color.White,
                onClick = onOpenFullTrackMenu,
            )
        }
    }
}

@Composable
private fun NpOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selaGlowGlass(shape = RoundedCornerShape(16.dp), accentGlow = false, alpha = 0.58f)
            .selaClickable(pressedScale = 0.98f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun NpQuickTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    Column(
        modifier = modifier
            .selaGlowGlass(shape = RoundedCornerShape(16.dp), accentGlow = active, alpha = 0.58f)
            .selaClickable(pressedScale = 0.94f, onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) tokens.accent else Color.White,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            color = if (active) tokens.accent else Color.White.copy(alpha = 0.88f),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@UnstableApi
@Composable
private fun PlayerTabContent(
    vm: SelaViewModel,
    track: Track,
    smoothSec: Double,
    swipeX: Animatable<Float, AnimationVector1D>,
    isFullBleedArt: Boolean,
    onOpenChannel: (String, String?) -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenStats: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val playback by vm.playback.collectAsState()
    val sleepLeft by vm.sleepRemainingSec.collectAsState()
    val sleepEnd by vm.sleepEndOfTrack.collectAsState()
    val coverStyle = tokens.appearance.coverStyle
    val scope = rememberCoroutineScope()

    val artScale by animateFloatAsState(
        targetValue = if (playback.isPlaying || !tokens.appearance.animations) 1f else 0.95f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
        label = "artBreath",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // --- Upper Immersive Artwork / Swipe-to-Skip Stage (Full-Bleed or Vinyl/Disc!) ---
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(track.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val x = swipeX.value
                            scope.launch {
                                when {
                                    x < -115f -> {
                                        swipeX.animateTo(-420f, tween(160, easing = SelaEaseOut))
                                        vm.skipNext()
                                        swipeX.snapTo(0f)
                                    }
                                    x > 115f -> {
                                        swipeX.animateTo(420f, tween(160, easing = SelaEaseOut))
                                        vm.skipPrevious()
                                        swipeX.snapTo(0f)
                                    }
                                    else -> {
                                        swipeX.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
                                        )
                                    }
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch { swipeX.animateTo(0f, spring()) }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            scope.launch {
                                swipeX.snapTo((swipeX.value + dragAmount).coerceIn(-300f, 300f))
                            }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            val dragFrac = (abs(swipeX.value) / 130f).coerceIn(0f, 1f)
            if (swipeX.value > 14f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 6.dp)
                        .size(46.dp)
                        .graphicsLayer {
                            alpha = dragFrac
                            scaleX = 0.78f + 0.22f * dragFrac
                            scaleY = 0.78f + 0.22f * dragFrac
                        }
                        .selaGlowGlass(shape = CircleShape, accentGlow = true, alpha = 0.54f),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
            if (swipeX.value < -14f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 6.dp)
                        .size(46.dp)
                        .graphicsLayer {
                            alpha = dragFrac
                            scaleX = 0.78f + 0.22f * dragFrac
                            scaleY = 0.78f + 0.22f * dragFrac
                        }
                        .selaGlowGlass(shape = CircleShape, accentGlow = true, alpha = 0.54f),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }

            // When in Vinyl or Disc mode, render it gracefully centered; when full-bleed rounded mode,
            // the full-bleed hero artwork behind shines through cleanly with zero box clutter!
            if (!isFullBleedArt) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.84f)
                        .widthIn(max = 320.dp)
                        .aspectRatio(1f)
                        .graphicsLayer {
                            val dragProgress = (abs(swipeX.value) / 420f).coerceIn(0f, 1f)
                            translationX = swipeX.value
                            rotationZ = swipeX.value / 42f
                            val s = artScale * (1f - dragProgress * 0.08f)
                            scaleX = s
                            scaleY = s
                            alpha = 1f - dragProgress * 0.35f
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    when (coverStyle) {
                        "vinyl" -> SelaVinylSleeve(
                            artworkUrl = track.artworkUrl,
                            isPlaying = playback.isPlaying,
                            modifier = Modifier.fillMaxSize(),
                        )
                        "rounded" -> SelaArtwork(
                            url = track.artworkUrl,
                            cornerRadius = 14.dp,
                            cropYoutubeBars = false,
                            modifier = Modifier
                                .fillMaxSize()
                                .shadow(22.dp, RoundedCornerShape(14.dp))
                                .clip(RoundedCornerShape(14.dp)),
                        )
                        else -> SelaVinylDisc(
                            artworkUrl = track.artworkUrl,
                            isPlaying = playback.isPlaying,
                            showTonearm = true,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        // --- Clean Apple Music / BitChord Lower Control Deck (ZERO Middle Clutter!) ---
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Title + Artist on left, sleek Liquid Glass Like & Sleep Timer buttons on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.45f),
                                offset = Offset(0f, 1.5f),
                                blurRadius = 8f,
                            ),
                        ),
                        color = Color.White,
                        fontSize = 22.sp,
                        lineHeight = 27.sp,
                        letterSpacing = (-0.3).sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    val artist = track.channel ?: "YouTube Music"
                    Text(
                        text = if (!track.isLocal && !track.channel.isNullOrBlank()) "$artist ›" else artist,
                        color = Color.White.copy(alpha = 0.74f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(enabled = !track.isLocal && !track.channel.isNullOrBlank()) {
                            onOpenChannel(artist, track.id)
                        },
                    )
                }

                Spacer(Modifier.width(12.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!track.isLocal) {
                        val liked = vm.isLiked(track.id)
                        NpFeedbackCircleBtn(
                            icon = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "Suka",
                            active = liked,
                            onClick = { vm.toggleLike(track) },
                        )
                    }
                    val timerActive = sleepLeft != null || sleepEnd
                    NpFeedbackCircleBtn(
                        icon = Icons.Rounded.Bedtime,
                        contentDescription = "Sleep Timer",
                        active = timerActive,
                        onClick = onOpenSleepTimer,
                    )
                }
            }

            // Scrubber + Elapsed | Subtle Quality Indicator (Tap to Switch Stream) | Duration
            Column(modifier = Modifier.fillMaxWidth()) {
                val frac = if (playback.durationSec > 0) (smoothSec / playback.durationSec).toFloat().coerceIn(0f, 1f) else 0f
                SelaScrubber(
                    progress = frac,
                    style = tokens.appearance.scrubberStyle,
                    accent = Color.White,
                    onSeek = { f ->
                        if (playback.durationSec > 0) vm.seekTo(f * playback.durationSec)
                    },
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatClockSec(smoothSec),
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    playback.streamStats?.let { st ->
                        val label = when {
                            st.isLossless -> "LOSSLESS"
                            st.kbps != null && st.kbps >= 256 -> "HI-FI"
                            else -> st.codec
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (st.isLossless) Color(0xFF34D399).copy(alpha = 0.16f)
                                    else Color.White.copy(alpha = 0.10f),
                                )
                                .border(
                                    0.8.dp,
                                    if (st.isLossless) Color(0xFF6EE7B7).copy(alpha = 0.45f)
                                    else Color.White.copy(alpha = 0.18f),
                                    CircleShape,
                                )
                                .selaClickable(pressedScale = 0.92f, onClick = onOpenStats)
                                .padding(horizontal = 9.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = label,
                                color = if (st.isLossless) Color(0xFF6EE7B7) else Color.White.copy(alpha = 0.78f),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                            )
                        }
                    }
                    Text(
                        text = formatClockSec(playback.durationSec),
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            // Sleek Apple Liquid Glass Pill Transport Bar with subtle BitChord breathing scale
            val transportScale by animateFloatAsState(
                targetValue = if (playback.isPlaying && tokens.appearance.animations) 1.012f else 1f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessLow),
                label = "transportBreath",
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = transportScale
                        scaleY = transportScale
                    }
                    .selaGlowGlass(shape = CircleShape, accentGlow = true, alpha = 0.56f)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .selaClickable(pressedScale = 0.86f) { vm.shuffleQueue() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Shuffle, contentDescription = "Acak", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(20.dp))
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .selaClickable(pressedScale = 0.86f) { vm.skipPrevious() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Sebelumnya", tint = Color.White, modifier = Modifier.size(30.dp))
                }
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .drawBehind {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(Color.White.copy(alpha = 0.34f), Color.Transparent),
                                ),
                                radius = size.maxDimension * 0.92f,
                            )
                        }
                        .clip(CircleShape)
                        .background(Color.White)
                        .selaClickable(pressedScale = 0.90f) { vm.togglePlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (playback.loading) {
                        CircularProgressIndicator(color = Color(0xFF0E1014), strokeWidth = 2.5.dp, modifier = Modifier.size(24.dp))
                    } else {
                        AnimatedContent(
                            targetState = playback.paused,
                            transitionSpec = {
                                (fadeIn(tween(150)) + scaleIn(
                                    spring(dampingRatio = 0.68f, stiffness = 420f),
                                    initialScale = 0.70f,
                                )).togetherWith(
                                    fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.76f),
                                )
                            },
                            label = "npPlayPause",
                        ) { isPaused ->
                            Icon(
                                imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = "Putar/Jeda",
                                tint = Color(0xFF0E1014),
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .selaClickable(pressedScale = 0.86f) { vm.skipNext() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Berikutnya", tint = Color.White, modifier = Modifier.size(30.dp))
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .selaClickable(pressedScale = 0.86f) { vm.cycleRepeat() },
                    contentAlignment = Alignment.Center,
                ) {
                    val repIcon = if (playback.repeat == "song") Icons.Rounded.RepeatOne else Icons.Rounded.Repeat
                    val repTint = if (playback.repeat == "off") Color.White.copy(alpha = 0.72f) else tokens.accent
                    Icon(repIcon, contentDescription = "Ulang", tint = repTint, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun NpFeedbackCircleBtn(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val tint by animateColorAsState(
        targetValue = if (active) tokens.accent else Color.White.copy(alpha = 0.86f),
        animationSpec = tween(180),
        label = "fbTint",
    )
    Box(
        modifier = Modifier
            .size(38.dp)
            .selaGlowGlass(shape = CircleShape, accentGlow = active, alpha = if (active) 0.62f else 0.48f)
            .selaClickable(pressedScale = 0.88f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun AbLoopChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) tokens.accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.09f))
            .border(1.dp, if (active) tokens.accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.16f), CircleShape)
            .selaClickable(pressedScale = 0.92f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = if (active) tokens.accent else Color.White.copy(alpha = 0.82f),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun BitChordInterludeDots(progress: Float) {
    Row(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until 3) {
            val dotStart = i / 3f
            val dotEnd = (i + 1) / 3f
            val lit = ((progress - dotStart) / (dotEnd - dotStart)).coerceIn(0f, 1f)
            val scale = 0.76f + 0.30f * lit
            val alpha = 0.25f + 0.75f * lit
            Box(
                modifier = Modifier
                    .size(11.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    }
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

private val BitChordLyricEasing = CubicBezierEasing(0.41f, 0f, 0.12f, 0.99f)

@UnstableApi
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricsTabContent(
    vm: SelaViewModel,
    track: Track,
    lyrics: app.sela.android.model.LyricState,
    isZoomed: Boolean,
    onToggleZoom: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val playback by vm.playback.collectAsState()
    var smoothSec by remember(track.id) { mutableDoubleStateOf(playback.positionSec) }
    val hasActiveWordTiming = remember(lyrics.lines) { lyrics.lines.any { it.words.isNotEmpty() } }
    LaunchedEffect(playback.positionSec, playback.paused, track.id, hasActiveWordTiming) {
        smoothSec = playback.positionSec
        if (!playback.paused) {
            val startPos = playback.positionSec
            val startNanos = System.nanoTime()
            val stepMs = if (hasActiveWordTiming) 50L else 120L
            while (true) {
                delay(stepMs)
                smoothSec = startPos + (System.nanoTime() - startNanos) / 1_000_000_000.0
            }
        }
    }
    val offsetSec by vm.lyricOffsetSec.collectAsState()
    val translations by vm.lyricTranslations.collectAsState()
    val translateEnabled by vm.lyricTranslateEnabled.collectAsState()
    val translating by vm.lyricTranslating.collectAsState()
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    var showSearchDialog by remember { mutableStateOf(false) }
    var showLyricToolsSheet by remember { mutableStateOf(false) }
    var manualBrowsing by remember(track.id) { mutableStateOf(false) }
    var didInitialSync by remember(track.id, lyrics.lines.size) { mutableStateOf(false) }

    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(isDragged) {
        if (isDragged) manualBrowsing = true
    }
    LaunchedEffect(isDragged, manualBrowsing) {
        if (!isDragged && manualBrowsing) {
            delay(4000L)
            manualBrowsing = false
        }
    }

    val effectiveSec = smoothSec + offsetSec
    val activeIndex = remember(lyrics.lines, effectiveSec) {
        if (!lyrics.synced) -1
        else {
            var idx = -1
            for (i in lyrics.lines.indices) {
                val t = lyrics.lines[i].time ?: continue
                if (effectiveSec + 0.08 >= t) idx = i else break
            }
            idx
        }
    }
    // BitChord scroll-lead anticipation: start gliding ~340ms before the next line arrives
    val scrollIndex = remember(lyrics.lines, effectiveSec) {
        if (!lyrics.synced) -1
        else {
            var idx = -1
            for (i in lyrics.lines.indices) {
                val t = lyrics.lines[i].time ?: continue
                if (effectiveSec + 0.34 >= t) idx = i else break
            }
            idx
        }
    }

    // Detect instrumental intro before first line (> 3s) for BitChord 3-dot pulse indicator
    val firstLineTime = lyrics.lines.firstOrNull()?.time
    val inIntroGap = lyrics.synced && firstLineTime != null && firstLineTime > 3.0 && effectiveSec < firstLineTime - 0.3

    Column(modifier = Modifier.fillMaxSize()) {
        // --- BitChord / Apple Music Kinetic Lyrics Stage ---
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val viewportPx = constraints.maxHeight
            val targetAnchorPx = (viewportPx * 0.28f).toInt()

            LaunchedEffect(scrollIndex, manualBrowsing, lyrics.lines.size, viewportPx, inIntroGap) {
                if (!manualBrowsing && scrollIndex >= 0 && scrollIndex < lyrics.lines.size && viewportPx > 0) {
                    val targetListIndex = if (inIntroGap) scrollIndex + 1 else scrollIndex
                    if (!didInitialSync) {
                        // Wait one frame so AnimatedContent / LazyColumn finishes initial layout
                        // when switching back from Comments, Queue, or Player tabs.
                        kotlinx.coroutines.delay(32L)
                        listState.scrollToItem(index = targetListIndex, scrollOffset = -targetAnchorPx)
                        didInitialSync = true
                    } else {
                        val visible = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetListIndex }
                        if (visible != null) {
                            val delta = (visible.offset - targetAnchorPx).toFloat()
                            if (abs(delta) > 3f) {
                                listState.animateScrollBy(
                                    value = delta,
                                    animationSpec = tween(durationMillis = 440, easing = BitChordLyricEasing),
                                )
                            }
                        } else {
                            listState.animateScrollToItem(index = targetListIndex, scrollOffset = -targetAnchorPx)
                        }
                    }
                }
            }

            if (lyrics.status == "loading") {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = tokens.accent)
                        Spacer(Modifier.height(10.dp))
                        Text("Mencari lirik sinkron…", color = Color.White.copy(alpha = 0.78f), fontSize = 13.5.sp)
                    }
                }
            } else if (lyrics.lines.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Lyrics, contentDescription = null, tint = tokens.accent.copy(alpha = 0.78f), modifier = Modifier.size(44.dp))
                        Text("Lirik belum ditemukan otomatis.", color = Color.White.copy(alpha = 0.78f), fontSize = 14.5.sp)
                        Button(
                            onClick = { showSearchDialog = true },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF0E1014)),
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Cari Lirik Manual", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    0.08f to Color.Black,
                                    0.84f to Color.Black,
                                    1.0f to Color.Transparent,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        },
                    contentPadding = PaddingValues(
                        start = 6.dp,
                        end = 6.dp,
                        top = if (isZoomed) 32.dp else 24.dp,
                        bottom = if (isZoomed) 80.dp else 160.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    if (inIntroGap) {
                        item(key = "intro_dots") {
                            val progress = (effectiveSec / firstLineTime).toFloat().coerceIn(0f, 1f)
                            BitChordInterludeDots(progress = progress)
                        }
                    }
                    itemsIndexed(lyrics.lines, key = { idx, _ -> "ly_$idx" }) { idx, line ->
                        val isActive = idx == activeIndex
                        val introMode = lyrics.synced && activeIndex < 0
                        val dist = if (lyrics.synced) {
                            if (activeIndex >= 0) abs(idx - activeIndex) else idx
                        } else 0
                        val targetAlpha = when {
                            !lyrics.synced -> 0.90f
                            manualBrowsing -> if (isActive) 1f else 0.80f
                            isActive -> 1f
                            introMode && dist == 0 -> 0.88f
                            introMode && dist == 1 -> 0.62f
                            introMode && dist == 2 -> 0.42f
                            dist == 1 -> 0.56f
                            dist == 2 -> 0.36f
                            else -> 0.22f
                        }
                        val targetScale = when {
                            !lyrics.synced -> 1f
                            manualBrowsing -> if (isActive) 1.02f else 0.98f
                            isActive -> 1.03f
                            introMode && dist == 0 -> 1f
                            else -> 0.965f
                        }
                        val targetBlur = when {
                            !lyrics.synced || manualBrowsing || isActive || tokens.appearance.liteGlass -> 0f
                            introMode && dist <= 1 -> 0f
                            introMode && dist == 2 -> 1.2f
                            dist == 1 -> 1.2f
                            dist == 2 -> 2.3f
                            else -> 3.3f
                        }
                        val animAlpha by animateFloatAsState(
                            targetValue = targetAlpha,
                            animationSpec = tween(320, easing = BitChordLyricEasing),
                            label = "lyAlpha",
                        )
                        val animScale by animateFloatAsState(
                            targetValue = targetScale,
                            animationSpec = tween(340, easing = BitChordLyricEasing),
                            label = "lyScale",
                        )
                        // Quantized blur disabled while dragging/browsing to prevent RenderEffect thrashing & scroll jank
                        val blurDp = if (manualBrowsing || isDragged || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                            0f
                        } else when {
                            targetBlur >= 2.8f -> 2.4f
                            targetBlur >= 1.5f -> 1.4f
                            targetBlur >= 0.8f -> 0.8f
                            else -> 0f
                        }
                        val tr = translations.getOrNull(idx)
                        val activeStyle = TextStyle(
                            fontSize = if (isZoomed) 30.sp else 27.sp,
                            lineHeight = if (isZoomed) 39.sp else 35.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.2).sp,
                            shadow = if (isActive) {
                                Shadow(
                                    color = Color.White.copy(alpha = 0.36f),
                                    offset = Offset.Zero,
                                    blurRadius = 18f,
                                )
                            } else null,
                        )
                        val inactiveStyle = TextStyle(
                            fontSize = if (isZoomed) 25.sp else 23.sp,
                            lineHeight = if (isZoomed) 33.sp else 30.sp,
                            fontWeight = FontWeight.Bold,
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    alpha = animAlpha
                                    scaleX = animScale
                                    scaleY = animScale
                                    transformOrigin = TransformOrigin(0f, 0.5f)
                                }
                                .then(
                                    if (blurDp > 0.1f) {
                                        Modifier.blur(blurDp.dp, BlurredEdgeTreatment.Unbounded)
                                    } else {
                                        Modifier
                                    },
                                )
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = line.time != null) {
                                    manualBrowsing = false
                                    line.time?.let { vm.seekTo(it) }
                                }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                        ) {
                            if (isActive && line.words.isNotEmpty()) {
                                val styled = buildAnnotatedString {
                                    line.words.forEach { w ->
                                        val wordDur = (w.end - w.time).coerceAtLeast(0.12)
                                        val p = ((effectiveSec - w.time) / wordDur).toFloat().coerceIn(0f, 1f)
                                        val wordAlpha = 0.42f + 0.58f * p
                                        withStyle(
                                            SpanStyle(
                                                color = Color.White.copy(alpha = wordAlpha),
                                                fontWeight = FontWeight.ExtraBold,
                                                shadow = if (p > 0.25f) {
                                                    Shadow(
                                                        color = Color.White.copy(alpha = 0.42f * p),
                                                        offset = Offset.Zero,
                                                        blurRadius = 16f,
                                                    )
                                                } else null,
                                            ),
                                        ) {
                                            append(w.text)
                                        }
                                    }
                                }
                                Text(text = styled, style = activeStyle)
                            } else {
                                Text(
                                    text = line.text,
                                    color = Color.White,
                                    style = if (isActive) activeStyle else inactiveStyle,
                                )
                            }
                            if (translateEnabled && tr != null) {
                                if (!tr.romanized.isNullOrBlank()) {
                                    Text(
                                        text = tr.romanized,
                                        color = tokens.accent.copy(alpha = if (isActive) 0.95f else 0.65f),
                                        fontSize = 13.5.sp,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                                if (tr.translated.isNotBlank() && tr.translated != line.text) {
                                    Text(
                                        text = tr.translated,
                                        color = Color.White.copy(alpha = if (isActive) 0.82f else 0.52f),
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // --- Minimal Aesthetic Floating Liquid Glass Lyric Controls (Hidden when zoomed!) ---
        AnimatedVisibility(
            visible = !isZoomed,
            enter = expandVertically(tween(220, easing = SelaEaseOut)) + fadeIn(tween(190)),
            exit = shrinkVertically(tween(180, easing = SelaEaseOut)) + fadeOut(tween(140)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .selaGlowGlass(shape = CircleShape, accentGlow = true, alpha = 0.52f)
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (translateEnabled) tokens.accent.copy(alpha = 0.28f) else Color.Transparent)
                            .selaClickable(pressedScale = 0.88f) { vm.toggleLyricTranslation() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Translate,
                            contentDescription = "Terjemah",
                            tint = if (translateEnabled) tokens.accent else Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (offsetSec != 0.0) tokens.accent.copy(alpha = 0.24f) else Color.Transparent)
                            .selaClickable(pressedScale = 0.88f) { showLyricToolsSheet = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Pengaturan Lirik",
                            tint = if (offsetSec != 0.0) tokens.accent else Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .selaClickable(pressedScale = 0.88f, onClick = onToggleZoom),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Perbesar Lirik",
                            tint = Color.White.copy(alpha = 0.88f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }

    if (showLyricToolsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showLyricToolsSheet = false },
            containerColor = Color(0xF511131A),
            contentColor = Color.White,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Pengaturan & Sinkronisasi Lirik", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)

                // Sync Offset Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selaGlowGlass(shape = RoundedCornerShape(16.dp), accentGlow = false, alpha = 0.56f)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text("Sinkronisasi Waktu", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            String.format(Locale.US, "Offset: %+.2fs", offsetSec),
                            color = if (offsetSec != 0.0) tokens.accent else Color.White.copy(alpha = 0.6f),
                            fontSize = 12.sp,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AbLoopChip(label = "-0.25s", active = false) { vm.adjustLyricOffset(-0.25) }
                        AbLoopChip(label = "Reset", active = offsetSec != 0.0) { vm.resetLyricOffset() }
                        AbLoopChip(label = "+0.25s", active = false) { vm.adjustLyricOffset(0.25) }
                    }
                }

                // Provider Selector
                if (lyrics.providers.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Sumber Lirik", color = Color.White.copy(alpha = 0.68f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(lyrics.providers, key = { "lp_${it.id}" }) { prov ->
                                AbLoopChip(
                                    label = prov.label,
                                    active = lyrics.provider == prov.id,
                                    onClick = { vm.selectLyricProvider(track.id, prov.id) },
                                )
                            }
                        }
                    }
                }

                // Quick actions: Cari Manual, Salin
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    NpQuickTile(
                        icon = Icons.Rounded.Search,
                        label = "Cari Manual",
                        active = false,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showLyricToolsSheet = false
                            showSearchDialog = true
                        },
                    )
                    if (lyrics.lines.isNotEmpty()) {
                        NpQuickTile(
                            icon = Icons.Rounded.ContentCopy,
                            label = "Salin",
                            active = false,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val all = lyrics.lines.joinToString("\n") { it.text }
                                clipboard.setText(AnnotatedString(all))
                                vm.showToast("Lirik disalin ke clipboard")
                                showLyricToolsSheet = false
                            },
                        )
                    }
                }
            }
        }
    }

    if (showSearchDialog) {
        var titleIn by remember { mutableStateOf(track.title) }
        var artistIn by remember { mutableStateOf(track.channel ?: "") }
        AlertDialog(
            onDismissRequest = { showSearchDialog = false },
            containerColor = tokens.surface,
            title = { Text("Cari Lirik Manual", fontWeight = FontWeight.Bold, color = tokens.text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = titleIn, onValueChange = { titleIn = it }, label = { Text("Judul lagu") }, singleLine = true)
                    OutlinedTextField(value = artistIn, onValueChange = { artistIn = it }, label = { Text("Nama artis") }, singleLine = true)
                }
            },
            dismissButton = { TextButton(onClick = { showSearchDialog = false }) { Text("Batal") } },
            confirmButton = {
                Button(
                    onClick = {
                        if (titleIn.isNotBlank()) {
                            vm.searchLyricsOverride(track.id, titleIn, artistIn)
                            showSearchDialog = false
                        }
                    },
                    shape = CircleShape,
                ) { Text("Cari") }
            },
        )
    }
}

@Composable
private fun SmallPillBtn(
    icon: ImageVector?,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) tokens.accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.06f))
            .border(1.dp, if (active) tokens.accent else Color.White.copy(alpha = 0.11f), CircleShape)
            .selaClickable(pressedScale = 0.92f, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (active) tokens.accent else Color.White.copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = label,
            color = if (active) tokens.accent else Color.White.copy(alpha = 0.85f),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@UnstableApi
@Composable
private fun CommentsTabContent(
    vm: SelaViewModel,
    comments: app.sela.android.model.CommentsPage,
    loading: Boolean,
) {
    val tokens = LocalSelaTokens.current
    val settings by vm.settings.collectAsState()
    val isEn = settings.language == "en"
    val likedCommentIds by vm.likedCommentIds.collectAsState()
    var draft by remember { mutableStateOf("") }
    var replyingToId by remember { mutableStateOf<String?>(null) }
    var replyDraft by remember { mutableStateOf("") }
    var expandedTextIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var openReplyIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!comments.countText.isNullOrBlank() || comments.sorts.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!comments.countText.isNullOrBlank()) {
                    val rawCount = comments.countText.trim()
                    val countDisplay = if (rawCount.contains("komentar", ignoreCase = true) || rawCount.contains("comment", ignoreCase = true)) {
                        rawCount
                    } else {
                        "$rawCount ${if (isEn) "comments" else "komentar"}"
                    }
                    Text(countDisplay, color = Color.White.copy(alpha = 0.85f), fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                }
                comments.sorts.forEach { s ->
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (s.selected) Color.White else Color.White.copy(alpha = 0.08f))
                            .selaClickable(pressedScale = 0.92f) { if (!s.selected) vm.switchCommentSort(s.token) }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = s.label,
                            color = if (s.selected) Color(0xFF0E1014) else Color.White.copy(alpha = 0.85f),
                            fontSize = 11.5.sp,
                            fontWeight = if (s.selected) FontWeight.Bold else FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        if (!comments.createParams.isNullOrBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Tulis komentar YouTube…", color = tokens.textMuted, fontSize = 13.sp) },
                    singleLine = true,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.White.copy(alpha = 0.07f),
                        unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
                        focusedBorderColor = Color.White.copy(alpha = 0.45f),
                        unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = {
                        val txt = draft.trim()
                        if (txt.isNotEmpty()) {
                            vm.postComment(txt)
                            draft = ""
                        }
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF0E1014),
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Kirim", modifier = Modifier.size(18.dp))
                }
            }
        }

        if (loading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp)
            }
        } else if (comments.threads.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                Text("Belum ada komentar untuk lagu ini.", color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(comments.threads, key = { idx, th -> "cm_${idx}_${th.comment.id}" }) { _, thread ->
                    val c = thread.comment
                    val isLiked = c.id in likedCommentIds
                    val isTextExpanded = c.id in expandedTextIds
                    val repliesOpen = c.id in openReplyIds
                    val displayLikeCount = formatCommentLikeCount(c.likeCount, isLiked)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                            .padding(12.dp),
                    ) {
                        CommentItemRow(
                            c = c,
                            expanded = isTextExpanded,
                            onToggleExpand = {
                                expandedTextIds = if (isTextExpanded) expandedTextIds - c.id else expandedTextIds + c.id
                            },
                        )

                        // Interactive Actions Row: Like Comment + Creator Heart + Reply
                        Row(
                            modifier = Modifier.padding(start = 44.dp, top = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (isLiked) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                                    .selaClickable(pressedScale = 0.88f) { vm.toggleCommentLike(c.id) }
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = if (isLiked) Icons.Rounded.ThumbUp else Icons.Rounded.ThumbUpOffAlt,
                                    contentDescription = "Suka komentar",
                                    tint = if (isLiked) Color.White else Color.White.copy(alpha = 0.65f),
                                    modifier = Modifier.size(14.dp),
                                )
                                if (displayLikeCount.isNotBlank()) {
                                    Text(
                                        text = displayLikeCount,
                                        color = if (isLiked) Color.White else Color.White.copy(alpha = 0.68f),
                                        fontSize = 11.5.sp,
                                        fontWeight = if (isLiked) FontWeight.Bold else FontWeight.Medium,
                                    )
                                }
                            }

                            if (c.hearted) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Favorite,
                                        contentDescription = "Disukai artis",
                                        tint = Color(0xFFF43F5E),
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = "Kreator",
                                        color = Color(0xFFFDA4AF),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }

                            if (!c.replyParams.isNullOrBlank()) {
                                Text(
                                    text = if (replyingToId == c.id) "Batal" else "Balas",
                                    color = Color.White.copy(alpha = 0.82f),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .selaClickable(pressedScale = 0.90f) {
                                            replyingToId = if (replyingToId == c.id) null else c.id
                                            replyDraft = ""
                                        }
                                        .padding(horizontal = 6.dp, vertical = 3.dp),
                                )
                            }
                        }

                        if (replyingToId == c.id && !c.replyParams.isNullOrBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 44.dp, top = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = replyDraft,
                                    onValueChange = { replyDraft = it },
                                    placeholder = { Text("Tulis balasan…", fontSize = 12.sp) },
                                    singleLine = true,
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = {
                                        val txt = replyDraft.trim()
                                        if (txt.isNotEmpty()) {
                                            vm.postCommentReply(c.id, txt, c.replyParams)
                                            openReplyIds = openReplyIds + c.id
                                            replyDraft = ""
                                            replyingToId = null
                                        }
                                    },
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Kirim", tint = Color.White)
                                }
                            }
                        }

                        // Expand / Collapse Replies Toggle ("Lihat balasan" <-> "Sembunyikan balasan")
                        val hasReplies = thread.replies.isNotEmpty() || !thread.repliesToken.isNullOrBlank()
                        if (hasReplies) {
                            Row(
                                modifier = Modifier
                                    .padding(start = 40.dp, top = 6.dp)
                                    .clip(CircleShape)
                                    .selaClickable(pressedScale = 0.93f) {
                                        if (repliesOpen) {
                                            openReplyIds = openReplyIds - c.id
                                        } else {
                                            openReplyIds = openReplyIds + c.id
                                            if (thread.replies.isEmpty() && !thread.repliesToken.isNullOrBlank() && !thread.repliesLoading) {
                                                vm.loadCommentReplies(c.id, thread.repliesToken)
                                            }
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = if (repliesOpen) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = when {
                                        thread.repliesLoading && thread.replies.isEmpty() -> "Memuat balasan…"
                                        repliesOpen -> "Sembunyikan balasan"
                                        else -> thread.repliesLabel ?: "Lihat ${c.replyCount ?: thread.replies.size} balasan"
                                    },
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }

                        // Collapsible Replies Container
                        AnimatedVisibility(
                            visible = repliesOpen && thread.replies.isNotEmpty(),
                            enter = expandVertically(tween(220, easing = SelaEaseOut)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(180, easing = SelaEaseOut)) + fadeOut(tween(140)),
                        ) {
                            Column(
                                modifier = Modifier
                                    .padding(start = 36.dp, top = 6.dp)
                                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                thread.replies.forEach { rep ->
                                    val repLiked = rep.id in likedCommentIds
                                    val repExpanded = rep.id in expandedTextIds
                                    val repCount = formatCommentLikeCount(rep.likeCount, repLiked)
                                    Column {
                                        CommentItemRow(
                                            c = rep,
                                            compact = true,
                                            expanded = repExpanded,
                                            onToggleExpand = {
                                                expandedTextIds = if (repExpanded) expandedTextIds - rep.id else expandedTextIds + rep.id
                                            },
                                        )
                                        Row(
                                            modifier = Modifier
                                                .padding(start = 36.dp, top = 4.dp)
                                                .clip(CircleShape)
                                                .background(if (repLiked) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                                                .selaClickable(pressedScale = 0.88f) { vm.toggleCommentLike(rep.id) }
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (repLiked) Icons.Rounded.ThumbUp else Icons.Rounded.ThumbUpOffAlt,
                                                contentDescription = "Suka balasan",
                                                tint = if (repLiked) Color.White else Color.White.copy(alpha = 0.62f),
                                                modifier = Modifier.size(13.dp),
                                            )
                                            if (repCount.isNotBlank()) {
                                                Text(
                                                    text = repCount,
                                                    color = if (repLiked) Color.White else Color.White.copy(alpha = 0.65f),
                                                    fontSize = 11.sp,
                                                    fontWeight = if (repLiked) FontWeight.Bold else FontWeight.Medium,
                                                )
                                            }
                                        }
                                    }
                                }
                                if (!thread.repliesToken.isNullOrBlank()) {
                                    Text(
                                        text = if (thread.repliesLoading) "Memuat balasan lainnya…" else "Muat balasan lainnya",
                                        color = Color.White.copy(alpha = 0.88f),
                                        fontSize = 11.8.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .selaClickable(enabled = !thread.repliesLoading, pressedScale = 0.93f) {
                                                vm.loadCommentReplies(c.id, thread.repliesToken)
                                            }
                                            .padding(horizontal = 6.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (!comments.continuation.isNullOrBlank()) {
                    item(key = "cm_more") {
                        OutlinedButton(
                            onClick = { vm.loadMoreComments() },
                            shape = CircleShape,
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Muat komentar lainnya", color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

private fun formatCommentLikeCount(baseCount: String?, liked: Boolean): String {
    val clean = baseCount?.trim().orEmpty()
    if (!liked) return clean
    if (clean.isEmpty()) return "1"
    val asInt = clean.replace(".", "").replace(",", "").toIntOrNull()
    return if (asInt != null) (asInt + 1).toString() else clean
}

@Composable
private fun CommentItemRow(
    c: CommentItem,
    compact: Boolean = false,
    expanded: Boolean = false,
    onToggleExpand: () -> Unit = {},
) {
    val tokens = LocalSelaTokens.current
    val avatarSize = if (compact) 26.dp else 34.dp
    val isLong = c.text.length > 180 || c.text.count { it == '\n' } >= 4

    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .size(avatarSize)
                .clip(CircleShape)
                .background(tokens.accent.copy(alpha = 0.24f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = (c.author.name.trimStart('@').firstOrNull() ?: 'U').uppercase(),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = if (compact) 11.sp else 13.sp,
            )
            if (!c.author.avatar.isNullOrBlank()) {
                AsyncImage(
                    model = c.author.avatar,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (c.pinned) {
                    Icon(Icons.Rounded.PushPin, contentDescription = null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(12.dp))
                }
                Text(
                    text = c.author.name,
                    color = if (c.author.isCreator || c.author.isArtist) Color.White else Color.White.copy(alpha = 0.92f),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = if (compact) 12.sp else 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (c.author.isArtist || c.author.isCreator) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = if (c.author.isArtist) "Artis" else "Kreator",
                            color = Color.White,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                } else if (c.author.verified) {
                    Icon(Icons.Rounded.Verified, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(13.dp))
                }
                if (!c.published.isNullOrBlank()) {
                    Text("· ${c.published}", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, maxLines = 1)
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = c.text,
                color = Color.White.copy(alpha = 0.90f),
                fontSize = if (compact) 12.5.sp else 13.5.sp,
                lineHeight = 19.sp,
                maxLines = if (isLong && !expanded) 4 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            if (isLong) {
                Text(
                    text = if (expanded) "Tampilkan lebih sedikit" else "Baca selengkapnya",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .clickable(onClick = onToggleExpand),
                )
            }
        }
    }
}

@UnstableApi
@Composable
private fun QueueTabContent(
    vm: SelaViewModel,
    queue: List<app.sela.android.model.QueueEntry>,
    activeEntryId: Long?,
    isPlaying: Boolean,
    autoplay: Boolean,
    repeat: String,
) {
    val tokens = LocalSelaTokens.current
    var showSaveDialog by remember { mutableStateOf(false) }
    val queueListState = rememberLazyListState()
    var didInitialQueueScroll by remember { mutableStateOf(false) }

    LaunchedEffect(activeEntryId, queue.size) {
        if (activeEntryId == null || queue.isEmpty()) return@LaunchedEffect
        val activeIdx = queue.indexOfFirst { it.entryId == activeEntryId }
        if (activeIdx >= 0) {
            if (!didInitialQueueScroll) {
                kotlinx.coroutines.delay(24L)
                queueListState.scrollToItem((activeIdx - 1).coerceAtLeast(0))
                didInitialQueueScroll = true
            } else {
                queueListState.animateScrollToItem((activeIdx - 1).coerceAtLeast(0))
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Putar Otomatis (Radio)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("Lanjutkan lagu serupa saat antrean habis", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
            }
            Switch(
                checked = autoplay,
                onCheckedChange = { vm.setPlaybackOptions(repeat, it) },
                colors = SwitchDefaults.colors(checkedThumbColor = tokens.onAccent, checkedTrackColor = tokens.accent),
            )
        }

        LazyRow(
            contentPadding = PaddingValues(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { SmallPillBtn(Icons.Rounded.Shuffle, "Acak", false) { vm.shuffleQueue() } }
            item { SmallPillBtn(Icons.AutoMirrored.Rounded.PlaylistAdd, "Simpan Playlist", false) { showSaveDialog = true } }
            item { SmallPillBtn(Icons.Rounded.ClearAll, "Bersihkan", false) { vm.clearUpcomingQueue() } }
        }

        LazyColumn(
            state = queueListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(queue, key = { idx, e -> "q_${idx}_${e.entryId}" }) { idx, entry ->
                val isCurrent = entry.entryId == activeEntryId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(if (isCurrent) tokens.accent.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.04f))
                        .selaClickable(pressedScale = 0.98f) { vm.playTrack(entry.track, entry.entryId) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                        if (isCurrent) MiniEqualizerBars(isPlaying = isPlaying)
                        else Text("${idx + 1}", color = Color.White.copy(alpha = 0.55f), fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    SelaArtwork(url = entry.track.thumbUrl, cornerRadius = 8.dp, modifier = Modifier.size(42.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.track.title, color = if (isCurrent) tokens.accent else Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(entry.track.channel ?: "Sela", color = Color.White.copy(alpha = 0.6f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (!isCurrent) {
                        if (idx > 0) {
                            IconButton(onClick = { vm.moveQueueEntry(idx, idx - 1) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Naik", tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(18.dp))
                            }
                        }
                        if (idx < queue.lastIndex) {
                            IconButton(onClick = { vm.moveQueueEntry(idx, idx + 1) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Turun", tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(onClick = { vm.removeQueueEntry(entry.entryId) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Hapus", tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = tokens.surface,
            title = { Text("Simpan Antrean ke Playlist", fontWeight = FontWeight.Bold, color = tokens.text) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, placeholder = { Text("Nama playlist…") }, singleLine = true) },
            dismissButton = { TextButton(onClick = { showSaveDialog = false }) { Text("Batal") } },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            vm.saveQueueAsPlaylist(name.trim())
                            showSaveDialog = false
                        }
                    },
                    shape = CircleShape,
                ) { Text("Simpan") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
private fun AudioFxBottomSheet(
    vm: SelaViewModel,
    onDismiss: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val eqPreset by vm.eqPreset.collectAsState()
    val bassBoost by vm.bassBoost.collectAsState()
    val speed by vm.playbackSpeed.collectAsState()
    val vibe by vm.audioVibe.collectAsState()
    val spatialAudio by vm.spatialAudio.collectAsState()
    val settings by vm.settings.collectAsState()

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF14161D),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Studio Audio FX & Cover", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Color.White)
            }

            // Cover Style Quick Switcher (Klasik / Vinyl Sleeve / Spinning Disc)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Tampilan Cover Pemutar", color = tokens.textMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("rounded" to "Klasik", "vinyl" to "Vinyl Sleeve", "disc" to "Spinning Disc").forEach { (id, label) ->
                        val active = settings.appearance.coverStyle == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (active) Color.White else Color.White.copy(alpha = 0.08f))
                                .selaClickable(pressedScale = 0.94f) {
                                    vm.updateSettings { it.copy(appearance = it.appearance.copy(coverStyle = id)) }
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (active) Color(0xFF0E1014) else Color.White.copy(alpha = 0.85f),
                                fontSize = 11.8.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            // Vibe Presets (Normal / Slowed / Nightcore)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Mode Vibe & Kecepatan", color = tokens.textMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("normal" to "Normal", "slowed" to "Slowed", "nightcore" to "Nightcore").forEach { (id, label) ->
                        val active = vibe == id && (id != "normal" || speed == 1.0f)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (active) Color.White else Color.White.copy(alpha = 0.08f))
                                .selaClickable(pressedScale = 0.94f) { vm.setAudioVibe(id) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (active) Color(0xFF0E1014) else Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf(0.75f, 0.9f, 1.0f, 1.15f, 1.25f, 1.5f)) { sp ->
                        val active = vibe == "normal" && abs(speed - sp) < 0.01f
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (active) Color.White else Color.White.copy(alpha = 0.08f))
                                .selaClickable(pressedScale = 0.92f) { vm.setPlaybackSpeed(sp) }
                                .padding(horizontal = 13.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = String.format(Locale.US, "%.2gx", sp),
                                color = if (active) Color(0xFF0E1014) else Color.White.copy(alpha = 0.82f),
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            // Studio Hardware Equalizer Presets
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Equalizer Studio", color = tokens.textMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(
                        listOf(
                            "flat" to "Flat",
                            "bass" to "Bass Boost",
                            "vocal" to "Vocal",
                            "pop" to "Pop",
                            "rock" to "Rock",
                            "lofi" to "Lo-Fi",
                            "concert" to "Concert",
                        ),
                    ) { (id, label) ->
                        val active = eqPreset == id
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (active) Color.White else Color.White.copy(alpha = 0.08f))
                                .selaClickable(pressedScale = 0.92f) { vm.setEqPreset(id) }
                                .padding(horizontal = 13.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = label,
                                color = if (active) Color(0xFF0E1014) else Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Dolby Atmos / Spatial", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(
                        "Widening stereo + crossfeed; mix Atmos multichannel tetap utuh",
                        color = tokens.textMuted,
                        fontSize = 11.sp,
                    )
                }
                Switch(
                    checked = spatialAudio,
                    onCheckedChange = { vm.setSpatialAudioEnabled(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF0E1014),
                        checkedTrackColor = Color.White,
                    ),
                )
            }

            // Hardware Bass Boost Slider
            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Bass Boost", color = tokens.textMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("$bassBoost%", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = bassBoost.toFloat(),
                    onValueChange = { vm.setBassBoost(it.roundToInt()) },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.18f),
                    ),
                )
            }
        }
    }
}
