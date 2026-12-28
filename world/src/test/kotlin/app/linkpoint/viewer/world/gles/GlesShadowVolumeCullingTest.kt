package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.KotlinSoftwareOcclusionRasterizer
import app.linkpoint.viewer.world.shared.LocalProbeCullingVolume
import app.linkpoint.viewer.world.shared.OcclusionCullingConfig
import app.linkpoint.viewer.world.shared.ProjectorShadowCullingVolume
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.SunShadowCullingVolume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.tan

class GlesShadowVolumeCullingTest {

    private fun defaultPose(
        eye: Vec3 = Vec3(128f, 128f, 25f),
        center: Vec3 = Vec3(128f, 138f, 25f),
    ): CameraPose = CameraPose(
        eye = eye,
        center = center,
        up = Vec3(0f, 0f, 1f),
        fovYDegrees = 60f,
    )

    private fun buildViewProj(pose: CameraPose, aspect: Float = 16f / 9f, near: Float = 0.1f, far: Float = 256f): FloatArray {
        val f = (pose.center - pose.eye).normalized()
        val s = f.cross(pose.up).normalized()
        val u = s.cross(f)
        val view = FloatArray(16)
        view[0] = s.x
        view[1] = u.x
        view[2] = -f.x
        view[3] = 0f
        view[4] = s.y
        view[5] = u.y
        view[6] = -f.y
        view[7] = 0f
        view[8] = s.z
        view[9] = u.z
        view[10] = -f.z
        view[11] = 0f
        view[12] = -s.dot(pose.eye)
        view[13] = -u.dot(pose.eye)
        view[14] = f.dot(pose.eye)
        view[15] = 1f

        val fProj = 1f / tan((pose.fovYDegrees * PI / 360.0)).toFloat()
        val proj = FloatArray(16)
        proj[0] = fProj / aspect
        proj[5] = fProj
        proj[10] = (far + near) / (near - far)
        proj[11] = -1f
        proj[14] = (2f * far * near) / (near - far)

        val vp = FloatArray(16)
        for (col in 0 until 4) {
            for (row in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    sum += proj[k * 4 + row] * view[col * 4 + k]
                }
                vp[col * 4 + row] = sum
            }
        }
        return vp
    }

    private fun makeSunVolume(
        focusPos: Vec3 = Vec3(128f, 138f, 25f),
        lightDir: Vec3 = Vec3(0.25f, 0.35f, 0.90f).normalized(),
        policy: GlesSunShadowCasterPolicy = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 0),
    ): SunShadowCullingVolume {
        val lightView = FloatArray(16)
        buildGlesSunShadowLightView(
            focusX = focusPos.x,
            focusY = focusPos.y,
            focusZ = focusPos.z,
            dirX = lightDir.x,
            dirY = lightDir.y,
            dirZ = lightDir.z,
            shadowSize = 1024,
            outLightView = lightView,
            halfExtent = policy.halfExtent,
        )
        return SunShadowCullingVolume(
            center = focusPos,
            halfExtentMeters = policy.halfExtent,
            lightView = lightView,
            lightDir = lightDir,
            nearMeters = GLES_SUN_SHADOW_NEAR,
            farMeters = GLES_SUN_SHADOW_FAR,
            queryRadiusMeters = maxOf(policy.halfExtent * 1.5f, GLES_SUN_SHADOW_LIGHT_DIST),
            tinyObjectRadiusMeters = policy.tinyObjectRadiusMeters,
            tinyObjectMaxDistanceMeters = policy.tinyObjectMaxDistanceMeters,
        )
    }

    private fun makeProjector(
        localId: Long = 900L,
        origin: Vec3 = Vec3(128f, 120f, 30f),
        axis: Vec3 = Vec3(0f, -1f, -0.2f).normalized(),
        far: Float = 28f,
        tanHalfFov: Float = 0.6f,
    ): SpotProjector {
        val right = axis.cross(Vec3(0f, 0f, 1f)).normalized(fallback = Vec3(1f, 0f, 0f))
        val up = right.cross(axis).normalized(fallback = Vec3(0f, 0f, 1f))
        val near = 0.5f
        return SpotProjector(
            localId = localId,
            texture = UUID(0L, localId),
            origin = origin,
            axis = axis,
            right = right,
            up = up,
            tanHalfFov = tanHalfFov,
            aspect = 1f,
            near = near,
            far = far,
            range = (far - near).coerceAtLeast(1e-3f),
            focus = 0f,
            ambiance = 0f,
            projLod = 0f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            falloff = 0.5f,
            size = far * 1.5f,
            center = origin,
        )
    }

    private fun solidPrim(
        localId: Long,
        pos: Vec3,
        scale: Vec3 = Vec3(2f, 2f, 2f),
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x1000L, localId),
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = scale,
    )

    private fun meshPrim(
        localId: Long,
        pos: Vec3,
        scale: Vec3 = Vec3(2f, 2f, 2f),
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x2000L, localId),
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = scale,
        sculpt = SculptInfo(UUID(0x3000L, localId), type = 5),
    )

    private fun avatarObj(
        localId: Long,
        pos: Vec3,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x4000L, localId),
        pcode = PCode.AVATAR,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.5f, 0.5f, 1.8f),
    )

    private fun meshBuffer(faceIndex: Int = 0): GlesMeshBuffer = GlesMeshBuffer(
        vbo = faceIndex + 1,
        ibo = faceIndex + 101,
        indexCount = 36,
        indexType = 0x1403,
        vertexCount = 24,
        faceIndex = faceIndex,
        isRigged = false,
        boundsCenter = Vec3.ZERO,
        boundsHalfExtents = Vec3(1f, 1f, 1f),
    )

    private fun drawItem(
        localId: Long,
        pos: Vec3,
        radius: Float = 2f,
        distSq: Float = 25f,
    ): GlesDrawItem<GlesMeshBuffer> {
        val m = FloatArray(16)
        m[0] = 1f
        m[5] = 1f
        m[10] = 1f
        m[15] = 1f
        m[12] = pos.x
        m[13] = pos.y
        m[14] = pos.z
        return GlesDrawItem(
            localId = localId,
            mesh = meshBuffer(),
            modelMatrix = m,
            textureGlId = 7,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            isTransparent = false,
            distSq = distSq,
            worldBoundingRadius = radius,
        )
    }

    @Test
    fun offFrustumPrimsMeshesAndAvatarsInsideSunAndProjectorVolumesAreCollectedAsShadowOnly() {
        val scene = SceneStore()
        val pose = defaultPose(eye = Vec3(128f, 128f, 25f), center = Vec3(128f, 138f, 25f))
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)

        // Main-visible prim in front of camera (+Y)
        scene.putForTest(solidPrim(1L, Vec3(128f, 140f, 25f), Vec3(2f, 2f, 2f)))
        // Off-frustum prim, mesh, and avatar behind camera (-Y, >8m behind to bypass near-guard)
        scene.putForTest(solidPrim(2L, Vec3(128f, 112f, 25f), Vec3(3f, 3f, 3f)))
        scene.putForTest(meshPrim(3L, Vec3(132f, 110f, 25f), Vec3(3f, 3f, 3f)))
        scene.putForTest(avatarObj(4L, Vec3(124f, 112f, 25f)))
        // Tiny distant static prop behind camera (inside sun volume, outside projector cone; excluded by tiny-prop cutoff)
        scene.putForTest(solidPrim(5L, Vec3(145f, 96f, 25f), Vec3(0.2f, 0.2f, 0.2f)))
        // Off-frustum prim strictly inside projector frustum behind camera
        scene.putForTest(solidPrim(6L, Vec3(128f, 108f, 27f), Vec3(2f, 2f, 2f)))

        val sunPolicy = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 0)
        val sunVol = makeSunVolume(focusPos = pose.center, policy = sunPolicy)
        val projector = makeProjector(
            localId = 900L,
            origin = Vec3(128f, 118f, 28f),
            axis = Vec3(0f, -1f, -0.1f).normalized(),
            far = 25f,
            tanHalfFov = 0.6f,
        )
        val projVol = ProjectorShadowCullingVolume.fromSpotProjector(projector)

        // When shadow volumes are disabled, off-frustum objects are not collected.
        val disabledResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = pose.eye.x,
            camY = pose.eye.y,
            camZ = pose.eye.z,
            drawDistanceMeters = 128f,
            culler = culler,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
        )
        val disabledIds = disabledResult.candidates.map { it.obj.localId }.toSet()
        assertEquals(setOf(1L), disabledIds)

        // When sun + projector shadow volumes are active, off-frustum casters are collected with shadow flags only.
        val enabledResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = pose.eye.x,
            camY = pose.eye.y,
            camZ = pose.eye.z,
            drawDistanceMeters = 128f,
            culler = culler,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            sunShadowVolume = sunVol,
            projectorShadowVolumes = listOf(projVol),
        )
        val byId = enabledResult.candidates.associateBy { it.obj.localId }

        assertTrue((byId.getValue(1L).visibilityMask and SceneDrawCandidate.PASS_MAIN) != 0)
        for (id in listOf(2L, 3L, 4L)) {
            val c = checkNotNull(byId[id]) { "Expected off-frustum caster $id in sun shadow volume" }
            assertEquals(0, c.visibilityMask and SceneDrawCandidate.PASS_MAIN)
            assertTrue((c.visibilityMask and SceneDrawCandidate.PASS_SUN_SHADOW) != 0)
            assertFalse(c.reflectionOnly)
        }
        // Tiny distant static prop (0.2m scale at 32m > tinyObjectMaxDistanceMeters) is excluded from sun shadow pass.
        assertFalse(5L in byId)

        // Projector-volume caster gets PASS_PROJECTOR_SHADOW without PASS_MAIN.
        val projCaster = checkNotNull(byId[6L])
        assertEquals(0, projCaster.visibilityMask and SceneDrawCandidate.PASS_MAIN)
        assertTrue((projCaster.visibilityMask and SceneDrawCandidate.PASS_PROJECTOR_SHADOW) != 0)
        assertFalse(projCaster.reflectionOnly)
    }

    @Test
    fun hzbOccludedCasterInsideShadowVolumeIsRetainedForShadowPassAndExcludedFromMainPass() {
        val scene = SceneStore()
        val pose = defaultPose(eye = Vec3(128f, 100f, 25f), center = Vec3(128f, 112f, 25f))
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)

        // Large occluder wall in front of camera
        scene.putForTest(solidPrim(100L, Vec3(128f, 112f, 25f), Vec3(16f, 0.5f, 10f)))
        // Occluded box behind wall, inside active sun shadow volume
        scene.putForTest(solidPrim(101L, Vec3(128f, 125f, 25f), Vec3(1.5f, 1.5f, 1.5f)))
        // Occluded box far behind wall, outside active sun shadow volume
        scene.putForTest(solidPrim(102L, Vec3(128f, 200f, 25f), Vec3(1.5f, 1.5f, 1.5f)))

        val sunVol = makeSunVolume(
            focusPos = pose.center,
            policy = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 0),
        )
        val occlusionConfig = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 1,
        )

        val result = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = pose.eye.x,
            camY = pose.eye.y,
            camZ = pose.eye.z,
            drawDistanceMeters = 128f,
            culler = culler,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            sunShadowVolume = sunVol,
            occlusionConfig = occlusionConfig,
        )

        // Both occluded boxes are reported in occludedLocalIds.
        assertTrue(101L in result.occludedLocalIds)
        assertTrue(102L in result.occludedLocalIds)
        assertEquals(2, result.occludedCount)

        val byId = result.candidates.associateBy { it.obj.localId }
        // Wall is visible in PASS_MAIN.
        assertTrue((byId.getValue(100L).visibilityMask and SceneDrawCandidate.PASS_MAIN) != 0)
        // Occluded box inside sun shadow volume is retained as shadow-only.
        val occludedShadowCaster = checkNotNull(byId[101L])
        assertEquals(0, occludedShadowCaster.visibilityMask and SceneDrawCandidate.PASS_MAIN)
        assertTrue((occludedShadowCaster.visibilityMask and SceneDrawCandidate.PASS_SUN_SHADOW) != 0)
        // Occluded box outside sun shadow volume is completely dropped.
        assertFalse(102L in byId)

        // Verify pass filtering omits 101L from main pass while supplying it to sun shadow pass.
        val cullingState = GlesPlanarReflectionCullingState()
        cullingState.recordReflectionOnlyCandidates(result.candidates)
        assertTrue(cullingState.isShadowOnly(101L))
        val opaque = listOf(
            drawItem(100L, Vec3(128f, 112f, 25f), radius = 10f, distSq = 144f),
            drawItem(101L, Vec3(128f, 125f, 25f), radius = 1.5f, distSq = 625f),
        )
        assertEquals(listOf(100L), cullingState.filterMainOpaque(opaque).map { it.localId })
        assertEquals(listOf(100L, 101L), cullingState.filterSunShadowOpaque(opaque).map { it.localId })
    }

    @Test
    fun drawBudgetSelectionCapsShadowOnlyIndependentlyWithoutReducingMainOrSecondaryBudgets() {
        val candidates = ArrayList<SceneDrawCandidate>()
        // 5 main-pass candidates
        for (i in 1..5) {
            candidates += SceneDrawCandidate(
                obj = solidPrim(i.toLong(), Vec3(128f, 130f + i, 25f)),
                pos = Vec3(128f, 130f + i, 25f),
                rot = Quat.IDENTITY,
                distSq = (i * i).toFloat(),
                priorityTier = 2,
                reflectionOnly = false,
                visibilityMask = SceneDrawCandidate.PASS_MAIN,
            )
        }
        // 4 secondary reflection-only candidates
        for (i in 101..104) {
            candidates += SceneDrawCandidate(
                obj = solidPrim(i.toLong(), Vec3(128f, 110f, 25f)),
                pos = Vec3(128f, 110f, 25f),
                rot = Quat.IDENTITY,
                distSq = ((i - 100) * 10f),
                priorityTier = 2,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_WATER_REFLECTION,
            )
        }
        // 6 shadow-only candidates
        for (i in 201..206) {
            candidates += SceneDrawCandidate(
                obj = solidPrim(i.toLong(), Vec3(128f, 105f, 25f)),
                pos = Vec3(128f, 105f, 25f),
                rot = Quat.IDENTITY,
                distSq = ((i - 200) * 10f),
                priorityTier = 2,
                reflectionOnly = false,
                visibilityMask = SceneDrawCandidate.PASS_SUN_SHADOW,
            )
        }

        val selected = SharedSceneCuller.selectDrawBudgetCandidates(
            candidates = candidates,
            maxDrawnObjects = 5,
            minWorldGeometryShare = 0.5f,
            maxSecondaryReflectionObjects = 3,
            maxShadowOnlyObjects = 2,
        )
        val mainSelected = selected.filter { (it.visibilityMask and SceneDrawCandidate.PASS_MAIN) != 0 }
        val secondarySelected = selected.filter {
            (it.visibilityMask and SceneDrawCandidate.PASS_MAIN) == 0 &&
                (it.visibilityMask and SceneDrawCandidate.PASS_SECONDARY_MASK) != 0
        }
        val shadowSelected = selected.filter {
            (it.visibilityMask and SceneDrawCandidate.PASS_MAIN) == 0 &&
                (it.visibilityMask and SceneDrawCandidate.PASS_SECONDARY_MASK) == 0 &&
                (it.visibilityMask and SceneDrawCandidate.PASS_SHADOW_MASK) != 0
        }
        assertEquals(5, mainSelected.size)
        assertEquals(3, secondarySelected.size)
        assertEquals(2, shadowSelected.size)
        assertEquals(listOf(201L, 202L), shadowSelected.map { it.obj.localId })

        // Verify GLES shadow-only budget policy scales with GlesSunShadowCasterPolicy.maxCasters.
        val fullPolicy = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 0)
        val constrainedPolicy = resolveGlesSunShadowCasterPolicy(DeviceTier.CONSTRAINED, sunCascadeReduction = 1)
        assertEquals(0, resolveGlesShadowOnlyCandidateBudget(false, false, fullPolicy))
        assertEquals(
            SharedSceneCuller.DEFAULT_MAX_SHADOW_ONLY_OBJECTS,
            resolveGlesShadowOnlyCandidateBudget(false, true, fullPolicy),
        )
        val fullBudget = resolveGlesShadowOnlyCandidateBudget(true, false, fullPolicy)
        val constrainedBudget = resolveGlesShadowOnlyCandidateBudget(true, false, constrainedPolicy)
        assertTrue(fullBudget >= constrainedBudget)
        assertTrue(constrainedBudget >= 32)
        assertTrue(fullBudget <= 128)
    }

    @Test
    fun passFilteringSeparatesMainReflectionMirrorProbeAndShadowCastersEndToEnd() {
        val cullingState = GlesPlanarReflectionCullingState()
        val probeVolume = LocalProbeCullingVolume.fromProbe(
            probeLocalId = 777L,
            center = Vec3(128f, 128f, 25f),
            scale = Vec3(40f, 40f, 40f),
            drawDistanceMeters = 128f,
        )
        cullingState.updateLocalProbeVolume(
            eligible = true,
            probeLocalId = 777L,
            probeCenter = Vec3(128f, 128f, 25f),
            probeScale = Vec3(40f, 40f, 40f),
            drawDistanceMeters = 128f,
        )
        assertNotNull(probeVolume)

        val candidates = listOf(
            SceneDrawCandidate(
                obj = solidPrim(1L, Vec3(128f, 138f, 25f)),
                pos = Vec3(128f, 138f, 25f),
                rot = Quat.IDENTITY,
                distSq = 100f,
                priorityTier = 2,
                visibilityMask = SceneDrawCandidate.PASS_MAIN,
            ),
            SceneDrawCandidate(
                obj = solidPrim(2L, Vec3(128f, 120f, 25f)),
                pos = Vec3(128f, 120f, 25f),
                rot = Quat.IDENTITY,
                distSq = 64f,
                priorityTier = 2,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_WATER_REFLECTION,
            ),
            SceneDrawCandidate(
                obj = solidPrim(3L, Vec3(128f, 114f, 25f)),
                pos = Vec3(128f, 114f, 25f),
                rot = Quat.IDENTITY,
                distSq = 196f,
                priorityTier = 2,
                reflectionOnly = false,
                visibilityMask = SceneDrawCandidate.PASS_SUN_SHADOW,
            ),
            SceneDrawCandidate(
                obj = solidPrim(4L, Vec3(128f, 112f, 26f)),
                pos = Vec3(128f, 112f, 26f),
                rot = Quat.IDENTITY,
                distSq = 256f,
                priorityTier = 2,
                reflectionOnly = false,
                visibilityMask = SceneDrawCandidate.PASS_PROJECTOR_SHADOW,
            ),
            SceneDrawCandidate(
                obj = solidPrim(5L, Vec3(128f, 110f, 26f)),
                pos = Vec3(128f, 110f, 26f),
                rot = Quat.IDENTITY,
                distSq = 324f,
                priorityTier = 2,
                reflectionOnly = false,
                visibilityMask = SceneDrawCandidate.PASS_SUN_SHADOW or SceneDrawCandidate.PASS_PROJECTOR_SHADOW,
            ),
        )
        cullingState.recordReflectionOnlyCandidates(candidates)

        val opaque = listOf(
            drawItem(1L, Vec3(128f, 138f, 25f), radius = 2f, distSq = 100f),
            drawItem(2L, Vec3(128f, 120f, 25f), radius = 2f, distSq = 64f),
            drawItem(3L, Vec3(128f, 114f, 25f), radius = 2f, distSq = 196f),
            drawItem(4L, Vec3(128f, 112f, 26f), radius = 2f, distSq = 256f),
            drawItem(5L, Vec3(128f, 110f, 26f), radius = 2f, distSq = 324f),
        )

        // Main pass receives ONLY main-visible item 1L.
        assertEquals(listOf(1L), cullingState.filterMainOpaque(opaque).map { it.localId })
        // Water reflection receives main + water-reflection-only (1L, 2L), never shadow-only (3L, 4L, 5L).
        assertEquals(listOf(1L, 2L), cullingState.filterReflectionOpaque(opaque).map { it.localId })
        // Planar mirror and local probe never receive shadow-only items (3L, 4L, 5L).
        assertEquals(listOf(1L), cullingState.filterPlanarMirrorOpaque(opaque).map { it.localId })
        assertEquals(listOf(1L), cullingState.filterLocalProbeOpaque(opaque).map { it.localId })

        // Sun shadow filter supplies main + sun-shadow-only + dual-shadow items (1L, 3L, 5L) into collectGlesSunShadowCasters.
        val sunFiltered = cullingState.filterSunShadowOpaque(opaque)
        assertEquals(listOf(1L, 3L, 5L), sunFiltered.map { it.localId })
        val sunPolicy = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 0)
        val sunVol = makeSunVolume(focusPos = Vec3(128f, 128f, 25f), policy = sunPolicy)
        val sunCasters = ArrayList<GlesDrawItem<GlesMeshBuffer>>()
        val _ = collectGlesSunShadowCasters(
            opaqueItems = sunFiltered,
            lightView = checkNotNull(sunVol.lightView),
            policy = sunPolicy,
            outCasters = sunCasters,
        )
        assertEquals(setOf(1L, 3L, 5L), sunCasters.map { it.localId }.toSet())

        // Projector shadow filter supplies main + projector-shadow-only + dual-shadow items (1L, 4L, 5L) into collectGlesProjectorShadowCasters.
        val projFiltered = cullingState.filterProjectorShadowOpaque(opaque)
        assertEquals(listOf(1L, 4L, 5L), projFiltered.map { it.localId })
        val projector = makeProjector(
            localId = 900L,
            origin = Vec3(128f, 120f, 26f),
            axis = Vec3(0f, -1f, 0f),
            far = 30f,
            tanHalfFov = 0.8f,
        )
        val projCasters = ArrayList<GlesDrawItem<GlesMeshBuffer>>()
        val _ = collectGlesProjectorShadowCasters(
            opaqueItems = projFiltered,
            frustumCuller = FrustumCuller.fromSpotProjector(projector),
            outCasters = projCasters,
        )
        assertTrue(4L in projCasters.map { it.localId })
        assertTrue(5L in projCasters.map { it.localId })
    }

    @Test
    fun backgroundFramePrepWorkerInvalidatesCacheWhenShadowVolumesChange() {
        val scene = SceneStore()
        val pose = defaultPose()
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val fwd = (pose.center - pose.eye).normalized()
        scene.putForTest(solidPrim(1L, Vec3(128f, 140f, 25f)))
        scene.putForTest(solidPrim(2L, Vec3(128f, 112f, 25f), Vec3(3f, 3f, 3f)))

        val sunVolA = makeSunVolume(focusPos = pose.center, lightDir = Vec3(0.2f, 0.3f, 0.93f).normalized())
        val sunVolMoved = makeSunVolume(focusPos = Vec3(140f, 138f, 25f), lightDir = Vec3(0.2f, 0.3f, 0.93f).normalized())
        val sunVolRotated = makeSunVolume(focusPos = pose.center, lightDir = Vec3(-0.6f, 0.3f, 0.74f).normalized())
        val projA = ProjectorShadowCullingVolume.fromSpotProjector(
            makeProjector(localId = 901L, origin = Vec3(128f, 118f, 28f), axis = Vec3(0f, -1f, 0f)),
        )
        val projMoved = ProjectorShadowCullingVolume.fromSpotProjector(
            makeProjector(localId = 901L, origin = Vec3(135f, 118f, 28f), axis = Vec3(0f, -1f, 0f)),
        )

        val worker = BackgroundFramePrepWorker(threadName = "test-shadow-volume-cache")
        try {
            // 1. Schedule with sunVolA + projA
            worker.schedule(
                scene = scene,
                camPos = pose.eye,
                drawDistanceMeters = 128f,
                culler = culler,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                camForward = fwd,
                sunShadowVolume = sunVolA,
                projectorShadowVolumes = listOf(projA),
            )
            assertTrue(worker.awaitIdleForTest(2_000L))

            // Mismatch: sun shadows disabled -> cache miss
            assertNull(
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = pose.eye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    camForward = fwd,
                    sunShadowVolume = null,
                    projectorShadowVolumes = listOf(projA),
                ),
            )
            // Mismatch: sun shadow volume moved -> cache miss
            assertNull(
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = pose.eye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    camForward = fwd,
                    sunShadowVolume = sunVolMoved,
                    projectorShadowVolumes = listOf(projA),
                ),
            )
            // Mismatch: sun light direction rotated -> cache miss
            assertNull(
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = pose.eye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    camForward = fwd,
                    sunShadowVolume = sunVolRotated,
                    projectorShadowVolumes = listOf(projA),
                ),
            )
            // Mismatch: projector moved -> cache miss
            assertNull(
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = pose.eye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    camForward = fwd,
                    sunShadowVolume = sunVolA,
                    projectorShadowVolumes = listOf(projMoved),
                ),
            )
            // Mismatch: projector disabled -> cache miss
            assertNull(
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = pose.eye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    camForward = fwd,
                    sunShadowVolume = sunVolA,
                    projectorShadowVolumes = emptyList(),
                ),
            )
            // Exact match -> cache hit containing off-frustum caster 2L
            val hit = worker.consumeIfFresh(
                sceneVersion = scene.structuralVersion,
                camPos = pose.eye,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                camForward = fwd,
                sunShadowVolume = sunVolA,
                projectorShadowVolumes = listOf(projA),
            )
            assertNotNull(hit)
            assertTrue(checkNotNull(hit).candidates.any { it.obj.localId == 2L })
        } finally {
            worker.shutdown()
        }
    }
}
