package app.linkpoint.wear

import android.app.Application
import app.linkpoint.wear.data.WearCommandSender
import app.linkpoint.wear.data.WearPresenceStore

/**
 * Standalone Robolectric test [Application] for `:wear` unit tests.
 *
 * Intentionally avoids depending on `:core` so `:wear` preserves its `:wear-contract`-only
 * module boundary while still resetting Wear process-global singletons on teardown.
 */
class TestWearApp : Application() {
    override fun onTerminate() {
        runBestEffortTeardown { WearPresenceStore.resetForTesting() }
        runBestEffortTeardown { WearCommandSender.resetForTesting() }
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
