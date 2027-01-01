package app.linkpoint.feature.social

import android.app.Application
import app.linkpoint.core.TestResetRegistry
import app.linkpoint.viewer.ui.crystal.CrystalLoaderDefaults
import app.linkpoint.viewer.voice.VoiceCallNotifications

/**
 * Robolectric test [Application] for `:feature-social` unit tests.
 */
class TestFeatureSocialApp : Application() {
    init {
        CrystalLoaderDefaults.defaultBounded = true
    }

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
