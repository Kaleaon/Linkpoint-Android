package app.linkpoint.viewer.uistate

import android.app.Application
import app.linkpoint.core.TestResetRegistry
import app.linkpoint.viewer.McpRuntime
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.locale.WebViewLocaleGuard
import app.linkpoint.viewer.ui.BuildStudioRecentSwatchSession
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.NativeJ2kDecoder
import app.linkpoint.viewer.world.RenderBackendProbe

/**
 * Robolectric test [Application] for `:viewer-ui-state` unit tests.
 *
 * Resets transitive process-global singletons from `:viewer-host`, `:world`, and `:media-audio`
 * and drains [TestResetRegistry] during teardown so shared JVM workers stay clean under
 * `forkEvery = 300`.
 */
class TestViewerUiStateApp : Application() {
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
        runBestEffortTeardown { BuildStudioRecentSwatchSession.clear() }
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
