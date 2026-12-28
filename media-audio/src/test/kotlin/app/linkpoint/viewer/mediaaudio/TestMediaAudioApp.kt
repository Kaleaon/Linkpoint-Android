package app.linkpoint.viewer.mediaaudio

import android.app.Application
import app.linkpoint.core.TestResetRegistry
import app.linkpoint.viewer.voice.VoiceCallNotifications

/**
 * Robolectric test [Application] for `:media-audio` unit tests.
 *
 * Resets `:media-audio` process-global singletons and drains [TestResetRegistry] during
 * teardown so shared JVM workers stay clean under `forkEvery = 300`.
 */
class TestMediaAudioApp : Application() {
    override fun onTerminate() {
        runBestEffortTeardown { VoiceCallNotifications.clearTrackedNotificationsForTest() }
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
