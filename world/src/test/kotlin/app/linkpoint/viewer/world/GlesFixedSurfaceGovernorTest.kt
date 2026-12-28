package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.gles.GlesSurfaceScaleAction
import app.linkpoint.viewer.world.gles.GlesSurfaceScaleState
import app.linkpoint.viewer.world.gles.resolveGlesSurfaceScale
import app.linkpoint.viewer.world.gles.resolveGlesWorldSurfaceScaleAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlesFixedSurfaceGovernorTest {
    @Test
    fun fallbackBufferFollowsGovernorTierAndReportsObservedNotRequestedDimensions() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val state = GlesSurfaceScaleState()
            state.onLayoutSizeChanged(1080, 2400)

            fun applyCap(cap: Float): GlesSurfaceScaleAction = resolveGlesWorldSurfaceScaleAction(
                surfaceScaleState = state,
                isHealthyEs3Fbo = false,
                deviceTier = tier,
                governorMaxScale = cap,
            )

            assertEquals(GlesSurfaceScaleAction.NO_OP, applyCap(1.0f))
            assertEquals(GlesSurfaceScaleAction.SET_FIXED_SIZE, applyCap(0.90f))
            assertEquals(972, state.appliedFixedWidth)
            assertEquals(2160, state.appliedFixedHeight)
            assertEquals(1.0f, state.observedScale(1080, 2400), 0.001f)
            state.onSurfaceChanged(972, 2160, layoutWidth = 1080, layoutHeight = 2400)
            assertEquals(0.90f, state.observedScale(972, 2160), 0.001f)

            assertEquals(GlesSurfaceScaleAction.SET_FIXED_SIZE, applyCap(0.72f))
            assertEquals(778, state.appliedFixedWidth)
            assertEquals(1728, state.appliedFixedHeight)
            // A previous buffer-size echo cannot become the new native resolution.
            state.onSurfaceChanged(972, 2160, layoutWidth = 1080, layoutHeight = 2400)
            assertEquals(1080, state.nativeWidth)
            assertEquals(2400, state.nativeHeight)
            assertEquals(0.90f, state.observedScale(972, 2160), 0.001f)
            state.onSurfaceChanged(778, 1728, layoutWidth = 1080, layoutHeight = 2400)
            assertEquals(0.72f, state.observedScale(778, 1728), 0.001f)
            repeat(5) { assertEquals(GlesSurfaceScaleAction.NO_OP, applyCap(0.72f)) }

            // The governor owns the hysteresis; on recovery follow its discrete rungs.
            assertEquals(GlesSurfaceScaleAction.SET_FIXED_SIZE, applyCap(0.90f))
            assertEquals(972, state.appliedFixedWidth)
            assertEquals(2160, state.appliedFixedHeight)
            assertEquals(GlesSurfaceScaleAction.RESTORE_NATIVE, applyCap(1.0f))
            assertFalse(state.fixedSizeApplied)
            assertEquals(0.90f, state.observedScale(972, 2160), 0.001f)
            state.onSurfaceChanged(1080, 2400, layoutWidth = 1080, layoutHeight = 2400)
            assertEquals(1.0f, state.observedScale(1080, 2400), 0.001f)
            assertEquals(GlesSurfaceScaleAction.NO_OP, applyCap(1.0f))
        }
    }

    @Test
    fun fixedBufferUsesLayoutResizeAndStricterTierOrPowerCapWithoutAffectingHealthyEs3() {
        val state = GlesSurfaceScaleState()
        state.onLayoutSizeChanged(1080, 2400)
        assertEquals(
            GlesSurfaceScaleAction.SET_FIXED_SIZE,
            resolveGlesWorldSurfaceScaleAction(state, false, DeviceTier.CONSTRAINED, governorMaxScale = 0.90f),
        )
        assertEquals(864, state.appliedFixedWidth)
        assertEquals(1920, state.appliedFixedHeight)

        // Rotation/layout resize can occur without a new fixed-size buffer callback.
        state.onLayoutSizeChanged(2400, 1080)
        assertEquals(
            GlesSurfaceScaleAction.SET_FIXED_SIZE,
            resolveGlesWorldSurfaceScaleAction(state, false, DeviceTier.CONSTRAINED, governorMaxScale = 0.72f),
        )
        assertEquals(1728, state.appliedFixedWidth)
        assertEquals(778, state.appliedFixedHeight)
        assertTrue(state.fixedSizeApplied)

        assertEquals(
            GlesSurfaceScaleAction.RESTORE_NATIVE,
            resolveGlesWorldSurfaceScaleAction(state, true, DeviceTier.STANDARD, governorMaxScale = 0.72f),
        )
        assertEquals(GlesSurfaceScaleAction.NO_OP, resolveGlesWorldSurfaceScaleAction(state, true, DeviceTier.STANDARD, governorMaxScale = 0.72f))
        assertFalse(state.fixedSizeApplied)
    }

    @Test
    fun protectiveCapsComposeWithoutRaisingAnyExistingLimit() {
        assertEquals(0.65f, resolveGlesSurfaceScale(DeviceTier.STANDARD, pictureInPictureMode = true, governorMaxScale = 0.72f), 0.001f)
        assertEquals(0.72f, resolveGlesSurfaceScale(DeviceTier.STANDARD, batterySaverEnabled = true, governorMaxScale = 0.90f), 0.001f)
        assertEquals(0.72f, resolveGlesSurfaceScale(DeviceTier.STANDARD, thermalTier = ThermalHeadroomTier.THROTTLED, governorMaxScale = 0.90f), 0.001f)
        assertEquals(0.80f, resolveGlesSurfaceScale(DeviceTier.CONSTRAINED, governorMaxScale = 0.90f), 0.001f)
        assertEquals(0.50f, resolveGlesSurfaceScale(DeviceTier.STANDARD, governorMaxScale = 0.10f), 0.001f)
        assertEquals(1.0f, resolveGlesSurfaceScale(DeviceTier.STANDARD, governorMaxScale = Float.NaN), 0.001f)
    }
}
