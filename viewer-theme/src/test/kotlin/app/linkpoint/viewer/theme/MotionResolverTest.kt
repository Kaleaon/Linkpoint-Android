package app.linkpoint.viewer.theme

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MotionResolverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun motionResolverConstantsMatchGeneratedCanonicalMotionTokens() {
        assertEquals(CanonicalMotionTokens.STANDARD_SETTLE_DURATION_MS, MotionResolver.STANDARD_SETTLE_DURATION_MS)
        assertEquals(CanonicalMotionTokens.STANDARD_PRESS_DURATION_MS, MotionResolver.STANDARD_PRESS_DURATION_MS)
        assertEquals(CanonicalMotionTokens.STANDARD_REFLOW_DURATION_MS, MotionResolver.STANDARD_REFLOW_DURATION_MS)
        assertEquals(
            CanonicalMotionTokens.STANDARD_TOGGLE_SLIDE_DURATION_MS,
            MotionResolver.STANDARD_TOGGLE_SLIDE_DURATION_MS,
        )
        assertEquals(CanonicalMotionTokens.STANDARD_OVERLAY_DURATION_MS, MotionResolver.STANDARD_OVERLAY_DURATION_MS)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_SETTLE_DURATION_MS, MotionResolver.EXPRESSIVE_SETTLE_DURATION_MS)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_PRESS_DURATION_MS, MotionResolver.EXPRESSIVE_PRESS_DURATION_MS)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_REFLOW_DURATION_MS, MotionResolver.EXPRESSIVE_REFLOW_DURATION_MS)
        assertEquals(
            CanonicalMotionTokens.EXPRESSIVE_TOGGLE_SLIDE_DURATION_MS,
            MotionResolver.EXPRESSIVE_TOGGLE_SLIDE_DURATION_MS,
        )
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_OVERLAY_DURATION_MS, MotionResolver.EXPRESSIVE_OVERLAY_DURATION_MS)
        assertEquals(
            CanonicalMotionTokens.EXPRESSIVE_SPRING_DAMPING_RATIO,
            MotionResolver.EXPRESSIVE_SPRING_DAMPING_RATIO,
            0.0001f,
        )
        assertEquals(
            CanonicalMotionTokens.EXPRESSIVE_SPRING_STIFFNESS,
            MotionResolver.EXPRESSIVE_SPRING_STIFFNESS,
            0.0001f,
        )
    }

    @Test
    fun motionResolverResolvesStandardExpressiveAndReducedProfilesFromGeneratedTokens() {
        val standard = MotionResolver.resolve(MotionProfile.STANDARD)
        assertEquals(MotionProfile.STANDARD, standard.effectiveProfile)
        assertFalse(standard.isExpressiveActive)
        assertFalse(standard.isMotionCollapsed)
        assertEquals(CanonicalMotionTokens.STANDARD_SETTLE_DURATION_MS, standard.settleDurationMs)
        assertEquals(CanonicalMotionTokens.STANDARD_PRESS_DURATION_MS, standard.pressDurationMs)
        assertEquals(CanonicalMotionTokens.STANDARD_REFLOW_DURATION_MS, standard.reflowDurationMs)
        assertEquals(CanonicalMotionTokens.STANDARD_TOGGLE_SLIDE_DURATION_MS, standard.toggleSlideDurationMs)
        assertEquals(CanonicalMotionTokens.STANDARD_OVERLAY_DURATION_MS, standard.overlayDurationMs)
        assertEquals(MotionResolver.STANDARD_SETTLE_EASING, standard.settleEasing)
        assertEquals(MotionResolver.STANDARD_PRESS_EASING, standard.pressEasing)
        assertEquals(MotionResolver.STANDARD_REFLOW_EASING, standard.reflowEasing)
        assertEquals(MotionResolver.STANDARD_TOGGLE_SLIDE_EASING, standard.toggleSlideEasing)
        assertEquals(MotionResolver.STANDARD_OVERLAY_EASING, standard.overlayEasing)
        val standardOverlaySpec = standard.overlaySpec<Float>()
        assertTrue(standardOverlaySpec is TweenSpec)
        assertEquals(CanonicalMotionTokens.STANDARD_OVERLAY_DURATION_MS, (standardOverlaySpec as TweenSpec).durationMillis)
        assertEquals(MotionResolver.STANDARD_OVERLAY_EASING, standardOverlaySpec.easing)

        val expressive = MotionResolver.resolve(MotionProfile.EXPRESSIVE)
        assertEquals(MotionProfile.EXPRESSIVE, expressive.effectiveProfile)
        assertTrue(expressive.isExpressiveActive)
        assertTrue(expressive.isSpringSettle)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_SETTLE_DURATION_MS, expressive.settleDurationMs)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_PRESS_DURATION_MS, expressive.pressDurationMs)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_REFLOW_DURATION_MS, expressive.reflowDurationMs)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_TOGGLE_SLIDE_DURATION_MS, expressive.toggleSlideDurationMs)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_OVERLAY_DURATION_MS, expressive.overlayDurationMs)
        assertEquals(MotionResolver.EXPRESSIVE_SETTLE_EASING, expressive.settleEasing)
        assertEquals(MotionResolver.EXPRESSIVE_PRESS_EASING, expressive.pressEasing)
        assertEquals(MotionResolver.EXPRESSIVE_REFLOW_EASING, expressive.reflowEasing)
        assertEquals(MotionResolver.EXPRESSIVE_TOGGLE_SLIDE_EASING, expressive.toggleSlideEasing)
        assertEquals(MotionResolver.EXPRESSIVE_OVERLAY_EASING, expressive.overlayEasing)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_SPRING_DAMPING_RATIO, expressive.springDampingRatio, 0.0001f)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_SPRING_STIFFNESS, expressive.springStiffness, 0.0001f)
        val expressiveOverlaySpec = expressive.overlaySpec<Float>()
        assertTrue(expressiveOverlaySpec is TweenSpec)
        assertEquals(CanonicalMotionTokens.EXPRESSIVE_OVERLAY_DURATION_MS, (expressiveOverlaySpec as TweenSpec).durationMillis)
        assertEquals(MotionResolver.EXPRESSIVE_OVERLAY_EASING, expressiveOverlaySpec.easing)

        val reduced = MotionResolver.resolve(MotionProfile.EXPRESSIVE, reducedMotion = true)
        assertEquals(MotionProfile.REDUCED, reduced.effectiveProfile)
        assertTrue(reduced.isMotionCollapsed)
        assertEquals(CanonicalMotionTokens.REDUCED_SETTLE_DURATION_MS, reduced.settleDurationMs)
        assertEquals(CanonicalMotionTokens.REDUCED_PRESS_DURATION_MS, reduced.pressDurationMs)
        assertEquals(CanonicalMotionTokens.REDUCED_REFLOW_DURATION_MS, reduced.reflowDurationMs)
        assertEquals(CanonicalMotionTokens.REDUCED_TOGGLE_SLIDE_DURATION_MS, reduced.toggleSlideDurationMs)
        assertEquals(CanonicalMotionTokens.REDUCED_OVERLAY_DURATION_MS, reduced.overlayDurationMs)
        assertTrue(reduced.overlaySpec<Float>() is SnapSpec)
        assertTrue(reduced.settleSpec<Float>() is SnapSpec)
        assertTrue(reduced.toggleSlideSpec<Float>() is SnapSpec)
        assertTrue(reduced.pressSpec<Float>() is SnapSpec)

        val suspended = MotionResolver.resolve(MotionProfile.EXPRESSIVE, powerOrThermalSuspended = true)
        assertTrue(suspended.isMotionCollapsed)
        assertEquals(0, suspended.overlayDurationMs)
        assertTrue(suspended.overlaySpec<Float>() is SnapSpec)

        val reducedProfile = MotionResolver.resolve(MotionProfile.REDUCED)
        assertTrue(reducedProfile.isMotionCollapsed)
        assertEquals(0, reducedProfile.overlayDurationMs)
        assertTrue(reducedProfile.overlaySpec<Float>() is SnapSpec)
    }
}
