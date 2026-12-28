package app.linkpoint.viewer

import android.app.Application
import app.linkpoint.core.TestResetRegistry
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.locale.WebViewLocaleGuard
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.NativeJ2kDecoder
import app.linkpoint.viewer.world.RenderBackendProbe

/**
 * Robolectric test [Application] for `:viewer-host` unit tests.
 *
 * Resets module-owned and transitive process-global singletons and drains [TestResetRegistry]
 * during teardown so shared JVM workers stay clean under `forkEvery = 300`.
 */
class TestViewerHostApp : Application() {
    override fun onTerminate() {
        runBestEffortTeardown { RenderBackendProbe.resetGpuRendererCacheForTests() }
        runBestEffortTeardown { UpdateNotifications.activeRelease = null }
        runBestEffortTeardown { VoiceCallNotifications.clearTrackedNotificationsForTest() }
        runBestEffortTeardown { MobileMaterialCompiler.resetForTests() }
        runBestEffortTeardown { NativeJ2kDecoder.resetTelemetry() }
        runBestEffortTeardown { AppLocaleController.clearPendingConfigRefreshForTest() }
        runBestEffortTeardown { McpRuntime.resetForTesting() }
        runBestEffortTeardown { EventReminderStore.clearAllForTesting(this) }
        runBestEffortTeardown { SessionPresenceStore.resetForTesting() }
        runBestEffortTeardown { WebViewLocaleGuard.resetForTest() }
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
