package app.linkpoint.viewer.ui

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.robolectric.shadows.ShadowLooper

/**
 * Enables OS reduced motion for compose layout/interaction tests that render
 * shells with gated infinite decorative animations (XMB silk wave, Winamp EQ,
 * indeterminate progress, skeleton shimmer, radar sweep).
 *
 * Production gates every `rememberInfiniteTransition` site behind
 * `rememberEffectiveLinkpointMotion().isMotionCollapsed`, which collapses when
 * `rememberReducedMotionEnabled()` is true. Without reduced motion those
 * animations legitimately keep the compose clock busy forever, so
 * `waitForIdle()` (and `setContent`) never idle and the test times out before
 * its assertions run. Setting [Settings.Global.ANIMATOR_DURATION_SCALE] to 0
 * is the same signal a device with Remove Animations sends; assertions and
 * finite-animation behavior are unchanged.
 *
 * Call [enableOsReducedMotion] from `@Before` and pass its return value to
 * [restoreOsReducedMotion] from `@After` so the previous scale is restored
 * even when a test fails. A null previous scale (setup never completed) makes
 * restore a no-op.
 */
object ReducedMotionTestHarness {
    fun enableOsReducedMotion(): Float {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val previousScale = Settings.Global.getFloat(
            resolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        setAnimatorDurationScale(0f)
        return previousScale
    }

    fun restoreOsReducedMotion(previousScale: Float?) {
        if (previousScale == null) return
        setAnimatorDurationScale(previousScale)
    }

    private fun setAnimatorDurationScale(scale: Float) {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        val _ = Settings.Global.putFloat(
            resolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
        resolver.notifyChange(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            null,
        )
        ShadowLooper.idleMainLooper()
    }
}
