package app.linkpoint.viewer

import android.app.Application
import android.content.ComponentCallbacks2
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.world.MobileMaterialCompiler

open class LinkpointApp : Application() {
    lateinit var bugReporter: AutoBugReporter
        private set
    lateinit var host: ViewerHost
        private set

    override fun onCreate() {
        super.onCreate()
        val prefs = Prefs(this)
        // Install automatic crash/ANR/error capture before native graphics initialization.
        bugReporter = AutoBugReporter(this, prefs)
        initNativeGraphics()
        host = ViewerHost(this, prefs, bugReporter)
        host.streamingCache.installCoilImageLoader()
    }

    /**
     * Loads native Filament and mobile material-compiler libraries.
     * Overridden as a no-op by Robolectric JVM tests where Android `.so` libraries are absent.
     */
    protected open fun initNativeGraphics() {
        com.google.android.filament.Filament.init() // load the native renderer library
        runCatching { MobileMaterialCompiler.ensureInitialized() }
            .onFailure { bugReporter.captureException(it, title = "filamat-android mobile init failed") }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!::host.isInitialized) return
        // Level 10/15 cover foreground RUNNING_LOW/RUNNING_CRITICAL on API < 34 without
        // referencing deprecated constants; TRIM_MEMORY_UI_HIDDEN / BACKGROUND handle API 34+.
        val aggressive = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == 15
        if (aggressive || level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN || level == 10) {
            host.trimMemory(aggressive = aggressive)
        }
    }
}
