package app.sela.android

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import app.sela.android.model.CommunityPlaylist
import app.sela.android.model.Track
import app.sela.android.model.YtmStatus
import app.sela.android.ui.SelaViewModel
import app.sela.android.ui.components.ContinuousCornerShape
import app.sela.android.ui.components.LocalSelaBackdrop
import app.sela.android.ui.components.MiniPlayerBar
import app.sela.android.ui.components.SelaEaseOut
import app.sela.android.ui.components.SelaMobileHeader
import app.sela.android.ui.components.SelaScreenBackdrop
import app.sela.android.ui.components.TrackActionSheet
import app.sela.android.ui.components.backdrop.backdrops.layerBackdrop
import app.sela.android.ui.components.backdrop.backdrops.rememberLayerBackdrop
import app.sela.android.ui.components.selaClickable
import app.sela.android.ui.components.selaGlowGlass
import app.sela.android.ui.screens.*
import app.sela.android.ui.theme.LocalSelaTokens
import app.sela.android.ui.theme.SelaTheme
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

@UnstableApi
class MainActivity : ComponentActivity() {
    private val vm: SelaViewModel by viewModels()

    private val ytmLoginLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val cookie = result.data?.getStringExtra(YtmLoginActivity.EXTRA_COOKIE)
            if (!cookie.isNullOrBlank()) {
                vm.signInWithCookie(cookie)
            }
        }
    }

    private val localAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            var title = "Audio lokal"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) title = c.getString(0) ?: title
            }
            vm.playTrack(Track(id = uri.toString(), title = title, channel = "File Lokal"))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }

        setContent {
            val settings by vm.settings.collectAsState()
            val adaptiveAccent by vm.adaptiveAccent.collectAsState()

            SelaTheme(
                appearance = settings.appearance,
                adaptiveAccent = adaptiveAccent,
            ) {
                SelaRootApp(
                    vm = vm,
                    onLaunchYtmLogin = {
                        ytmLoginLauncher.launch(Intent(this, YtmLoginActivity::class.java))
                    },
                    onOpenLocalAudio = {
                        localAudioLauncher.launch(arrayOf("audio/*"))
                    },
                )
            }
        }
    }
}

private enum class NavTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    SEARCH("Cari", Icons.Rounded.Search),
    COMMUNITY("Komunitas", Icons.Rounded.Groups),
    HISTORY("Riwayat", Icons.Rounded.History),
    LIBRARY("Playlist", Icons.Rounded.LibraryMusic),
}

@UnstableApi
@Composable
private fun SelaRootApp(
    vm: SelaViewModel,
    onLaunchYtmLogin: () -> Unit,
    onOpenLocalAudio: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val playback by vm.playback.collectAsState()
    val ytm by vm.ytmStatus.collectAsState()
    val discovery by vm.discovery.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val channelProfile by vm.channel.collectAsState()
    val channelLoading by vm.channelLoading.collectAsState()
    val updateResult by vm.updateResult.collectAsState()
    val updateDownloading by vm.updateDownloading.collectAsState()
    val updateProgress by vm.updateProgress.collectAsState()
    val toast by vm.toast.collectAsState()

    var currentTab by remember { mutableStateOf(NavTab.HOME) }
    val sheetScope = rememberCoroutineScope()
    val sheetProgress = remember { Animatable(0f) }
    val nowPlayingOpen by remember { derivedStateOf { sheetProgress.value > 0.01f } }
    var rootHeightPx by remember { mutableFloatStateOf(2200f) }
    var driveModeOpen by remember { mutableStateOf(false) }
    var sleepTimerOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var channelOpen by remember { mutableStateOf(false) }
    var showAccountSheet by remember { mutableStateOf(false) }
    var pendingPlaylistId by remember { mutableStateOf<Long?>(null) }
    var pendingCommunityPlaylist by remember { mutableStateOf<CommunityPlaylist?>(null) }
    var menuTrack by remember { mutableStateOf<Track?>(null) }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2800L)
            vm.clearToast()
        }
    }

    fun openNowPlaying(velocityY: Float = 0f) {
        val h = rootHeightPx.coerceAtLeast(800f)
        sheetScope.launch {
            sheetProgress.animateTo(
                targetValue = 1f,
                initialVelocity = (-velocityY / h).coerceIn(-2f, 6f),
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 195f),
            )
        }
    }

    fun closeNowPlaying(velocityY: Float = 0f) {
        val h = rootHeightPx.coerceAtLeast(800f)
        val initialVel = (-velocityY / h).coerceIn(-6f, 2f)
        sheetScope.launch {
            sheetProgress.animateTo(
                targetValue = 0f,
                initialVelocity = initialVel,
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 195f),
            )
        }
    }

    LaunchedEffect(playback.track == null) {
        if (playback.track == null && sheetProgress.value > 0f) {
            sheetProgress.snapTo(0f)
        }
    }

    BackHandler(
        enabled = driveModeOpen || nowPlayingOpen || settingsOpen || channelOpen || currentTab != NavTab.HOME,
    ) {
        when {
            driveModeOpen -> driveModeOpen = false
            nowPlayingOpen -> closeNowPlaying()
            settingsOpen -> settingsOpen = false
            channelOpen -> {
                channelOpen = false
                vm.closeChannel()
            }
            currentTab != NavTab.HOME -> currentTab = NavTab.HOME
        }
    }

    val appBackdrop = rememberLayerBackdrop {
        drawRect(tokens.bg)
        drawContent()
    }

    CompositionLocalProvider(LocalSelaBackdrop provides appBackdrop) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { if (it.height > 0) rootHeightPx = it.height.toFloat() },
    ) {
        // Unified atmospheric backdrop + tabs wrapped in GPU LayerBackdrop & fluid sheet scale-back
        // Read sheetProgress.value ONLY inside graphicsLayer so root Box does zero recompositions during drag!
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val sheetFrac = sheetProgress.value
                    val s = 1f - sheetFrac * 0.036f
                    scaleX = s
                    scaleY = s
                    if (sheetFrac > 0.005f) {
                        val cr = sheetFrac * 22.dp.toPx()
                        shape = RoundedCornerShape(cr, cr, cr, cr)
                        clip = true
                    }
                }
                .layerBackdrop(appBackdrop),
        ) {
        CompositionLocalProvider(LocalSelaBackdrop provides null) {
        SelaScreenBackdrop()

        // --- Smooth Direction-Aware Tab Content (Physics Spring 120fps) ---
        AnimatedContent(
            targetState = currentTab,
            transitionSpec = {
                val forward = targetState.ordinal >= initialState.ordinal
                val slideIn = slideInHorizontally(
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f),
                ) { width -> if (forward) width / 16 else -width / 16 }
                val slideOut = slideOutHorizontally(
                    animationSpec = tween(150, easing = SelaEaseOut),
                ) { width -> if (forward) -width / 22 else width / 22 }
                (fadeIn(tween(190, easing = SelaEaseOut)) + slideIn)
                    .togetherWith(fadeOut(tween(130)) + slideOut)
            },
            label = "mainTabTransition",
            modifier = Modifier.fillMaxSize(),
        ) { tab ->
            when (tab) {
                NavTab.HOME -> HomeScreen(
                    vm = vm,
                    onTrackMenu = { menuTrack = it },
                    onOpenChannel = { name, vid ->
                        channelOpen = true
                        vm.openChannel(name, videoId = vid)
                    },
                    onOpenCommunityTab = { currentTab = NavTab.COMMUNITY },
                    onOpenCommunityPlaylist = { pl ->
                        pendingCommunityPlaylist = pl
                        currentTab = NavTab.COMMUNITY
                    },
                    onOpenPlaylist = { plId ->
                        pendingPlaylistId = plId
                        currentTab = NavTab.LIBRARY
                    },
                )
                NavTab.SEARCH -> SearchScreen(
                    vm = vm,
                    onTrackMenu = { menuTrack = it },
                    onOpenChannel = { name, vid ->
                        channelOpen = true
                        vm.openChannel(name, videoId = vid)
                    },
                )
                NavTab.COMMUNITY -> CommunityScreen(
                    vm = vm,
                    initialPlaylist = pendingCommunityPlaylist,
                    onConsumeInitialPlaylist = { pendingCommunityPlaylist = null },
                    onTrackMenu = { menuTrack = it },
                )
                NavTab.HISTORY -> HistoryScreen(
                    vm = vm,
                    onTrackMenu = { menuTrack = it },
                    onOpenChannel = { name, vid ->
                        channelOpen = true
                        vm.openChannel(name, videoId = vid)
                    },
                )
                NavTab.LIBRARY -> LibraryScreen(
                    vm = vm,
                    initialPlaylistId = pendingPlaylistId,
                    onConsumeInitialPlaylist = { pendingPlaylistId = null },
                    onTrackMenu = { menuTrack = it },
                    onOpenLocalAudio = onOpenLocalAudio,
                )
            }
        }
        } // end LocalSelaBackdrop=null inside appBackdrop
        } // end layerBackdrop background container

        // --- Top Soft Edge Fade Scrim so scrolling cards dissolve smoothly behind Status Bar & Header ---
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0.0f to tokens.bg.copy(alpha = 0.96f),
                        0.45f to tokens.bg.copy(alpha = 0.82f),
                        0.78f to tokens.bg.copy(alpha = 0.36f),
                        1.0f to Color.Transparent,
                    ),
                )
                .statusBarsPadding()
                .height(66.dp),
        )

        // --- Shared Floating Pill Top Bar across all 5 main tabs (exact `.mobile-header`) ---
        SelaMobileHeader(
            ytm = ytm,
            subtitle = if (ytm.connected) (ytm.name ?: "YouTube Music") else discovery.profile.regionLabel,
            onRefresh = {
                vm.refreshHome()
                vm.refreshLibrary()
            },
            onOpenSettings = { settingsOpen = true },
            onOpenAccount = { showAccountSheet = true },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // --- Floating Glow Glass MiniPlayer + Floating Glow Glass Pill Bottom Navigation ---
        val bottomFadeBrush = remember(tokens.bg) {
            Brush.verticalGradient(
                colorStops = Array(14) { i ->
                    val t = i / 13f
                    val eased = t * t * t
                    t to tokens.bg.copy(alpha = eased)
                },
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(bottomFadeBrush)
                .navigationBarsPadding()
                .padding(top = 20.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(
                visible = playback.track != null,
                enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = 380f)) { it } + fadeIn(tween(200)),
                exit = slideOutVertically(tween(220, easing = SelaEaseOut)) { it } + fadeOut(tween(160)),
            ) {
                MiniPlayerBar(
                    playback = playback,
                    onOpenNowPlaying = { openNowPlaying() },
                    onTogglePlay = { vm.togglePlayPause() },
                    onSkipNext = { vm.skipNext() },
                    onSkipPrevious = { vm.skipPrevious() },
                    onPullExpandDelta = { dy ->
                        val h = rootHeightPx.coerceAtLeast(800f)
                        sheetScope.launch {
                            sheetProgress.snapTo((sheetProgress.value - dy / h).coerceIn(0f, 1f))
                        }
                    },
                    onPullExpandEnd = { vy ->
                        if (sheetProgress.value > 0.22f || vy < -550f) {
                            val h = rootHeightPx.coerceAtLeast(800f)
                            sheetScope.launch {
                                sheetProgress.animateTo(
                                    targetValue = 1f,
                                    initialVelocity = (-vy / h).coerceIn(-2f, 6f),
                                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 195f),
                                )
                            }
                        } else {
                            closeNowPlaying(vy)
                        }
                    },
                )
            }

            // Draggable & Spring-Animated Liquid Glass Capsule Bottom Bar (Sela's 5-tab layout preserved)
            SelaLiquidBottomBar(
                currentTab = currentTab,
                onSelectTab = { currentTab = it },
            )
        }

        // --- Native Channel / Artist Studio Overlay ---
        AnimatedVisibility(
            visible = channelOpen && (channelProfile != null || channelLoading),
            enter = fadeIn(tween(240, easing = SelaEaseOut)) + slideInVertically(tween(300, easing = SelaEaseOut)) { it / 8 },
            exit = fadeOut(tween(200)) + slideOutVertically(tween(240, easing = SelaEaseOut)) { it / 8 },
        ) {
            ChannelScreen(
                vm = vm,
                onBack = {
                    channelOpen = false
                    vm.closeChannel()
                },
                onTrackMenu = { menuTrack = it },
            )
        }

        // --- Native Settings Overlay ---
        AnimatedVisibility(
            visible = settingsOpen,
            enter = fadeIn(tween(240, easing = SelaEaseOut)) + slideInVertically(tween(300, easing = SelaEaseOut)) { it / 8 },
            exit = fadeOut(tween(200)) + slideOutVertically(tween(240, easing = SelaEaseOut)) { it / 8 },
        ) {
            SettingsScreen(
                vm = vm,
                onClose = { settingsOpen = false },
            )
        }

        // --- Interactive Gesture-Driven Now Playing Sheet (Critically-damped BitChord / Apple Music spring) ---
        if (sheetProgress.value > 0.002f && playback.track != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = sheetProgress.value.coerceIn(0f, 1f)
                        translationY = (1f - p) * rootHeightPx
                        val cr = (1f - p) * 28.dp.toPx()
                        if (cr > 0.5f) {
                            shape = RoundedCornerShape(cr, cr, 0f, 0f)
                            clip = true
                        }
                    },
            ) {
                NowPlayingScreen(
                    vm = vm,
                    onClose = { closeNowPlaying() },
                    onOpenChannel = { name, vid ->
                        closeNowPlaying()
                        channelOpen = true
                        vm.openChannel(name, videoId = vid)
                    },
                    onOpenDriveMode = { driveModeOpen = true },
                    onOpenSleepTimer = { sleepTimerOpen = true },
                    onTrackMenu = { menuTrack = it },
                    onSheetDragDelta = { dy ->
                        val h = rootHeightPx.coerceAtLeast(800f)
                        sheetScope.launch {
                            sheetProgress.snapTo((sheetProgress.value - dy / h).coerceIn(0f, 1f))
                        }
                    },
                    onSheetDragEnd = { vy ->
                        if (sheetProgress.value < 0.78f || vy > 620f) {
                            closeNowPlaying(vy)
                        } else {
                            openNowPlaying(vy)
                        }
                    },
                )
            }
        }

        // --- Native Focus / Drive Mode ---
        AnimatedVisibility(
            visible = driveModeOpen && playback.track != null,
            enter = fadeIn(tween(280, easing = SelaEaseOut)) + scaleIn(tween(300, easing = SelaEaseOut), initialScale = 0.96f),
            exit = fadeOut(tween(220)) + scaleOut(tween(220), targetScale = 0.97f),
        ) {
            DriveModeScreen(
                vm = vm,
                onClose = { driveModeOpen = false },
                onOpenSleepTimer = { sleepTimerOpen = true },
            )
        }

        // --- Native Toast Pill ---
        AnimatedVisibility(
            visible = toast != null,
            enter = fadeIn(tween(220)) + slideInVertically(tween(280, easing = SelaEaseOut)) { -it },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(220, easing = SelaEaseOut)) { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(
                    top = if (nowPlayingOpen) 12.dp else 68.dp,
                    start = if (nowPlayingOpen) 72.dp else 20.dp,
                    end = if (nowPlayingOpen) 72.dp else 20.dp,
                ),
        ) {
            Surface(
                shape = CircleShape,
                color = tokens.surfaceElevated.copy(alpha = 0.96f),
                tonalElevation = 8.dp,
                shadowElevation = 12.dp,
                border = androidx.compose.foundation.BorderStroke(1.dp, tokens.accent.copy(alpha = 0.4f)),
            ) {
                Text(
                    text = toast ?: "",
                    color = tokens.text,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }

    if (showAccountSheet) {
        RootAccountBottomSheet(
            status = ytm,
            onDismiss = { showAccountSheet = false },
            onSignIn = {
                showAccountSheet = false
                onLaunchYtmLogin()
            },
            onSwitchAccount = {
                showAccountSheet = false
                vm.logoutYtm()
                onLaunchYtmLogin()
            },
            onSignOut = {
                showAccountSheet = false
                vm.logoutYtm()
            },
        )
    }

    if (sleepTimerOpen) {
        SleepTimerSheet(
            vm = vm,
            onDismiss = { sleepTimerOpen = false },
        )
    }

    // --- Native Track Action Sheet ---
    menuTrack?.let { tr ->
        TrackActionSheet(
            track = tr,
            playlists = playlists,
            onDismiss = { menuTrack = null },
            onPlayNext = { vm.enqueue(tr, next = true) },
            onAddToQueue = { vm.enqueue(tr, next = false) },
            onStartRadio = { vm.startSongRadio(tr) },
            onAddToPlaylist = { plId -> vm.addTrackToPlaylist(plId, tr) },
            onSaveOffline = { vm.saveOffline(tr) },
            onOpenChannel = {
                if (!tr.channel.isNullOrBlank()) {
                    channelOpen = true
                    vm.openChannel(tr.channel, videoId = tr.id)
                }
            },
            onBlockTrack = { vm.blockItem("track", tr.id, tr.title) },
            onBlockArtist = {
                if (!tr.channel.isNullOrBlank()) {
                    vm.blockItem("artist", tr.channel, tr.channel)
                }
            },
        )
    }

    // --- Native In-App Update Dialog ---
    updateResult?.let { upd ->
        AlertDialog(
            onDismissRequest = { vm.dismissUpdateDialog() },
            containerColor = tokens.surface,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = upd.releaseName.ifBlank { "Sela v${upd.latestVersion}" },
                    color = tokens.text,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "v${upd.currentVersion} → v${upd.latestVersion}",
                        color = tokens.accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                    )
                    if (!upd.notes.isNullOrBlank()) {
                        Text(upd.notes, color = tokens.textMuted, fontSize = 13.sp, maxLines = 8)
                    }
                    if (updateDownloading) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { updateProgress },
                            color = tokens.accent,
                            trackColor = Color.White.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth().clip(CircleShape),
                        )
                        Text(
                            "Mengunduh pembaruan… ${(updateProgress * 100).toInt()}%",
                            color = tokens.textMuted,
                            fontSize = 12.sp,
                        )
                    }
                }
            },
            dismissButton = {
                if (!updateDownloading) {
                    TextButton(onClick = { vm.dismissUpdateDialog() }) {
                        Text("Nanti", color = tokens.textMuted)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { vm.downloadAndInstallUpdate() },
                    enabled = !updateDownloading && !upd.downloadUrl.isNullOrBlank(),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.onAccent),
                ) {
                    Text(if (updateDownloading) "Mengunduh…" else "Unduh & Pasang", fontWeight = FontWeight.Bold)
                }
            },
        )
    }
    } // end CompositionLocalProvider(LocalSelaBackdrop)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RootAccountBottomSheet(
    status: YtmStatus,
    onDismiss: () -> Unit,
    onSignIn: () -> Unit,
    onSwitchAccount: () -> Unit,
    onSignOut: () -> Unit,
) {
    val tokens = LocalSelaTokens.current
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
        ) {
            if (status.connected) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .border(2.dp, tokens.accent, CircleShape)
                            .background(tokens.surfaceElevated),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!status.avatar.isNullOrBlank()) {
                            AsyncImage(
                                model = status.avatar,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().clip(CircleShape),
                            )
                        } else {
                            Text(
                                (status.name?.firstOrNull() ?: 'Y').uppercase(),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = tokens.accent,
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(status.name ?: "Akun YouTube Music", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = tokens.text)
                        if (!status.handle.isNullOrBlank()) {
                            Text(status.handle, color = tokens.textMuted, fontSize = 13.sp)
                        }
                        Spacer(Modifier.height(4.dp))
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFF4ADE80).copy(alpha = 0.14f),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF4ADE80)),
                                )
                                Text(
                                    text = "Tersinkron otomatis",
                                    color = Color(0xFF86EFAC),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                HorizontalDivider(color = tokens.border)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onSwitchAccount,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                    border = androidx.compose.foundation.BorderStroke(1.dp, tokens.border),
                ) {
                    Icon(Icons.Rounded.SwitchAccount, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Ganti akun Google", fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onSignOut,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFB7185).copy(alpha = 0.16f),
                        contentColor = Color(0xFFFDA4AF),
                    ),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Keluar dari akun", fontWeight = FontWeight.SemiBold)
                }
            } else {
                Text("YouTube Music", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Masuk dengan akun Google untuk rekomendasi personal, autoplay algoritma YT Music, dan sinkronisasi Lagu Disukai & Playlist otomatis.",
                    color = tokens.textMuted,
                    fontSize = 13.5.sp,
                )
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = onSignIn,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.onAccent),
                ) {
                    Icon(Icons.Rounded.AccountCircle, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Lanjutkan dengan Google", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
    }
}

/**
 * Draggable & Spring-Animated Apple Liquid Glass Floating Capsule Bottom Bar.
 * Preserves Sela's exact 5-tab layout while allowing smooth finger sliding & glass lens physics.
 */
@Composable
private fun SelaLiquidBottomBar(
    currentTab: NavTab,
    onSelectTab: (NavTab) -> Unit,
) {
    val tokens = LocalSelaTokens.current
    val tabs = NavTab.entries
    val tabCount = tabs.size
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val viewConfig = LocalViewConfiguration.current
    val glass = tokens.isLiquidGlass && !tokens.appearance.liteGlass

    val latestTab by rememberUpdatedState(currentTab)
    val latestOnSelect by rememberUpdatedState(onSelectTab)

    val pillPos = remember { Animatable(currentTab.ordinal.toFloat()) }
    var isDragging by remember { mutableStateOf(false) }
    var isSettling by remember { mutableStateOf(false) }
    var dragVelocityStretch by remember { mutableFloatStateOf(0f) }
    var barWidthPx by remember { mutableFloatStateOf(0f) }

    // Only react to external tab changes (e.g. Back button) — NEVER fight an active drag/settle!
    LaunchedEffect(currentTab.ordinal) {
        if (!isDragging && !isSettling) {
            if (tokens.appearance.animations) {
                pillPos.animateTo(
                    targetValue = currentTab.ordinal.toFloat(),
                    animationSpec = spring(dampingRatio = 0.74f, stiffness = 460f),
                )
            } else {
                pillPos.snapTo(currentTab.ordinal.toFloat())
            }
        }
    }

    val liftScale by animateFloatAsState(
        targetValue = if (isDragging) 1.09f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 520f),
        label = "glassPillLift",
    )
    val stretchX by animateFloatAsState(
        targetValue = if (isDragging) (1f + dragVelocityStretch.coerceIn(0f, 0.16f)) else 1f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 480f),
        label = "glassPillStretch",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(60.dp)
            .selaGlowGlass(
                shape = remember { ContinuousCornerShape(percent = 50) },
                accentGlow = glass,
                alpha = if (glass) 0.86f else 0.96f,
                backdropBlur = true,
            )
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
                            // Finger lifted!
                            val target = if (draggingNow) {
                                // Flick boost so a quick single swipe smoothly reaches the next tab!
                                val rawSlot = pillPos.value + (lastDeltaX / slotWidth * 0.45f).coerceIn(-0.45f, 0.45f)
                                rawSlot.roundToInt().coerceIn(0, tabCount - 1)
                            } else {
                                (down.position.x / slotWidth).toInt().coerceIn(0, tabCount - 1)
                            }
                            isDragging = false
                            dragVelocityStretch = 0f
                            isSettling = true
                            scope.launch {
                                try {
                                    pillPos.animateTo(
                                        targetValue = target.toFloat(),
                                        animationSpec = spring(dampingRatio = 0.74f, stiffness = 500f),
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
                            val startSlot = (change.position.x / slotWidth).coerceIn(0f, (tabCount - 1).toFloat())
                            lastHaptic = startSlot.roundToInt().coerceIn(0, tabCount - 1)
                            scope.launch { pillPos.snapTo(startSlot) }
                        }

                        if (draggingNow) {
                            change.consume()
                            val nextPos = ((change.position.x / slotWidth) - 0.5f)
                                .coerceIn(0f, (tabCount - 1).toFloat())
                            dragVelocityStretch = (abs(dx) / 28f).coerceIn(0f, 0.16f)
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
        // Sliding Draggable Liquid Glass Selection Pill (matched to Now Playing tab bar & BitChord)
        if (barWidthPx > 0f) {
            val slotWidthPx = barWidthPx / tabCount
            val stretch = (stretchX - 1f).coerceIn(0f, 0.16f)
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(1f / tabCount)
                    .graphicsLayer {
                        translationX = pillPos.value * slotWidthPx
                        scaleX = liftScale * (1f + stretch)
                        scaleY = liftScale * (1f - stretch * 0.5f)
                    }
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = if (isDragging) 0.36f else 0.22f),
                                Color.White.copy(alpha = if (isDragging) 0.14f else 0.08f),
                                tokens.accent.copy(alpha = if (isDragging) 0.20f else 0.12f),
                            ),
                        ),
                    )
                    .border(
                        width = if (isDragging || glass) 1.1.dp else 0.85.dp,
                        brush = Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = if (isDragging) 0.72f else 0.46f),
                                Color.White.copy(alpha = 0.14f),
                            ),
                        ),
                        shape = CircleShape,
                    ),
            )
        }

        // Sela's 5 Tab Items (bar handles unified tap + drag)
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { idx, tab ->
                val proximity = (1f - abs(pillPos.value - idx)).coerceIn(0f, 1f)
                val active = proximity > 0.55f || (!isDragging && !isSettling && currentTab == tab)
                val contentColor by animateColorAsState(
                    targetValue = if (active) Color.White else tokens.textMuted.copy(alpha = 0.65f),
                    animationSpec = tween(160),
                    label = "navColor_$idx",
                )
                val iconScale = 1f + 0.06f * proximity
                val iconLift = 0.dp

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = contentColor,
                        modifier = Modifier
                            .size(22.dp)
                            .offset(y = iconLift)
                            .graphicsLayer {
                                scaleX = iconScale
                                scaleY = iconScale
                            },
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = tab.label,
                        color = contentColor,
                        fontSize = 10.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        letterSpacing = 0.1.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
