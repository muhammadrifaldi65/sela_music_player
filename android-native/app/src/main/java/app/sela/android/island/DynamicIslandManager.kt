package app.sela.android.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.media3.common.util.UnstableApi
import app.sela.android.MainActivity
import app.sela.android.model.PlaybackUiState
import app.sela.android.playback.SelaPlaybackService
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 100% Zero-Glitch 120fps iPhone-Style System-Wide Dynamic Island Overlay.
 *
 * Architectural guarantee against Android / MIUI / HyperOS WindowManager resize/move bugs:
 * 1. `visualRoot` (`IslandMorphContainer`) is permanently fixed at `MATCH_PARENT x (expandedH + pad)`
 *    anchored at `(0, offsetY)`. Its `x, y, width, height` NEVER change during open or close —
 *    so SurfaceFlinger & MIUI NEVER trigger a window-move or buffer-reallocation animation!
 * 2. When collapsed, `visualRoot` sets `FLAG_NOT_TOUCHABLE` so 100% of touches pass through to apps,
 *    while a tiny transparent fixed-size `compactHitView` positioned directly over the compact pill
 *    captures taps / swipe-down to expand.
 * 3. When expanded, `visualRoot` clears `FLAG_NOT_TOUCHABLE` (with IDENTICAL geometry!) and
 *    `compactHitView` sets `FLAG_NOT_TOUCHABLE`. Tapping `X`, swiping up, or tapping outside the
 *    capsule smoothly morphs back to center with zero horizontal jump or frame blink.
 */
@UnstableApi
object DynamicIslandManager {
    private const val PREFS = "sela_native_prefs"
    private const val KEY_ENABLED = "dynamic_island_enabled"
    private const val KEY_OFFSET_Y = "dynamic_island_offset_y"

    private val main = Handler(Looper.getMainLooper())
    private val imgLoader = Executors.newSingleThreadExecutor()

    // Silky Apple-style spring expand & pure monotonic deceleration close
    private val expandInterpolator = PathInterpolator(0.20f, 1.07f, 0.34f, 1f)
    private val collapseInterpolator = PathInterpolator(0.25f, 0.0f, 0.18f, 1f)

    private var windowManager: WindowManager? = null
    private var visualRoot: IslandMorphContainer? = null
    private var compactHitView: View? = null
    private var compactRow: LinearLayout? = null
    private var expandedCol: LinearLayout? = null

    private var compactArt: ImageView? = null
    private var waveBars: List<View> = emptyList()
    private var expWaveBars: List<View> = emptyList()
    private var expArt: ImageView? = null
    private var expTitle: TextView? = null
    private var expArtist: TextView? = null
    private var expPlayIcon: VectorIconView? = null
    private var expPlayContainer: FrameLayout? = null
    private var expProgress: ProgressBar? = null
    private var expTimeLeft: TextView? = null
    private var expTimeRight: TextView? = null

    private var waveAnim: ValueAnimator? = null
    private var morphAnim: ValueAnimator? = null
    private var appInForeground = true
    private var expanded = false
    private var animating = false
    private var latestState = PlaybackUiState()
    private var lastArtTrackId: String? = null
    private var cachedBitmap: Bitmap? = null
    private var accentColor: Int = Color.parseColor("#A8C9F5")

    private var compactW = 0
    private var compactH = 0
    private var expandedW = 0
    private var expandedH = 0
    private var touchStartY = 0f
    private var touchStartX = 0f

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
        syncVisibility(context)
    }

    fun getOffsetY(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_OFFSET_Y, 6)

    fun setOffsetY(context: Context, offsetDp: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_OFFSET_Y, offsetDp.coerceIn(-8, 28)).apply()
        main.post { updateWindowPosition(context) }
    }

    fun setAccentColor(color: Int) {
        accentColor = color
        main.post { applyAccentTint() }
    }

    fun hasOverlayPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun onAppForegroundChanged(context: Context, inForeground: Boolean) {
        appInForeground = inForeground
        if (inForeground) {
            expanded = false
        }
        syncVisibility(context)
    }

    fun onPlaybackStateChanged(context: Context, state: PlaybackUiState) {
        latestState = state
        syncVisibility(context)
        main.post { bindState(context, state) }
    }

    fun hide(context: Context) {
        expanded = false
        main.post { detachOverlay() }
    }

    private fun syncVisibility(context: Context) {
        val shouldShow = !appInForeground &&
            isEnabled(context) &&
            hasOverlayPermission(context) &&
            latestState.track != null
        main.post {
            if (shouldShow) {
                if (visualRoot == null) {
                    attachOverlay(context.applicationContext)
                }
                bindState(context.applicationContext, latestState)
            } else {
                detachOverlay()
            }
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    private fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    private fun attachOverlay(context: Context) {
        if (visualRoot != null) return
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        windowManager = wm

        val screenW = context.resources.displayMetrics.widthPixels
        compactW = dp(context, 134)
        compactH = dp(context, 34)
        expandedW = (screenW - dp(context, 24)).coerceAtMost(dp(context, 356))
        expandedH = dp(context, 224)

        val root = IslandMorphContainer(context).apply {
            curWidth = compactW.toFloat()
            curHeight = compactH.toFloat()
            curRadius = dpF(context, 17f)
            strokePx = dpF(context, 1f)
            strokeColor = Color.parseColor("#2AFFFFFF")
            setLayerType(View.LAYER_TYPE_NONE, null)
        }

        // --- Compact Punch-Hole Capsule (Permanently centered at top of MATCH_PARENT visualRoot!) ---
        val compact = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 9), 0, dp(context, 10), 0)
            layoutParams = FrameLayout.LayoutParams(
                compactW,
                compactH,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            )
        }

        val miniArt = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1A1C22"))
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(context, 22), dp(context, 22))
        }
        compactArt = miniArt

        val cameraCradle = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(context, 24), 1f)
        }

        val (waveBox, bars) = createWaveView(context)
        waveBars = bars

        compact.addView(miniArt)
        compact.addView(cameraCradle)
        compact.addView(waveBox)
        compactRow = compact

        // --- Expanded Rich OLED Island (Permanently centered at top of MATCH_PARENT visualRoot!) ---
        val exp = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.INVISIBLE
            alpha = 0f
            setPadding(dp(context, 16), dp(context, 34), dp(context, 16), dp(context, 14))
            layoutParams = FrameLayout.LayoutParams(
                expandedW,
                expandedH,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            )
        }

        // Row 0: Header below status bar (Sela left | spacer | waveform + crisp vector close right)
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(context, 28),
            )
        }
        val brandPill = TextView(context).apply {
            text = "Sela"
            setTextColor(Color.parseColor("#E8ECF4"))
            textSize = 11f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(context, 9), dp(context, 2), dp(context, 9), dp(context, 2))
            background = GradientDrawable().apply {
                cornerRadius = dpF(context, 99f)
                setColor(Color.parseColor("#1AFFFFFF"))
            }
        }
        val expCameraSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(context, 24), 1f)
        }
        val (expWaveBox, expBars) = createWaveView(context)
        expWaveBars = expBars

        val closeWrap = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#24FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)).apply {
                marginStart = dp(context, 8)
            }
            addView(
                VectorIconView(context, IconGlyph.CLOSE, Color.parseColor("#E2E6EE")).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(context, 12), dp(context, 12), Gravity.CENTER)
                },
            )
            setOnClickListener { setExpanded(context, false) }
        }
        headerRow.addView(brandPill)
        headerRow.addView(expCameraSpacer)
        headerRow.addView(expWaveBox)
        headerRow.addView(closeWrap)

        // Row 1: Artwork + Title/Artist + Open button
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(context, 10) }
        }
        val largeArt = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                cornerRadius = dpF(context, 12f)
                setColor(Color.parseColor("#1A1C22"))
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(dp(context, 50), dp(context, 50))
            setOnClickListener { openSela(context) }
        }
        expArt = largeArt

        val metaCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(context, 12)
                marginEnd = dp(context, 8)
            }
            setOnClickListener { openSela(context) }
        }
        val titleTv = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 14.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val artistTv = TextView(context).apply {
            setTextColor(Color.parseColor("#9DA3B0"))
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        expTitle = titleTv
        expArtist = artistTv
        metaCol.addView(titleTv)
        metaCol.addView(artistTv)

        val openPill = TextView(context).apply {
            text = "Buka"
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(context, 12), dp(context, 5), dp(context, 12), dp(context, 5))
            background = GradientDrawable().apply {
                cornerRadius = dpF(context, 99f)
                setColor(Color.parseColor("#20FFFFFF"))
            }
            setOnClickListener { openSela(context) }
        }

        topRow.addView(largeArt)
        topRow.addView(metaCol)
        topRow.addView(openPill)

        // Row 2: Progress bar
        val progRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(context, 12) }
        }
        val tLeft = TextView(context).apply {
            text = "0:00"
            setTextColor(Color.parseColor("#959BA8"))
            textSize = 10.5f
        }
        val prog = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            val bg = GradientDrawable().apply {
                cornerRadius = dpF(context, 4f)
                setColor(Color.parseColor("#29FFFFFF"))
            }
            val fill = ClipDrawable(
                GradientDrawable().apply {
                    cornerRadius = dpF(context, 4f)
                    setColor(Color.WHITE)
                },
                Gravity.START,
                ClipDrawable.HORIZONTAL,
            )
            progressDrawable = LayerDrawable(arrayOf(bg, fill)).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(context, 3) + 1, 1f).apply {
                marginStart = dp(context, 8)
                marginEnd = dp(context, 8)
            }
        }
        val tRight = TextView(context).apply {
            text = "0:00"
            setTextColor(Color.parseColor("#959BA8"))
            textSize = 10.5f
        }
        expTimeLeft = tLeft
        expProgress = prog
        expTimeRight = tRight
        progRow.addView(tLeft)
        progRow.addView(prog)
        progRow.addView(tRight)

        // Row 3: Crisp Vector Transport Controls (ZERO unicode emojis!)
        val ctrlRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(context, 12) }
        }

        fun makeVectorBtn(
            glyph: IconGlyph,
            isPrimary: Boolean,
            onClick: () -> Unit,
        ): Pair<FrameLayout, VectorIconView> {
            val iconColor = if (isPrimary) Color.parseColor("#0D0F14") else Color.WHITE
            val iconView = VectorIconView(context, glyph, iconColor).apply {
                val isz = dp(context, if (isPrimary) 20 else 18)
                layoutParams = FrameLayout.LayoutParams(isz, isz, Gravity.CENTER)
            }
            val container = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (isPrimary) Color.WHITE else Color.parseColor("#18FFFFFF"))
                }
                val sz = dp(context, if (isPrimary) 44 else 38)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    marginStart = dp(context, 14)
                    marginEnd = dp(context, 14)
                }
                addView(iconView)
                setOnClickListener {
                    animate().scaleX(0.88f).scaleY(0.88f).setDuration(75).withEndAction {
                        animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                    }.start()
                    onClick()
                }
            }
            return container to iconView
        }

        val (prevWrap, _) = makeVectorBtn(IconGlyph.PREV, false) {
            SelaPlaybackService.withService(context) { it.advance(-1, false) }
        }
        val (playWrap, playGlyph) = makeVectorBtn(IconGlyph.PLAY, true) {
            SelaPlaybackService.withService(context) { it.togglePlayPause() }
        }
        expPlayContainer = playWrap
        expPlayIcon = playGlyph
        val (nextWrap, _) = makeVectorBtn(IconGlyph.NEXT, false) {
            SelaPlaybackService.withService(context) { it.advance(1, false) }
        }

        ctrlRow.addView(prevWrap)
        ctrlRow.addView(playWrap)
        ctrlRow.addView(nextWrap)

        exp.addView(headerRow)
        exp.addView(topRow)
        exp.addView(progRow)
        exp.addView(ctrlRow)
        expandedCol = exp

        root.addView(compact)
        root.addView(exp)

        // Expanded touch handler: tap outside capsule, ACTION_OUTSIDE, or swipe up -> collapse!
        root.setOnTouchListener { _, event ->
            if (!expanded) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_OUTSIDE -> {
                    setExpanded(context, false)
                    true
                }
                MotionEvent.ACTION_DOWN -> {
                    touchStartX = event.x
                    touchStartY = event.y
                    if (!root.containsPoint(event.x, event.y)) {
                        setExpanded(context, false)
                        true
                    } else false
                }
                MotionEvent.ACTION_UP -> {
                    val dy = event.y - touchStartY
                    if (dy < -dp(context, 28)) {
                        setExpanded(context, false)
                        true
                    } else false
                }
                else -> false
            }
        }

        // Tiny transparent touch target sitting over the compact pill when collapsed
        val hitView = View(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnTouchListener { _, event ->
                if (expanded) return@setOnTouchListener false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        touchStartX = event.rawX
                        touchStartY = event.rawY
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dx = abs(event.rawX - touchStartX)
                        val dy = event.rawY - touchStartY
                        // Single tap OR swipe down opens Dynamic Island smoothly!
                        if (dy > dp(context, 16) || (dx < dp(context, 18) && abs(dy) < dp(context, 18))) {
                            setExpanded(context, true)
                        }
                        true
                    }
                    else -> false
                }
            }
        }

        val visualParams = buildVisualParams(context, touchable = false)
        val hitParams = buildCompactHitParams(context, touchable = true)

        try {
            wm.addView(root, visualParams)
            wm.addView(hitView, hitParams)
            visualRoot = root
            compactHitView = hitView

            // Smooth entry scale-pop centered on the compact pill
            root.alpha = 0f
            root.curWidth = compactW * 0.76f
            root.curHeight = compactH * 0.76f
            root.invalidate()
            val entryAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 280L
                interpolator = expandInterpolator
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    root.alpha = f.coerceIn(0f, 1f)
                    root.curWidth = compactW * (0.76f + 0.24f * f)
                    root.curHeight = compactH * (0.76f + 0.24f * f)
                    root.invalidate()
                }
            }
            morphAnim = entryAnim
            entryAnim.start()
            startWaveAnim()
        } catch (_: Exception) {
            runCatching { wm.removeViewImmediate(root) }
            runCatching { wm.removeViewImmediate(hitView) }
            visualRoot = null
            compactHitView = null
        }
    }

    private fun createWaveView(context: Context): Pair<LinearLayout, List<View>> {
        val waveBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(context, 14),
            )
        }
        val bars = (0 until 4).map { idx ->
            View(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dpF(context, 4f)
                    setColor(accentColor)
                }
                layoutParams = LinearLayout.LayoutParams(dp(context, 2) + 1, dp(context, 12)).apply {
                    if (idx > 0) marginStart = dp(context, 2)
                }
            }.also { waveBox.addView(it) }
        }
        return waveBox to bars
    }

    private fun overlayType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    private fun buildVisualParams(context: Context, touchable: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            expandedH + dp(context, 14),
            overlayType(),
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = dp(context, getOffsetY(context))
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun buildCompactHitParams(context: Context, touchable: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (!touchable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        // Slightly taller (+12dp below compact pill) so tapping below the 80px status bar always hits reliably
        return WindowManager.LayoutParams(
            compactW + dp(context, 14),
            compactH + dp(context, 12),
            overlayType(),
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(context, getOffsetY(context))
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    /**
     * Toggles ONLY touchability flags — NEVER alters `x`, `y`, `width`, or `height`!
     * That guarantees ZERO WindowManager / MIUI move-or-resize animations forever.
     */
    private fun updateTouchMode(context: Context, isExpanded: Boolean) {
        val wm = windowManager ?: return
        visualRoot?.let { vr ->
            val lp = vr.layoutParams as? WindowManager.LayoutParams ?: return@let
            val wantNotTouchable = !isExpanded
            val hasNotTouchable = (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
            if (wantNotTouchable != hasNotTouchable) {
                lp.flags = if (wantNotTouchable) {
                    lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                }
                runCatching { wm.updateViewLayout(vr, lp) }
            }
        }
        compactHitView?.let { hv ->
            val lp = hv.layoutParams as? WindowManager.LayoutParams ?: return@let
            val wantNotTouchable = isExpanded
            val hasNotTouchable = (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
            if (wantNotTouchable != hasNotTouchable) {
                lp.flags = if (wantNotTouchable) {
                    lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                }
                runCatching { wm.updateViewLayout(hv, lp) }
            }
        }
    }

    private fun updateWindowPosition(context: Context) {
        val wm = windowManager ?: return
        val yPx = dp(context, getOffsetY(context))
        visualRoot?.let { vr ->
            val lp = vr.layoutParams as? WindowManager.LayoutParams ?: return@let
            if (lp.y != yPx) {
                lp.y = yPx
                runCatching { wm.updateViewLayout(vr, lp) }
            }
        }
        compactHitView?.let { hv ->
            val lp = hv.layoutParams as? WindowManager.LayoutParams ?: return@let
            if (lp.y != yPx) {
                lp.y = yPx
                runCatching { wm.updateViewLayout(hv, lp) }
            }
        }
    }

    private fun setExpanded(context: Context, next: Boolean) {
        if (expanded == next && !animating) return
        expanded = next
        val root = visualRoot ?: return
        val compact = compactRow ?: return
        val exp = expandedCol ?: return

        morphAnim?.cancel()
        animating = true

        // Toggle touch routing immediately — ZERO geometry change, ZERO layout jump!
        updateTouchMode(context, next)

        if (next) {
            exp.visibility = View.VISIBLE
            exp.alpha = 0f
            exp.scaleX = 0.94f
            exp.scaleY = 0.94f
            compact.visibility = View.VISIBLE
            root.strokeColor = ColorUtils.setAlphaComponent(Color.WHITE, 46)
        } else {
            compact.visibility = View.VISIBLE
            compact.alpha = 0f
            compact.scaleX = 0.90f
            compact.scaleY = 0.90f
            root.strokeColor = Color.parseColor("#2AFFFFFF")
        }

        val startW = root.curWidth
        val startH = root.curHeight
        val startR = root.curRadius
        val endW = if (next) expandedW.toFloat() else compactW.toFloat()
        val endH = if (next) expandedH.toFloat() else compactH.toFloat()
        val endR = if (next) dpF(context, 30f) else dpF(context, 17f)

        var cancelled = false
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (next) 370L else 290L
            interpolator = if (next) expandInterpolator else collapseInterpolator
            addUpdateListener { va ->
                val f = va.animatedValue as Float
                root.curWidth = (startW + (endW - startW) * f).coerceAtLeast(compactW * 0.90f)
                root.curHeight = (startH + (endH - startH) * f).coerceAtLeast(compactH * 0.90f)
                root.curRadius = (startR + (endR - startR) * f).coerceAtLeast(dpF(context, 16f))
                root.invalidate()

                if (next) {
                    compact.alpha = (1f - f * 3.8f).coerceIn(0f, 1f)
                    val ef = ((f - 0.16f) / 0.64f).coerceIn(0f, 1f)
                    exp.alpha = ef
                    val sc = 0.94f + 0.06f * ef
                    exp.scaleX = sc
                    exp.scaleY = sc
                } else {
                    val ef = (1f - f * 3.0f).coerceIn(0f, 1f)
                    exp.alpha = ef
                    val esc = 0.92f + 0.08f * ef
                    exp.scaleX = esc
                    exp.scaleY = esc

                    val cf = ((f - 0.38f) / 0.62f).coerceIn(0f, 1f)
                    compact.alpha = cf
                    val csc = 0.90f + 0.10f * cf
                    compact.scaleX = csc
                    compact.scaleY = csc
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    animating = false
                    if (next) {
                        compact.visibility = View.INVISIBLE
                        compact.alpha = 1f
                        compact.scaleX = 1f
                        compact.scaleY = 1f
                        exp.alpha = 1f
                        exp.scaleX = 1f
                        exp.scaleY = 1f
                    } else {
                        exp.visibility = View.INVISIBLE
                        exp.alpha = 0f
                        exp.scaleX = 1f
                        exp.scaleY = 1f
                        compact.visibility = View.VISIBLE
                        compact.alpha = 1f
                        compact.scaleX = 1f
                        compact.scaleY = 1f
                        root.curWidth = compactW.toFloat()
                        root.curHeight = compactH.toFloat()
                        root.curRadius = dpF(context, 17f)
                        root.invalidate()
                    }
                }
            })
        }
        morphAnim = anim
        anim.start()
    }

    private fun openSela(context: Context) {
        expanded = false
        detachOverlay()
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun bindState(context: Context, state: PlaybackUiState) {
        val track = state.track ?: return
        expTitle?.text = track.title
        expArtist?.text = track.channel ?: "Sela"
        expPlayIcon?.setGlyph(if (state.paused) IconGlyph.PLAY else IconGlyph.PAUSE)

        val pct = if (state.durationSec > 0) ((state.positionSec / state.durationSec) * 1000).toInt().coerceIn(0, 1000) else 0
        expProgress?.progress = pct
        expTimeLeft?.text = formatClock(state.positionSec)
        expTimeRight?.text = formatClock(state.durationSec)

        if (state.isPlaying) {
            if (waveAnim?.isRunning != true) startWaveAnim()
        } else {
            waveAnim?.cancel()
            (waveBars + expWaveBars).forEachIndexed { idx, v -> v.scaleY = if (idx % 2 == 1) 0.55f else 0.30f }
        }

        if (lastArtTrackId != track.id) {
            lastArtTrackId = track.id
            cachedBitmap = null
            if (track.artworkUrl.isNotBlank()) {
                val url = track.artworkUrl
                imgLoader.execute {
                    val bmp = runCatching {
                        URL(url).openStream().use { BitmapFactory.decodeStream(it) }
                    }.getOrNull()
                    if (bmp != null && lastArtTrackId == track.id) {
                        cachedBitmap = bmp
                        main.post {
                            compactArt?.setImageBitmap(bmp)
                            expArt?.setImageBitmap(bmp)
                        }
                    }
                }
            }
        } else if (cachedBitmap != null) {
            compactArt?.setImageBitmap(cachedBitmap)
            expArt?.setImageBitmap(cachedBitmap)
        }
    }

    private fun applyAccentTint() {
        (waveBars + expWaveBars).forEach { v ->
            (v.background as? GradientDrawable)?.setColor(accentColor)
        }
    }

    private fun startWaveAnim() {
        waveAnim?.cancel()
        val allBars = waveBars + expWaveBars
        if (allBars.isEmpty()) return
        waveAnim = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
            duration = 1050L
            repeatCount = ObjectAnimator.INFINITE
            addUpdateListener { anim ->
                val phase = anim.animatedValue as Float
                allBars.forEachIndexed { idx, v ->
                    val s = 0.25f + 0.75f * kotlin.math.abs(kotlin.math.sin(phase + (idx % 4) * 1.15f))
                    v.scaleY = s
                }
            }
            start()
        }
    }

    private fun detachOverlay() {
        morphAnim?.cancel()
        morphAnim = null
        waveAnim?.cancel()
        waveAnim = null
        animating = false
        visualRoot?.let { runCatching { windowManager?.removeViewImmediate(it) } }
        compactHitView?.let { runCatching { windowManager?.removeViewImmediate(it) } }
        visualRoot = null
        compactHitView = null
        compactRow = null
        expandedCol = null
        compactArt = null
        expArt = null
        expTitle = null
        expArtist = null
        expPlayIcon = null
        expPlayContainer = null
        expProgress = null
        expTimeLeft = null
        expTimeRight = null
        waveBars = emptyList()
        expWaveBars = emptyList()
    }

    private fun formatClock(secs: Double): String {
        if (!secs.isFinite() || secs < 0) return "0:00"
        val total = secs.toInt()
        return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
    }

    /**
     * Zero-relayout, fixed-size GPU-clipped OLED morph container.
     * Always spans `MATCH_PARENT x (expandedH + pad)` so WindowManager NEVER moves or resizes it!
     */
    private class IslandMorphContainer(context: Context) : FrameLayout(context) {
        var curWidth = 300f
        var curHeight = 90f
        var curRadius = 45f
        var strokePx = 2f
        var strokeColor = Color.parseColor("#2AFFFFFF")

        private val rect = RectF()
        private val clipPath = Path()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#FA030407")
        }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }

        init {
            setWillNotDraw(false)
            clipChildren = false
            clipToPadding = false
        }

        fun containsPoint(x: Float, y: Float): Boolean = rect.contains(x, y)

        override fun dispatchDraw(canvas: Canvas) {
            val w = width.toFloat()
            val halfW = curWidth / 2f
            val left = (w / 2f - halfW).coerceAtLeast(strokePx)
            val right = (w / 2f + halfW).coerceAtMost(w - strokePx)
            val top = strokePx
            val bottom = (curHeight + strokePx).coerceAtMost(height.toFloat() - strokePx)

            rect.set(left, top, right, bottom)
            clipPath.reset()
            clipPath.addRoundRect(rect, curRadius, curRadius, Path.Direction.CW)

            val save = canvas.save()
            canvas.drawPath(clipPath, fillPaint)
            canvas.clipPath(clipPath)
            super.dispatchDraw(canvas)
            canvas.restoreToCount(save)

            rimPaint.strokeWidth = strokePx
            rimPaint.color = strokeColor
            canvas.drawPath(clipPath, rimPaint)
        }
    }

    private enum class IconGlyph { PREV, PLAY, PAUSE, NEXT, CLOSE }

    /**
     * Crisp vector Canvas icons for Dynamic Island controls (zero unicode/emoji text).
     */
    private class VectorIconView(
        context: Context,
        private var glyph: IconGlyph,
        color: Int,
    ) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            this.color = color
        }
        private val path = Path()

        fun setGlyph(next: IconGlyph) {
            if (glyph != next) {
                glyph = next
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            path.reset()
            when (glyph) {
                IconGlyph.PLAY -> {
                    path.moveTo(w * 0.28f, h * 0.16f)
                    path.lineTo(w * 0.84f, h * 0.50f)
                    path.lineTo(w * 0.28f, h * 0.84f)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
                IconGlyph.PAUSE -> {
                    val r = w * 0.08f
                    canvas.drawRoundRect(w * 0.22f, h * 0.18f, w * 0.43f, h * 0.82f, r, r, fillPaint)
                    canvas.drawRoundRect(w * 0.57f, h * 0.18f, w * 0.78f, h * 0.82f, r, r, fillPaint)
                }
                IconGlyph.PREV -> {
                    val r = w * 0.06f
                    canvas.drawRoundRect(w * 0.16f, h * 0.20f, w * 0.28f, h * 0.80f, r, r, fillPaint)
                    path.moveTo(w * 0.80f, h * 0.20f)
                    path.lineTo(w * 0.34f, h * 0.50f)
                    path.lineTo(w * 0.80f, h * 0.80f)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
                IconGlyph.NEXT -> {
                    val r = w * 0.06f
                    canvas.drawRoundRect(w * 0.72f, h * 0.20f, w * 0.84f, h * 0.80f, r, r, fillPaint)
                    path.moveTo(w * 0.20f, h * 0.20f)
                    path.lineTo(w * 0.66f, h * 0.50f)
                    path.lineTo(w * 0.20f, h * 0.80f)
                    path.close()
                    canvas.drawPath(path, fillPaint)
                }
                IconGlyph.CLOSE -> {
                    strokePaint.strokeWidth = w * 0.16f
                    canvas.drawLine(w * 0.20f, h * 0.20f, w * 0.80f, h * 0.80f, strokePaint)
                    canvas.drawLine(w * 0.80f, h * 0.20f, w * 0.20f, h * 0.80f, strokePaint)
                }
            }
        }
    }
}
