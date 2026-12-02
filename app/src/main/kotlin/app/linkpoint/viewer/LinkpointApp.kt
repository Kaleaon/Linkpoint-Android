package app.linkpoint.viewer

import android.app.Application
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.world.MobileMaterialCompiler

class LinkpointApp : Application() {
    lateinit var bugReporter: AutoBugReporter
        private set
    lateinit var host: ViewerHost
        private set

    override fun onCreate() {
        super.onCreate()
        val prefs = Prefs(this)
        // Install automatic crash/ANR/error capture before native graphics initialization.
        bugReporter = AutoBugReporter(this, prefs)
        com.google.android.filament.Filament.init() // load the native renderer library
        runCatching { MobileMaterialCompiler.ensureInitialized() }
            .onFailure { bugReporter.captureException(it, title = "filamat-android mobile init failed") }
        host = ViewerHost(this, prefs, bugReporter)
        host.streamingCache.installCoilImageLoader()
    }
}
