package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildStudioUvCanvasLogicTest {

    @Test
    fun clampingGuardsBoundsAndNonFiniteInputs() {
        assertEquals(BuildStudioTextureLogic.MIN_UV_REPEAT, BuildStudioTextureLogic.clampUvRepeat(0f), 0.0001f)
        assertEquals(BuildStudioTextureLogic.MAX_UV_REPEAT, BuildStudioTextureLogic.clampUvRepeat(999f), 0.0001f)
        assertEquals(BuildStudioTextureLogic.DEFAULT_UV_REPEAT, BuildStudioTextureLogic.clampUvRepeat(Float.NaN), 0.0001f)
        assertEquals(BuildStudioTextureLogic.DEFAULT_UV_REPEAT, BuildStudioTextureLogic.clampUvRepeat(Float.POSITIVE_INFINITY), 0.0001f)

        assertEquals(-1f, BuildStudioTextureLogic.clampUvOffset(-2.5f), 0.0001f)
        assertEquals(1f, BuildStudioTextureLogic.clampUvOffset(3.2f), 0.0001f)
        assertEquals(0f, BuildStudioTextureLogic.clampUvOffset(Float.NaN), 0.0001f)

        assertEquals(0f, BuildStudioTextureLogic.normalizeUvRotationDeg(Float.NaN), 0.0001f)
        assertEquals(180f, BuildStudioTextureLogic.normalizeUvRotationDeg(180f), 0.0001f)
        assertEquals(-170f, BuildStudioTextureLogic.normalizeUvRotationDeg(190f), 0.0001f)
        assertEquals(170f, BuildStudioTextureLogic.normalizeUvRotationDeg(-190f), 0.0001f)
    }

    @Test
    fun snapQuantizationRoundsRotationTo15DegreesAndRepeatToQuarter() {
        assertEquals(15f, BuildStudioTextureLogic.snapUvRotationDeg(14.2f), 0.0001f)
        assertEquals(0f, BuildStudioTextureLogic.snapUvRotationDeg(7.4f), 0.0001f)
        assertEquals(-30f, BuildStudioTextureLogic.snapUvRotationDeg(-24f), 0.0001f)
        assertEquals(180f, BuildStudioTextureLogic.snapUvRotationDeg(176f), 0.0001f)

        assertEquals(0.25f, BuildStudioTextureLogic.snapUvRepeat(0.05f), 0.0001f)
        assertEquals(1.25f, BuildStudioTextureLogic.snapUvRepeat(1.18f), 0.0001f)
        assertEquals(2.00f, BuildStudioTextureLogic.snapUvRepeat(1.90f), 0.0001f)
    }

    @Test
    fun transformGesturePanPinchTwistAndAspectLockWorkAccurately() {
        val start = UvTransformState(repeatU = 2f, repeatV = 1f, offsetU = 0f, offsetV = 0f, rotationDeg = 0f)

        // Pan right by 25% of canvas and down by 10% of canvas
        val panned = BuildStudioTextureLogic.applyUvTransformGesture(
            raw = start,
            panDeltaX = 50f,
            panDeltaY = 20f,
            canvasSizePx = 200f,
            zoomChange = 1f,
            rotationDeltaDeg = 0f,
            lockAspect = true,
        )
        assertEquals(0.25f, panned.offsetU, 0.0001f)
        assertEquals(-0.10f, panned.offsetV, 0.0001f)

        // Pinch apart (zoomChange = 2x -> half repeats, preserving 2:1 aspect ratio)
        val pinchedLocked = BuildStudioTextureLogic.applyUvTransformGesture(
            raw = start,
            panDeltaX = 0f,
            panDeltaY = 0f,
            canvasSizePx = 200f,
            zoomChange = 2f,
            rotationDeltaDeg = 18f,
            lockAspect = true,
        )
        assertEquals(1f, pinchedLocked.repeatU, 0.0001f)
        assertEquals(0.5f, pinchedLocked.repeatV, 0.0001f)
        assertEquals(2f, pinchedLocked.repeatU / pinchedLocked.repeatV, 0.0001f)
        assertEquals(18f, pinchedLocked.rotationDeg, 0.0001f)

        // Quantize with 15-deg and 0.25-repeat snap
        val quantized = BuildStudioTextureLogic.quantizeUvTransform(
            state = pinchedLocked.copy(repeatU = 1.14f, repeatV = 0.62f, rotationDeg = 18f),
            snapRotation15 = true,
            snapRepeatQuarter = true,
        )
        assertEquals(1.25f, quantized.repeatU, 0.0001f)
        assertEquals(0.50f, quantized.repeatV, 0.0001f)
        assertEquals(15f, quantized.rotationDeg, 0.0001f)
    }

    @Test
    fun unlockedAspectAllowsIndependentAxisAdjustmentAndAxisHandles() {
        val start = UvTransformState(repeatU = 2f, repeatV = 2f)

        val unlockedBias = BuildStudioTextureLogic.applyUvTransformGesture(
            raw = start,
            panDeltaX = 0f,
            panDeltaY = 0f,
            canvasSizePx = 200f,
            zoomChange = 0.5f,
            rotationDeltaDeg = 0f,
            lockAspect = false,
            scaleUBias = 1f,
            scaleVBias = 0.25f,
        )
        assertTrue(unlockedBias.repeatU > unlockedBias.repeatV)

        val draggedU = BuildStudioTextureLogic.applyUvAxisDrag(
            raw = start,
            deltaPxU = -40f,
            deltaPxV = 0f,
            canvasSizePx = 200f,
        )
        assertTrue(draggedU.repeatU > start.repeatU)
        assertEquals(start.repeatV, draggedU.repeatV, 0.0001f)

        val draggedV = BuildStudioTextureLogic.applyUvAxisDrag(
            raw = start,
            deltaPxU = 0f,
            deltaPxV = 40f,
            canvasSizePx = 200f,
        )
        assertEquals(start.repeatU, draggedV.repeatU, 0.0001f)
        assertTrue(draggedV.repeatV < start.repeatV)
    }

    @Test
    fun accessibilitySteppersAndResetRestoreIdentityTransform() {
        val initial = UvTransformState(repeatU = 2f, repeatV = 1f, offsetU = 0.1f, offsetV = -0.1f, rotationDeg = 10f)

        val steppedOff = BuildStudioTextureLogic.stepUvOffset(initial, 0.05f, -0.05f)
        assertEquals(0.15f, steppedOff.offsetU, 0.0001f)
        assertEquals(-0.15f, steppedOff.offsetV, 0.0001f)

        val steppedRepLocked = BuildStudioTextureLogic.stepUvRepeat(
            current = initial,
            deltaU = 0.5f,
            deltaV = 0f,
            lockAspect = true,
            snapRepeatQuarter = true,
        )
        assertEquals(2.5f, steppedRepLocked.repeatU, 0.0001f)
        assertEquals(1.25f, steppedRepLocked.repeatV, 0.0001f)

        val steppedRotSnapped = BuildStudioTextureLogic.stepUvRotation(
            current = initial,
            deltaDeg = 15f,
            snapRotation15 = true,
        )
        assertEquals(30f, steppedRotSnapped.rotationDeg, 0.0001f)

        val reset = BuildStudioTextureLogic.resetUvTransform()
        assertEquals(1f, reset.repeatU, 0.0001f)
        assertEquals(1f, reset.repeatV, 0.0001f)
        assertEquals(0f, reset.offsetU, 0.0001f)
        assertEquals(0f, reset.offsetV, 0.0001f)
        assertEquals(0f, reset.rotationDeg, 0.0001f)
    }

    @Test
    fun signedClampAndFlipPreserveSignAndGuardZeroAndNonFinite() {
        // Negative magnitudes clamp into [-MAX_UV_REPEAT, -MIN_UV_REPEAT]
        assertEquals(-2.5f, BuildStudioTextureLogic.clampUvRepeat(-2.5f), 0.0001f)
        assertEquals(-BuildStudioTextureLogic.MIN_UV_REPEAT, BuildStudioTextureLogic.clampUvRepeat(-0.01f), 0.0001f)
        assertEquals(-BuildStudioTextureLogic.MAX_UV_REPEAT, BuildStudioTextureLogic.clampUvRepeat(-999f), 0.0001f)

        // Zero and -0f clamp to +MIN_UV_REPEAT so canvas division never divides by zero
        assertEquals(BuildStudioTextureLogic.MIN_UV_REPEAT, BuildStudioTextureLogic.clampUvRepeat(0f), 0.0001f)
        assertEquals(BuildStudioTextureLogic.MIN_UV_REPEAT, BuildStudioTextureLogic.clampUvRepeat(-0f), 0.0001f)
        assertEquals(BuildStudioTextureLogic.DEFAULT_UV_REPEAT, BuildStudioTextureLogic.clampUvRepeat(Float.NEGATIVE_INFINITY), 0.0001f)

        // flipUvRepeat clamps and negates with non-zero magnitude
        assertEquals(-1f, BuildStudioTextureLogic.flipUvRepeat(1f), 0.0001f)
        assertEquals(1f, BuildStudioTextureLogic.flipUvRepeat(-1f), 0.0001f)
        assertEquals(-2.5f, BuildStudioTextureLogic.flipUvRepeat(2.5f), 0.0001f)
        assertEquals(2.5f, BuildStudioTextureLogic.flipUvRepeat(-2.5f), 0.0001f)
        assertEquals(-BuildStudioTextureLogic.MIN_UV_REPEAT, BuildStudioTextureLogic.flipUvRepeat(0f), 0.0001f)
        assertEquals(-BuildStudioTextureLogic.MIN_UV_REPEAT, BuildStudioTextureLogic.flipUvRepeat(-0f), 0.0001f)
        assertEquals(-BuildStudioTextureLogic.DEFAULT_UV_REPEAT, BuildStudioTextureLogic.flipUvRepeat(Float.NaN), 0.0001f)
        assertEquals(-BuildStudioTextureLogic.MAX_UV_REPEAT, BuildStudioTextureLogic.flipUvRepeat(999f), 0.0001f)
        assertEquals(BuildStudioTextureLogic.MAX_UV_REPEAT, BuildStudioTextureLogic.flipUvRepeat(-999f), 0.0001f)
    }

    @Test
    fun signedSnapGesturesAxisDragAndSteppersNeverUnflipTextures() {
        // Signed snapUvRepeat
        assertEquals(-0.25f, BuildStudioTextureLogic.snapUvRepeat(-0.05f), 0.0001f)
        assertEquals(-1.25f, BuildStudioTextureLogic.snapUvRepeat(-1.18f), 0.0001f)
        assertEquals(-2.00f, BuildStudioTextureLogic.snapUvRepeat(-1.90f), 0.0001f)

        // Signed aspect-locked pinch gesture preserves each axis sign and aspect ratio
        val start = UvTransformState(repeatU = -2f, repeatV = 1f)
        val pinchedLocked = BuildStudioTextureLogic.applyUvTransformGesture(
            raw = start,
            panDeltaX = 0f,
            panDeltaY = 0f,
            canvasSizePx = 200f,
            zoomChange = 2f,
            rotationDeltaDeg = 0f,
            lockAspect = true,
        )
        assertEquals(-1f, pinchedLocked.repeatU, 0.0001f)
        assertEquals(0.5f, pinchedLocked.repeatV, 0.0001f)

        // Extreme zoom-in clamps magnitude without flipping sign
        val pinchedMin = BuildStudioTextureLogic.applyUvTransformGesture(
            raw = UvTransformState(repeatU = -0.1f, repeatV = -0.1f),
            panDeltaX = 0f,
            panDeltaY = 0f,
            canvasSizePx = 200f,
            zoomChange = 100f,
            rotationDeltaDeg = 0f,
            lockAspect = true,
        )
        assertEquals(-BuildStudioTextureLogic.MIN_UV_REPEAT, pinchedMin.repeatU, 0.0001f)
        assertEquals(-BuildStudioTextureLogic.MIN_UV_REPEAT, pinchedMin.repeatV, 0.0001f)

        // Signed axis drag preserves negative sign while scaling magnitude
        val draggedU = BuildStudioTextureLogic.applyUvAxisDrag(
            raw = UvTransformState(repeatU = -2f, repeatV = -2f),
            deltaPxU = -40f,
            deltaPxV = 40f,
            canvasSizePx = 200f,
        )
        assertTrue("Expected negative repeatU with larger magnitude, was ${draggedU.repeatU}", draggedU.repeatU < -2f)
        assertTrue("Expected negative repeatV with smaller magnitude, was ${draggedU.repeatV}", draggedU.repeatV < 0f && draggedU.repeatV > -2f)

        // Signed TalkBack stepUvRepeat preserves negative signs even when stepping below MIN_UV_REPEAT
        val steppedLocked = BuildStudioTextureLogic.stepUvRepeat(
            current = UvTransformState(repeatU = -2f, repeatV = 1f),
            deltaU = 0.5f,
            deltaV = 0f,
            lockAspect = true,
            snapRepeatQuarter = true,
        )
        assertEquals(-2.5f, steppedLocked.repeatU, 0.0001f)
        assertEquals(1.25f, steppedLocked.repeatV, 0.0001f)

        val steppedDown = BuildStudioTextureLogic.stepUvRepeat(
            current = UvTransformState(repeatU = -0.25f, repeatV = -0.25f),
            deltaU = -1.0f,
            deltaV = -1.0f,
            lockAspect = false,
            snapRepeatQuarter = false,
        )
        assertEquals(-BuildStudioTextureLogic.MIN_UV_REPEAT, steppedDown.repeatU, 0.0001f)
        assertEquals(-BuildStudioTextureLogic.MIN_UV_REPEAT, steppedDown.repeatV, 0.0001f)
    }
}
