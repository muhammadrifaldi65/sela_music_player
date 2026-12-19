package app.sela.android

import android.app.Application
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.sela.android.island.DynamicIslandManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class SelaApplication : Application() {
    companion object {
        private const val TAG = "SelaApp"
        private val _appInForeground = MutableStateFlow(true)
        val appInForeground: StateFlow<Boolean> = _appInForeground.asStateFlow()

        lateinit var instance: SelaApplication
            private set
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        instance = this

        // Pre-warm native Rust core off the main thread so cold startup is instantaneous (<100ms)
        appScope.launch {
            runCatching { SelaCore.ensureInitialized(this@SelaApplication) }
                .onFailure { Log.e(TAG, "SelaCore init failed", it) }
        }

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                _appInForeground.value = true
                runCatching {
                    DynamicIslandManager.onAppForegroundChanged(this@SelaApplication, inForeground = true)
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                _appInForeground.value = false
                runCatching {
                    DynamicIslandManager.onAppForegroundChanged(this@SelaApplication, inForeground = false)
                }
            }
        })
    }
}
