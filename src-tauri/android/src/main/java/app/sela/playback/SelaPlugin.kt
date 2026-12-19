package app.sela.playback

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Base64
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.ActivityResult
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.media3.common.util.UnstableApi
import app.tauri.annotation.ActivityCallback
import app.tauri.annotation.Command
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@UnstableApi
@TauriPlugin
class SelaPlugin(private val activity: Activity) : Plugin(activity) {
    companion object {
        @JvmStatic external fun nativeStore(request: String): String
        @JvmStatic external fun nativeRadio(videoId: String): String
        private const val YTM_LOGIN_URL =
            "https://accounts.google.com/ServiceLogin?service=youtube&passive=false&continue=https://music.youtube.com/"
        private const val CHROME_MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
    }
    private val main = Handler(Looper.getMainLooper())
    private val searches = Executors.newSingleThreadExecutor()
    private val downloads = Executors.newSingleThreadExecutor()
    private fun withService(invoke: Invoke, foreground: Boolean = false, action: (PlaybackService) -> Unit) {
        main.post {
            val actionRunner: (PlaybackService) -> Unit = { service ->
                try { action(service) } catch (failure: Exception) { invoke.reject(failure.message ?: "Perintah gagal") }
            }
            PlaybackService.instance?.let(actionRunner) ?: run {
                PlaybackService.waiting.add(actionRunner)
                try {
                    val intent = Intent(activity, PlaybackService::class.java)
                    if (foreground) {
                        ContextCompat.startForegroundService(activity, intent)
                    } else {
                        activity.startService(intent)
                    }
                } catch (failure: Exception) {
                    PlaybackService.waiting.remove(actionRunner)
                    invoke.reject(failure.message)
                }
            }
        }
    }
    @Command fun search(invoke: Invoke) {
        val query = invoke.getArgs().optString("query")
        searches.execute {
            try { invoke.resolve(JSObject().put("tracks", Source.search(query)) as JSObject) }
            catch (failure: Exception) { invoke.reject(failure.message ?: "Pencarian gagal") }
        }
    }
    @Command fun play(invoke: Invoke) = withService(invoke, foreground = true) { service ->
        val args = invoke.getArgs()
        service.play(args.getJSONObject("track"), if (args.isNull("entryId")) null else args.getLong("entryId")) {
            if (it == null) invoke.resolve(JSObject()) else invoke.reject(it)
        }
    }
    @Command fun syncQueue(invoke: Invoke) = withService(invoke) {
        it.sync(PlaybackService.store(JSONObject().put("action", "snapshot")) as JSONObject); invoke.resolve(JSObject())
    }
    @Command fun playbackState(invoke: Invoke) = withService(invoke) { invoke.resolve(JSObject(it.state().toString())) }
    @Command fun setPaused(invoke: Invoke) = withService(invoke, foreground = !invoke.getArgs().optBoolean("paused", true)) {
        if (invoke.getArgs().getBoolean("paused")) it.player.pause() else it.player.play()
        invoke.resolve(JSObject())
    }
    @Command fun seek(invoke: Invoke) = withService(invoke) {
        val seconds = invoke.getArgs().getDouble("seconds")
        require(seconds.isFinite() && seconds >= 0 && seconds <= Long.MAX_VALUE / 1000.0) { "Posisi tidak valid" }
        it.player.seekTo((seconds * 1000).toLong()); invoke.resolve(JSObject())
    }
    @Command fun setVolume(invoke: Invoke) = withService(invoke) {
        val volume = invoke.getArgs().getDouble("volume")
        require(volume.isFinite() && volume in 0.0..100.0) { "Volume tidak valid" }
        it.player.volume = (volume / 100).toFloat(); invoke.resolve(JSObject())
    }
    @Command fun downloadOffline(invoke: Invoke) {
        val track = invoke.getArgs().optJSONObject("track")
        if (track == null) {
            invoke.reject("Data lagu tidak valid")
            return
        }
        downloads.execute {
            try {
                val offlineDir = File(activity.filesDir, "offline")
                val (path, sizeBytes) = Source.downloadOffline(track, offlineDir)
                invoke.resolve(JSObject().put("path", path).put("sizeBytes", sizeBytes))
            } catch (failure: Exception) {
                invoke.reject(failure.message ?: "Unduhan offline gagal")
            }
        }
    }
    @Command fun openExternalUrl(invoke: Invoke) {
        val url = invoke.getArgs().optString("url", "")
        if (!url.startsWith("https://")) {
            invoke.reject("URL tidak valid")
            return
        }
        main.post {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(intent)
                invoke.resolve(JSObject())
            } catch (failure: Exception) {
                invoke.reject(failure.message ?: "Gagal membuka browser")
            }
        }
    }
    @Command fun setAudioQuality(invoke: Invoke) {
        val quality = invoke.getArgs().optString("quality", "highest")
        if (quality !in listOf("saver", "standard", "highest")) {
            invoke.reject("Pilihan kualitas audio tidak valid")
            return
        }
        Source.audioQuality = quality
        PlaybackService.instance?.clearPrefetch()
        invoke.resolve(JSObject())
    }
    @Command fun shareFile(invoke: Invoke) {
        val args = invoke.getArgs()
        val rawName = args.optString("filename", "sela-share.png")
        val mimeType = args.optString("mimeType", "image/png")
        val b64 = args.optString("base64Data", "")
        if (b64.isBlank()) {
            invoke.reject("Data file kosong")
            return
        }
        downloads.execute {
            try {
                val safeName = rawName
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .replace("..", "_")
                    .trimStart('.')
                    .ifBlank { "sela-share" }
                val dir = File(activity.cacheDir, "shared").apply { mkdirs() }.canonicalFile
                val outFile = File(dir, safeName).canonicalFile
                require(outFile.path.startsWith(dir.path + File.separator)) { "Nama berkas tidak valid" }
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                outFile.writeBytes(bytes)
                val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", outFile)
                main.post {
                    try {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = mimeType
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        activity.startActivity(Intent.createChooser(intent, "Bagikan dari Sela"))
                        invoke.resolve(JSObject().put("shared", true))
                    } catch (failure: Exception) {
                        invoke.reject(failure.message ?: "Gagal membuka menu berbagi")
                    }
                }
            } catch (failure: Exception) {
                invoke.reject(failure.message ?: "Gagal menyiapkan file")
            }
        }
    }

    private fun readYtmCookieString(): String {
        val cm = CookieManager.getInstance()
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

    private fun hasSapisid(cookie: String): Boolean {
        return cookie.contains("__Secure-3PAPISID=") ||
            cookie.contains("SAPISID=") ||
            cookie.contains("__Secure-1PAPISID=")
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Command fun ytmLogin(invoke: Invoke) {
        main.post {
            try {
                val settled = AtomicBoolean(false)
                val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

                val root = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundColor(Color.parseColor("#121316"))
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }

                val header = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundColor(Color.parseColor("#1a1c21"))
                    val padH = (16 * activity.resources.displayMetrics.density).toInt()
                    val padV = (10 * activity.resources.displayMetrics.density).toInt()
                    setPadding(padH, padV, padH, padV)
                }

                val titleView = TextView(activity).apply {
                    text = "Masuk ke YouTube Music"
                    setTextColor(Color.WHITE)
                    textSize = 15f
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }

                val closeBtn = Button(activity).apply {
                    text = "Tutup"
                    setTextColor(Color.parseColor("#a8c9f5"))
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener {
                        dialog.dismiss()
                    }
                }
                header.addView(titleView)
                header.addView(closeBtn)

                val webView = WebView(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.userAgentString = CHROME_MOBILE_UA
                }
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(webView, true)

                fun checkCaptured(url: String?) {
                    val host = runCatching { Uri.parse(url ?: "").host }.getOrNull()
                    if (host == "music.youtube.com") {
                        cm.flush()
                        val cookie = readYtmCookieString()
                        if (hasSapisid(cookie) && settled.compareAndSet(false, true)) {
                            webView.stopLoading()
                            dialog.dismiss()
                            invoke.resolve(JSObject().put("cookie", cookie))
                        }
                    }
                }

                webView.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val scheme = request?.url?.scheme?.lowercase()
                        return scheme != "https"
                    }
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        checkCaptured(url)
                    }
                }

                dialog.setOnDismissListener {
                    webView.destroy()
                    if (settled.compareAndSet(false, true)) {
                        invoke.resolve(JSObject().put("cancelled", true))
                    }
                }

                root.addView(header)
                root.addView(webView)
                dialog.setContentView(root)
                dialog.show()
                // Always start with a clean cookie jar so switching Google accounts never reuses the old account
                cm.removeAllCookies {
                    cm.flush()
                    webView.loadUrl(YTM_LOGIN_URL)
                }
            } catch (failure: Exception) {
                invoke.reject(failure.message ?: "Gagal membuka halaman login Google")
            }
        }
    }

    @Command fun ytmClearCookies(invoke: Invoke) {
        main.post {
            runCatching {
                val cm = CookieManager.getInstance()
                cm.removeAllCookies { cm.flush() }
            }
            invoke.resolve(JSObject())
        }
    }

    @Command fun installApkUpdate(invoke: Invoke) {
        val rawPath = invoke.getArgs().optString("path", "").trim()
        if (rawPath.isEmpty()) {
            invoke.reject("Lokasi berkas APK tidak valid.")
            return
        }
        main.post {
            try {
                val updatesRoot = File(activity.cacheDir, "updates").canonicalFile
                val apkFile = File(rawPath).canonicalFile
                if (!apkFile.path.startsWith(updatesRoot.path + File.separator) || !apkFile.isFile || !apkFile.name.endsWith(".apk")) {
                    invoke.reject("Berkas pembaruan tidak valid atau di luar direktori aman.")
                    return@post
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
                    val permIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}"),
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(permIntent)
                    invoke.resolve(JSObject().put("status", "permission_required"))
                    return@post
                }

                val contentUri = FileProvider.getUriForFile(
                    activity,
                    "${activity.packageName}.fileprovider",
                    apkFile,
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(installIntent)
                invoke.resolve(JSObject().put("status", "installing"))
            } catch (failure: Exception) {
                invoke.reject(failure.message ?: "Gagal membuka installer APK pembaruan.")
            }
        }
    }

    @Command fun next(invoke: Invoke) = withService(invoke, foreground = true) { it.advance(1, false); invoke.resolve(JSObject()) }
    @Command fun previous(invoke: Invoke) = withService(invoke, foreground = true) { it.advance(-1, false); invoke.resolve(JSObject()) }
    @Command fun openLocal(invoke: Invoke) {
        main.post {
            try {
                startActivityForResult(invoke, Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "audio/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }, "localResult")
            } catch (failure: Exception) { invoke.reject(failure.message) }
        }
    }
    @ActivityCallback fun localResult(invoke: Invoke, result: ActivityResult) {
        if (result.resultCode != Activity.RESULT_OK) { invoke.resolve(JSObject()); return }
        try {
            val uri = result.data?.data ?: error("Berkas tidak dipilih")
            require(uri.scheme == "content") { "URI berkas tidak valid" }
            activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            var title = "Audio lokal"
            activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) title = it.getString(0) ?: title
            }
            val track = JSONObject().put("id", uri.toString()).put("title", title).put("channel", JSONObject.NULL)
            withService(invoke, foreground = true) { service -> service.play(track, null) {
                if (it == null) invoke.resolve(JSObject(track.toString())) else invoke.reject(it)
            } }
        } catch (failure: Exception) { invoke.reject(failure.message ?: "Berkas tidak dapat dibuka") }
    }
}
