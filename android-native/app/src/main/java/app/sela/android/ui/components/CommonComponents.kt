package app.sela.android.ui.components

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.sela.android.model.PlaybackUiState
import app.sela.android.model.PlaylistSummary
import app.sela.android.model.Track
import app.sela.android.model.youTubeThumbnailFallback
import app.sela.android.model.YtmStatus
import app.sela.android.ui.components.backdrop.backdrops.LayerBackdrop
import app.sela.android.ui.components.backdrop.drawBackdrop
import app.sela.android.ui.components.backdrop.effects.blur
import app.sela.android.ui.components.backdrop.effects.colorControls
import app.sela.android.ui.components.backdrop.effects.lens
import app.sela.android.ui.components.backdrop.highlight.Highlight
import app.sela.android.ui.components.backdrop.shadow.Shadow
import app.sela.android.ui.theme.LocalSelaTokens
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

val SelaEaseOut: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
val SelaSpringEase: Easing = CubicBezierEasing(0.22f, 1.12f, 0.36f, 1f)

/** Real GPU LayerBackdrop captured behind floating bars / player controls for Apple Liquid Glass refraction. */
val LocalSelaBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

/**
 * Real Apple Liquid Glass surface modifier (Android 12+ RenderEffect Blur + Android 13+ AGSL Lens Refraction +
 * specular Highlight & soft Shadow) with lightweight frosted fallback on older devices or Lite Glass mode.
 */
fun Modifier.selaGlowGlass(
    shape: Shape = RoundedCornerShape(18.dp),
    accentGlow: Boolean = false,
    alpha: Float = 0.88f,
    backdropBlur: Boolean = false,
): Modifier = composed {
    val tokens = LocalSelaTokens.current
    val backdrop = LocalSelaBackdrop.current
    val density = LocalDensity.current
    val glass = tokens.isLiquidGlass && !tokens.appearance.liteGlass
    val effectiveAlpha = if (glass) (alpha * 0.68f).coerceIn(0.48f, 0.72f) else alpha
    val frostedTint = tokens.bg.copy(alpha = if (glass) (effectiveAlpha * 0.48f) else 0f)
    val baseColor = tokens.surface.copy(alpha = effectiveAlpha)
    val sheenBrush = remember(tokens.accent, accentGlow, glass) {
        if (glass) {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (accentGlow) 0.24f else 0.16f),
                    Color.White.copy(alpha = 0.04f),
                    Color.Transparent,
                    tokens.accent.copy(alpha = if (accentGlow) 0.12f else 0.06f),
                ),
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (accentGlow) 0.09f else 0.06f),
                    Color.Transparent,
                ),
            )
        }
    }
    val rimBrush = remember(tokens.accent, accentGlow, glass) {
        if (glass) {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (accentGlow) 0.62f else 0.50f),
                    Color.White.copy(alpha = 0.14f),
                    Color.White.copy(alpha = 0.30f),
                ),
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (accentGlow) 0.22f else 0.15f),
                    Color.White.copy(alpha = 0.05f),
                ),
            )
        }
    }

    if (backdropBlur && glass && backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && shape is CornerBasedShape) {
        val scale = 0.25f
        val blurPx = with(density) { (if (accentGlow) 10.dp else 8.dp).toPx() } * scale
        val lensHeightPx = with(density) { 16.dp.toPx() } * scale
        val lensAmountPx = with(density) { 18.dp.toPx() } * scale
        val glassShadow = remember(accentGlow) {
            Shadow(
                radius = if (accentGlow) 12.dp else 6.dp,
                color = Color.Black.copy(alpha = 0.30f),
            )
        }
        return@composed this.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            backdropScale = scale,
            highlight = { Highlight.Default },
            shadow = { glassShadow },
            effects = {
                colorControls(saturation = 1.48f)
                blur(blurPx)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    lens(
                        refractionHeight = lensHeightPx,
                        refractionAmount = lensAmountPx,
                        chromaticAberration = false,
                    )
                }
            },
            onDrawSurface = {
                drawRect(tokens.bg.copy(alpha = 0.30f))
                drawRect(tokens.surface.copy(alpha = if (accentGlow) 0.38f else 0.32f))
                drawRect(sheenBrush)
            },
        )
    }

    this
        .clip(shape)
        .background(frostedTint)
        .background(baseColor)
        .background(sheenBrush)
        .border(if (glass) 1.25.dp else 1.dp, rimBrush, shape)
}

/**
 * Tactile spring press-scale feedback (GPU `graphicsLayer` only — 120fps zero relayout!).
 */
fun Modifier.selaClickable(
    pressedScale: Float = 0.96f,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val tokens = LocalSelaTokens.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && tokens.appearance.animations) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = 0.62f,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "pressScale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick,
        )
}

/**
 * Exact Sela brand icon from `SelaIcon.svelte`.
 */
@Composable
fun SelaLogoIcon(
    size: Dp = 26.dp,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSelaTokens.current
    Canvas(modifier = modifier.size(size)) {
        val sx = this.size.width / 256f
        val sy = this.size.height / 256f
        drawRoundRect(
            color = Color(0xFF17243C),
            cornerRadius = CornerRadius(56f * sx, 56f * sy),
            size = this.size,
        )
        val path = Path().apply {
            moveTo(174f * sx, 65f * sy)
            cubicTo(
                116f * sx, 40f * sy,
                62f * sx, 83f * sy,
                103f * sx, 114f * sy,
            )
            lineTo(147f * sx, 139f * sy)
            cubicTo(
                182f * sx, 167f * sy,
                135f * sx, 200f * sy,
                83f * sx, 176f * sy,
            )
        }
        drawPath(
            path = path,
            color = tokens.accent,
            style = Stroke(width = 24f * sx, cap = StrokeCap.Round),
        )
    }
}

/**
 * Calm Sela Desktop Obsidian Studio backdrop (pure Canvas, zero lag at 120fps).
 * Restrained deep charcoal vignette so album art and typography stand out cleanly.
 */
@Composable
fun SelaScreenBackdrop(modifier: Modifier = Modifier) {
    val tokens = LocalSelaTokens.current
    val glass = tokens.isLiquidGlass
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.bg),
    ) {
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    tokens.accent.copy(alpha = if (glass) 0.24f else 0.10f),
                    tokens.accent.copy(alpha = if (glass) 0.08f else 0.03f),
                    Color.Transparent,
                ),
                center = Offset(size.width * 0.45f, size.height * 0.02f),
                radius = size.width * 1.05f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (glass) 0.08f else 0.035f),
                    Color.Transparent,
                ),
                center = Offset(size.width * 0.90f, size.height * 0.18f),
                radius = size.width * 0.70f,
            ),
        )
        if (glass) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        tokens.accent.copy(alpha = 0.28f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.16f, size.height * 0.90f),
                    radius = size.width * 0.92f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF7B9CFF).copy(alpha = 0.18f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.86f, size.height * 0.56f),
                    radius = size.width * 0.78f,
                ),
            )
        }
    }
}

/**
 * Shared Floating Glow Glass Pill Top Bar across all 5 main tabs.
 */
@Composable
fun SelaMobileHeader(
    ytm: YtmStatus,
    subtitle: String,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSelaTokens.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp)
            .selaGlowGlass(shape = CircleShape, accentGlow = true, alpha = 0.88f, backdropBlur = true)
            .heightIn(min = 48.dp)
            .padding(start = 8.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.09f))
                .border(1.dp, tokens.accent.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            SelaLogoIcon(size = 22.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Sela",
                color = tokens.text,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                lineHeight = 17.sp,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                color = tokens.textMuted,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .selaClickable(pressedScale = 0.86f, onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Segarkan Home",
                    tint = tokens.text.copy(alpha = 0.82f),
                    modifier = Modifier.size(19.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .selaClickable(pressedScale = 0.86f, onClick = onOpenSettings),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "Pengaturan",
                    tint = tokens.text.copy(alpha = 0.82f),
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(tokens.surfaceElevated)
                    .border(
                        width = 1.5.dp,
                        color = if (ytm.connected) tokens.accent else Color.White.copy(alpha = 0.22f),
                        shape = CircleShape,
                    )
                    .selaClickable(pressedScale = 0.88f, onClick = onOpenAccount),
                contentAlignment = Alignment.Center,
            ) {
                if (ytm.connected && !ytm.avatar.isNullOrBlank()) {
                    AsyncImage(
                        model = ytm.avatar,
                        contentDescription = "Profil",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                    )
                } else if (ytm.connected) {
                    Text(
                        text = (ytm.name?.firstOrNull() ?: 'Y').uppercase(),
                        color = tokens.accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = "Masuk",
                        tint = tokens.textMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (ytm.connected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF4ADE80))
                            .border(1.5.dp, tokens.bg, CircleShape),
                    )
                }
            }
        }
    }
}

private val missingLargeArtwork = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

@Composable
fun SelaArtwork(
    url: String,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    cropYoutubeBars: Boolean = true,
) {
    val tokens = LocalSelaTokens.current
    val fallback = youTubeThumbnailFallback(url)
    var loadedUrl by remember(url) {
        mutableStateOf(if (url in missingLargeArtwork) fallback ?: url else url)
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(tokens.surfaceElevated),
        contentAlignment = Alignment.Center,
    ) {
        if (url.isNotBlank()) {
            AsyncImage(
                model = loadedUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onError = {
                    if (fallback != null && loadedUrl == url) {
                        missingLargeArtwork.add(url)
                        loadedUrl = fallback
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // hqdefault & sddefault are 4:3 letterboxed frames; maxres is already 16:9.
                        if (cropYoutubeBars && (loadedUrl.contains("/hqdefault") || loadedUrl.contains("/sddefault"))) {
                            scaleX = 1.35f
                            scaleY = 1.35f
                        }
                    },
            )
        } else {
            SelaLogoIcon(size = 28.dp)
        }
    }
}

@Composable
fun MiniEqualizerBars(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    color: Color = LocalSelaTokens.current.accent,
) {
    val animate = isPlaying && LocalSelaTokens.current.appearance.animations
    val transition = rememberInfiniteTransition(label = "eq")
    val p1 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420), RepeatMode.Reverse),
        label = "b1",
    )
    val p2 by transition.animateFloat(
        initialValue = 0.95f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(520), RepeatMode.Reverse),
        label = "b2",
    )
    val p3 by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(460), RepeatMode.Reverse),
        label = "b3",
    )
    val bars = if (animate) listOf(p1, p2, p3) else listOf(0.35f, 0.7f, 0.42f)

    Row(
        modifier = modifier.height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        bars.forEach { frac ->
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .fillMaxHeight()
                    .graphicsLayer {
                        scaleY = frac
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

/**
 * Compact YouTube Music-style Carousel Card with Glow Glass sheen (134dp default width -> 2.7 cards visible!).
 */
@Composable
fun SelaCompactCarouselCard(
    track: Track,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    cardWidth: Dp = 134.dp,
) {
    val tokens = LocalSelaTokens.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .width(cardWidth)
            .selaClickable(pressedScale = 0.96f, onClick = onPlay),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(shape)
                .border(
                    width = if (isPlaying) 1.5.dp else 1.dp,
                    brush = Brush.verticalGradient(
                        if (isPlaying) {
                            listOf(tokens.accent, tokens.accent.copy(alpha = 0.45f))
                        } else {
                            listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.05f))
                        },
                    ),
                    shape = shape,
                ),
        ) {
            SelaArtwork(
                url = track.artworkUrl,
                cornerRadius = 14.dp,
                modifier = Modifier.fillMaxSize(),
            )
            // Subtle bottom sheen + playing equalizer or menu button
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.46f))
                    .selaClickable(pressedScale = 0.85f, onClick = onMenu),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Menu",
                    tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.size(15.dp),
                )
            }
            if (isPlaying) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .border(1.dp, tokens.accent.copy(alpha = 0.5f), CircleShape)
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                ) {
                    MiniEqualizerBars(isPlaying = true)
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = track.title,
            color = if (isPlaying) tokens.accent else tokens.text,
            fontSize = 13.sp,
            lineHeight = 16.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = track.channel ?: "YouTube Music",
            color = tokens.textMuted,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 2-Column Rounded Glow Glass Track Card (retained for grids where needed).
 */
@Composable
fun SelaTrackCard(
    track: Track,
    isPlaying: Boolean,
    isLiked: Boolean,
    onPlay: () -> Unit,
    onToggleLike: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    cardWidth: Dp? = null,
) {
    val tokens = LocalSelaTokens.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .then(if (cardWidth != null) Modifier.width(cardWidth) else Modifier.fillMaxWidth())
            .selaGlowGlass(shape = shape, accentGlow = isPlaying, alpha = 0.78f)
            .selaClickable(pressedScale = 0.97f, onClick = onPlay)
            .padding(8.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
            SelaArtwork(
                url = track.artworkUrl,
                cornerRadius = 11.dp,
                modifier = Modifier.fillMaxSize(),
            )
            if (isPlaying) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 7.dp, vertical = 5.dp),
                ) {
                    MiniEqualizerBars(isPlaying = true)
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = if (isPlaying) tokens.accent else tokens.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = track.channel ?: "YouTube Music",
                    color = tokens.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!track.isLocal) {
                IconButton(onClick = onToggleLike, modifier = Modifier.size(26.dp)) {
                    Icon(
                        imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (isLiked) tokens.accent else tokens.textMuted,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            IconButton(onClick = onMenu, modifier = Modifier.size(24.dp)) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = null,
                    tint = tokens.textMuted,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
fun SelaTrackRow(
    track: Track,
    index: Int? = null,
    isActive: Boolean,
    isPlaying: Boolean,
    isLiked: Boolean = false,
    subtitleOverride: String? = null,
    trailingBadge: String? = null,
    glassCard: Boolean = false,
    compact: Boolean = false,
    onPlay: () -> Unit,
    onToggleLike: (() -> Unit)? = null,
    onMenu: (() -> Unit)? = null,
) {
    val tokens = LocalSelaTokens.current
    val shape = RoundedCornerShape(if (glassCard) 15.dp else 12.dp)
    val artSize = if (compact) 46.dp else 48.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                when {
                    glassCard -> Modifier.selaGlowGlass(
                        shape = shape,
                        accentGlow = isActive,
                        alpha = if (isActive) 0.88f else 0.72f,
                    )
                    isActive -> Modifier
                        .clip(shape)
                        .background(tokens.accent.copy(alpha = 0.14f))
                    else -> Modifier.clip(shape)
                },
            )
            .selaClickable(pressedScale = 0.98f, onClick = onPlay)
            .padding(
                horizontal = if (glassCard) 12.dp else 8.dp,
                vertical = if (compact) 6.dp else 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (index != null) {
            Box(
                modifier = Modifier.width(22.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (isActive) {
                    MiniEqualizerBars(isPlaying = isPlaying)
                } else {
                    Text(
                        text = "${index + 1}",
                        color = tokens.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
        }
        SelaArtwork(
            url = track.thumbUrl,
            cornerRadius = 9.dp,
            modifier = Modifier.size(artSize),
        )
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (index == null && isActive) {
                    MiniEqualizerBars(isPlaying = isPlaying, modifier = Modifier.padding(end = 6.dp))
                }
                Text(
                    text = track.title,
                    color = if (isActive) tokens.accent else tokens.text,
                    fontSize = 13.8.sp,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = subtitleOverride ?: track.channel ?: "Artis tidak diketahui",
                color = tokens.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!trailingBadge.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = trailingBadge,
                color = tokens.accent,
                fontSize = 11.8.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        } else {
            Spacer(Modifier.width(6.dp))
        }
        if (onToggleLike != null && !track.isLocal) {
            IconButton(onClick = onToggleLike, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = null,
                    tint = if (isLiked) tokens.accent else tokens.textMuted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        if (onMenu != null) {
            IconButton(onClick = onMenu, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = null,
                    tint = tokens.textMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
fun SelaScrubber(
    progress: Float,
    style: String,
    accent: Color,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFrac by remember { mutableFloatStateOf(progress) }
    val activeFrac = if (dragging) dragFrac else progress.coerceIn(0f, 1f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val f = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek(f)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragFrac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        dragging = false
                        onSeek(dragFrac)
                    },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        dragFrac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                )
            },
    ) {
        val midY = size.height / 2f
        val fillX = size.width * activeFrac
        when (style) {
            "waveform" -> {
                val barCount = 46
                val step = size.width / barCount
                val barW = (step * 0.56f).coerceAtLeast(2f)
                for (i in 0 until barCount) {
                    val x = i * step + (step - barW) / 2f
                    val amp = 0.28f + 0.72f * kotlin.math.abs(sin(i * 0.62f + 0.8f))
                    val barH = size.height * 0.72f * amp
                    val lit = x <= fillX
                    drawRoundRect(
                        color = if (lit) accent else Color.White.copy(alpha = 0.22f),
                        topLeft = Offset(x, midY - barH / 2f),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f),
                    )
                }
            }
            "glow" -> {
                val trackH = 5.dp.toPx()
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.16f),
                    topLeft = Offset(0f, midY - trackH / 2f),
                    size = Size(size.width, trackH),
                    cornerRadius = CornerRadius(trackH),
                )
                drawRoundRect(
                    color = accent.copy(alpha = 0.35f),
                    topLeft = Offset(0f, midY - trackH * 1.4f),
                    size = Size(fillX, trackH * 2.8f),
                    cornerRadius = CornerRadius(trackH * 2f),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(0f, midY - trackH / 2f),
                    size = Size(fillX, trackH),
                    cornerRadius = CornerRadius(trackH),
                )
                drawCircle(color = accent.copy(alpha = 0.42f), radius = 10.dp.toPx(), center = Offset(fillX, midY))
                drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = Offset(fillX, midY))
            }
            else -> {
                val trackH = 4.dp.toPx()
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.18f),
                    topLeft = Offset(0f, midY - trackH / 2f),
                    size = Size(size.width, trackH),
                    cornerRadius = CornerRadius(trackH),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(0f, midY - trackH / 2f),
                    size = Size(fillX, trackH),
                    cornerRadius = CornerRadius(trackH),
                )
                drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(fillX, midY))
            }
        }
    }
}

/**
 * Floating Glow Glass Pill Mini-Player (120fps GPU-only swipe & progress rendering).
 */
@Composable
fun MiniPlayerBar(
    playback: PlaybackUiState,
    onOpenNowPlaying: () -> Unit,
    onTogglePlay: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit = {},
    onPullExpandDelta: ((Float) -> Unit)? = null,
    onPullExpandEnd: ((Float) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val track = playback.track ?: return
    val tokens = LocalSelaTokens.current
    val scope = rememberCoroutineScope()
    val dragX = remember { Animatable(0f) }
    val viewConfig = LocalViewConfiguration.current

    val pct = if (playback.durationSec > 0) {
        (playback.positionSec / playback.durationSec).toFloat().coerceIn(0f, 1f)
    } else 0f

    val pillShape = remember { ContinuousCornerShape(percent = 50) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .graphicsLayer { translationX = dragX.value }
            .selaGlowGlass(shape = pillShape, accentGlow = true, alpha = 0.94f, backdropBlur = true)
            .pointerInput(track.id, onPullExpandDelta != null) {
                val slop = viewConfig.touchSlop * 0.7f
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var lastPos = down.position
                    var totalDx = 0f
                    var totalDy = 0f
                    var axis = 0 // 0=undecided, 1=horizontal, 2=vertical pull
                    val tracker = VelocityTracker()
                    tracker.addPointerInputChange(down)

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (axis == 1) {
                                val v = dragX.value
                                if (v < -72f) onSkipNext()
                                else if (v > 72f) onSkipPrevious()
                                scope.launch {
                                    dragX.animateTo(
                                        0f,
                                        spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium),
                                    )
                                }
                            } else if (axis == 2) {
                                val vy = tracker.calculateVelocity().y
                                onPullExpandEnd?.invoke(vy)
                            }
                            break
                        }

                        tracker.addPointerInputChange(change)
                        val dx = change.position.x - lastPos.x
                        val dy = change.position.y - lastPos.y
                        lastPos = change.position
                        totalDx += dx
                        totalDy += dy

                        if (axis == 0 && (abs(totalDx) > slop || abs(totalDy) > slop)) {
                            axis = if (abs(totalDy) > abs(totalDx) && totalDy < 0f && onPullExpandDelta != null) 2 else 1
                        }
                        if (axis == 1) {
                            change.consume()
                            scope.launch {
                                dragX.snapTo((dragX.value + dx * 0.55f).coerceIn(-110f, 110f))
                            }
                        } else if (axis == 2) {
                            change.consume()
                            onPullExpandDelta?.invoke(dy)
                        }
                    }
                }
            }
            .selaClickable(pressedScale = 0.985f, onClick = onOpenNowPlaying)
            .height(56.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SelaArtwork(
                url = track.thumbUrl,
                cornerRadius = 8.dp,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    color = tokens.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    playback.streamStats?.let { st ->
                        if (st.isLossless) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = "Lossless",
                                tint = Color(0xFFFDE68A),
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                    Text(
                        text = if (playback.loading) "Menyiapkan media…" else (track.channel ?: "Sela"),
                        color = if (playback.loading) tokens.accent else tokens.textMuted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(Color.White.copy(alpha = 0.28f), Color.Transparent),
                            ),
                            radius = size.maxDimension * 0.85f,
                        )
                    }
                    .clip(CircleShape)
                    .background(Color.White)
                    .selaClickable(pressedScale = 0.86f, onClick = onTogglePlay),
                contentAlignment = Alignment.Center,
            ) {
                if (playback.loading) {
                    CircularProgressIndicator(
                        color = Color(0xFF0E1014),
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Icon(
                        imageVector = if (playback.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        contentDescription = "Putar/Jeda",
                        tint = Color(0xFF0E1014),
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
        }

        // GPU-scaled inset progress bar (zero layout pass on progress ticks!)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .height(2.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = pct
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    }
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.90f)),
            )
        }
    }
}

/**
 * Studio-grade realistic Vinyl Record (`SelaVinylDisc`) matching Sela Desktop (`PlayerLyrics.css`).
 * Features:
 * - Matte obsidian vinyl pressing with 28 concentric micro-grooves + lead-in/lead-out bands
 * - Diagonal anisotropic light sheen (sweepGradient reflections)
 * - Continuous smooth rotation that pauses cleanly at its exact angle (never snaps to 0°)
 * - 42% circular album artwork center label + dark ring + 3D metallic brushed-silver spindle
 * - Optional animated metallic turntable tonearm rotating onto the record when playing
 */
@Composable
fun SelaVinylDisc(
    artworkUrl: String,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    showTonearm: Boolean = true,
) {
    val tokens = LocalSelaTokens.current
    val shouldSpin = isPlaying && tokens.appearance.animations

    // Preserve exact angle on pause/resume (no jump back to 0°)
    var spinDeg by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(shouldSpin) {
        if (!shouldSpin) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastNanos != 0L) {
                    val dt = (now - lastNanos) / 1_000_000_000f
                    spinDeg = (spinDeg + dt * 20f) % 360f // ~33.3 RPM cinema speed (18s/rev)
                }
                lastNanos = now
            }
        }
    }

    val tonearmDeg by animateFloatAsState(
        targetValue = if (isPlaying) 13f else -6f,
        animationSpec = tween(durationMillis = 620, easing = SelaEaseOut),
        label = "tonearmAngle",
    )

    Box(
        modifier = modifier.aspectRatio(1f),
        contentAlignment = Alignment.Center,
    ) {
        // Rotating Vinyl Platter + Center Album Label
        Box(
            modifier = Modifier
                .fillMaxSize(if (showTonearm) 0.90f else 1f)
                .graphicsLayer { rotationZ = spinDeg },
            contentAlignment = Alignment.Center,
        ) {
            // Matte obsidian vinyl body + micro-grooves + diagonal sheen
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                val c = Offset(size.width / 2f, size.height / 2f)

                // Soft studio drop shadow underneath disc
                drawCircle(
                    brush = Brush.radialGradient(
                        0.72f to Color.Black.copy(alpha = 0.65f),
                        0.96f to Color.Black.copy(alpha = 0.25f),
                        1.0f to Color.Transparent,
                        center = Offset(c.x, c.y + r * 0.04f),
                        radius = r * 1.04f,
                    ),
                    radius = r * 1.04f,
                    center = Offset(c.x, c.y + r * 0.04f),
                )

                // Base matte pressed-vinyl radial tone
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to Color(0xFF0A0B0E),
                        0.44f to Color(0xFF0D0E12),
                        0.68f to Color(0xFF15171E),
                        0.88f to Color(0xFF0F1016),
                        0.97f to Color(0xFF1B1E27),
                        1.0f to Color(0xFF08090C),
                        center = c,
                        radius = r,
                    ),
                    radius = r,
                    center = c,
                )

                // 28 fine concentric micro-grooves between outer rim (0.95r) and run-out groove (0.48r)
                val grooveCount = 28
                for (i in 0 until grooveCount) {
                    val frac = 0.485f + (i.toFloat() / (grooveCount - 1)) * 0.46f
                    val isTrackGap = i == 7 || i == 16 || i == 23
                    val alpha = if (isTrackGap) 0.015f else (0.032f + ((i * 7) % 5) * 0.011f)
                    drawCircle(
                        color = Color.White.copy(alpha = alpha),
                        radius = r * frac,
                        center = c,
                        style = Stroke(width = if (isTrackGap) 2.2f else 1.0f),
                    )
                }

                // Anisotropic diagonal studio sheen reflections (signature vinyl highlight!)
                drawCircle(
                    brush = Brush.sweepGradient(
                        0.00f to Color.Transparent,
                        0.06f to Color.White.copy(alpha = 0.05f),
                        0.12f to Color.White.copy(alpha = 0.19f),
                        0.17f to Color.White.copy(alpha = 0.04f),
                        0.26f to Color.Transparent,
                        0.50f to Color.Transparent,
                        0.56f to Color.White.copy(alpha = 0.04f),
                        0.62f to Color.White.copy(alpha = 0.16f),
                        0.67f to Color.White.copy(alpha = 0.03f),
                        0.76f to Color.Transparent,
                        1.00f to Color.Transparent,
                        center = c,
                    ),
                    radius = r * 0.96f,
                    center = c,
                )

                // Outer pressed bevel rim
                drawCircle(
                    brush = Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.22f),
                            Color.White.copy(alpha = 0.04f),
                            Color.White.copy(alpha = 0.14f),
                        ),
                    ),
                    radius = r - 1f,
                    center = c,
                    style = Stroke(width = 1.6f),
                )

                // Inner dead-wax ring around center album label
                drawCircle(
                    color = Color(0xFF0A0B0E),
                    radius = r * 0.455f,
                    center = c,
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.12f),
                    radius = r * 0.455f,
                    center = c,
                    style = Stroke(width = 1.2f),
                )
            }

            // 42% Circular Album Art Center Label
            SelaArtwork(
                url = artworkUrl,
                cornerRadius = 999.dp,
                modifier = Modifier
                    .fillMaxSize(0.42f)
                    .border(1.2.dp, Color.White.copy(alpha = 0.22f), CircleShape),
            )

            // 3D Brushed Metallic Center Spindle Pin
            Canvas(modifier = Modifier.fillMaxSize(0.11f)) {
                val r = size.minDimension / 2f
                val c = Offset(size.width / 2f, size.height / 2f)
                // Dark spindle collar
                drawCircle(color = Color(0xFF0D0E12), radius = r, center = c)
                // Brushed metallic silver ring
                drawCircle(
                    brush = Brush.linearGradient(
                        listOf(Color(0xFFF1F5F9), Color(0xFF64748B), Color(0xFFCBD5E1)),
                    ),
                    radius = r * 0.72f,
                    center = c,
                )
                // Center hole pin
                drawCircle(color = Color(0xFF08090C), radius = r * 0.34f, center = c)
                // Tiny top-left specular dot
                drawCircle(
                    color = Color.White.copy(alpha = 0.75f),
                    radius = r * 0.14f,
                    center = Offset(c.x - r * 0.32f, c.y - r * 0.32f),
                )
            }
        }

        // Animated Metallic Turntable Tonearm Overlay (top-right gimbal pivot)
        if (showTonearm) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val pivot = Offset(w * 0.89f, h * 0.13f)
                val baseR = w * 0.068f

                // Outer gimbal housing ring
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF333844), Color(0xFF14171E), Color(0xFF0B0C10)),
                        center = pivot,
                        radius = baseR,
                    ),
                    radius = baseR,
                    center = pivot,
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.22f),
                    radius = baseR,
                    center = pivot,
                    style = Stroke(width = 1.4f),
                )

                rotate(degrees = tonearmDeg, pivot = pivot) {
                    // Rear counterweight cylinder
                    val counterEnd = Offset(pivot.x, pivot.y - h * 0.075f)
                    drawLine(
                        color = Color(0xFF6B7280),
                        start = pivot,
                        end = counterEnd,
                        strokeWidth = w * 0.032f,
                        cap = StrokeCap.Round,
                    )

                    // Subtle shadow beneath arm
                    val bend = Offset(pivot.x - w * 0.015f, pivot.y + h * 0.32f)
                    val tip = Offset(pivot.x - w * 0.095f, pivot.y + h * 0.44f)
                    val shadowPath = Path().apply {
                        moveTo(pivot.x + 3f, pivot.y + 4f)
                        lineTo(bend.x + 3f, bend.y + 4f)
                        lineTo(tip.x + 3f, tip.y + 4f)
                    }
                    drawPath(
                        path = shadowPath,
                        color = Color.Black.copy(alpha = 0.42f),
                        style = Stroke(width = w * 0.022f, cap = StrokeCap.Round),
                    )

                    // Brushed metallic aluminum tonearm shaft
                    val armPath = Path().apply {
                        moveTo(pivot.x, pivot.y)
                        lineTo(bend.x, bend.y)
                        lineTo(tip.x, tip.y)
                    }
                    drawPath(
                        path = armPath,
                        brush = Brush.linearGradient(
                            listOf(Color(0xFFE5E7EB), Color(0xFF9CA3AF), Color(0xFFD1D5DB)),
                            start = pivot,
                            end = tip,
                        ),
                        style = Stroke(width = w * 0.017f, cap = StrokeCap.Round),
                    )

                    // Matte black cartridge headshell
                    val headStart = Offset(tip.x + w * 0.025f, tip.y - h * 0.032f)
                    val headEnd = Offset(tip.x - w * 0.028f, tip.y + h * 0.036f)
                    drawLine(
                        color = Color(0xFF1E222B),
                        start = headStart,
                        end = headEnd,
                        strokeWidth = w * 0.040f,
                        cap = StrokeCap.Round,
                    )
                    // Metallic headshell accent stripe
                    drawLine(
                        color = Color.White.copy(alpha = 0.45f),
                        start = headStart,
                        end = tip,
                        strokeWidth = w * 0.010f,
                        cap = StrokeCap.Round,
                    )
                }

                // Top metallic pivot screw cap
                drawCircle(
                    brush = Brush.linearGradient(
                        listOf(Color(0xFFF3F4F6), Color(0xFF6B7280)),
                    ),
                    radius = baseR * 0.42f,
                    center = pivot,
                )
            }
        }
    }
}

/**
 * Album Jacket Sleeve with Realistic Vinyl Record peeking smoothly from the right edge.
 */
@Composable
fun SelaVinylSleeve(
    artworkUrl: String,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val discSlide by animateFloatAsState(
        targetValue = if (isPlaying) 0.14f else 0.07f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessLow),
        label = "vinylSlide",
    )

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        // Spinning Vinyl Disc peeking out the right side of the sleeve
        SelaVinylDisc(
            artworkUrl = artworkUrl,
            isPlaying = isPlaying,
            showTonearm = false,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight(0.84f)
                .graphicsLayer {
                    translationX = size.width * discSlide
                },
        )

        // Crisp Square Album Sleeve Jacket on the left with realistic spine shadow
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth(0.76f)
                .aspectRatio(1f)
                .clip(RoundedCornerShape(14.dp))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp)),
        ) {
            SelaArtwork(
                url = artworkUrl,
                cornerRadius = 14.dp,
                modifier = Modifier.fillMaxSize(),
            )
            // Subtle vinyl jacket spine crease + specular rim on left & right edges
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to Color.White.copy(alpha = 0.14f),
                            0.04f to Color.Black.copy(alpha = 0.25f),
                            0.08f to Color.Transparent,
                            0.94f to Color.Transparent,
                            1.0f to Color.Black.copy(alpha = 0.35f),
                        ),
                    ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackActionSheet(
    track: Track,
    playlists: List<PlaylistSummary>,
    onDismiss: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onStartRadio: () -> Unit,
    onAddToPlaylist: (Long) -> Unit,
    onSaveOffline: () -> Unit,
    onOpenChannel: () -> Unit,
    onBlockTrack: () -> Unit,
    onBlockArtist: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    var pickingPlaylist by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = tokens.surface,
        contentColor = tokens.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SelaArtwork(url = track.thumbUrl, cornerRadius = 10.dp, modifier = Modifier.size(48.dp))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(track.title, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.channel ?: "YouTube Music", color = tokens.textMuted, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = tokens.border)
            Spacer(Modifier.height(8.dp))

            if (pickingPlaylist) {
                Text("Pilih Playlist", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(vertical = 6.dp))
                if (playlists.isEmpty()) {
                    Text("Belum ada playlist. Buat dulu di tab Playlist.", color = tokens.textMuted, fontSize = 13.sp)
                } else {
                    playlists.forEach { pl ->
                        SheetMenuRow(Icons.Rounded.QueueMusic, "${pl.name} (${pl.trackCount} lagu)") {
                            onAddToPlaylist(pl.id)
                            onDismiss()
                        }
                    }
                }
            } else {
                SheetMenuRow(Icons.Rounded.PlaylistPlay, "Putar berikutnya") { onPlayNext(); onDismiss() }
                SheetMenuRow(Icons.Rounded.AddToQueue, "Tambahkan ke antrean") { onAddToQueue(); onDismiss() }
                if (!track.isLocal) {
                    SheetMenuRow(Icons.Rounded.Radio, "Mulai Radio Lagu") { onStartRadio(); onDismiss() }
                }
                SheetMenuRow(Icons.Rounded.PlaylistAdd, "Tambahkan ke playlist") { pickingPlaylist = true }
                if (!track.isLocal) {
                    SheetMenuRow(Icons.Rounded.Download, "Simpan offline") { onSaveOffline(); onDismiss() }
                    if (!track.channel.isNullOrBlank()) {
                        SheetMenuRow(Icons.Rounded.Person, "Lihat channel: ${track.channel}") { onOpenChannel(); onDismiss() }
                        SheetMenuRow(Icons.Rounded.PersonOff, "Blokir artis: ${track.channel}", tint = tokens.danger) { onBlockArtist(); onDismiss() }
                    }
                    SheetMenuRow(Icons.Rounded.Block, "Blokir lagu ini", tint = tokens.danger) { onBlockTrack(); onDismiss() }
                }
            }
        }
    }
}

@Composable
private fun SheetMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = LocalSelaTokens.current.text,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .selaClickable(pressedScale = 0.98f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = tint, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun SelaConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "Hapus",
    isDanger: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surface,
        titleContentColor = tokens.text,
        textContentColor = tokens.textMuted,
        shape = RoundedCornerShape(22.dp),
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(message, fontSize = 14.sp) },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal", color = tokens.textMuted)
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(); onDismiss() },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isDanger) Color(0xFFE11D48) else tokens.accent,
                    contentColor = if (isDanger) Color.White else tokens.onAccent,
                ),
            ) {
                Text(confirmLabel, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

fun formatClockSec(secs: Double): String {
    if (!secs.isFinite() || secs < 0) return "0:00"
    val total = secs.toInt()
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}
