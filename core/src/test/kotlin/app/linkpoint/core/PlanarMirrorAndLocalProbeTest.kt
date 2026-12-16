package app.linkpoint.core

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LocalProbeCaptureScheduler
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeEvaluator
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class PlanarMirrorAndLocalProbeTest {
    private fun prim(
        localId: Long,
        pos: Vec3,
        scale: Vec3,
        rot: Quat = Quat.IDENTITY,
        probe: ReflectionProbeParams? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        pcode = PCode.PRIM,
        position = pos,
        rotation = rot,
        scale = scale,
        params = PrimParams(),
        reflectionProbe = probe,
    )

    @Test
    fun findEnclosingProbeExcludesMirrorsWhenRequested() {
        val scene = SceneStore().apply {
            putForTest(
                prim(
                    localId = 10L,
                    pos = Vec3(100f, 100f, 25f),
                    scale = Vec3(10f, 10f, 6f),
                    probe = ReflectionProbeParams(ambiance = 0.2f, isBox = true, isMirror = false),
                ),
            )
            putForTest(
                prim(
                    localId = 11L,
                    pos = Vec3(100f, 100f, 25f),
                    scale = Vec3(2f, 2f, 2f),
                    probe = ReflectionProbeParams(ambiance = 0.0f, isBox = true, isMirror = true),
                ),
            )
        }
        val withMirrors = ReflectionProbeEvaluator.findEnclosingProbe(scene, 100f, 100f, 25f, includeMirrors = true)
        assertEquals(11L, withMirrors?.localId)

        val nonMirror = ReflectionProbeEvaluator.findEnclosingProbe(scene, 100f, 100f, 25f, includeMirrors = false)
        assertEquals(10L, nonMirror?.localId)
    }

    @Test
    fun mirrorTargetSizeIsHalfResAndCappedAt512PreservingAspect() {
        assertEquals(0 to 0, PlanarMirrorMath.resolveMirrorTargetSize(0, 1080))
        assertEquals(320 to 240, PlanarMirrorMath.resolveMirrorTargetSize(640, 480))
        val (w, h) = PlanarMirrorMath.resolveMirrorTargetSize(2400, 1080)
        assertEquals(512, w)
        assertEquals(230, h)
        val (pw, ph) = PlanarMirrorMath.resolveMirrorTargetSize(1080, 2400)
        assertEquals(230, pw)
        assertEquals(512, ph)
    }

    @Test
    fun mirrorPlaneReflectionMathReflectsPointDirectionAndCameraPose() {
        // Wall mirror at x = 10, normal pointing toward -X (camera at x = 6).
        val planePoint = Vec3(10f, 5f, 2f)
        val planeNormal = PlanarMirrorMath.resolveMirrorPlaneNormal(
            planePoint = planePoint,
            worldRotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 4f, 3f),
            cameraEye = Vec3(6f, 5f, 2f),
        )
        assertEquals(-1f, planeNormal.x, 1e-4f)
        assertEquals(0f, planeNormal.y, 1e-4f)
        assertEquals(0f, planeNormal.z, 1e-4f)

        val pose = CameraPose(
            eye = Vec3(6f, 5f, 2f),
            center = Vec3(10f, 6f, 2.5f),
            up = Vec3(0f, 0f, 1f),
        )
        val reflected = PlanarMirrorMath.reflectCameraPose(pose, planePoint, planeNormal)
        // Eye at x=6 reflects across x=10 to x=14.
        assertEquals(14f, reflected.eye.x, 1e-4f)
        assertEquals(5f, reflected.eye.y, 1e-4f)
        assertEquals(2f, reflected.eye.z, 1e-4f)
        // Center on the plane (x=10) stays on the plane.
        assertEquals(10f, reflected.center.x, 1e-4f)
        assertEquals(6f, reflected.center.y, 1e-4f)
        assertEquals(2.5f, reflected.center.z, 1e-4f)
        // Up vector parallel to mirror stays +Z.
        assertEquals(0f, reflected.up.x, 1e-4f)
        assertEquals(0f, reflected.up.y, 1e-4f)
        assertEquals(1f, reflected.up.z, 1e-4f)
    }

    @Test
    fun findNearestVisibleMirrorSelectsNearestFrustumVisibleMirrorAndIgnoresNonMirrors() {
        val scene = SceneStore().apply {
            // Non-mirror probe right in front of camera -> ignored.
            putForTest(
                prim(
                    localId = 100L,
                    pos = Vec3(10f, 0f, 2f),
                    scale = Vec3(4f, 4f, 4f),
                    probe = ReflectionProbeParams(isBox = true, isMirror = false),
                ),
            )
            // Mirror behind camera -> frustum culled.
            putForTest(
                prim(
                    localId = 101L,
                    pos = Vec3(-5f, 0f, 2f),
                    scale = Vec3(0.05f, 2f, 2f),
                    probe = ReflectionProbeParams(isBox = true, isMirror = true),
                ),
            )
            // Farther visible mirror.
            putForTest(
                prim(
                    localId = 102L,
                    pos = Vec3(30f, 0f, 2f),
                    scale = Vec3(0.05f, 2f, 2f),
                    probe = ReflectionProbeParams(isBox = true, isMirror = true),
                ),
            )
            // Nearest visible mirror.
            putForTest(
                prim(
                    localId = 103L,
                    pos = Vec3(12f, 0f, 2f),
                    scale = Vec3(0.05f, 2f, 2f),
                    probe = ReflectionProbeParams(clipDistance = 0.35f, isBox = true, isMirror = true),
                ),
            )
        }
        val pose = CameraPose(
            eye = Vec3(0f, 0f, 2f),
            center = Vec3(10f, 0f, 2f),
            up = Vec3(0f, 0f, 1f),
        )
        val culler = FrustumCuller.fromCamera(pose = pose, aspect = 1.6f, near = 0.1f, far = 128f)
        val mirror = PlanarMirrorMath.findNearestVisibleMirror(
            scene = scene,
            cameraEye = pose.eye,
            drawDistanceMeters = 128f,
            culler = culler,
        )
        assertNotNull(mirror)
        assertEquals(103L, mirror!!.localId)
        assertEquals(0.35f, mirror.clipDistance, 1e-5f)
        assertEquals(-1f, mirror.planeNormal.x, 1e-4f)
    }

    @Test
    fun localProbeSchedulerCapturesSixFacesCachesUpToFourStaticProbesAndRetiresEvicted() {
        val scheduler = LocalProbeCaptureScheduler<String>(maxCachedStaticProbes = 4)

        fun captureFullProbe(localId: Long, structuralVersion: Long = 1L, isDynamic: Boolean = false): String {
            val token = "cubemap_${localId}_v$structuralVersion"
            for (expectedFace in 0 until 6) {
                val action = scheduler.step(
                    probeLocalId = localId,
                    isDynamic = isDynamic,
                    structuralVersion = structuralVersion,
                    moderateLoad = false,
                    allowCapture = true,
                    allowDynamicRecapture = true,
                )
                assertTrue("Expected CaptureFace for face $expectedFace", action is LocalProbeCaptureScheduler.StepAction.CaptureFace)
                val capture = action as LocalProbeCaptureScheduler.StepAction.CaptureFace
                assertEquals(localId, capture.probeLocalId)
                assertEquals(expectedFace, capture.faceIndex)
                assertEquals(expectedFace == 0, capture.isFirstFace)
                val promoted = scheduler.onFaceRendered(
                    probeLocalId = localId,
                    faceIndex = expectedFace,
                    promotedTexture = if (expectedFace == 5) token else null,
                )
                assertEquals(expectedFace == 5, promoted)
            }
            return token
        }

        // Capture probe 1 over 6 frames.
        val tex1 = captureFullProbe(1L)
        assertSame(tex1, scheduler.readyTextureFor(1L))
        assertEquals(1, scheduler.cachedCount)

        // Static probe stays Idle when structuralVersion is unchanged.
        val idle = scheduler.step(
            probeLocalId = 1L,
            isDynamic = false,
            structuralVersion = 1L,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = true,
        )
        assertTrue(idle is LocalProbeCaptureScheduler.StepAction.Idle)
        assertSame(tex1, (idle as LocalProbeCaptureScheduler.StepAction.Idle).readyTexture)

        // Structural version bump triggers recapture and retires the old cubemap safely.
        val tex1v2 = captureFullProbe(1L, structuralVersion = 2L)
        assertSame(tex1v2, scheduler.readyTextureFor(1L))
        assertEquals(listOf(tex1), scheduler.drainRetired())

        // Capture probes 2, 3, 4, and 5 -> LRU cap of 4 evicts least recently used (probe 1).
        val _ = captureFullProbe(2L)
        val _ = captureFullProbe(3L)
        val _ = captureFullProbe(4L)
        assertEquals(4, scheduler.cachedCount)
        assertTrue(scheduler.drainRetired().isEmpty())

        val _ = captureFullProbe(5L)
        assertEquals(4, scheduler.cachedCount)
        assertNull(scheduler.readyTextureFor(1L))
        assertEquals(listOf(tex1v2), scheduler.drainRetired())
    }

    @Test
    fun localProbeSchedulerThrottlesDynamicRecaptureAndPausesWhenConstrained() {
        val scheduler = LocalProbeCaptureScheduler<String>()
        // Initial capture completes in 6 consecutive frames.
        for (face in 0 until 6) {
            val action = scheduler.step(
                probeLocalId = 42L,
                isDynamic = true,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            )
            assertTrue(action is LocalProbeCaptureScheduler.StepAction.CaptureFace)
            val _ = scheduler.onFaceRendered(42L, face, if (face == 5) "dyn_v1" else null)
        }

        // Dynamic refresh pauses completely when allowDynamicRecapture is false, keeping ready texture.
        val paused = scheduler.step(
            probeLocalId = 42L,
            isDynamic = true,
            structuralVersion = 1L,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = false,
        )
        assertTrue(paused is LocalProbeCaptureScheduler.StepAction.Idle)
        assertEquals("dyn_v1", (paused as LocalProbeCaptureScheduler.StepAction.Idle).readyTexture)

        // Under normal load, dynamic recapture throttles to 1 face every 2 frames (2 idle frames then 1 capture).
        val idle1 = scheduler.step(42L, isDynamic = true, structuralVersion = 1L, moderateLoad = false, allowCapture = true, allowDynamicRecapture = true)
        val idle2 = scheduler.step(42L, isDynamic = true, structuralVersion = 1L, moderateLoad = false, allowCapture = true, allowDynamicRecapture = true)
        val cap0 = scheduler.step(42L, isDynamic = true, structuralVersion = 1L, moderateLoad = false, allowCapture = true, allowDynamicRecapture = true)
        assertTrue(idle1 is LocalProbeCaptureScheduler.StepAction.Idle)
        assertTrue(idle2 is LocalProbeCaptureScheduler.StepAction.Idle)
        assertTrue(cap0 is LocalProbeCaptureScheduler.StepAction.CaptureFace)
        assertEquals(0, (cap0 as LocalProbeCaptureScheduler.StepAction.CaptureFace).faceIndex)
        // Double-buffering: previous ready cubemap stays active during staging recapture.
        assertEquals("dyn_v1", cap0.currentReadyTexture)
    }

    @Test
    fun renderTierAndFilamentPolicyGateLocalProbesAndPlanarMirrors() {
        assertFalse(RenderTierPolicy.CONSTRAINED.allowLocalProbeCapture)
        assertFalse(RenderTierPolicy.CONSTRAINED.allowPlanarMirrors)
        assertTrue(RenderTierPolicy.STANDARD.allowLocalProbeCapture)
        assertTrue(RenderTierPolicy.STANDARD.allowPlanarMirrors)
        assertTrue(RenderTierPolicy.HIGH_END.allowLocalProbeCapture)
        assertTrue(RenderTierPolicy.HIGH_END.allowPlanarMirrors)

        val normalPower = FilamentPowerLoadPolicy()
        val thermalPower = FilamentPowerLoadPolicy(thermalThrottling = true)
        val batteryPower = FilamentPowerLoadPolicy(batterySaverEnabled = true)
        val conservePower = FilamentPowerLoadPolicy(conserveMode = true)

        assertTrue(normalPower.allowLocalProbeCapture)
        assertTrue(normalPower.allowPlanarMirrors)
        assertFalse(thermalPower.allowLocalProbeCapture)
        assertFalse(batteryPower.allowPlanarMirrors)
        assertFalse(conservePower.allowDynamicProbeRecapture)

        assertTrue(FilamentRenderPolicy.shouldRunLocalProbeCapture(dynamicSkyIbl = true, deviceTier = DeviceTier.STANDARD, powerPolicy = normalPower))
        assertFalse(FilamentRenderPolicy.shouldRunLocalProbeCapture(dynamicSkyIbl = false, deviceTier = DeviceTier.STANDARD, powerPolicy = normalPower))
        assertFalse(FilamentRenderPolicy.shouldRunLocalProbeCapture(dynamicSkyIbl = true, deviceTier = DeviceTier.CONSTRAINED, powerPolicy = normalPower))
        assertFalse(FilamentRenderPolicy.shouldRunLocalProbeCapture(dynamicSkyIbl = true, deviceTier = DeviceTier.STANDARD, powerPolicy = thermalPower))
        assertTrue(FilamentRenderPolicy.shouldReleaseLocalProbeTargets(dynamicSkyIbl = true, deviceTier = DeviceTier.STANDARD, powerPolicy = batteryPower))

        assertTrue(FilamentRenderPolicy.shouldRunPlanarMirrorPass(shadowDetail = 2, deviceTier = DeviceTier.STANDARD, powerPolicy = normalPower))
        assertFalse(FilamentRenderPolicy.shouldRunPlanarMirrorPass(shadowDetail = 0, deviceTier = DeviceTier.STANDARD, powerPolicy = normalPower))
        assertFalse(FilamentRenderPolicy.shouldRunPlanarMirrorPass(shadowDetail = 2, deviceTier = DeviceTier.CONSTRAINED, powerPolicy = normalPower))
        assertFalse(FilamentRenderPolicy.shouldRunPlanarMirrorPass(shadowDetail = 2, deviceTier = DeviceTier.STANDARD, powerPolicy = conservePower))
        assertTrue(FilamentRenderPolicy.shouldReleasePlanarMirrorTarget(shadowDetail = 2, deviceTier = DeviceTier.STANDARD, powerPolicy = thermalPower))

        // Stationary camera reuses cached mirror target until PLANAR_MIRROR_MAX_STALE_FRAMES.
        val pose = CameraPose(eye = Vec3(0f, 0f, 2f), center = Vec3(5f, 0f, 2f), up = Vec3(0f, 0f, 1f))
        assertFalse(
            FilamentRenderPolicy.shouldRedrawPlanarMirrorPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 3,
                previousMirrorLocalId = 7L,
                currentMirrorLocalId = 7L,
                previousPose = pose,
                currentPose = pose,
                structuralVersionChanged = false,
                moderateLoad = false,
            ),
        )
        // Moving camera triggers redraw.
        val movedPose = pose.copy(eye = Vec3(0.2f, 0f, 2f))
        assertTrue(
            FilamentRenderPolicy.shouldRedrawPlanarMirrorPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 1,
                previousMirrorLocalId = 7L,
                currentMirrorLocalId = 7L,
                previousPose = pose,
                currentPose = movedPose,
                structuralVersionChanged = false,
                moderateLoad = false,
            ),
        )
        // Switching mirrors forces immediate redraw.
        assertTrue(
            FilamentRenderPolicy.shouldRedrawPlanarMirrorPass(
                hasValidTarget = true,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 0,
                previousMirrorLocalId = 7L,
                currentMirrorLocalId = 8L,
                previousPose = pose,
                currentPose = pose,
            ),
        )
    }

    @Test
    fun localProbeGgxMipRoughnessAndTexelCountsMatchDynamicCubemap() {
        val baseSize = DynamicCubemap.BASE_SIZE
        val levels = DynamicCubemap.levelsFor(baseSize)
        assertEquals(64, baseSize)
        assertEquals(7, levels)

        var mips1To6TexelsPerFace = 0
        for (level in 0 until levels) {
            val expectedRoughness = level.toFloat() / (levels - 1).toFloat()
            val actualRoughness = DynamicCubemap.ggxPerceptualRoughnessForLevel(level, levels)
            assertEquals(expectedRoughness, actualRoughness, 1e-6f)
            assertEquals(expectedRoughness * expectedRoughness, DynamicCubemap.ggxAlphaForLevel(level, levels), 1e-6f)

            val mipSize = DynamicCubemap.mipSizeForLevel(baseSize, level)
            assertEquals(baseSize shr level, mipSize)
            if (level >= 1) {
                mips1To6TexelsPerFace += mipSize * mipSize
            }
        }
        // Levels 1..6: 32^2 + 16^2 + 8^2 + 4^2 + 2^2 + 1^2 = 1,365 texels/face * 6 faces = 8,190 texels total.
        assertEquals(8_190, mips1To6TexelsPerFace * DynamicCubemap.FACE_COUNT)

        // Verify sample count schedule matches DynamicCubemap's GGX importance sampling table.
        assertEquals(1, DynamicCubemap.ggxSampleCountForLevel(0))
        assertEquals(16, DynamicCubemap.ggxSampleCountForLevel(1))
        assertEquals(32, DynamicCubemap.ggxSampleCountForLevel(2))
        assertEquals(32, DynamicCubemap.ggxSampleCountForLevel(3))
        assertEquals(64, DynamicCubemap.ggxSampleCountForLevel(4))
        assertEquals(64, DynamicCubemap.ggxSampleCountForLevel(5))
        assertEquals(64, DynamicCubemap.ggxSampleCountForLevel(6))
    }

    @Test
    fun probeGgxPrefilterMaterialParsesForMobileMaterialCompiler() {
        val candidates = listOf(
            File("materials/probe_ggx_prefilter.mat"),
            File("../materials/probe_ggx_prefilter.mat"),
        )
        val matFile = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate materials/probe_ggx_prefilter.mat from ${File(".").absolutePath}")
        val parsed = MatFileParser.parse(matFile.readText())
        assertEquals("probe_ggx_prefilter", parsed.name)
        assertEquals("unlit", parsed.shadingModel)
        assertEquals("opaque", parsed.blending)
        assertEquals("device", parsed.vertexDomain)
        assertEquals("none", parsed.culling)
        assertEquals(false, parsed.depthWrite)
        assertFalse(parsed.depthCulling)
        assertEquals(listOf("ndc"), parsed.variables)
        val paramNames = parsed.parameters.map { it.name }.toSet()
        assertTrue("uSourceCubemap" in paramNames)
        assertTrue("uRoughness" in paramNames)
        assertTrue("uFaceIndex" in paramNames)
        assertTrue("uSourceResolution" in paramNames)
        assertTrue("uMaxMipLevel" in paramNames)
        assertTrue("uSampleCount" in paramNames)
        assertTrue("uMipLevel" in paramNames)
        assertNotNull(parsed.vertexCode)
        assertTrue(parsed.fragmentCode.contains("textureLod(materialParams_uSourceCubemap"))
    }
}
