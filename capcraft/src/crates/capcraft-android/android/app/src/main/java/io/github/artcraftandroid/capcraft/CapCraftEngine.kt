package io.github.artcraftandroid.capcraft

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.system.Os
import io.github.artcraftandroid.capcraft.core.init as engineInit
import io.github.artcraftandroid.capcraft.core.trimMemory as engineTrimMemory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * The engine's one-time start, as a singleton the host app does not have to subclass
 * [android.app.Application] for: call [init] with any context (the editor activity does)
 * and await the result. Safe to call repeatedly; the engine starts once per process.
 */
object CapCraftEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var started: Deferred<Result<Unit>>? = null

    @Volatile
    private var engineLoaded = false

    private val callbacks = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && engineLoaded) {
                scope.launch { runCatching { engineTrimMemory() } }
            }
        }

        override fun onConfigurationChanged(newConfig: Configuration) = Unit

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    /** Starts the engine once per process on a background thread; later calls return the same result. */
    fun init(context: Context): Deferred<Result<Unit>> {
        started?.let { return it }
        return synchronized(this) {
            started ?: run {
                val appContext = context.applicationContext
                appContext.registerComponentCallbacks(callbacks)
                scope.async {
                    runCatching {
                        // Rust's temporary folder and home on Android are not the app's own: point them at
                        // it before the library first reads them.
                        Os.setenv("TMPDIR", appContext.cacheDir.absolutePath, true)
                        Os.setenv("HOME", appContext.filesDir.absolutePath, true)
                        File(appContext.cacheDir, "exports").mkdirs()
                        engineInit(appContext.filesDir.absolutePath, appContext.cacheDir.absolutePath)
                        NativeContext.start(appContext)
                        engineLoaded = true
                    }
                }.also { started = it }
            }
        }
    }
}
