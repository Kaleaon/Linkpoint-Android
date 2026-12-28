package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentLightSpec
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LightCandidate
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.NearbyLight
import app.linkpoint.core.scene.ProjectorCandidate
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.resolveFilamentLightsInto
import app.linkpoint.core.scene.selectBoundProjectors
import app.linkpoint.core.scene.selectPointShadowLights
import app.linkpoint.core.scene.selectSpotShadowLights
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.LocalLightBudgeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Deterministic behavioral tests for [LocalLightBudgeter] frustum sphere culling, bounded
 * forward-direction weighting, camera-enclosing exemption, hysteresis, tie-breaking, and
 * downstream Filament projector/shadow selection.
 */
class LocalLightBudgeterFrustumTest {
    private data class TestLight(
        val id: Long,
        val pos: Vec3,
        val radius: Float = 5f,
        val intensity: Float = 1f,
    )

    private fun monoCamera(
        eye: Vec3 = Vec3(0f, 0f, 0f),
        center: Vec3 = Vec3(10f, 0f, 0f),
        fovYDegrees: Float = 60f,
    ): Pair<CameraPose, FrustumCuller> {
        val pose = CameraPose(
            eye = eye,
            center = center,
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = fovYDegrees,
        )
        return pose to FrustumCuller.fromCamera(pose, aspect = 1.5f, near = 0.1f, far = 256f)
    }

    @Test
    fun thirtyOffScreenLightsBehindCameraNeverEvictSixVisibleLightsUnderSixLightCap() {
        val (pose, culler) = monoCamera()
        val forward = (pose.center - pose.eye).normalized()

        // 30 close bright lights behind the camera whose influence spheres (radius = 2m) lie completely outside the frustum.
        val behindLights = (1..30).map { i ->
            TestLight(
                id = i.toLong(),
                pos = Vec3(-4f - i * 0.5f, (i % 5 - 2) * 1.5f, 0f),
                radius = 2f,
                intensity = 2f,
            )
        }
        // 6 visible lights in front of the camera (further away than the behind lights).
        val visibleLights = (101..106).map { i ->
            TestLight(
                id = i.toLong(),
                pos = Vec3(12f + (i - 101) * 3f, 0f, 0f),
                radius = 6f,
                intensity = 1f,
            )
        }

        val out = ArrayList<TestLight>()
        val scratch = LocalLightBudgeter.Scratch(initialCapacity = 8)
        LocalLightBudgeter.selectTopLightsInto(
            candidates = behindLights + visibleLights,
            cameraPos = pose.eye,
            maxLights = 6,
            maxRangeMeters = 96f,
            out = out,
            scratch = scratch,
            idOf = { it.id },
            posOf = { it.pos },
            radiusOf = { it.radius },
            intensityOf = { it.intensity },
            frustumCuller = culler,
            cameraForward = forward,
        )

        assertEquals(6, out.size)
        assertEquals((101L..106L).toList(), out.map { it.id })
    }

    @Test
    fun rearLightWhoseInfluenceSphereOverlapsFrustumIsRetained() {
        val (pose, culler) = monoCamera()
        val forward = (pose.center - pose.eye).normalized()

        val rearOverlapping = TestLight(id = 1L, pos = Vec3(-3f, 0f, 0f), radius = 8f, intensity = 1f)
        val rearOutside = TestLight(id = 2L, pos = Vec3(-12f, 0f, 0f), radius = 4f, intensity = 1f)
        val frontLight = TestLight(id = 3L, pos = Vec3(15f, 0f, 0f), radius = 5f, intensity = 1f)

        val selected = LocalLightBudgeter.selectTopLights(
            candidates = listOf(rearOverlapping, rearOutside, frontLight),
            cameraPos = pose.eye,
            maxLights = 6,
            maxRangeMeters = 96f,
            idOf = { it.id },
            posOf = { it.pos },
            radiusOf = { it.radius },
            intensityOf = { it.intensity },
            frustumCuller = culler,
            cameraForward = forward,
        )

        val selectedIds = selected.map { it.id }
        assertTrue("Rear light whose sphere overlaps frustum must be retained", 1L in selectedIds)
        assertTrue("Front visible light must be retained", 3L in selectedIds)
        assertTrue("Rear light completely outside frustum must be culled", 2L !in selectedIds)
    }

    @Test
    fun forwardWeightingRanksFrontAheadOfGrazingAndRearOverlappingAndExemptsCameraEnclosing() {
        val (pose, culler) = monoCamera()
        val forward = (pose.center - pose.eye).normalized()

        // Equal distance (10m), radius (6m, so camera at 0 is outside sphere), and intensity (1.0).
        // Front: (10, 0, 0) -> dot = +1.0
        // Grazing: (6, 8, 0) -> dot = +0.6 (sphere of radius 6 intersects frustum)
        // Rear-overlapping: (-7, 0, 0) with radius 8 -> sphere reaches x = +1 (intersects frustum), camera outside?
        // Use distance 10m and radius 10.5m for rear? No, if radius > dist it contains camera!
        // For rear-overlapping that does NOT contain camera, place at side-rear (-1, 9.95, 0) with radius 9.5m:
        // dist = 10m > radius 9.5m (does not contain camera), sphere reaches y = 0.45, x = 8.5 (intersects frustum), dot = -0.1.
        val front = TestLight(id = 30L, pos = Vec3(10f, 0f, 0f), radius = 9.5f, intensity = 1f)
        val grazing = TestLight(id = 20L, pos = Vec3(6f, 8f, 0f), radius = 9.5f, intensity = 1f)
        val rearOverlap = TestLight(id = 10L, pos = Vec3(-1f, 9.949874f, 0f), radius = 9.5f, intensity = 1f)

        val ordered = LocalLightBudgeter.selectTopLights(
            candidates = listOf(rearOverlap, grazing, front),
            cameraPos = pose.eye,
            maxLights = 3,
            maxRangeMeters = 96f,
            idOf = { it.id },
            posOf = { it.pos },
            radiusOf = { it.radius },
            intensityOf = { it.intensity },
            frustumCuller = culler,
            cameraForward = forward,
        )
        assertEquals(listOf(30L, 20L, 10L), ordered.map { it.id })

        // Camera-enclosing exemption: two lights at equal distance (8m) with radius 10m (both contain camera at origin).
        // Rear light (id = 1) must NOT receive directional penalty, so equal scores break deterministically by id (1 before 2).
        val enclosingRear = TestLight(id = 1L, pos = Vec3(-8f, 0f, 0f), radius = 10f, intensity = 1f)
        val enclosingFront = TestLight(id = 2L, pos = Vec3(8f, 0f, 0f), radius = 10f, intensity = 1f)
        val enclosingOrdered = LocalLightBudgeter.selectTopLights(
            candidates = listOf(enclosingFront, enclosingRear),
            cameraPos = pose.eye,
            maxLights = 2,
            maxRangeMeters = 96f,
            idOf = { it.id },
            posOf = { it.pos },
            radiusOf = { it.radius },
            intensityOf = { it.intensity },
            frustumCuller = culler,
            cameraForward = forward,
        )
        assertEquals(listOf(1L, 2L), enclosingOrdered.map { it.id })
    }

    @Test
    fun hysteresisStabilizesCapBoundaryWithoutBlockingClearlyBetterLights() {
        val (pose, culler) = monoCamera()
        val forward = (pose.center - pose.eye).normalized()

        val previousActive = TestLight(id = 2L, pos = Vec3(10.4f, 0f, 0f), radius = 5f, intensity = 1f)
        val marginalChallenger = TestLight(id = 1L, pos = Vec3(10.0f, 0f, 0f), radius = 5f, intensity = 1f)
        val clearlyCloser = TestLight(id = 3L, pos = Vec3(6.0f, 0f, 0f), radius = 5f, intensity = 1f)

        // Without hysteresis, marginalChallenger (10.0m) beats previousActive (10.4m).
        val withoutHysteresis = LocalLightBudgeter.selectTopLights(
            candidates = listOf(previousActive, marginalChallenger),
            cameraPos = pose.eye,
            maxLights = 1,
            maxRangeMeters = 96f,
            idOf = { it.id },
            posOf = { it.pos },
            radiusOf = { it.radius },
            intensityOf = { it.intensity },
            frustumCuller = culler,
            cameraForward = forward,
        )
        assertEquals(listOf(1L), withoutHysteresis.map { it.id })

        // With hysteresis, previously active light (2L) retains its slot under slight jitter.
        val withHysteresis = LocalLightBudgeter.selectTopLights(
            candidates = listOf(previousActive, marginalChallenger),
            cameraPos = pose.eye,
            maxLights = 1,
            maxRangeMeters = 96f,
            idOf = { it.id },
            posOf = { it.pos },
            radiusOf = { it.radius },
            intensityOf = { it.intensity },
            frustumCuller = culler,
            cameraForward = forward,
            previousActiveIds = longArrayOf(2L),
        )
        assertEquals(listOf(2L), withHysteresis.map { it.id })

        // A clearly closer light (6m) still overcomes the bounded hysteresis bonus.
        val overtaken = LocalLightBudgeter.selectTopLights(
            candidates = listOf(previousActive, clearlyCloser),
            cameraPos = pose.eye,
            maxLights = 1,
            maxRangeMeters = 96f,
            idOf = { it.id },
            posOf = { it.pos },
            radiusOf = { it.radius },
            intensityOf = { it.intensity },
            frustumCuller = culler,
            cameraForward = forward,
            previousActiveIds = longArrayOf(2L),
        )
        assertEquals(listOf(3L), overtaken.map { it.id })
    }

    @Test
    fun filamentProjectorSpotShadowAndPointShadowSelectionSurviveBehindCameraClutter() {
        val (pose, culler) = monoCamera()
        val cam = pose.eye
        val camAt = (pose.center - cam).normalized()
        val projTex = UUID(99L, 1L)
        val spotTex = UUID(99L, 2L)

        val candidates = ArrayList<LightCandidate>()
        // 30 close off-screen textured spotlights behind the camera that previously filled the 6-light cap.
        for (i in 1..30) {
            candidates += LightCandidate(
                localId = i.toLong(),
                position = Vec3(-6f - i * 0.4f, 0f, 0f),
                params = LightParams(1f, 1f, 1f, 1.5f, 2f, 1f, 0f),
                rotation = Quat.IDENTITY,
                lightImage = LightImageParams(texture = projTex, fov = 1.2f, focus = 0.5f, ambiance = 0f),
            )
        }
        // Visible textured projector, visible shadow-casting spotlight (non-resident texture so it stays a Filament spot),
        // and visible shadow-casting point light in front of the camera.
        val visibleProjector = LightCandidate(
            localId = 500L,
            position = Vec3(14f, 0f, 2f),
            params = LightParams(1f, 0.9f, 0.8f, 1f, 8f, 1f, 0f),
            rotation = Quat.IDENTITY,
            lightImage = LightImageParams(texture = projTex, fov = 1.1f, focus = 0.5f, ambiance = 0.1f),
        )
        val visibleSpotShadow = LightCandidate(
            localId = 501L,
            position = Vec3(16f, 2f, 2f),
            params = LightParams(1f, 1f, 1f, 1f, 8f, 1f, 0f),
            rotation = Quat.IDENTITY,
            lightImage = LightImageParams(texture = spotTex, fov = 1.1f, focus = 0.5f, ambiance = 0f),
        )
        val visiblePointShadow = LightCandidate(
            localId = 502L,
            position = Vec3(12f, -2f, 1f),
            params = LightParams(1f, 0.8f, 0.6f, 1f, 8f, 1f, 0f),
            rotation = Quat.IDENTITY,
            lightImage = null,
        )
        candidates += listOf(visibleProjector, visibleSpotShadow, visiblePointShadow)

        val budgeted = ArrayList<LightCandidate>()
        LocalLightBudgeter.selectTopLightsInto(
            candidates = candidates,
            cameraPos = cam,
            maxLights = 6,
            maxRangeMeters = 96f,
            out = budgeted,
            scratch = LocalLightBudgeter.Scratch(),
            idOf = { it.localId },
            posOf = { it.position },
            radiusOf = { it.params.radius },
            intensityOf = { it.params.intensity },
            frustumCuller = culler,
            cameraForward = camAt,
        )
        assertEquals(setOf(500L, 501L, 502L), budgeted.map { it.localId }.toSet())

        val nearby = budgeted.map {
            NearbyLight(it.localId, it.position, it.params, (it.position - cam).length(), it.rotation, it.lightImage)
        }
        val specs = ArrayList<FilamentLightSpec>()
        resolveFilamentLightsInto(nearby, specs)

        val projectorCandidates = specs.mapNotNull { spec ->
            val src = budgeted.firstOrNull { it.localId == spec.localId } ?: return@mapNotNull null
            val img = src.lightImage ?: return@mapNotNull null
            if (!spec.isSpot || spec.projectionTexture == null) return@mapNotNull null
            ProjectorCandidate(spec, img, src.rotation, Vec3(1f, 1f, 1f))
        }
        val boundProjectors = selectBoundProjectors(
            candidates = projectorCandidates,
            maxProjectors = 2,
            textureWidth = { if (it == projTex) 256 else null },
        )
        assertEquals(listOf(500L), boundProjectors.map { it.localId })

        val boundIds = boundProjectors.map { it.localId }.toSet()
        val shadowSpecs = specs.filter { it.localId !in boundIds }
        val spotShadowWinners = selectSpotShadowLights(shadowSpecs, cam, camAt, shadowDetail = 2)
        val pointShadowWinners = selectPointShadowLights(shadowSpecs, cam, camAt, maxPointShadows = 2)
        assertEquals(setOf(501L), spotShadowWinners)
        assertEquals(setOf(502L), pointShadowWinners)
    }

    @Test
    fun respectsActiveCubemapAndStereoFrustumCullers() {
        val cubemapPose = CameraPose(
            eye = Vec3(0f, 0f, 0f),
            center = Vec3(0f, 1f, 0f), // +Y cubemap face
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = CubemapCaptureCoordinator.CUBEMAP_FOV_Y_DEGREES,
        )
        val cubemapCuller = CubemapCaptureCoordinator.buildCubemapFrustumCuller(cubemapPose, near = 0.1f, far = 128f)
        val plusYLight = TestLight(id = 1L, pos = Vec3(0f, 12f, 0f), radius = 3f)
        val minusYLight = TestLight(id = 2L, pos = Vec3(0f, -12f, 0f), radius = 3f)

        val cubemapSelected = LocalLightBudgeter.selectTopLights(
            candidates = listOf(plusYLight, minusYLight),
            cameraPos = cubemapPose.eye,
            maxLights = 4,
            maxRangeMeters = 96f,
            idOf = { it.id },
            posOf = { it.pos },
            radiusOf = { it.radius },
            intensityOf = { it.intensity },
            frustumCuller = cubemapCuller,
            cameraForward = Vec3(0f, 1f, 0f),
        )
        assertEquals(listOf(1L), cubemapSelected.map { it.id })

        val leftEye = CameraPose(eye = Vec3(0f, -0.03f, 0f), center = Vec3(10f, -0.03f, 0f), up = Vec3(0f, 0f, 1f), fovYDegrees = 60f)
        val rightEye = CameraPose(eye = Vec3(0f, 0.03f, 0f), center = Vec3(10f, 0.03f, 0f), up = Vec3(0f, 0f, 1f), fovYDegrees = 60f)
        val stereoCuller = FrustumCuller.fromStereoEyes(leftEye, rightEye, stereoAspect = 0.75f, near = 0.1f, far = 128f)
        val frontStereo = TestLight(id = 10L, pos = Vec3(12f, 0f, 0f), radius = 3f)
        val behindStereo = TestLight(id = 20L, pos = Vec3(-12f, 0f, 0f), radius = 3f)

        val stereoSelected = LocalLightBudgeter.selectTopLights(
            candidates = listOf(frontStereo, behindStereo),
            cameraPos = Vec3(0f, 0f, 0f),
            maxLights = 4,
            maxRangeMeters = 96f,
            idOf = { it.id },
            posOf = { it.pos },
            radiusOf = { it.radius },
            intensityOf = { it.intensity },
            frustumCuller = stereoCuller,
            cameraForward = Vec3(1f, 0f, 0f),
        )
        assertEquals(listOf(10L), stereoSelected.map { it.id })
    }
}
