package app.sela.desktop

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.webkit.WebView
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt

class MainActivity : TauriActivity() {
  private var appWebView: WebView? = null
  private var lastCutoutJs: String? = null

  private fun pushCutoutCssVars(insets: WindowInsetsCompat) {
    val density = resources.displayMetrics.density.coerceAtLeast(1f)
    val statusTopPx = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
    val safeTopDp = (statusTopPx / density).roundToInt()

    var hasCutout = 0
    var cutoutTopDp = 6
    var cutoutHeightDp = 26
    var cutoutWidthDp = 28

    val cutout = insets.displayCutout
    if (cutout != null) {
      val topRect = cutout.boundingRects
        .filter { it.width() > 0 && it.height() > 0 && it.top <= statusTopPx.coerceAtLeast(160) }
        .minByOrNull { it.top }
      if (topRect != null) {
        hasCutout = 1
        cutoutTopDp = (topRect.top / density).roundToInt().coerceAtLeast(2)
        cutoutHeightDp = (topRect.height() / density).roundToInt().coerceIn(18, 44)
        cutoutWidthDp = (topRect.width() / density).roundToInt().coerceIn(18, 120)
      } else if (cutout.safeInsetTop > 0) {
        hasCutout = 1
        val insetDp = (cutout.safeInsetTop / density).roundToInt()
        cutoutHeightDp = (insetDp - 8).coerceIn(22, 34)
        cutoutTopDp = ((insetDp - cutoutHeightDp) / 2).coerceAtLeast(4)
      }
    }

    val js = """
      (function(){
        var r = document.documentElement.style;
        r.setProperty('--sela-safe-top', '${safeTopDp}px');
        r.setProperty('--sela-cutout-top', '${cutoutTopDp}px');
        r.setProperty('--sela-cutout-height', '${cutoutHeightDp}px');
        r.setProperty('--sela-cutout-width', '${cutoutWidthDp}px');
        document.documentElement.dataset.hasCutout = '${hasCutout}';
      })();
    """.trimIndent()
    lastCutoutJs = js
    appWebView?.post { appWebView?.evaluateJavascript(js, null) }
  }

  override fun onWebViewCreate(webView: WebView) {
    super.onWebViewCreate(webView)
    appWebView = webView
    webView.overScrollMode = WebView.OVER_SCROLL_NEVER
    lastCutoutJs?.let { js ->
      webView.postDelayed({ webView.evaluateJavascript(js, null) }, 350)
      webView.postDelayed({ webView.evaluateJavascript(js, null) }, 1200)
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      window.attributes = window.attributes.apply {
        layoutInDisplayCutoutMode =
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
      }
    }
    super.onCreate(savedInstanceState)

    ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { view, insets ->
      pushCutoutCssVars(insets)
      ViewCompat.onApplyWindowInsets(view, insets)
    }
    ViewCompat.requestApplyInsets(window.decorView)

    onBackPressedDispatcher.addCallback(
      this,
      object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
          val wv = appWebView
          if (wv == null) {
            moveTaskToBack(true)
            return
          }
          wv.evaluateJavascript("(function(){ return window.__selaHandleBack ? window.__selaHandleBack() : false; })()") { raw ->
            if (raw != "true") {
              moveTaskToBack(true)
            }
          }
        }
      },
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
      ActivityCompat.requestPermissions(
        this,
        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
        1001,
      )
    }
  }
}
