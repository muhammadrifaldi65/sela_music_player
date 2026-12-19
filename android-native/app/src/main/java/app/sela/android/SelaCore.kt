package app.sela.android

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object SelaCore {
    @Volatile
    private var loaded = false

    @Volatile
    private var initialized = false

    @JvmStatic
    external fun nativeInit(dataDir: String, cacheDir: String, appVersion: String): String

    @JvmStatic
    external fun nativeInvoke(command: String, argsJson: String): String

    @JvmStatic
    external fun nativeStore(requestJson: String): String

    @JvmStatic
    external fun nativeRadio(videoId: String): String

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (!loaded) {
            System.loadLibrary("sela_lib")
            loaded = true
        }
        if (!initialized) {
            val raw = nativeInit(
                context.filesDir.absolutePath,
                context.cacheDir.absolutePath,
                BuildConfig.VERSION_NAME,
            )
            val parsed = JSONObject(raw)
            if (!parsed.optBoolean("ok", false)) {
                error(parsed.optString("error", "Gagal memulai SelaCore"))
            }
            initialized = true
        }
    }

    fun storeSync(request: JSONObject): Any? {
        val raw = nativeStore(request.toString())
        val obj = JSONObject(raw)
        if (!obj.optBoolean("ok", false)) {
            error(obj.optString("error", "Operasi penyimpanan gagal"))
        }
        return obj.opt("value")
    }

    fun radioSync(videoId: String): List<JSONObject> {
        return runCatching {
            val raw = nativeRadio(videoId)
            val obj = JSONObject(raw)
            if (!obj.optBoolean("ok", false)) return emptyList()
            val arr = obj.optJSONArray("value") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.takeIf {
                    it.optString("id").matches(Regex("[A-Za-z0-9_-]{11}"))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun invokeSync(command: String, args: JSONObject = JSONObject()): Any? {
        ensureInitialized(SelaApplication.instance)
        val raw = nativeInvoke(command, args.toString())
        val obj = JSONObject(raw)
        if (!obj.optBoolean("ok", false)) {
            throw IllegalStateException(obj.optString("error", "Perintah $command gagal"))
        }
        return obj.opt("value")
    }

    suspend fun invokeRaw(command: String, args: JSONObject = JSONObject()): Any? =
        withContext(Dispatchers.IO) {
            invokeSync(command, args)
        }

    suspend fun invokeObject(command: String, args: JSONObject = JSONObject()): JSONObject {
        val v = invokeRaw(command, args)
        return (v as? JSONObject) ?: JSONObject()
    }

    suspend fun invokeArray(command: String, args: JSONObject = JSONObject()): JSONArray {
        val v = invokeRaw(command, args)
        return (v as? JSONArray) ?: JSONArray()
    }
}
