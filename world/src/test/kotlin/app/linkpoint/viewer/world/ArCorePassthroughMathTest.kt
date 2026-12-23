package app.linkpoint.viewer.world

import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class ArCorePassthroughMathTest {

    @Test
    fun arVectorToWorldZUpMapsRightHandedYUpToLinkpointZUp() {
        // ARCore +Y (up) maps to Linkpoint +Z (up).
        val up = ArCoreCoordinateBridge.arVectorToWorldZUp(0f, 1f, 0f)
        assertEquals(0f, up.x, 1e-4f)
        assertEquals(0f, up.y, 1e-4f)
        assertEquals(1f, up.z, 1e-4f)

        // ARCore -Z (forward into scene) maps to Linkpoint +Y (north/forward).
        val forward = ArCoreCoordinateBridge.arVectorToWorldZUp(0f, 0f, -1f)
        assertEquals(0f, forward.x, 1e-4f)
        assertEquals(1f, forward.y, 1e-4f)
        assertEquals(0f, forward.z, 1e-4f)

        // ARCore +X (right) stays Linkpoint +X (east/right).
        val right = ArCoreCoordinateBridge.arVectorToWorldZUp(1f, 0f, 0f)
        assertEquals(1f, right.x, 1e-4f)
        assertEquals(0f, right.y, 1e-4f)
        assertEquals(0f, right.z, 1e-4f)
    }

    @Test
    fun computeFilamentCameraModelMatrixPlacesCameraRelativeToAvatarFeetWithScale() {
        val identityCamera = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 1.2f, 2.0f, 1f, // Camera 1.2m above, 2.0m back from origin in ARCore Y-up
        )
        val identityAnchor = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val avatarFeet = Vec3(128f, 128f, 25f)

        val model = ArCoreCoordinateBridge.computeFilamentCameraModelMatrix(
            cameraMatrixAr = identityCamera,
            anchorMatrixAr = identityAnchor,
            avatarFootPos = avatarFeet,
            yawOffsetRad = 0f,
            avatarScale = 1.0f,
        )
        assertEquals(16, model.size)
        assertTrue(model.all { it.isFinite() })

        // Translation column (indices 12, 13, 14):
        // ARCore (0, +1.2, +2.0) -> Linkpoint (0, -2.0, +1.2) added to avatarFeet (128, 128, 25).
        assertEquals(128.0, model[12], 1e-3)
        assertEquals(126.0, model[13], 1e-3)
        assertEquals(26.2, model[14], 1e-3)

        // Scaling avatar down to 0.5x doubles the apparent camera distance in Linkpoint world space.
        val scaledModel = ArCoreCoordinateBridge.computeFilamentCameraModelMatrix(
            cameraMatrixAr = identityCamera,
            anchorMatrixAr = identityAnchor,
            avatarFootPos = avatarFeet,
            yawOffsetRad = 0f,
            avatarScale = 0.5f,
        )
        assertEquals(128.0, scaledModel[12], 1e-3)
        assertEquals(124.0, scaledModel[13], 1e-3)
        assertEquals(27.4, scaledModel[14], 1e-3)

        // Basis columns must remain unit-length (no scale baked into camera rotation).
        val col0Len = sqrt(scaledModel[0] * scaledModel[0] + scaledModel[1] * scaledModel[1] + scaledModel[2] * scaledModel[2])
        val col1Len = sqrt(scaledModel[4] * scaledModel[4] + scaledModel[5] * scaledModel[5] + scaledModel[6] * scaledModel[6])
        val col2Len = sqrt(scaledModel[8] * scaledModel[8] + scaledModel[9] * scaledModel[9] + scaledModel[10] * scaledModel[10])
        assertEquals(1.0, col0Len, 1e-4)
        assertEquals(1.0, col1Len, 1e-4)
        assertEquals(1.0, col2Len, 1e-4)
    }

    @Test
    fun clampScaleBoundsAvatarScaleWithinSafeRange() {
        assertEquals(ArCoreCoordinateBridge.MIN_AVATAR_SCALE, ArCoreCoordinateBridge.clampScale(0.01f), 1e-5f)
        assertEquals(ArCoreCoordinateBridge.MAX_AVATAR_SCALE, ArCoreCoordinateBridge.clampScale(25f), 1e-5f)
        assertEquals(1.25f, ArCoreCoordinateBridge.clampScale(1.25f), 1e-5f)
        assertEquals(1.0f, ArCoreCoordinateBridge.clampScale(Float.NaN), 1e-5f)
    }

    @Test
    fun adaptProjectionForAspectAdjustsHorizontalScaleForVideoRecording() {
        val baseProj = DoubleArray(16)
        baseProj[0] = 2.0 // m00 = 1 / (aspect * tan(fov/2))
        baseProj[5] = 1.5 // m11 = 1 / tan(fov/2)
        baseProj[10] = -1.0
        baseProj[11] = -1.0
        baseProj[14] = -0.2

        val adapted = ArCoreCoordinateBridge.adaptProjectionForAspect(
            arProjection = baseProj,
            displayAspect = 0.5625, // 9:16 portrait
            targetAspect = 1.7777778, // 16:9 landscape
        )
        assertEquals(baseProj[5], adapted[5], 1e-6)
        assertEquals(baseProj[0] * (0.5625 / 1.7777778), adapted[0], 1e-5)
    }

    @Test
    fun hdrLightSmootherSmoothsTransitionsClampsDownwardShadowsAndConvertsSh() {
        val smoother = ArCoreHdrLightSmoother()
        val sh = FloatArray(27) { i -> if (i < 3) 0.4f else 0.05f }

        val first = smoother.update(
            mainLightDirAr = floatArrayOf(0.5f, 0.8f, -0.3f),
            mainLightIntensityRgb = floatArrayOf(0.4f, 0.35f, 0.3f),
            ambientShAr = sh,
            dtSeconds = 0.016f,
        )
        // Light travel direction Z must be negative (shining downward onto the shadow-catcher ground plane).
        assertTrue("Expected downward light travel Z < 0, got ${first.directionZ}", first.directionZ < -0.1f)
        assertTrue("Expected physical lux >= 8000, got ${first.intensityLux}", first.intensityLux >= 8_000f)
        assertEquals(27, first.shCoefficients.size)
        assertTrue(first.shCoefficients.all { it.isFinite() })

        // Sudden large jump in light intensity should be smoothed rather than snapping instantaneously.
        val second = smoother.update(
            mainLightDirAr = floatArrayOf(-0.6f, 0.7f, 0.4f),
            mainLightIntensityRgb = floatArrayOf(1.5f, 1.5f, 1.5f),
            ambientShAr = FloatArray(27) { 1.0f },
            dtSeconds = 0.016f,
        )
        assertTrue(second.intensityLux > first.intensityLux)
        assertTrue(
            "Expected EMA smoothing to avoid single-frame snap",
            abs(second.intensityLux - first.intensityLux) < 80_000f,
        )

        // Reset clears smoothing history so the next frame initializes cleanly.
        smoother.reset()
        val afterReset = smoother.update(
            mainLightDirAr = floatArrayOf(0f, 1f, 0f),
            mainLightIntensityRgb = floatArrayOf(1f, 1f, 1f),
            ambientShAr = FloatArray(27),
            dtSeconds = 0.016f,
        )
        assertFalse(afterReset.shCoefficients.any { !it.isFinite() })
    }
}
