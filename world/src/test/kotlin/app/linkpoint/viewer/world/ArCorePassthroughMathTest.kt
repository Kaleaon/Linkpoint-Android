package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.Vec3
import com.google.ar.core.Config
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow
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
    fun resolveAvatarFootPositionSubtractsSoleToPelvisOffset() {
        val avatarCenter = Vec3(128.5f, 64.25f, 26.09f)
        val footPos = ArCoreCoordinateBridge.resolveAvatarFootPosition(avatarCenter)
        assertEquals(avatarCenter.x, footPos.x, 1e-5f)
        assertEquals(avatarCenter.y, footPos.y, 1e-5f)
        assertEquals(avatarCenter.z - AvatarRig.SOLE_TO_PELVIS, footPos.z, 1e-5f)
        assertEquals(25.0f, footPos.z, 1e-4f)
    }

    @Test
    fun adaptCameraQuadUvsForAspectMatchesProjectionAcrossOrientations() {
        // Standard upright quad UVs: (-1,-1)->(0,1), (+1,-1)->(1,1), (-1,+1)->(0,0), (+1,+1)->(1,0)
        val uprightUvs = floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
        val scratch = FloatArray(8)

        // Recording 16:9 video from a wider 20:9 display crops horizontally to 16/20 = 0.8 around center U=0.5.
        val cropped = ArCoreCoordinateBridge.adaptCameraQuadUvsForAspect(
            displayUvs = uprightUvs,
            displayAspect = 20.0 / 9.0,
            targetAspect = 16.0 / 9.0,
            out = scratch,
        )
        assertSame("Expected in-place write into caller scratch buffer", scratch, cropped)
        assertEquals(0.1f, cropped[0], 1e-5f)
        assertEquals(1.0f, cropped[1], 1e-5f)
        assertEquals(0.9f, cropped[2], 1e-5f)
        assertEquals(1.0f, cropped[3], 1e-5f)
        assertEquals(0.1f, cropped[4], 1e-5f)
        assertEquals(0.0f, cropped[5], 1e-5f)
        assertEquals(0.9f, cropped[6], 1e-5f)
        assertEquals(0.0f, cropped[7], 1e-5f)

        // Rotated 90° portrait sensor UVs where display X runs along texture V:
        // (-1,-1)->(1,1), (+1,-1)->(1,0), (-1,+1)->(0,1), (+1,+1)->(0,0)
        val rotatedUvs = floatArrayOf(1f, 1f, 1f, 0f, 0f, 1f, 0f, 0f)
        val portraitToLandscape = ArCoreCoordinateBridge.adaptCameraQuadUvsForAspect(
            displayUvs = rotatedUvs,
            displayAspect = 0.5, // 1:2 portrait
            targetAspect = 1.0, // 1:1 square (scaleX = 2.0)
            out = scratch,
        )
        // U (vertical axis on display) stays unchanged; V (horizontal axis) scales 2x about midpoint 0.5 -> [-0.5, 1.5].
        assertEquals(1.0f, portraitToLandscape[0], 1e-5f)
        assertEquals(1.5f, portraitToLandscape[1], 1e-5f)
        assertEquals(1.0f, portraitToLandscape[2], 1e-5f)
        assertEquals(-0.5f, portraitToLandscape[3], 1e-5f)
        assertEquals(0.0f, portraitToLandscape[4], 1e-5f)
        assertEquals(1.5f, portraitToLandscape[5], 1e-5f)
        assertEquals(0.0f, portraitToLandscape[6], 1e-5f)
        assertEquals(-0.5f, portraitToLandscape[7], 1e-5f)

        // Matching aspects leave UVs untouched.
        val unchanged = ArCoreCoordinateBridge.adaptCameraQuadUvsForAspect(
            displayUvs = uprightUvs,
            displayAspect = 16.0 / 9.0,
            targetAspect = 16.0 / 9.0,
            out = scratch,
        )
        for (i in 0 until 8) {
            assertEquals(uprightUvs[i], unchanged[i], 1e-5f)
        }
    }

    @Test
    fun executeUpdateFrameStepClosesSessionAndTriggersCameraXFallbackOnRuntimeFailure() {
        var closedCount = 0
        var reportedError: String? = null

        val result = ArCorePassthroughSession.executeUpdateFrameStep(
            onFailureClose = { closedCount++ },
        ) {
            throw IllegalStateException("Camera disconnected mid-session")
        }

        assertEquals(1, closedCount)
        assertTrue(result is ArCoreFrameUpdateResult.Failed)
        val failed = result as ArCoreFrameUpdateResult.Failed
        assertEquals("Camera disconnected mid-session", failed.message)
        val onError: (String) -> Unit = { err -> reportedError = err }
        onError(failed.message)
        assertEquals("Camera disconnected mid-session", reportedError)

        val policyState = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreSessionFailed = reportedError != null,
        )
        assertTrue(policyState.isCameraXActive)
        assertFalse(policyState.isArCoreActive)
        assertEquals(CameraPassthroughBackend.CAMERAX_2D, policyState.backend)
        assertEquals(ArCoreFallbackReason.ARCORE_SESSION_FAILED, policyState.arCoreFallbackReason)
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

    @Test
    fun clampSubjectScaleSupportsMicroToOversizedRange() {
        assertEquals(ArCoreCoordinateBridge.MIN_SUBJECT_SCALE, ArCoreCoordinateBridge.clampSubjectScale(0.001f), 1e-5f)
        assertEquals(ArCoreCoordinateBridge.MAX_SUBJECT_SCALE, ArCoreCoordinateBridge.clampSubjectScale(10f), 1e-5f)
        assertEquals(0.05f, ArCoreCoordinateBridge.clampSubjectScale(0.05f), 1e-5f)
        assertEquals(2.50f, ArCoreCoordinateBridge.clampSubjectScale(2.50f), 1e-5f)
        assertEquals(1.0f, ArCoreCoordinateBridge.clampSubjectScale(Float.NaN), 1e-5f)
    }

    @Test
    fun computeTabletopAutoFitScaleFitsDeskFootprintAndFormatsRatioBadge() {
        val scale = ArCoreCoordinateBridge.computeTabletopAutoFitScale(Vec3(4.0f, 3.0f, 2.0f))
        assertEquals(0.125f, scale, 1e-4f)
        assertEquals("1:8", ArCoreCoordinateBridge.formatScaleRatioBadge(scale))
        assertEquals("1:1", ArCoreCoordinateBridge.formatScaleRatioBadge(1.0f))
        assertEquals("2.0x", ArCoreCoordinateBridge.formatScaleRatioBadge(2.0f))

        val hugeScale = ArCoreCoordinateBridge.computeTabletopAutoFitScale(Vec3(50f, 50f, 20f))
        assertEquals(ArCoreCoordinateBridge.MIN_SUBJECT_SCALE, hugeScale, 1e-5f)
        assertEquals("1:50", ArCoreCoordinateBridge.formatScaleRatioBadge(hugeScale))
    }

    @Test
    fun computeSubjectCameraModelMatrixAndNearFarPlanesScaleArbitrarySubjects() {
        val identityCamera = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0.5f, 1.0f, 1f,
        )
        val identityAnchor = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val model = ArCoreCoordinateBridge.computeSubjectCameraModelMatrix(
            cameraMatrixAr = identityCamera,
            anchorMatrixAr = identityAnchor,
            subjectBasePos = Vec3(0f, 0f, 0f),
            yawOffsetRad = 0f,
            subjectScale = 0.1f,
        )
        assertEquals(0.0, model[12], 1e-3)
        assertEquals(-10.0, model[13], 1e-3)
        assertEquals(5.0, model[14], 1e-3)

        val (near, far) = ArCoreCoordinateBridge.computeSubjectNearFarPlanes(
            subjectScale = 0.05f,
            subjectRadiusMeters = 8.0f,
        )
        assertTrue("Expected positive near plane", near > 0f)
        assertTrue("Expected far plane > near plane", far > near * 10f)
    }

    @Test
    fun convertArCoreShToWorldZUpMatchesExactBand0Band1Band2BasisAndInvolution() {
        // Distinct non-zero values for every SH basis across RGB channels so any permutation or sign bug is caught.
        val src = FloatArray(27)
        for (c in 0 until 3) {
            val scale = 1f + 0.1f * c
            src[0 * 3 + c] = 0.60f * scale // L0
            src[1 * 3 + c] = 0.25f * scale // L1y
            src[2 * 3 + c] = -0.35f * scale // L1z
            src[3 * 3 + c] = 0.45f * scale // L1x
            src[4 * 3 + c] = 0.18f * scale // L2xy
            src[5 * 3 + c] = -0.22f * scale // L2yz
            src[6 * 3 + c] = 0.40f * scale // L2z2 (Y_2^0)
            src[7 * 3 + c] = -0.30f * scale // L2xz
            src[8 * 3 + c] = 0.28f * scale // L2x2y2 (Y_2^2)
        }

        val out = ArCoreHdrLightSmoother.convertArCoreShToWorldZUp(src)
        val halfSqrt3 = 0.8660254f

        for (c in 0 until 3) {
            val l0 = src[0 * 3 + c]
            val l1y = src[1 * 3 + c]
            val l1z = src[2 * 3 + c]
            val l1x = src[3 * 3 + c]
            val l2xy = src[4 * 3 + c]
            val l2yz = src[5 * 3 + c]
            val l2z2 = src[6 * 3 + c]
            val l2xz = src[7 * 3 + c]
            val l2x2y2 = src[8 * 3 + c]

            // Band 0: rotation-invariant.
            assertEquals("Band 0 channel $c", l0, out[0 * 3 + c], 1e-5f)
            // Band 1: y_SL = -z_AR, z_SL = y_AR, x_SL = x_AR.
            assertEquals("Band 1 Y channel $c", -l1z, out[1 * 3 + c], 1e-5f)
            assertEquals("Band 1 Z channel $c", l1y, out[2 * 3 + c], 1e-5f)
            assertEquals("Band 1 X channel $c", l1x, out[3 * 3 + c], 1e-5f)
            // Band 2: exact +90 deg X rotation coefficients.
            assertEquals("Band 2 xy channel $c", -l2xz, out[4 * 3 + c], 1e-5f)
            assertEquals("Band 2 yz channel $c", -l2yz, out[5 * 3 + c], 1e-5f)
            assertEquals("Band 2 Y_2^0 channel $c", -0.5f * l2z2 - halfSqrt3 * l2x2y2, out[6 * 3 + c], 1e-5f)
            assertEquals("Band 2 xz channel $c", l2xy, out[7 * 3 + c], 1e-5f)
            assertEquals("Band 2 Y_2^2 channel $c", -halfSqrt3 * l2z2 + 0.5f * l2x2y2, out[8 * 3 + c], 1e-5f)

            // Energy (L2 norm) of band-2 must be preserved by orthogonal rotation.
            val srcNormSq = l2xy * l2xy + l2yz * l2yz + l2z2 * l2z2 + l2xz * l2xz + l2x2y2 * l2x2y2
            val outNormSq =
                out[4 * 3 + c] * out[4 * 3 + c] +
                    out[5 * 3 + c] * out[5 * 3 + c] +
                    out[6 * 3 + c] * out[6 * 3 + c] +
                    out[7 * 3 + c] * out[7 * 3 + c] +
                    out[8 * 3 + c] * out[8 * 3 + c]
            assertEquals("Band 2 energy conservation channel $c", srcNormSq, outNormSq, 1e-4f)
        }

        // The 2x2 (Y_2^0, Y_2^2) block must be an involution: applying it twice yields identity (M^2 = I).
        val twice = ArCoreHdrLightSmoother.convertArCoreShToWorldZUp(out)
        for (c in 0 until 3) {
            assertEquals("Y_2^0 involution channel $c", src[6 * 3 + c], twice[6 * 3 + c], 1e-5f)
            assertEquals("Y_2^2 involution channel $c", src[8 * 3 + c], twice[8 * 3 + c], 1e-5f)
        }

        // Directional evaluation invariance: sum_i c_AR[i] * Y_i(d_AR) == sum_i c_SL[i] * Y_i(d_SL)
        // for arbitrary unit vectors d_AR -> d_SL = arVectorToWorldZUp(d_AR).
        val testDirs = arrayOf(
            floatArrayOf(1f, 0f, 0f),
            floatArrayOf(0f, 1f, 0f),
            floatArrayOf(0f, 0f, 1f),
            floatArrayOf(0.37f, -0.61f, 0.70f),
            floatArrayOf(-0.82f, 0.44f, -0.36f),
        )
        for (raw in testDirs) {
            val len = sqrt((raw[0] * raw[0] + raw[1] * raw[1] + raw[2] * raw[2]).toDouble()).toFloat()
            val x = raw[0] / len
            val y = raw[1] / len
            val z = raw[2] / len
            val sl = ArCoreCoordinateBridge.arVectorToWorldZUp(x, y, z)
            val basisAr = evalRealShBasis(x, y, z)
            val basisSl = evalRealShBasis(sl.x, sl.y, sl.z)
            for (c in 0 until 3) {
                var valAr = 0f
                var valSl = 0f
                for (b in 0 until 9) {
                    valAr += src[b * 3 + c] * basisAr[b]
                    valSl += out[b * 3 + c] * basisSl[b]
                }
                assertEquals(
                    "Directional SH irradiance mismatch at ($x, $y, $z) channel $c",
                    valAr,
                    valSl,
                    1e-4f,
                )
            }
        }
    }

    @Test
    fun arCoreLiveLightUpdatesThrottleIndirectLightRebuildsBelowTenPerSecond() {
        val iblState = IndirectLightState<String>()
        val outdoorSh = FloatArray(27) { i -> if (i < 3) 0.4f else 0f }
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val skyCubemap = "skyCube"

        // Install initial outdoor IBL.
        val initDecision = iblState.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = skyCubemap,
            probeScale = 1.0,
            localProbeAmbiance = 1.0f,
        )
        assertTrue(initDecision is IndirectLightState.UpdateDecision.Rebuild)
        val initRebuild = initDecision as IndirectLightState.UpdateDecision.Rebuild
        iblState.onLightBuilt(initRebuild.shFingerprint, initRebuild.reflections, initRebuild.intensity)

        // Simulate 1 full second (60 frames at 60 Hz) of continuously changing ARCore HDR light estimates.
        val smoother = ArCoreHdrLightSmoother()
        val dt60Hz = 1f / 60f
        var rebuildCount = 0
        for (frame in 0 until 60) {
            val t = frame / 60f
            val rawSh = FloatArray(27) { i ->
                when (i) {
                    0, 1, 2 -> 0.3f + 0.9f * t
                    3, 4, 5 -> -0.2f + 0.5f * t
                    18, 19, 20 -> 0.1f + 0.3f * t
                    else -> 0.05f * t
                }
            }
            val estimate = smoother.update(
                mainLightDirAr = floatArrayOf(0.2f + 0.3f * t, 0.9f, -0.3f),
                mainLightIntensityRgb = floatArrayOf(0.5f + t, 0.5f + t, 0.5f + t),
                ambientShAr = rawSh,
                dtSeconds = dt60Hz,
            )
            val decision = iblState.planThrottledShOverrideUpdate(
                reflections = skyCubemap,
                shOverride = estimate.shCoefficients,
                dtSeconds = dt60Hz,
            )
            if (decision is IndirectLightState.UpdateDecision.Rebuild) {
                rebuildCount++
                iblState.onLightBuilt(decision.shFingerprint, decision.reflections, decision.intensity)
            }
        }
        assertTrue("Expected at least 2 IBL rebuilds across 1s of changing AR lighting, got $rebuildCount", rebuildCount >= 2)
        assertTrue("Expected <= 10 IBL rebuilds/sec during 60Hz ARCore updates, got $rebuildCount", rebuildCount <= 10)

        // Steady-state room lighting (unchanged SH) must produce 0 rebuilds over another 60 frames.
        val steadySh = iblState.effectiveSh()!!.copyOf()
        var steadyRebuilds = 0
        for (frame in 0 until 60) {
            val decision = iblState.planThrottledShOverrideUpdate(
                reflections = skyCubemap,
                shOverride = steadySh,
                dtSeconds = dt60Hz,
            )
            if (decision is IndirectLightState.UpdateDecision.Rebuild) {
                steadyRebuilds++
                iblState.onLightBuilt(decision.shFingerprint, decision.reflections, decision.intensity)
            }
        }
        assertEquals("Steady-state SH must not trigger redundant IndirectLight rebuilds", 0, steadyRebuilds)

        // Reflections cubemap change must bypass cadence throttling immediately so stale textures are never held.
        val cubemapSwap = iblState.planThrottledShOverrideUpdate(
            reflections = "localProbeCube",
            shOverride = steadySh,
            dtSeconds = dt60Hz,
        )
        assertTrue("Cubemap handle change must rebuild immediately", cubemapSwap is IndirectLightState.UpdateDecision.Rebuild)
    }

    private fun evalRealShBasis(x: Float, y: Float, z: Float): FloatArray {
        val c0 = 0.2820948f
        val c1 = 0.4886025f
        val c2xy = 1.0925485f
        val c2z2 = 0.31539157f
        val c2x2y2 = 0.54627424f
        return floatArrayOf(
            c0,
            c1 * y,
            c1 * z,
            c1 * x,
            c2xy * x * y,
            c2xy * y * z,
            c2z2 * (3f * z * z - 1f),
            c2xy * x * z,
            c2x2y2 * (x * x - y * y),
        )
    }

    @Test
    fun lightEstimationModeHelperDeduplicatesAndPreservesStateOnDriverError() {
        assertEquals(
            Config.LightEstimationMode.ENVIRONMENTAL_HDR,
            ArCorePassthroughSession.resolveLightEstimationMode(enabled = true),
        )
        assertEquals(
            Config.LightEstimationMode.DISABLED,
            ArCorePassthroughSession.resolveLightEstimationMode(enabled = false),
        )

        val configuredModes = mutableListOf<Config.LightEstimationMode>()
        var mode: Config.LightEstimationMode? = null

        // Initial false -> configures DISABLED once.
        mode = ArCorePassthroughSession.applyLightEstimationModeIfChanged(mode, enabled = false) {
            configuredModes.add(it)
        }
        assertEquals(Config.LightEstimationMode.DISABLED, mode)
        assertEquals(listOf(Config.LightEstimationMode.DISABLED), configuredModes)

        // Repeated false -> no-op, no redundant Session.configure call.
        mode = ArCorePassthroughSession.applyLightEstimationModeIfChanged(mode, enabled = false) {
            configuredModes.add(it)
        }
        assertEquals(Config.LightEstimationMode.DISABLED, mode)
        assertEquals(1, configuredModes.size)

        // Toggle to true -> configures ENVIRONMENTAL_HDR once.
        mode = ArCorePassthroughSession.applyLightEstimationModeIfChanged(mode, enabled = true) {
            configuredModes.add(it)
        }
        assertEquals(Config.LightEstimationMode.ENVIRONMENTAL_HDR, mode)
        assertEquals(
            listOf(Config.LightEstimationMode.DISABLED, Config.LightEstimationMode.ENVIRONMENTAL_HDR),
            configuredModes,
        )

        // Driver error while switching back to false -> preserves previous applied mode.
        mode = ArCorePassthroughSession.applyLightEstimationModeIfChanged(mode, enabled = false) {
            throw IllegalStateException("Session busy")
        }
        assertEquals(Config.LightEstimationMode.ENVIRONMENTAL_HDR, mode)

        // CancellationException is always rethrown.
        var cancellationRethrown = false
        try {
            val _ = ArCorePassthroughSession.applyLightEstimationModeIfChanged(mode, enabled = false) {
                throw CancellationException("Cancelled")
            }
        } catch (_: CancellationException) {
            cancellationRethrown = true
        }
        assertTrue(cancellationRethrown)
    }

    @Test
    fun trimArCorePassthroughResourcesDestroysInactiveLayerAndDeactivatesActiveOnAggressiveTrim() {
        // Normal trim with inactive ARCore session destroys retained scene layer without deactivating.
        var deactivateCalls = 0
        var destroyCalls = 0
        assertTrue(
            trimArCorePassthroughResources(
                tier = MemoryTrimTier.NORMAL,
                arCoreSessionActive = false,
                hasSceneLayer = true,
                deactivateActiveSession = { deactivateCalls++ },
                destroySceneLayer = { destroyCalls++ },
            ),
        )
        assertEquals(0, deactivateCalls)
        assertEquals(1, destroyCalls)

        // Normal trim with active ARCore session preserves active session and layer.
        deactivateCalls = 0
        destroyCalls = 0
        assertFalse(
            trimArCorePassthroughResources(
                tier = MemoryTrimTier.NORMAL,
                arCoreSessionActive = true,
                hasSceneLayer = true,
                deactivateActiveSession = { deactivateCalls++ },
                destroySceneLayer = { destroyCalls++ },
            ),
        )
        assertEquals(0, deactivateCalls)
        assertEquals(0, destroyCalls)

        // Aggressive trim with active ARCore session deactivates first, then destroys scene layer.
        val order = mutableListOf<String>()
        assertTrue(
            trimArCorePassthroughResources(
                tier = MemoryTrimTier.AGGRESSIVE,
                arCoreSessionActive = true,
                hasSceneLayer = true,
                deactivateActiveSession = { order.add("deactivate") },
                destroySceneLayer = { order.add("destroy") },
            ),
        )
        assertEquals(listOf("deactivate", "destroy"), order)

        // No-op when no scene layer is allocated and session is inactive.
        deactivateCalls = 0
        destroyCalls = 0
        assertFalse(
            trimArCorePassthroughResources(
                tier = MemoryTrimTier.AGGRESSIVE,
                arCoreSessionActive = false,
                hasSceneLayer = false,
                deactivateActiveSession = { deactivateCalls++ },
                destroySceneLayer = { destroyCalls++ },
            ),
        )
        assertEquals(0, deactivateCalls)
        assertEquals(0, destroyCalls)
    }

    @Test
    fun cameraPassthroughPolicyGatesConstrainedTierBatterySaverAndModerateThermal() {
        val constrained = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            liveLightMatchRequested = true,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertTrue(constrained.isCameraXActive)
        assertFalse(constrained.isArCoreActive)
        assertEquals(CameraPassthroughBackend.CAMERAX_2D, constrained.backend)
        assertEquals(ArCoreFallbackReason.CONSTRAINED_DEVICE_TIER, constrained.arCoreFallbackReason)
        assertFalse(constrained.liveLightMatchEnabled)

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val normal = CameraPassthroughPolicy.resolveState(
                backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
                rendererSupportsPassthrough = true,
                hasCameraHardware = true,
                hasCameraPermission = true,
                permissionDenied = false,
                isWorldResumed = true,
                isSevereThermal = false,
                isInPip = false,
                externalDisplayOnlyMode = false,
                lens = CameraPassthroughLens.REAR,
                arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
                liveLightMatchRequested = true,
                deviceTier = tier,
            )
            assertTrue(normal.isArCoreActive)
            assertTrue(normal.liveLightMatchEnabled)

            val batterySaver = CameraPassthroughPolicy.resolveState(
                backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
                rendererSupportsPassthrough = true,
                hasCameraHardware = true,
                hasCameraPermission = true,
                permissionDenied = false,
                isWorldResumed = true,
                isSevereThermal = false,
                isInPip = false,
                externalDisplayOnlyMode = false,
                lens = CameraPassthroughLens.REAR,
                arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
                liveLightMatchRequested = true,
                deviceTier = tier,
                batterySaver = true,
            )
            assertTrue(batterySaver.isArCoreActive)
            assertFalse(batterySaver.liveLightMatchEnabled)

            val moderateThermal = CameraPassthroughPolicy.resolveState(
                backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
                rendererSupportsPassthrough = true,
                hasCameraHardware = true,
                hasCameraPermission = true,
                permissionDenied = false,
                isWorldResumed = true,
                isSevereThermal = false,
                isInPip = false,
                externalDisplayOnlyMode = false,
                lens = CameraPassthroughLens.REAR,
                arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
                liveLightMatchRequested = true,
                deviceTier = tier,
                isThermalThrottling = true,
            )
            assertTrue(moderateThermal.isArCoreActive)
            assertFalse(moderateThermal.liveLightMatchEnabled)

            val severeThermal = CameraPassthroughPolicy.resolveState(
                backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
                rendererSupportsPassthrough = true,
                hasCameraHardware = true,
                hasCameraPermission = true,
                permissionDenied = false,
                isWorldResumed = true,
                isSevereThermal = true,
                isInPip = false,
                externalDisplayOnlyMode = false,
                lens = CameraPassthroughLens.REAR,
                arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
                liveLightMatchRequested = true,
                deviceTier = tier,
                isThermalThrottling = true,
            )
            assertFalse(severeThermal.active)
            assertEquals(CameraPassthroughBackend.NONE, severeThermal.backend)
            assertEquals(CameraPassthroughUnavailableReason.THERMAL_THROTTLED, severeThermal.unavailableReason)
            assertFalse(severeThermal.liveLightMatchEnabled)
        }
    }

    @Test
    fun srgbToLinearAndExposureMathMatchesIec61966TransferCurve() {
        // Mirrors materials/ar_camera_bg.mat srgbToLinear(c) * getExposure().
        fun srgbToLinearChannel(c: Float): Float {
            val safe = c.coerceAtLeast(0f)
            return if (safe <= 0.04045f) {
                safe / 12.92f
            } else {
                ((safe + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
            }
        }

        // Black stays 0, white stays 1, negative values clamp to 0.
        assertEquals(0f, srgbToLinearChannel(-0.25f), 1e-6f)
        assertEquals(0f, srgbToLinearChannel(0f), 1e-6f)
        assertEquals(1f, srgbToLinearChannel(1f), 1e-5f)

        // Linear toe below 0.04045.
        assertEquals(0.02f / 12.92f, srgbToLinearChannel(0.02f), 1e-6f)

        // Mid-gray sRGB 0.5 decodes to ~0.214041 linear (prevents washed-out backdrop in Filament HDR).
        val midLinear = srgbToLinearChannel(0.5f)
        assertEquals(0.214041f, midLinear, 1e-4f)

        // Exposure scaling preserves linear luminance ratios.
        val exposure = 1.6f
        assertEquals(midLinear * exposure, srgbToLinearChannel(0.5f) * exposure, 1e-6f)
    }
}
