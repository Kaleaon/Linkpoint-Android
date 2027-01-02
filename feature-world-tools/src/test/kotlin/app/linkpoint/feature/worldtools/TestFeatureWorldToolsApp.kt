package app.linkpoint.feature.worldtools

import app.linkpoint.core.TestResetRegistry
import app.linkpoint.viewer.BaseTestViewerHostApp
import app.linkpoint.viewer.ui.crystal.CrystalLoaderDefaults
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.NativeJ2kDecoder
import app.linkpoint.viewer.world.RenderBackendProbe

/**
 * Robolectric test [android.app.Application] for `:feature-world-tools` unit tests.
 */
class TestFeatureWorldToolsApp : BaseTestViewerHostApp() {
    init {
        CrystalLoaderDefaults.defaultBounded = true
    }

    override fun onTerminate() {
        runBestEffortTeardown { RenderBackendProbe.resetGpuRendererCacheForTests() }
        runBestEffortTeardown { VoiceCallNotifications.clearTrackedNotificationsForTest() }
        runBestEffortTeardown { MobileMaterialCompiler.resetForTests() }
        runBestEffortTeardown { NativeJ2kDecoder.resetTelemetry() }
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
