package app.linkpoint.viewer.theme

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

/**
 * Robolectric test [Application] for `:viewer-theme` unit tests.
 *
 * Resets transitive process-global singletons from `:viewer-host` and `:media-audio` and drains
 * [TestResetRegistry] during teardown so shared JVM workers stay clean under `forkEvery = 300`.
 */
class TestViewerThemeApp : Application() {
    override fun onTerminate() {
        runBestEffortTeardown { UpdateNotifications.activeRelease = null }
        runBestEffortTeardown { VoiceCallNotifications.clearTrackedNotificationsForTest() }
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
