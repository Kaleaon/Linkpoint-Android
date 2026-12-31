package app.linkpoint.viewer.uicomponents

import android.app.Application
import app.linkpoint.core.TestResetRegistry
import app.linkpoint.viewer.ui.crystal.CrystalLoaderDefaults

/**
 * Robolectric test [Application] for `:viewer-ui-components` unit tests.
 */
class TestViewerUiComponentsApp : Application() {
    init {
        CrystalLoaderDefaults.defaultBounded = true
    }

    override fun onTerminate() {
        runBestEffortTeardown { TestResetRegistry.drain() }
        super.onTerminate()
    }

    private inline fun runBestEffortTeardown(action: () -> Unit) {
        try {
            action()
        } catch (_: Throwable) {
            // Best-effort cleanup during Robolectric teardown.
        }
    }
}
