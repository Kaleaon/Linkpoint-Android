package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.KotlinSoftwareOcclusionRasterizer
import app.linkpoint.viewer.world.shared.OcclusionCullingConfig
import app.linkpoint.viewer.world.shared.OcclusionViewProj
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.SunShadowCullingVolume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.UUID

class GlesLightVolumeShadowCullingTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)
    private val camEye = Vec3(128f, 100f, 25f)
    private val camCenter = Vec3(128f, 120f, 25f)

    private fun cameraPose(): CameraPose = CameraPose(
        eye = camEye,
        center = camCenter,
        up = Vec3(0f, 0f, 1f),
        fovYDegrees = 60f,
    )

    private fun cameraFrustum(): FrustumCuller = FrustumCuller.fromCamera(
        pose = cameraPose(),
        aspect = 16f / 9f,
        near = 0.1f,
        far = 128f,
    )

    private fun solidPrim(
        localId: Long,
        pos: Vec3,
        scale: Vec3 = Vec3(4f, 4f, 4f),
        sculpt: SculptInfo? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x1000L, localId),
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = scale,
        params = PrimParams(),
        textures = TextureEntry(
            FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            emptyMap(),
        ),
        sculpt = sculpt,
    )

    private fun avatar(localId: Long, pos: Vec3): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x2000L, localId),
        pcode = PCode.AVATAR,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.5f, 0.5f, 1.8f),
        params = PrimParams(),
    )

    private fun attachment(localId: Long, parentId: Long): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x3000L, localId),
        parentId = parentId,
        pcode = PCode.PRIM,
        position = Vec3.ZERO,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.4f, 0.4f, 0.4f),
        params = PrimParams(),
        attachmentPoint = 2,
    )

    private fun spotProjector(
        pos: Vec3 = Vec3(128f, 92f, 25f),
        dir: Vec3 = Vec3(0f, -1f, 0f),
        range: Float = 24f,
    ): SpotProjector = SpotProjector(
        localId = 900L,
        texture = UUID(0L, 900L),
        origin = pos,
        axis = dir,
        right = Vec3(1f, 0f, 0f),
        up = Vec3(0f, 0f, 1f),
        tanHalfFov = 0.577f,
        aspect = 1f,
        near = 0.5f,
        far = 0.5f + range,
        range = range,
        focus = 0f,
        ambiance = 0f,
        projLod = 0f,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        falloff = 0.5f,
        size = range * 1.5f,
        center = pos,
    )

    private fun drawItem(
        localId: Long,
        pos: Vec3,
        radius: Float = 2f,
        reflectionOnly: Boolean = false,
        castShadows: Boolean = true,
    ): GlesDrawItem<String> {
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
            mesh = "mesh_$localId",
            modelMatrix = m,
            textureGlId = 1,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            worldBoundingRadius = radius,
            reflectionOnly = reflectionOnly,
            castShadows = castShadows,
        )
    }

    @Test
    fun `collectCandidates tags off-frustum prims, meshes, and avatars inside shadow volumes without PASS_MAIN`() {
        val scene = SceneStore()
        val inFrustumPrim = solidPrim(1L, Vec3(128f, 115f, 25f))
        // Behind the camera (y = 88, camera at y = 100 looking +Y), inside sun shadow sphere centered at camCenter (y=120, r=48)
        val behindWallPrim = solidPrim(2L, Vec3(128f, 88f, 25f), scale = Vec3(6f, 1f, 6f))
        val behindMesh = solidPrim(3L, Vec3(124f, 88f, 25f), scale = Vec3(3f, 3f, 3f), sculpt = SculptInfo(UUID(0L, 3L), type = 5))
        val behindAvatar = avatar(4L, Vec3(132f, 88f, 25f))
        val behindAtt = attachment(5L, parentId = 4L)
        // Tiny distant prop behind camera: rawRadius = 0.5 * sqrt(3 * 0.1^2) ~= 0.0866m < 0.25m, dist = 32m > 16m
        val tinyDistantProp = solidPrim(6L, Vec3(128f, 70f, 25f), scale = Vec3(0.1f, 0.1f, 0.1f))
        // Far behind camera outside sun shadow volume
        val outsideVolumePrim = solidPrim(7L, Vec3(128f, 20f, 25f), scale = Vec3(4f, 4f, 4f))

        val allObjects = listOf(inFrustumPrim, behindWallPrim, behindMesh, behindAvatar, behindAtt, tinyDistantProp, outsideVolumePrim)
        allObjects.forEach { scene.putForTest(it) }

        val sunVol = SunShadowCullingVolume(
            center = camCenter,
            radiusMeters = 52f,
            tinyObjectRadiusMeters = 0.25f,
            tinyObjectMaxDistanceMeters = 16f,
        )
        val projFrustum = FrustumCuller.fromSpotProjector(spotProjector(pos = Vec3(128f, 95f, 25f), dir = Vec3(0f, -1f, 0f), range = 20f))

        // Verify both indexed (SceneStore) and unindexed (List<SimObject>) overloads behave identically.
        val indexed = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = camEye.x,
            camY = camEye.y,
            camZ = camEye.z,
            drawDistanceMeters = 128f,
            culler = cameraFrustum(),
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            sunShadowVolume = sunVol,
            projectorShadowFrustums = listOf(projFrustum),
        )
        val unindexed = SharedSceneCuller.collectCandidates(
            all = allObjects,
            scene = scene,
            camX = camEye.x,
            camY = camEye.y,
            camZ = camEye.z,
            drawDistanceMeters = 128f,
            culler = cameraFrustum(),
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            sunShadowVolume = sunVol,
            projectorShadowFrustums = listOf(projFrustum),
        )

        for (result in listOf(indexed, unindexed)) {
            val byId = result.candidates.associateBy { it.obj.localId }

            val main = byId[1L]
            assertNotNull("In-frustum prim should be collected", main)
            assertTrue("In-frustum prim must have PASS_MAIN", main!!.isMainPass)

            val wall = byId[2L]
            assertNotNull("Off-frustum wall inside shadow volume must be collected", wall)
            assertFalse("Off-frustum wall must not have PASS_MAIN", wall!!.isMainPass)
            assertFalse("Shadow-only wall must not be marked reflectionOnly", wall.reflectionOnly)
            assertTrue("Wall must have PASS_SUN_SHADOW", (wall.visibilityMask and SceneDrawCandidate.PASS_SUN_SHADOW) != 0)
            assertTrue("Wall must have PASS_PROJECTOR_SHADOW", (wall.visibilityMask and SceneDrawCandidate.PASS_PROJECTOR_SHADOW) != 0)
            assertTrue("Wall must be shadow-only", wall.isShadowOnly)

            val mesh = byId[3L]
            assertNotNull("Off-frustum mesh inside shadow volume must be collected", mesh)
            assertTrue(mesh!!.isShadowOnly)

            val av = byId[4L]
            assertNotNull("Off-frustum avatar inside shadow volume must be collected", av)
            assertTrue(av!!.isShadowOnly)

            val att = byId[5L]
            assertNotNull("Off-frustum avatar attachment inside shadow volume must be collected", att)
            assertTrue(att!!.isShadowOnly)

            assertNull("Tiny distant off-frustum prop must be rejected", byId[6L])
            assertNull("Object outside all shadow volumes must be culled", byId[7L])
        }

        // With null/empty shadow volumes, no shadow-only candidates are emitted.
        val disabled = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = camEye.x,
            camY = camEye.y,
            camZ = camEye.z,
            drawDistanceMeters = 128f,
            culler = cameraFrustum(),
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
        )
        assertEquals(setOf(1L), disabled.candidates.map { it.obj.localId }.toSet())
    }

    @Test
    fun `HZB-occluded object inside shadow volume is retained as shadow-only while occluded outside is dropped`() {
        val scene = SceneStore()
        // Large occluder wall right in front of the camera at y = 110.
        val occluderWall = solidPrim(10L, Vec3(128f, 110f, 25f), scale = Vec3(16f, 1f, 12f))
        // Occluded pillar behind wall at y = 120 (inside sun shadow volume).
        val occludedShadowPillar = solidPrim(11L, Vec3(128f, 120f, 25f), scale = Vec3(2f, 2f, 2f))
        // Occluded far box behind wall at y = 185 (outside sun shadow volume radius 40 around y = 120).
        val occludedOutsideBox = solidPrim(12L, Vec3(128f, 185f, 25f), scale = Vec3(2f, 2f, 2f))

        scene.putForTest(occluderWall)
        scene.putForTest(occludedShadowPillar)
        scene.putForTest(occludedOutsideBox)

        val vp = FloatArray(16)
        assertTrue(OcclusionViewProj.buildFromCamera(cameraPose(), 16f / 9f, near = 0.1f, far = 256f, outMatrix = vp))
        val occlusionConfig = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 1,
        )
        val sunVol = SunShadowCullingVolume(center = camCenter, radiusMeters = 35f)
        val scratch = SharedSceneCuller.Scratch()

        val result = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = camEye.x,
            camY = camEye.y,
            camZ = camEye.z,
            drawDistanceMeters = 128f,
            culler = cameraFrustum(),
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            sunShadowVolume = sunVol,
            scratch = scratch,
            occlusionConfig = occlusionConfig,
        )

        assertTrue("Pillar should be confirmed occluded", 11L in result.occludedLocalIds)
        assertTrue("Far box should be confirmed occluded", 12L in result.occludedLocalIds)

        val byId = result.candidates.associateBy { it.obj.localId }
        assertTrue("Occluder wall remains main pass", byId[10L]?.isMainPass == true)
        val retainedPillar = byId[11L]
        assertNotNull("Occluded pillar inside sun shadow volume must be retained", retainedPillar)
        assertFalse("Occluded pillar must not have PASS_MAIN", retainedPillar!!.isMainPass)
        assertTrue("Occluded pillar must be shadow-only", retainedPillar.isShadowOnly)
        assertTrue((retainedPillar.visibilityMask and SceneDrawCandidate.PASS_SUN_SHADOW) != 0)
        assertNull("Occluded box outside shadow volume must be dropped", byId[12L])

        // Verify GLES draw-list routing excludes occluded shadow pillar from main pass and includes it in sun shadow pass.
        val cullingState = GlesPlanarReflectionCullingState()
        cullingState.recordReflectionOnlyCandidates(result.candidates)
        val opaque = listOf(
            drawItem(10L, occluderWall.position, radius = 8f),
            drawItem(11L, occludedShadowPillar.position, radius = 2f),
        )
        val mainOut = ArrayList<GlesDrawItem<String>>()
        val mainFiltered = filterDrawItemsForMainPass(opaque, cullingState.nonMainLocalIds, mainOut)
        assertEquals(listOf(10L), mainFiltered.map { it.localId })

        val sunShadowOut = ArrayList<GlesDrawItem<String>>()
        val sunShadowFiltered = filterOpaqueDrawItemsForShadowPass(
            opaqueItems = opaque,
            nonMainLocalIds = cullingState.nonMainLocalIds,
            shadowOnlyLocalIds = cullingState.sunShadowOnlyLocalIds,
            out = sunShadowOut,
        )
        assertEquals(listOf(10L, 11L), sunShadowFiltered.map { it.localId })
    }

    @Test
    fun `selectDrawBudgetCandidates caps shadow-only objects independently without reducing primary or reflection budgets`() {
        val candidates = ArrayList<SceneDrawCandidate>()
        for (i in 1..20) {
            candidates += SceneDrawCandidate(
                obj = solidPrim(i.toLong(), Vec3(128f, 110f + i, 25f)),
                pos = Vec3(128f, 110f + i, 25f),
                rot = Quat.IDENTITY,
                distSq = i.toFloat(),
                priorityTier = 2,
                visibilityMask = SceneDrawCandidate.PASS_MAIN,
            )
        }
        for (i in 1..15) {
            candidates += SceneDrawCandidate(
                obj = solidPrim(100L + i, Vec3(128f, 95f, 25f)),
                pos = Vec3(128f, 95f, 25f),
                rot = Quat.IDENTITY,
                distSq = i.toFloat(),
                priorityTier = 2,
                reflectionOnly = true,
                visibilityMask = SceneDrawCandidate.PASS_WATER_REFLECTION,
            )
        }
        for (i in 1..30) {
            candidates += SceneDrawCandidate(
                obj = solidPrim(200L + i, Vec3(128f, 90f, 25f)),
                pos = Vec3(128f, 90f, 25f),
                rot = Quat.IDENTITY,
                distSq = i.toFloat(),
                priorityTier = 2,
                reflectionOnly = false,
                visibilityMask = SceneDrawCandidate.PASS_SUN_SHADOW,
            )
        }

        val selected = SharedSceneCuller.selectDrawBudgetCandidates(
            candidates = candidates,
            maxDrawnObjects = 12,
            minWorldGeometryShare = 0f,
            maxSecondaryReflectionObjects = 8,
            maxShadowOnlyObjects = 6,
        )

        assertEquals("Primary main-pass budget must stay full", 12, selected.count { it.isMainPass })
        assertEquals("Secondary reflection budget must stay full", 8, selected.count { it.reflectionOnly })
        assertEquals("Shadow-only candidates must be capped independently", 6, selected.count { it.isShadowOnly })
        assertEquals(26, selected.size)
    }

    @Test
    fun `GLES draw-list filters isolate shadow-only items from main and reflection passes while supplying shadow collectors`() {
        val mainCand = SceneDrawCandidate(
            obj = solidPrim(1L, Vec3(128f, 115f, 25f)),
            pos = Vec3(128f, 115f, 25f),
            rot = Quat.IDENTITY,
            distSq = 25f,
            priorityTier = 2,
            visibilityMask = SceneDrawCandidate.PASS_MAIN,
        )
        val reflOnlyCand = SceneDrawCandidate(
            obj = solidPrim(2L, Vec3(128f, 90f, 25f)),
            pos = Vec3(128f, 90f, 25f),
            rot = Quat.IDENTITY,
            distSq = 100f,
            priorityTier = 2,
            reflectionOnly = true,
            visibilityMask = SceneDrawCandidate.PASS_WATER_REFLECTION,
        )
        val sunShadowOnlyCand = SceneDrawCandidate(
            obj = solidPrim(3L, Vec3(128f, 88f, 25f)),
            pos = Vec3(128f, 88f, 25f),
            rot = Quat.IDENTITY,
            distSq = 144f,
            priorityTier = 2,
            reflectionOnly = false,
            visibilityMask = SceneDrawCandidate.PASS_SUN_SHADOW,
        )
        val projShadowOnlyCand = SceneDrawCandidate(
            obj = solidPrim(4L, Vec3(128f, 86f, 25f)),
            pos = Vec3(128f, 86f, 25f),
            rot = Quat.IDENTITY,
            distSq = 196f,
            priorityTier = 2,
            reflectionOnly = false,
            visibilityMask = SceneDrawCandidate.PASS_PROJECTOR_SHADOW,
        )

        val cullingState = GlesPlanarReflectionCullingState()
        cullingState.recordReflectionOnlyCandidates(listOf(mainCand, reflOnlyCand, sunShadowOnlyCand, projShadowOnlyCand))

        assertTrue(cullingState.isShadowOnly(3L))
        assertTrue(cullingState.isShadowOnly(4L))
        assertFalse(cullingState.isShadowOnly(1L))
        assertFalse(cullingState.isShadowOnly(2L))

        val opaque = listOf(
            drawItem(1L, mainCand.pos),
            drawItem(2L, reflOnlyCand.pos, reflectionOnly = true),
            drawItem(3L, sunShadowOnlyCand.pos),
            drawItem(4L, projShadowOnlyCand.pos),
        )

        val mainFiltered = filterDrawItemsForMainPass(opaque, cullingState.nonMainLocalIds, ArrayList())
        assertEquals(listOf(1L), mainFiltered.map { it.localId })

        val waterReflFiltered = filterOpaqueDrawItemsForReflectionPass(
            opaqueItems = opaque,
            reflectionCuller = null,
            reflectionOnlyLocalIds = cullingState.waterReflectionOnlyLocalIds,
            out = ArrayList(),
            allReflectionOnlyLocalIds = cullingState.nonMainLocalIds,
        )
        assertEquals(listOf(1L, 2L), waterReflFiltered.map { it.localId })

        val sunShadowFiltered = filterOpaqueDrawItemsForShadowPass(
            opaqueItems = opaque,
            nonMainLocalIds = cullingState.nonMainLocalIds,
            shadowOnlyLocalIds = cullingState.sunShadowOnlyLocalIds,
            out = ArrayList(),
        )
        assertEquals(listOf(1L, 3L), sunShadowFiltered.map { it.localId })

        val lightView = FloatArray(16)
        buildGlesSunShadowLightView(
            focusX = camCenter.x,
            focusY = camCenter.y,
            focusZ = camCenter.z,
            dirX = 0f,
            dirY = 0f,
            dirZ = 1f,
            shadowSize = 1024,
            outLightView = lightView,
            halfExtent = 60f,
        )
        val sunCasters = ArrayList<GlesDrawItem<String>>()
        val policy = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 0)
        val sunCount = collectGlesSunShadowCasters(sunShadowFiltered, lightView, policy.copy(halfExtent = 60f), sunCasters)
        assertEquals(2, sunCount)
        assertEquals(setOf(1L, 3L), sunCasters.map { it.localId }.toSet())

        val projShadowFiltered = filterOpaqueDrawItemsForShadowPass(
            opaqueItems = opaque,
            nonMainLocalIds = cullingState.nonMainLocalIds,
            shadowOnlyLocalIds = cullingState.projectorShadowOnlyLocalIds,
            out = ArrayList(),
        )
        assertEquals(listOf(1L, 4L), projShadowFiltered.map { it.localId })

        val proj = spotProjector(pos = Vec3(128f, 95f, 25f), dir = Vec3(0f, -1f, 0f), range = 24f)
        val projCasters = ArrayList<GlesDrawItem<String>>()
        val projCount = collectGlesProjectorShadowCasters(projShadowFiltered, FrustumCuller.fromSpotProjector(proj), projCasters)
        assertEquals(1, projCount)
        assertEquals(listOf(4L), projCasters.map { it.localId })
    }

    @Test
    fun `updateShadowVolumes disables shadow queries when shadows are gated off`() {
        val state = GlesPlanarReflectionCullingState()
        val proj = GlesActiveProjector(
            projector = spotProjector(),
            textureGlId = 1,
            flipY = false,
        )

        // Enabled on ES3 with sun above horizon
        state.updateShadowVolumes(
            isEs3 = true,
            shadowDetail = 2,
            batterySaverEnabled = false,
            sunCascadeReduction = 0,
            allowSpotShadows = true,
            gpuOverloaded = false,
            thermalThrottling = false,
            deviceTier = DeviceTier.STANDARD,
            focusPos = camCenter,
            drawDistanceMeters = 128f,
            lightDir = floatArrayOf(0.2f, 0.3f, 0.9f),
            activeProjectors = listOf(proj),
        )
        assertNotNull(state.sunShadowCullingVolume)
        assertEquals(1, state.projectorShadowFrustums.size)

        // Disabled on battery saver
        state.updateShadowVolumes(
            isEs3 = true,
            shadowDetail = 2,
            batterySaverEnabled = true,
            sunCascadeReduction = 0,
            allowSpotShadows = true,
            gpuOverloaded = false,
            thermalThrottling = false,
            deviceTier = DeviceTier.STANDARD,
            focusPos = camCenter,
            drawDistanceMeters = 128f,
            lightDir = floatArrayOf(0.2f, 0.3f, 0.9f),
            activeProjectors = listOf(proj),
        )
        assertNull(state.sunShadowCullingVolume)
        assertTrue(state.projectorShadowFrustums.isEmpty())

        // Disabled on ES2
        state.updateShadowVolumes(
            isEs3 = false,
            shadowDetail = 2,
            batterySaverEnabled = false,
            sunCascadeReduction = 0,
            allowSpotShadows = true,
            gpuOverloaded = false,
            thermalThrottling = false,
            deviceTier = DeviceTier.STANDARD,
            focusPos = camCenter,
            drawDistanceMeters = 128f,
            lightDir = floatArrayOf(0.2f, 0.3f, 0.9f),
            activeProjectors = listOf(proj),
        )
        assertNull(state.sunShadowCullingVolume)
        assertTrue(state.projectorShadowFrustums.isEmpty())
    }

    @Test
    fun `updateShadowVolumes sizes sun culling volume from far cascade on two-cascade tiers`() {
        val state = GlesPlanarReflectionCullingState()
        val sunDir = floatArrayOf(0.2f, 0.3f, 0.9f)
        val expectedFarRadius = GLES_SUN_SHADOW_FAR_HALF_EXTENT * SunShadowCullingVolume.HALF_EXTENT_RADIUS_MULTIPLIER

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (reduction in listOf(0, 1)) {
                val policy = resolveGlesSunShadowCasterPolicy(
                    deviceTier = tier,
                    sunCascadeReduction = reduction,
                )
                assertEquals(
                    GLES_SUN_SHADOW_FAR_HALF_EXTENT,
                    resolveGlesSunShadowCullingHalfExtent(
                        deviceTier = tier,
                        sunCascadeReduction = reduction,
                    ),
                    0f,
                )

                state.updateShadowVolumes(
                    isEs3 = true,
                    shadowDetail = 2,
                    batterySaverEnabled = false,
                    sunCascadeReduction = reduction,
                    allowSpotShadows = true,
                    gpuOverloaded = false,
                    thermalThrottling = false,
                    deviceTier = tier,
                    focusPos = camCenter,
                    drawDistanceMeters = 256f,
                    lightDir = sunDir,
                    activeProjectors = emptyList(),
                )
                val vol = requireNotNull(state.sunShadowCullingVolume)
                assertEquals(expectedFarRadius, vol.radiusMeters, 1e-3f)
                assertEquals(policy.maxCasters, state.sunShadowMaxCasters)
                assertEquals(policy.tinyObjectRadiusMeters, vol.tinyObjectRadiusMeters, 0f)
                assertEquals(policy.tinyObjectMaxDistanceMeters, vol.tinyObjectMaxDistanceMeters, 0f)

                // Outer-ring far-cascade caster (110m from focus, beyond legacy 72m/54m radius) must intersect.
                assertTrue(
                    glesObjectIntersectsSunShadowVolume(
                        posX = camCenter.x + 110f,
                        posY = camCenter.y,
                        posZ = camCenter.z,
                        radius = 2f,
                        sunShadowVolume = vol,
                    ),
                )
                // Object clearly outside the 144m sphere must not intersect.
                assertFalse(
                    glesObjectIntersectsSunShadowVolume(
                        posX = camCenter.x + 160f,
                        posY = camCenter.y,
                        posZ = camCenter.z,
                        radius = 2f,
                        sunShadowVolume = vol,
                    ),
                )
            }
        }

        // Draw distance below 144m clamps the culling sphere radius.
        state.updateShadowVolumes(
            isEs3 = true,
            shadowDetail = 2,
            batterySaverEnabled = false,
            sunCascadeReduction = 0,
            allowSpotShadows = true,
            gpuOverloaded = false,
            thermalThrottling = false,
            deviceTier = DeviceTier.STANDARD,
            focusPos = camCenter,
            drawDistanceMeters = 96f,
            lightDir = sunDir,
            activeProjectors = emptyList(),
        )
        assertEquals(96f, requireNotNull(state.sunShadowCullingVolume).radiusMeters, 1e-3f)

        // sunCascadeReduction >= 2 disables sun shadow culling volume.
        state.updateShadowVolumes(
            isEs3 = true,
            shadowDetail = 2,
            batterySaverEnabled = false,
            sunCascadeReduction = 2,
            allowSpotShadows = true,
            gpuOverloaded = false,
            thermalThrottling = false,
            deviceTier = DeviceTier.STANDARD,
            focusPos = camCenter,
            drawDistanceMeters = 256f,
            lightDir = sunDir,
            activeProjectors = emptyList(),
        )
        assertNull(state.sunShadowCullingVolume)
        assertEquals(0, state.sunShadowMaxCasters)
    }

    @Test
    fun `updateShadowVolumes keeps single-cascade culling radii on constrained devices`() {
        val state = GlesPlanarReflectionCullingState()
        val sunDir = floatArrayOf(0.2f, 0.3f, 0.9f)

        val expectedByReduction = listOf(
            0 to GLES_SUN_SHADOW_CONSTRAINED_HALF_EXTENT,
            1 to GLES_SUN_SHADOW_CONSTRAINED_BALANCED_HALF_EXTENT,
        )
        for ((reduction, expectedHalfExtent) in expectedByReduction) {
            val policy = resolveGlesSunShadowCasterPolicy(
                deviceTier = DeviceTier.CONSTRAINED,
                sunCascadeReduction = reduction,
            )
            assertEquals(
                expectedHalfExtent,
                resolveGlesSunShadowCullingHalfExtent(
                    deviceTier = DeviceTier.CONSTRAINED,
                    sunCascadeReduction = reduction,
                ),
                0f,
            )

            state.updateShadowVolumes(
                isEs3 = true,
                shadowDetail = 2,
                batterySaverEnabled = false,
                sunCascadeReduction = reduction,
                allowSpotShadows = true,
                gpuOverloaded = false,
                thermalThrottling = false,
                deviceTier = DeviceTier.CONSTRAINED,
                focusPos = camCenter,
                drawDistanceMeters = 256f,
                lightDir = sunDir,
                activeProjectors = emptyList(),
            )
            val vol = requireNotNull(state.sunShadowCullingVolume)
            assertEquals(
                expectedHalfExtent * SunShadowCullingVolume.HALF_EXTENT_RADIUS_MULTIPLIER,
                vol.radiusMeters,
                1e-3f,
            )
            assertEquals(policy.maxCasters, state.sunShadowMaxCasters)
            assertEquals(policy.tinyObjectRadiusMeters, vol.tinyObjectRadiusMeters, 0f)
            assertEquals(policy.tinyObjectMaxDistanceMeters, vol.tinyObjectMaxDistanceMeters, 0f)

            // Outer-ring caster at 110m is outside the single-cascade constrained volume.
            assertFalse(
                glesObjectIntersectsSunShadowVolume(
                    posX = camCenter.x + 110f,
                    posY = camCenter.y,
                    posZ = camCenter.z,
                    radius = 2f,
                    sunShadowVolume = vol,
                ),
            )
        }
    }

    @Test
    fun `BackgroundFramePrepWorker invalidates cache when sun shadow volume or projector frustums change`() {
        val scene = SceneStore()
        scene.putForTest(solidPrim(1L, Vec3(128f, 115f, 25f)))
        scene.putForTest(solidPrim(2L, Vec3(128f, 90f, 25f)))
        val worker = BackgroundFramePrepWorker("test-shadow-cache")
        val camForward = BackgroundFramePrepWorker.cameraForwardFromPose(cameraPose())
        val sunVol1 = SunShadowCullingVolume(center = camCenter, radiusMeters = 48f, tinyObjectRadiusMeters = 0.25f)
        val sunVolShifted = SunShadowCullingVolume(center = Vec3(135f, 120f, 25f), radiusMeters = 48f, tinyObjectRadiusMeters = 0.25f)
        val proj1 = listOf(FrustumCuller.fromSpotProjector(spotProjector(pos = Vec3(128f, 95f, 25f))))
        val proj2 = listOf(FrustumCuller.fromSpotProjector(spotProjector(pos = Vec3(145f, 95f, 25f))))

        try {
            worker.schedule(
                scene = scene,
                camPos = camEye,
                drawDistanceMeters = 128f,
                culler = cameraFrustum(),
                filter = RenderDebugFilter(),
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                sunShadowVolume = sunVol1,
                projectorShadowFrustums = proj1,
            )
            val deadline = System.nanoTime() + 3_000_000_000L
            while (System.nanoTime() < deadline && !worker.hasFreshOrInFlight(
                    sceneVersion = scene.structuralVersion,
                    camPos = camEye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    camForward = camForward,
                    sunShadowVolume = sunVol1,
                    projectorShadowFrustums = proj1,
                )
            ) {
                Thread.sleep(10)
            }
            // Wait for background job to finish so consumeIfFresh can inspect it.
            var fresh = worker.consumeIfFresh(
                sceneVersion = scene.structuralVersion,
                camPos = camEye,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                camForward = camForward,
                sunShadowVolume = sunVol1,
                projectorShadowFrustums = proj1,
            )
            while (fresh == null && System.nanoTime() < deadline) {
                Thread.sleep(10)
                fresh = worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camEye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    camForward = camForward,
                    sunShadowVolume = sunVol1,
                    projectorShadowFrustums = proj1,
                )
            }
            assertNotNull("Matching shadow volumes should hit prepared cache", fresh)

            // Disabling sun shadow must invalidate
            assertNull(
                "Disabling sun shadow must invalidate cache",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camEye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    camForward = camForward,
                    sunShadowVolume = null,
                    projectorShadowFrustums = proj1,
                ),
            )
            // Shifting sun shadow center must invalidate
            assertNull(
                "Shifting sun shadow volume center must invalidate cache",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camEye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    camForward = camForward,
                    sunShadowVolume = sunVolShifted,
                    projectorShadowFrustums = proj1,
                ),
            )
            // Changing projector frustums must invalidate
            assertNull(
                "Changing projector shadow frustum must invalidate cache",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camEye,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    camForward = camForward,
                    sunShadowVolume = sunVol1,
                    projectorShadowFrustums = proj2,
                ),
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `shadow motion dirty intersection helpers ignore objects outside active shadow volumes`() {
        val sunVol = SunShadowCullingVolume(center = camCenter, radiusMeters = 30f)
        val projFrustums = listOf(FrustumCuller.fromSpotProjector(spotProjector(pos = Vec3(128f, 95f, 25f), dir = Vec3(0f, -1f, 0f), range = 20f)))

        assertTrue(glesObjectIntersectsSunShadowVolume(128f, 110f, 25f, 2f, sunVol))
        assertFalse(glesObjectIntersectsSunShadowVolume(220f, 220f, 25f, 2f, sunVol))
        assertFalse(glesObjectIntersectsSunShadowVolume(128f, 110f, 25f, 2f, null))

        assertTrue(glesObjectIntersectsAnyProjectorShadow(128f, 85f, 25f, 2f, projFrustums))
        assertFalse(glesObjectIntersectsAnyProjectorShadow(128f, 140f, 25f, 2f, projFrustums))
        assertFalse(glesObjectIntersectsAnyProjectorShadow(128f, 85f, 25f, 2f, emptyList()))
    }

    @Test
    fun `FrustumCuller approximatelyEquals accepts small shifts and rejects large translation or rotation`() {
        val base = cameraFrustum()
        val identical = cameraFrustum()
        val smallShift = FrustumCuller.fromCamera(
            pose = CameraPose(
                eye = Vec3(camEye.x + 0.1f, camEye.y + 0.1f, camEye.z),
                center = Vec3(camCenter.x + 0.1f, camCenter.y + 0.1f, camCenter.z),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            ),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )
        val farShift = FrustumCuller.fromCamera(
            pose = CameraPose(
                eye = Vec3(camEye.x + 8f, camEye.y, camEye.z),
                center = Vec3(camCenter.x + 8f, camCenter.y, camCenter.z),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            ),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )
        val rotated = FrustumCuller.fromCamera(
            pose = CameraPose(
                eye = camEye,
                center = Vec3(camEye.x + 20f, camEye.y, camEye.z),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            ),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )

        assertTrue(base.approximatelyEquals(base))
        assertTrue(base.approximatelyEquals(identical))
        assertTrue(base.approximatelyEquals(smallShift))
        assertFalse(base.approximatelyEquals(farShift))
        assertFalse(base.approximatelyEquals(rotated))
    }
}
