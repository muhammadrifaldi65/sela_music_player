package app.sela.android

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Isolated native Activity used ONLY for Google OAuth sign-in to YouTube Music.
 * Captures the authenticated music.youtube.com cookies over HTTPS and closes immediately.
 */
class YtmLoginActivity : ComponentActivity() {
    companion object {
        const val EXTRA_COOKIE = "ytm_cookie"
        private const val LOGIN_URL =
            "https://accounts.google.com/ServiceLogin?service=youtube&passive=false&continue=https://music.youtube.com/"
        private const val CHROME_MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
    }

    private val settled = AtomicBoolean(false)
    private var loginWebView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121316"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1B1D22"))
            val dp = resources.displayMetrics.density
            setPadding((16 * dp).toInt(), (12 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
        }

        ViewCompat.setOnApplyWindowInsetsListener(header) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val dp = resources.displayMetrics.density
            v.setPadding((16 * dp).toInt(), top + (10 * dp).toInt(), (16 * dp).toInt(), (10 * dp).toInt())
            insets
        }

        val title = TextView(this).apply {
            text = "Masuk ke YouTube Music"
            setTextColor(Color.WHITE)
            textSize = 15.5f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeBtn = Button(this).apply {
            text = "Tutup"
            setTextColor(Color.parseColor("#A8C9F5"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
        }
        header.addView(title)
        header.addView(closeBtn)

        val wv = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.userAgentString = CHROME_MOBILE_UA
        }
        loginWebView = wv

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        fun readCookie(): String {
            val merged = linkedMapOf<String, String>()
            for (origin in listOf("https://www.youtube.com", "https://music.youtube.com")) {
                val raw = cm.getCookie(origin) ?: continue
                raw.split(';').forEach { part ->
                    val idx = part.indexOf('=')
                    if (idx > 0) {
                        val k = part.substring(0, idx).trim()
                        val v = part.substring(idx + 1).trim()
                        if (k.isNotEmpty() && v.isNotEmpty()) merged[k] = v
                    }
                }
            }
            return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }

        fun checkCaptured(url: String?) {
            val host = runCatching { Uri.parse(url ?: "").host }.getOrNull()
            if (host == "music.youtube.com") {
                cm.flush()
                val cookie = readCookie()
                val hasSapisid = cookie.contains("__Secure-3PAPISID=") ||
                    cookie.contains("SAPISID=") ||
                    cookie.contains("__Secure-1PAPISID=")
                if (hasSapisid && settled.compareAndSet(false, true)) {
                    wv.stopLoading()
                    setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_COOKIE, cookie))
                    finish()
                }
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val scheme = request?.url?.scheme?.lowercase()
                return scheme != "https"
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                checkCaptured(url)
            }
        }

        root.addView(header)
        root.addView(wv)
        setContentView(root)

        cm.removeAllCookies {
            cm.flush()
            wv.loadUrl(LOGIN_URL)
        }
    }

    override fun onDestroy() {
        loginWebView?.destroy()
        loginWebView = null
        super.onDestroy()
    }
}
