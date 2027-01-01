package app.linkpoint.viewer

import android.app.Application
import app.linkpoint.viewer.data.Prefs
import java.io.File

/**
 * Shared Robolectric test [Application] base class for `:viewer-host` and downstream
 * library/feature modules.
 *
 * Provides lazy deterministic [prefs] and [host] instances backed by [TestViewerHostFactory]
 * without depending on `:app` or `LinkpointApp`, and closes any initialized [ViewerHost]
 * during [onTerminate].
 */
open class BaseTestViewerHostApp : Application() {
    @Volatile
    var simulateNoExternalCacheDir: Boolean = false

    @Volatile
    var hostOrNull: ViewerHost? = null
        protected set

    val prefs: Prefs by lazy {
        TestViewerHostFactory.createPrefs(this)
    }

    val host: ViewerHost by lazy {
        TestViewerHostFactory.createHost(this, prefs).also { created ->
            hostOrNull = created
        }
    }

    override fun getExternalCacheDir(): File? = if (simulateNoExternalCacheDir) null else super.getExternalCacheDir()

    override fun onTerminate() {
        hostOrNull?.let { initializedHost ->
            try {
                initializedHost.close()
            } catch (_: Throwable) {
                // Best-effort cleanup during Robolectric teardown.
            }
        }
        super.onTerminate()
    }
}
