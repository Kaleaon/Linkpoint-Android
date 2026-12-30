package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshOccluderProxyBox
import app.linkpoint.core.scene.MeshOccluderProxyBuilder
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.world.ThermalHeadroomTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SoftwareOcclusionCullingTest {

    private fun solidBox(
        localId: Long,
        pos: Vec3,
        scale: Vec3,
        rot: Quat = Quat.IDENTITY,
        params: PrimParams = PrimParams(),
        textures: TextureEntry? = null,
        materialIds: List<UUID> = emptyList(),
        pcode: Int = PCode.PRIM,
        sculpt: SculptInfo? = null,
        hasFlexible: Boolean = false,
        isAnimesh: Boolean = false,
        light: LightParams? = null,
        text: String? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x4000L, localId),
        pcode = pcode,
        position = pos,
        rotation = rot,
        scale = scale,
        params = params,
        textures = textures,
        materialIds = materialIds,
        sculpt = sculpt,
        hasFlexible = hasFlexible,
        isAnimesh = isAnimesh,
        light = light,
        text = text,
    )

    private fun opaqueTextureEntry(alpha: Float = 1f, textureId: UUID = FaceAppearance.BLANK_ID): TextureEntry {
        val face = FaceAppearance(
            textureId = textureId,
            color = floatArrayOf(1f, 1f, 1f, alpha),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        return TextureEntry(face, emptyMap())
    }

    private fun defaultPose(): CameraPose = CameraPose(
        eye = Vec3(128f, 100f, 25f),
        center = Vec3(128f, 120f, 25f),
        up = Vec3(0f, 0f, 1f),
        fovYDegrees = 60f,
    )

    private fun buildViewProj(pose: CameraPose = defaultPose(), aspect: Float = 16f / 9f): FloatArray {
        val vp = FloatArray(16)
        assertTrue(OcclusionViewProj.buildFromCamera(pose, aspect, near = 0.1f, far = 256f, outMatrix = vp))
        return vp
    }

    @Test
    fun conservativeRasterizerBuildsValidHiZPyramidAndRespectsThinSlivers() {
        val w = KotlinSoftwareOcclusionRasterizer.DEFAULT_WIDTH
        val h = KotlinSoftwareOcclusionRasterizer.DEFAULT_HEIGHT
        val count = KotlinSoftwareOcclusionRasterizer.hizPyramidFloatCount(w, h)
        assertEquals(43691, count)
        assertEquals(0, KotlinSoftwareOcclusionRasterizer.hizPyramidFloatCount(65536, 1))
        assertEquals(0, KotlinSoftwareOcclusionRasterizer.hizPyramidFloatCount(1 shl 30, 1 shl 30))

        val vp = buildViewProj()
        val hiz = FloatArray(count)

        // 1. Solid wall at y = 112 (12m in front of camera at y = 100).
        val wallBox = FloatArray(12)
        OcclusionViewProj.packAabb(128f, 112f, 25f, 8f, 0.5f, 5f, wallBox, 0)
        val rasterized = KotlinSoftwareOcclusionRasterizer.rasterizeAndBuildHiZ(w, h, vp, wallBox, 1, hiz)
        assertEquals(1, rasterized)

        val centerDepth = hiz[(h / 2) * w + (w / 2)]
        assertTrue("Center pixel should be covered by wall (depth=$centerDepth)", centerDepth in 0.01f..0.995f)

        // Verify mip 1 == 2x2 max of mip 0 across the entire buffer.
        val mip1Off = w * h
        for (y in 0 until h / 2) {
            for (x in 0 until w / 2) {
                val m00 = hiz[(y * 2) * w + (x * 2)]
                val m10 = hiz[(y * 2) * w + (x * 2 + 1)]
                val m01 = hiz[(y * 2 + 1) * w + (x * 2)]
                val m11 = hiz[(y * 2 + 1) * w + (x * 2 + 1)]
                val expected = maxOf(maxOf(m00, m10), maxOf(m01, m11))
                assertEquals(expected, hiz[mip1Off + y * (w / 2) + x], 1e-6f)
            }
        }

        // 2. Sub-pixel thin sliver should write zero depth under inner-conservative rasterization.
        val thinPole = FloatArray(12)
        OcclusionViewProj.packAabb(128f, 120f, 25f, 0.01f, 0.01f, 4f, thinPole, 0)
        val _ = KotlinSoftwareOcclusionRasterizer.rasterizeAndBuildHiZ(w, h, vp, thinPole, 1, hiz)
        for (i in 0 until w * h) {
            assertEquals("Sub-pixel sliver must not write depth", 1.0f, hiz[i], 0f)
        }
    }

    @Test
    fun occluderEligibilityFiltersGeometryAndOpacityConservatively() {
        val baseWall = solidBox(1L, Vec3(128f, 112f, 25f), Vec3(8f, 0.5f, 5f))
        assertTrue("Default solid box must be eligible", SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall))

        // Opaque TextureEntry + OPAQUE PBR
        val matId = UUID(0x9999L, 1L)
        val opaquePbrWall = baseWall.copy(textures = opaqueTextureEntry(1f), materialIds = listOf(matId))
        assertTrue(
            SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(
                opaquePbrWall,
                pbrAlphaModeForFace = { _, _ -> AlphaMode.OPAQUE },
            ),
        )

        // Rejected geometry variants
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(params = PrimParams(profileHollow = 0.2f))))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(params = PrimParams(pathBegin = 0.1f))))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(params = PrimParams(profileEnd = 0.8f))))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(params = PrimParams(twist = 0.25f))))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(params = PrimParams(taperX = 0.2f))))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(params = PrimParams(shearX = 0.1f))))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(params = PrimParams(profileCurve = 0))))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(params = PrimParams(pathCurve = 0x20))))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(sculpt = SculptInfo(UUID(1L, 1L), type = 1))))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(sculpt = SculptInfo(UUID(1L, 2L), type = 5))))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(hasFlexible = true)))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(pcode = PCode.TREE)))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(pcode = PCode.GRASS)))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(isAnimesh = true)))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(text = WaterPrim.MARKER.toString())))

        // Rejected opacity variants
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(baseWall.copy(textures = opaqueTextureEntry(0.5f))))
        assertFalse(
            SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(
                opaquePbrWall,
                pbrAlphaModeForFace = { _, _ -> AlphaMode.MASK },
            ),
        )
        assertFalse(
            SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(
                opaquePbrWall,
                pbrAlphaModeForFace = { _, _ -> AlphaMode.BLEND },
            ),
        )
        assertFalse(
            "Unresolved PBR material must be rejected conservatively",
            SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(
                opaquePbrWall,
                pbrAlphaModeForFace = { _, _ -> null },
            ),
        )
        val alphaTexId = UUID(0x7777L, 1L)
        val unresolvedLegacyWall = baseWall.copy(textures = opaqueTextureEntry(1f, alphaTexId))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(unresolvedLegacyWall))
        assertFalse(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(unresolvedLegacyWall, textureHasAlpha = { null }))
        assertTrue(SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(unresolvedLegacyWall, textureHasAlpha = { false }))
        assertFalse(
            SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(
                baseWall.copy(textures = opaqueTextureEntry(1f, alphaTexId)),
                textureHasAlpha = { id -> id == alphaTexId },
            ),
        )
    }

    @Test
    fun indoorSceneOccludesHiddenPrimsAndAvatarsWithTwoFrameHysteresisAndImmediateUnhide() {
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)

        // Solid opaque wall 12m in front of camera (y = 112).
        val wall = solidBox(100L, Vec3(128f, 112f, 25f), Vec3(16f, 0.5f, 10f))
        // Hidden prim behind wall (y = 125).
        val hiddenPrim = solidBox(101L, Vec3(128f, 125f, 25f), Vec3(1.5f, 1.5f, 1.5f))
        // Visible prim in front of wall (y = 109, beyond 8m near guard).
        val visibleFrontPrim = solidBox(102L, Vec3(128f, 109f, 25f), Vec3(1f, 1f, 1f))
        // Hidden avatar behind wall (y = 126) + attachment.
        val hiddenAvatar = SimObject(
            localId = 200L,
            fullId = UUID(0x5000L, 200L),
            pcode = PCode.AVATAR,
            position = Vec3(128f, 126f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val hiddenAttachment = SimObject(
            localId = 201L,
            fullId = UUID(0x5000L, 201L),
            parentId = 200L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.2f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.4f, 0.4f, 0.4f),
            attachmentPoint = 1,
        )

        scene.putForTest(wall)
        scene.putForTest(hiddenPrim)
        scene.putForTest(visibleFrontPrim)
        scene.putForTest(hiddenAvatar)
        scene.putForTest(hiddenAttachment)

        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 2,
        )

        // Frame 1: raw occluded, but 2-frame hysteresis keeps them visible (pendingOcclusionCount > 0).
        val frame1 = SharedSceneCuller.collectCandidates(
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
            scratch = scratch,
            occlusionConfig = config,
        )
        assertEquals(0, frame1.occludedCount)
        assertTrue(
            "Expected pendingOcclusionCount >= 3, got ${frame1.pendingOcclusionCount}",
            frame1.pendingOcclusionCount >= 3,
        )
        val frame1Ids = frame1.candidates.map { it.obj.localId }.toSet()
        assertTrue(101L in frame1Ids)
        assertTrue(200L in frame1Ids)

        // Frame 2: 2 consecutive occluded frames -> confirmed occluded and excluded from candidates.
        val frame2 = SharedSceneCuller.collectCandidates(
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
            scratch = scratch,
            occlusionConfig = config,
        )
        val frame2Ids = frame2.candidates.map { it.obj.localId }.toSet()
        assertTrue("Wall must remain visible", 100L in frame2Ids)
        assertTrue("Front prim must remain visible", 102L in frame2Ids)
        assertFalse("Prim behind opaque wall must be occluded", 101L in frame2Ids)
        assertFalse("Avatar behind opaque wall must be occluded", 200L in frame2Ids)
        assertFalse("Attachment behind opaque wall must be occluded", 201L in frame2Ids)
        assertTrue(101L in frame2.occludedLocalIds)
        assertTrue(200L in frame2.occludedLocalIds)
        assertTrue(201L in frame2.occludedLocalIds)
        assertEquals(3, frame2.occludedCount)

        // Frame 3: Replace solid wall with glass wall (alpha = 0.4) -> immediate unhide on first visible frame!
        scene.putForTest(wall.copy(textures = opaqueTextureEntry(alpha = 0.4f)))
        val frame3 = SharedSceneCuller.collectCandidates(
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
            scratch = scratch,
            occlusionConfig = config,
        )
        val frame3Ids = frame3.candidates.map { it.obj.localId }.toSet()
        assertEquals(0, frame3.occludedCount)
        assertTrue("Hidden prim must unhide immediately behind glass", 101L in frame3Ids)
        assertTrue("Hidden avatar must unhide immediately behind glass", 200L in frame3Ids)
        assertTrue("Hidden attachment must unhide immediately behind glass", 201L in frame3Ids)
    }

    @Test
    fun exemptionsProtectSelfNearGuardSelectedFunctionalAndReflectionPassCandidates() {
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)

        // Solid wall at y = 112 (12m ahead) — also add a closer wall at y = 104 (4m ahead) for near-guard test.
        val wall = solidBox(100L, Vec3(128f, 112f, 25f), Vec3(16f, 0.5f, 10f))
        val closeWall = solidBox(109L, Vec3(128f, 104f, 25f), Vec3(8f, 0.2f, 6f))
        // Self avatar + self attachment behind wall
        val selfAv = SimObject(
            localId = 1L,
            fullId = UUID(0x1000L, 1L),
            pcode = PCode.AVATAR,
            position = Vec3(128f, 125f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val selfAtt = SimObject(
            localId = 2L,
            fullId = UUID(0x1000L, 2L),
            parentId = 1L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.2f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.3f, 0.3f, 0.3f),
            attachmentPoint = 1,
        )
        val nestedSelfAtt = selfAtt.copy(
            localId = 3L,
            fullId = UUID(0x1000L, 3L),
            parentId = selfAtt.localId,
            attachmentPoint = 0,
        )
        // Near-guard object (y = 106 -> 6m from camera <= 8m NEAR_GUARD_DIST_SQ) behind closeWall
        val nearPrim = solidBox(103L, Vec3(128f, 106f, 25f), Vec3(0.5f, 0.5f, 0.5f))
        // Selected / exempt prim behind wall
        val selectedPrim = solidBox(104L, Vec3(128f, 125f, 25f), Vec3(1f, 1f, 1f))
        // Functional prim (point light) behind wall
        val lightPrim = solidBox(
            105L,
            Vec3(128f, 125f, 25f),
            Vec3(1f, 1f, 1f),
            light = LightParams(
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                intensity = 1f,
                radius = 10f,
                falloff = 0.5f,
                cutoff = 0f,
            ),
        )
        // Secondary reflection-only prim behind camera (y = 80), retained via localProbeVolume
        val rearReflectionPrim = solidBox(106L, Vec3(128f, 80f, 25f), Vec3(2f, 2f, 2f))

        listOf(wall, closeWall, selfAv, selfAtt, nestedSelfAtt, nearPrim, selectedPrim, lightPrim, rearReflectionPrim)
            .forEach { scene.putForTest(it) }

        val probeVolume = LocalProbeCullingVolume(
            probeLocalId = 999L,
            center = Vec3(128f, 90f, 25f),
            radiusMeters = 32f,
        )
        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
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
            selfLocalId = 1L,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            exemptLocalIds = setOf(104L),
            localProbeVolume = probeVolume,
            scratch = scratch,
            occlusionConfig = config,
        )
        val ids = result.candidates.map { it.obj.localId }.toSet()
        assertTrue("Self avatar must be exempt", 1L in ids)
        assertTrue("Self attachment must be exempt", 2L in ids)
        assertTrue("Nested self attachment must be exempt", 3L in ids)
        assertTrue("Near-guard prim must be exempt", 103L in ids)
        assertTrue("Selected/exempt prim must be exempt", 104L in ids)
        assertTrue("Functional light prim must be exempt", 105L in ids)
        assertTrue("Reflection-pass prim must be exempt", 106L in ids)
    }

    @Test
    fun constrainedTierAndDebugToggleDisableSoftwareOcclusion() {
        val defaultFilter = RenderDebugFilter()
        assertFalse(SoftwareOcclusionPolicy.isEnabled(DeviceTier.CONSTRAINED, defaultFilter))
        assertTrue(SoftwareOcclusionPolicy.isEnabled(DeviceTier.STANDARD, defaultFilter))
        assertTrue(SoftwareOcclusionPolicy.isEnabled(DeviceTier.HIGH_END, defaultFilter))

        val disabledFilter = RenderDebugFilter(enableOcclusionCulling = false)
        assertTrue(disabledFilter.hasActiveOverrides)
        assertFalse(SoftwareOcclusionPolicy.isEnabled(DeviceTier.HIGH_END, disabledFilter))

        // Verify SharedSceneCuller respects RenderDebugFilter.enableOcclusionCulling == false.
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        scene.putForTest(solidBox(100L, Vec3(128f, 112f, 25f), Vec3(16f, 0.5f, 10f)))
        scene.putForTest(solidBox(101L, Vec3(128f, 125f, 25f), Vec3(1.5f, 1.5f, 1.5f)))

        val res = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = pose.eye.x,
            camY = pose.eye.y,
            camZ = pose.eye.z,
            drawDistanceMeters = 128f,
            culler = culler,
            filter = disabledFilter,
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            occlusionConfig = OcclusionCullingConfig(
                enabled = true,
                viewProj = vp,
                backend = KotlinSoftwareOcclusionRasterizer,
                hysteresisFrames = 1,
            ),
        )
        assertEquals(0, res.occludedCount)
        assertTrue(res.candidates.any { it.obj.localId == 101L })
    }

    @Test
    fun scratchReusesOcclusionBuffersAcrossFramesWithoutReallocation() {
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        scene.putForTest(solidBox(100L, Vec3(128f, 112f, 25f), Vec3(16f, 0.5f, 10f)))
        scene.putForTest(solidBox(101L, Vec3(128f, 125f, 25f), Vec3(1.5f, 1.5f, 1.5f)))

        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 2,
        )

        val _ = SharedSceneCuller.collectCandidates(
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
            scratch = scratch,
            occlusionConfig = config,
        )
        val hizRef = scratch.hizPyramid
        val occBoxRef = scratch.occluderBoxes
        val testBoxRef = scratch.testBoxes
        val testResRef = scratch.testResults

        val _ = SharedSceneCuller.collectCandidates(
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
            scratch = scratch,
            occlusionConfig = config,
        )
        assertSame(hizRef, scratch.hizPyramid)
        assertSame(occBoxRef, scratch.occluderBoxes)
        assertSame(testBoxRef, scratch.testBoxes)
        assertSame(testResRef, scratch.testResults)
    }

    @Test
    fun linearAndIndexedCollectCandidatesAgreeOnOcclusionResults() {
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val wall = solidBox(100L, Vec3(128f, 112f, 25f), Vec3(16f, 0.5f, 10f))
        val hidden = solidBox(101L, Vec3(128f, 125f, 25f), Vec3(1.5f, 1.5f, 1.5f))
        val visible = solidBox(102L, Vec3(128f, 109f, 25f), Vec3(1f, 1f, 1f))
        val all = listOf(wall, hidden, visible)
        all.forEach { scene.putForTest(it) }

        val config = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 1,
        )
        val indexed = SharedSceneCuller.collectCandidates(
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
            occlusionConfig = config,
        )
        val linear = SharedSceneCuller.collectCandidates(
            all = all,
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
            occlusionConfig = config,
        )
        assertEquals(indexed.occludedLocalIds, linear.occludedLocalIds)
        assertEquals(indexed.candidates.map { it.obj.localId }, linear.candidates.map { it.obj.localId })
        assertTrue(101L in indexed.occludedLocalIds)
    }

    @Test
    fun backgroundFramePrepWorkerExecutesOcclusionAndConvergesAcrossTwoFrames() {
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        scene.putForTest(solidBox(100L, Vec3(128f, 112f, 25f), Vec3(16f, 0.5f, 10f)))
        scene.putForTest(solidBox(101L, Vec3(128f, 125f, 25f), Vec3(1.5f, 1.5f, 1.5f)))

        val worker = BackgroundFramePrepWorker(threadName = "test-occlusion-prep")
        try {
            val config = OcclusionCullingConfig(
                enabled = true,
                viewProj = vp,
                backend = KotlinSoftwareOcclusionRasterizer,
                hysteresisFrames = 2,
            )
            val fwd = (pose.center - pose.eye).normalized()

            fun runBackgroundPass(): SceneCullingResult {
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
                    occlusionConfig = config,
                )
                assertTrue("Timed out waiting for BackgroundFramePrepWorker", worker.awaitIdleForTest(2_000L))
                return checkNotNull(
                    worker.consumeIfFresh(
                        sceneVersion = scene.structuralVersion,
                        camPos = pose.eye,
                        drawDistanceMeters = 128f,
                        isMouselook = false,
                        filter = RenderDebugFilter(),
                        selfLocalId = null,
                        camForward = fwd,
                        occlusionEnabled = true,
                    ),
                ) { "BackgroundFramePrepWorker completed without a fresh scene snapshot" }
            }

            val pass1 = runBackgroundPass()
            assertEquals(0, pass1.occludedCount)
            assertEquals(1, pass1.pendingOcclusionCount)

            val pass2 = runBackgroundPass()
            assertEquals(1, pass2.occludedCount)
            assertTrue(101L in pass2.occludedLocalIds)
            assertFalse(pass2.candidates.any { it.obj.localId == 101L })
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun legacyTexturedBoxPrimOccludesOnlyWhenTextureHasAlphaIsFalse() {
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val wallTexId = UUID(0x7100L, 1L)

        val wall = solidBox(
            localId = 300L,
            pos = Vec3(128f, 112f, 25f),
            scale = Vec3(16f, 0.5f, 10f),
            textures = opaqueTextureEntry(alpha = 1f, textureId = wallTexId),
        )
        val hidden = solidBox(301L, Vec3(128f, 125f, 25f), Vec3(1.5f, 1.5f, 1.5f))
        scene.putForTest(wall)
        scene.putForTest(hidden)

        fun runTwoFrames(textureHasAlpha: ((UUID) -> Boolean?)?): SceneCullingResult {
            val scratch = SharedSceneCuller.Scratch()
            val config = OcclusionCullingConfig(
                enabled = true,
                viewProj = vp,
                textureHasAlpha = textureHasAlpha,
                backend = KotlinSoftwareOcclusionRasterizer,
                hysteresisFrames = 2,
            )
            lateinit var res: SceneCullingResult
            repeat(2) {
                res = SharedSceneCuller.collectCandidates(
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
                    scratch = scratch,
                    occlusionConfig = config,
                )
            }
            return res
        }

        // hasAlpha == false -> legacy textured wall IS selected and culls candidate behind it.
        val opaqueResult = runTwoFrames { id -> if (id == wallTexId) false else null }
        assertEquals(1, opaqueResult.occludedCount)
        assertTrue(301L in opaqueResult.occludedLocalIds)

        // hasAlpha == true -> alpha-cutout wall is rejected and candidate stays visible.
        val alphaResult = runTwoFrames { id -> if (id == wallTexId) true else null }
        assertEquals(0, alphaResult.occludedCount)
        assertTrue(alphaResult.candidates.any { it.obj.localId == 301L })

        // hasAlpha == null (unresolved) -> fail-closed, candidate stays visible.
        val unresolvedResult = runTwoFrames { null }
        assertEquals(0, unresolvedResult.occludedCount)
        assertTrue(unresolvedResult.candidates.any { it.obj.localId == 301L })
    }

    @Test
    fun solidOpaqueMeshWithProxyBoxOccludesWhileRiggedHollowSculptAndAlphaMeshesAreExcluded() {
        val solidMeshAsset = UUID(0x8100L, 1L)
        val riggedOrHollowAsset = UUID(0x8100L, 2L)
        val sculptAsset = UUID(0x8100L, 3L)
        val opaqueTex = UUID(0x8200L, 1L)
        val alphaTex = UUID(0x8200L, 2L)
        val proxyBox = MeshOccluderProxyBox(-0.49f, -0.49f, -0.49f, 0.49f, 0.49f, 0.49f, faceCount = 1)
        val proxyResolver: (UUID) -> MeshOccluderProxyBox? = { id -> if (id == solidMeshAsset) proxyBox else null }
        val alphaResolver: (UUID) -> Boolean? = { id ->
            when (id) {
                opaqueTex -> false
                alphaTex -> true
                else -> null
            }
        }

        val meshWall = solidBox(
            localId = 400L,
            pos = Vec3(128f, 112f, 25f),
            scale = Vec3(16f, 1f, 10f),
            sculpt = SculptInfo(solidMeshAsset, type = 5), // SculptKind.MESH
            textures = opaqueTextureEntry(1f, opaqueTex),
        )
        assertNotNull(
            "Solid opaque mesh with proxy box must be eligible",
            SoftwareOcclusionPolicy.resolveEligibleOpaqueMeshOccluderProxyBox(
                o = meshWall,
                textureHasAlpha = alphaResolver,
                meshOccluderProxyBox = proxyResolver,
            ),
        )
        assertNull(
            "Mesh with alpha texture must be rejected",
            SoftwareOcclusionPolicy.resolveEligibleOpaqueMeshOccluderProxyBox(
                o = meshWall.copy(textures = opaqueTextureEntry(1f, alphaTex)),
                textureHasAlpha = alphaResolver,
                meshOccluderProxyBox = proxyResolver,
            ),
        )
        assertNull(
            "Rigged or hollow mesh (null proxy) must be rejected",
            SoftwareOcclusionPolicy.resolveEligibleOpaqueMeshOccluderProxyBox(
                o = meshWall.copy(sculpt = SculptInfo(riggedOrHollowAsset, type = 5)),
                textureHasAlpha = alphaResolver,
                meshOccluderProxyBox = proxyResolver,
            ),
        )
        assertNull(
            "Animesh must be rejected",
            SoftwareOcclusionPolicy.resolveEligibleOpaqueMeshOccluderProxyBox(
                o = meshWall.copy(isAnimesh = true),
                textureHasAlpha = alphaResolver,
                meshOccluderProxyBox = proxyResolver,
            ),
        )
        assertNull(
            "Sculpted prim (non-mesh sculpt type) must be rejected",
            SoftwareOcclusionPolicy.resolveEligibleOpaqueMeshOccluderProxyBox(
                o = meshWall.copy(sculpt = SculptInfo(sculptAsset, type = 1)),
                textureHasAlpha = alphaResolver,
                meshOccluderProxyBox = { proxyBox },
            ),
        )

        // End-to-end culling: solid mesh wall culls hidden prim behind it.
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val hidden = solidBox(401L, Vec3(128f, 126f, 25f), Vec3(1.5f, 1.5f, 1.5f))
        scene.putForTest(meshWall)
        scene.putForTest(hidden)

        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            textureHasAlpha = alphaResolver,
            meshOccluderProxyBox = proxyResolver,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 2,
        )
        lateinit var res: SceneCullingResult
        repeat(2) {
            res = SharedSceneCuller.collectCandidates(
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
                scratch = scratch,
                occlusionConfig = config,
            )
        }
        assertEquals(1, res.occludedCount)
        assertTrue(401L in res.occludedLocalIds)
    }

    @Test
    fun hillyTerrainHeightmapOccludesHiddenCandidateBehindHillWithZeroObjectOccluders() {
        val heights = FloatArray(Heightmap.SIZE * Heightmap.SIZE) { 20f }
        // Build a tall east-west ridge spanning y in [116..140], x in [96..160] peaking at z = 45m.
        for (y in 116..140) {
            for (x in 96..160) {
                heights[y * Heightmap.SIZE + x] = 45f
            }
        }
        val allLoaded = BooleanArray(Heightmap.PATCHES_PER_EDGE * Heightmap.PATCHES_PER_EDGE) { true }
        val hillySnapshot = HeightmapSnapshot(version = 7, heights = heights, have = allLoaded)

        val pose = CameraPose(
            eye = Vec3(128f, 80f, 25f),
            center = Vec3(128f, 140f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)

        val scene = SceneStore()
        // Use non-occluder candidates (hollow boxes) so object selectedOccluders == 0!
        val hiddenBehindHill = solidBox(
            localId = 501L,
            pos = Vec3(128f, 165f, 23f),
            scale = Vec3(2f, 2f, 2f),
            params = PrimParams(profileHollow = 0.5f),
        )
        val restingOnCrest = solidBox(
            localId = 502L,
            pos = Vec3(128f, 128f, 46.5f),
            scale = Vec3(2f, 2f, 2f),
            params = PrimParams(profileHollow = 0.5f),
        )
        scene.putForTest(hiddenBehindHill)
        scene.putForTest(restingOnCrest)

        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            heightmapSnapshot = hillySnapshot,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 2,
        )
        lateinit var res: SceneCullingResult
        repeat(2) {
            res = SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = pose.eye.x,
                camY = pose.eye.y,
                camZ = pose.eye.z,
                drawDistanceMeters = 180f,
                culler = culler,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                scratch = scratch,
                occlusionConfig = config,
            )
        }
        assertEquals("Candidate behind hill must be culled by terrain alone", 1, res.occludedCount)
        assertTrue(501L in res.occludedLocalIds)
        assertTrue("Object resting on hill crest must remain visible", res.candidates.any { it.obj.localId == 502L })

        // Unloaded patches must never occlude.
        val unloadedSnapshot = HeightmapSnapshot(
            version = 8,
            heights = heights,
            have = BooleanArray(Heightmap.PATCHES_PER_EDGE * Heightmap.PATCHES_PER_EDGE) { false },
        )
        assertNull(unloadedSnapshot.conservativeOcclusionMinHeights())
        val scratch2 = SharedSceneCuller.Scratch()
        lateinit var unloadedRes: SceneCullingResult
        repeat(2) {
            unloadedRes = SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = pose.eye.x,
                camY = pose.eye.y,
                camZ = pose.eye.z,
                drawDistanceMeters = 180f,
                culler = culler,
                filter = RenderDebugFilter(),
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                scratch = scratch2,
                occlusionConfig = config.copy(heightmapSnapshot = unloadedSnapshot),
            )
        }
        assertEquals(0, unloadedRes.occludedCount)
    }

    @Test
    fun backgroundFramePrepWorkerPreservesTextureAlphaMeshProxyAndHeightmapSnapshot() {
        val heights = FloatArray(Heightmap.SIZE * Heightmap.SIZE) { 20f }
        for (y in 116..140) {
            for (x in 96..160) {
                heights[y * Heightmap.SIZE + x] = 45f
            }
        }
        val hillySnapshot = HeightmapSnapshot(
            version = 11,
            heights = heights,
            have = BooleanArray(Heightmap.PATCHES_PER_EDGE * Heightmap.PATCHES_PER_EDGE) { true },
        )

        val pose = CameraPose(
            eye = Vec3(128f, 80f, 25f),
            center = Vec3(128f, 140f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val wallTexId = UUID(0x9100L, 1L)
        val meshAssetId = UUID(0x9100L, 2L)
        val proxyBox = MeshOccluderProxyBox(-0.49f, -0.49f, -0.49f, 0.49f, 0.49f, 0.49f, faceCount = 1)

        val scene = SceneStore()
        // Candidate behind hill (culled by terrain)
        scene.putForTest(
            solidBox(601L, Vec3(128f, 165f, 23f), Vec3(2f, 2f, 2f), params = PrimParams(profileHollow = 0.5f)),
        )
        // Legacy textured wall on left + hidden prim directly behind its center along camera ray
        scene.putForTest(
            solidBox(602L, Vec3(114f, 100f, 26f), Vec3(10f, 0.5f, 10f), textures = opaqueTextureEntry(1f, wallTexId)),
        )
        scene.putForTest(
            solidBox(603L, Vec3(107f, 110f, 26f), Vec3(1f, 1f, 1f), params = PrimParams(profileHollow = 0.5f)),
        )
        // Solid mesh wall on right + hidden prim directly behind its center along camera ray
        scene.putForTest(
            solidBox(
                604L,
                Vec3(142f, 100f, 26f),
                Vec3(10f, 1f, 10f),
                sculpt = SculptInfo(meshAssetId, type = 5),
                textures = opaqueTextureEntry(1f, wallTexId),
            ),
        )
        scene.putForTest(
            solidBox(605L, Vec3(149f, 110f, 26f), Vec3(1f, 1f, 1f), params = PrimParams(profileHollow = 0.5f)),
        )

        val worker = BackgroundFramePrepWorker(threadName = "test-bg-occlusion-fields")
        try {
            val config = OcclusionCullingConfig(
                enabled = true,
                viewProj = vp,
                textureHasAlpha = { id -> if (id == wallTexId) false else null },
                meshOccluderProxyBox = { id -> if (id == meshAssetId) proxyBox else null },
                heightmapSnapshot = hillySnapshot,
                backend = KotlinSoftwareOcclusionRasterizer,
                hysteresisFrames = 2,
            )
            val fwd = (pose.center - pose.eye).normalized()

            fun runPass(): SceneCullingResult {
                worker.schedule(
                    scene = scene,
                    camPos = pose.eye,
                    drawDistanceMeters = 180f,
                    culler = culler,
                    filter = RenderDebugFilter(),
                    selfLocalId = null,
                    isMouselook = false,
                    waterHiddenLocalIds = emptySet(),
                    isJellyDolledSnapshot = emptySet(),
                    camForward = fwd,
                    occlusionConfig = config,
                )
                assertTrue("Timed out waiting for BackgroundFramePrepWorker", worker.awaitIdleForTest(2_000L))
                return checkNotNull(
                    worker.consumeIfFresh(
                        sceneVersion = scene.structuralVersion,
                        camPos = pose.eye,
                        drawDistanceMeters = 180f,
                        isMouselook = false,
                        filter = RenderDebugFilter(),
                        selfLocalId = null,
                        camForward = fwd,
                        occlusionEnabled = true,
                    ),
                ) { "BackgroundFramePrepWorker completed without a fresh scene snapshot" }
            }

            val pass1 = runPass()
            assertEquals(0, pass1.occludedCount)
            assertEquals(3, pass1.pendingOcclusionCount)

            val pass2 = runPass()
            assertEquals(3, pass2.occludedCount)
            assertTrue("Terrain-occluded candidate must be culled", 601L in pass2.occludedLocalIds)
            assertTrue("Textured-wall-occluded candidate must be culled", 603L in pass2.occludedLocalIds)
            assertTrue("Mesh-proxy-occluded candidate must be culled", 605L in pass2.occludedLocalIds)
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun policyGatesConstrainedTierAndDebugToggleAndRespectsTextureHasAlphaInWorker() {
        assertFalse(SoftwareOcclusionPolicy.isEnabled(DeviceTier.CONSTRAINED, RenderDebugFilter(enableOcclusionCulling = true)))
        assertFalse(SoftwareOcclusionPolicy.isEnabled(DeviceTier.STANDARD, RenderDebugFilter(enableOcclusionCulling = false)))
        assertFalse(SoftwareOcclusionPolicy.isEnabled(DeviceTier.HIGH_END, RenderDebugFilter(enableOcclusionCulling = false)))
        assertTrue(SoftwareOcclusionPolicy.isEnabled(DeviceTier.STANDARD, RenderDebugFilter(enableOcclusionCulling = true)))
        assertTrue(SoftwareOcclusionPolicy.isEnabled(DeviceTier.HIGH_END, RenderDebugFilter(enableOcclusionCulling = true)))

        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val wallTexId = UUID(0x8800L, 1L)
        scene.putForTest(solidBox(100L, Vec3(128f, 112f, 25f), Vec3(16f, 0.5f, 10f), textures = opaqueTextureEntry(1f, wallTexId)))
        scene.putForTest(solidBox(101L, Vec3(128f, 125f, 25f), Vec3(1.5f, 1.5f, 1.5f)))

        // Unloaded texture (null) conservatively prevents occlusion.
        val scratchUnloaded = SharedSceneCuller.Scratch()
        val unloadedCfg = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            textureHasAlpha = { null },
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 1,
        )
        val unloadedResult = SharedSceneCuller.collectCandidates(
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
            scratch = scratchUnloaded,
            occlusionConfig = unloadedCfg,
        )
        assertEquals(0, unloadedResult.occludedCount)

        // Known-opaque texture (false) enables occlusion.
        val scratchOpaque = SharedSceneCuller.Scratch()
        val opaqueCfg = unloadedCfg.copy(textureHasAlpha = { id -> if (id == wallTexId) false else null })
        val opaqueResult = SharedSceneCuller.collectCandidates(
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
            scratch = scratchOpaque,
            occlusionConfig = opaqueCfg,
        )
        assertEquals(1, opaqueResult.occludedCount)
        assertTrue(101L in opaqueResult.occludedLocalIds)
    }

    @Test
    fun sparseMeshOccluderRejectsTrailingTransparentFaceWhenMaterialIdsAreEmpty() {
        val sparseMeshAsset = UUID(0x6600L, 42L)
        val positions = floatArrayOf(
            -0.5f, -0.5f, -0.5f,
            0.5f, -0.5f, -0.5f,
            -0.5f, 0.5f, -0.5f,
            0.5f, 0.5f, -0.5f,
            -0.5f, -0.5f, 0.5f,
            0.5f, -0.5f, 0.5f,
            -0.5f, 0.5f, 0.5f,
            0.5f, 0.5f, 0.5f,
        )
        val indices = intArrayOf(
            0, 4, 6, 0, 6, 2,
            1, 3, 7, 1, 7, 5,
            0, 1, 5, 0, 5, 4,
            2, 6, 7, 2, 7, 3,
            0, 2, 3, 0, 3, 1,
            4, 5, 7, 4, 7, 6,
        )
        val sparseMesh = LlMesh.Decoded(
            lod = "high_lod",
            faces = listOf(
                MeshFace(
                    faceIndex = 3,
                    positions = positions,
                    normals = FloatArray(positions.size),
                    uvs = FloatArray(16),
                    indices = indices,
                ),
            ),
            hasSkin = false,
            skin = null,
        )
        val proxy = MeshOccluderProxyBuilder.buildConservativeInscribedBox(sparseMesh)
        assertNotNull("Sparse closed mesh must produce a proxy box", proxy)
        assertEquals(4, proxy!!.faceCount)

        val opaqueFace = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val transparentFace = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 0.25f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )

        val sparseWallWithTransparentTrailingFace = solidBox(
            localId = 700L,
            pos = Vec3(128f, 112f, 25f),
            scale = Vec3(16f, 1f, 10f),
            sculpt = SculptInfo(sparseMeshAsset, type = 5), // SculptKind.MESH
            textures = TextureEntry(
                default = opaqueFace,
                faces = mapOf(3 to transparentFace),
            ),
            materialIds = emptyList(),
        )
        assertNull(
            "Sparse mesh with transparent trailing slot 3 must be rejected as an occluder",
            SoftwareOcclusionPolicy.resolveEligibleOpaqueMeshOccluderProxyBox(
                o = sparseWallWithTransparentTrailingFace,
                meshOccluderProxyBox = { id -> if (id == sparseMeshAsset) proxy else null },
            ),
        )

        val sparseOpaqueWall = sparseWallWithTransparentTrailingFace.copy(
            textures = TextureEntry(default = opaqueFace, faces = mapOf(3 to opaqueFace)),
        )
        assertNotNull(
            "Sparse mesh with all slots 0..3 opaque remains eligible",
            SoftwareOcclusionPolicy.resolveEligibleOpaqueMeshOccluderProxyBox(
                o = sparseOpaqueWall,
                meshOccluderProxyBox = { id -> if (id == sparseMeshAsset) proxy else null },
            ),
        )
    }

    @Test
    fun animeshRootWithSmallScaleUsesSpatialRadiusAndStaysVisibleAboveLowWall() {
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)

        // Low opaque wall at y = 112 (12m ahead), spanning z in [22.5, 26.5].
        val lowWall = solidBox(700L, Vec3(128f, 112f, 24.5f), Vec3(16f, 0.5f, 4.0f))
        // Small-scale Animesh root behind the low wall: a 1.0m radius box at z = 25.5 would be
        // hidden behind the wall, but spatialBoundingRadius (>= 2.8m) protrudes above the wall.
        val smallAnimeshRoot = solidBox(
            localId = 701L,
            pos = Vec3(128f, 124f, 25.5f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
            sculpt = SculptInfo(UUID(0x7000L, 1L), type = 5),
            isAnimesh = true,
        )
        // Non-Animesh control prim at the exact same position/scale to verify the wall occludes there.
        val hiddenControlPrim = solidBox(
            localId = 702L,
            pos = Vec3(128f, 124f, 25.5f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        scene.putForTest(lowWall)
        scene.putForTest(smallAnimeshRoot)
        scene.putForTest(hiddenControlPrim)

        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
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
            scratch = scratch,
            occlusionConfig = config,
        )

        val visibleIds = result.candidates.map { it.obj.localId }.toSet()
        assertTrue("Small Animesh root protruding above low wall must remain visible", 701L in visibleIds)
        assertFalse("Small Animesh root must not be marked occluded", 701L in result.occludedLocalIds)
        assertFalse("Static control prim at same position must be occluded by low wall", 702L in visibleIds)
        assertTrue("Static control prim must be in occludedLocalIds", 702L in result.occludedLocalIds)
    }

    @Test
    fun offsetRiggedAnimeshMeshChildAnchorsHiZAtVisibleRootWhileNonMeshChildUsesOwnBounds() {
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)

        // Opaque wall covering the left side (x in [120, 128] at y = 112).
        val leftWall = solidBox(710L, Vec3(124f, 112f, 25f), Vec3(8f, 0.5f, 10f))
        // Animesh root stands in the open on the right side (x = 134, y = 124).
        val animeshRoot = solidBox(
            localId = 711L,
            pos = Vec3(134f, 124f, 25f),
            scale = Vec3(1f, 1f, 1f),
            sculpt = SculptInfo(UUID(0x7001L, 1L), type = 5),
            isAnimesh = true,
        )
        // Offset rigged mesh child whose own prim world position is (122, 124, 25) behind leftWall.
        val riggedMeshChild = SimObject(
            localId = 712L,
            fullId = UUID(0x7001L, 2L),
            parentId = animeshRoot.localId,
            pcode = PCode.PRIM,
            position = Vec3(-12f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.8f, 0.8f, 0.8f),
            sculpt = SculptInfo(UUID(0x7001L, 3L), type = 5),
        )
        // Non-mesh child prim in the same Animesh linkset at the same hidden offset behind leftWall.
        val nonMeshChild = SimObject(
            localId = 713L,
            fullId = UUID(0x7001L, 4L),
            parentId = animeshRoot.localId,
            pcode = PCode.PRIM,
            position = Vec3(-12f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.8f, 0.8f, 0.8f),
        )
        scene.putForTest(leftWall)
        scene.putForTest(animeshRoot)
        scene.putForTest(riggedMeshChild)
        scene.putForTest(nonMeshChild)

        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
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
            scratch = scratch,
            occlusionConfig = config,
        )

        val visibleIds = result.candidates.map { it.obj.localId }.toSet()
        assertTrue("Visible Animesh root must remain visible", 711L in visibleIds)
        assertTrue("Offset rigged Animesh mesh child must anchor Hi-Z at visible root", 712L in visibleIds)
        assertFalse("Offset rigged Animesh mesh child must not be occluded", 712L in result.occludedLocalIds)
        assertFalse("Non-mesh child prim behind wall should still be occluded at its own position", 713L in visibleIds)
        assertTrue("Non-mesh child prim behind wall must be in occludedLocalIds", 713L in result.occludedLocalIds)
    }

    @Test
    fun fullyOccludedAnimeshBehindTallWallStillCullsNormally() {
        val scene = SceneStore()
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)

        // Tall, wide opaque wall at y = 112 completely covering the Animesh root + 2.8m spatial bounds.
        val tallWall = solidBox(720L, Vec3(128f, 112f, 25f), Vec3(24f, 0.5f, 16f))
        val hiddenAnimeshRoot = solidBox(
            localId = 721L,
            pos = Vec3(128f, 124f, 25f),
            scale = Vec3(1f, 1f, 1f),
            sculpt = SculptInfo(UUID(0x7002L, 1L), type = 5),
            isAnimesh = true,
        )
        val hiddenAnimeshChild = SimObject(
            localId = 722L,
            fullId = UUID(0x7002L, 2L),
            parentId = hiddenAnimeshRoot.localId,
            pcode = PCode.PRIM,
            position = Vec3(0.5f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.8f, 0.8f, 0.8f),
            sculpt = SculptInfo(UUID(0x7002L, 3L), type = 5),
        )
        scene.putForTest(tallWall)
        scene.putForTest(hiddenAnimeshRoot)
        scene.putForTest(hiddenAnimeshChild)

        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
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
            scratch = scratch,
            occlusionConfig = config,
        )

        val visibleIds = result.candidates.map { it.obj.localId }.toSet()
        assertTrue("Tall wall must remain visible", 720L in visibleIds)
        assertFalse("Fully occluded Animesh root behind tall wall must be culled", 721L in visibleIds)
        assertFalse("Fully occluded Animesh mesh child behind tall wall must be culled", 722L in visibleIds)
        assertTrue(721L in result.occludedLocalIds)
        assertTrue(722L in result.occludedLocalIds)
    }

    @Test
    fun hiddenTerrainDebugFilterPreventsTerrainOcclusionBehindHill() {
        val heights = FloatArray(Heightmap.SIZE * Heightmap.SIZE) { 20f }
        for (y in 116..140) {
            for (x in 96..160) {
                heights[y * Heightmap.SIZE + x] = 45f
            }
        }
        val hillySnapshot = HeightmapSnapshot(
            version = 12,
            heights = heights,
            have = BooleanArray(Heightmap.PATCHES_PER_EDGE * Heightmap.PATCHES_PER_EDGE) { true },
        )
        val pose = CameraPose(
            eye = Vec3(128f, 80f, 25f),
            center = Vec3(128f, 140f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val scene = SceneStore()
        scene.putForTest(
            solidBox(701L, Vec3(128f, 165f, 23f), Vec3(2f, 2f, 2f), params = PrimParams(profileHollow = 0.5f)),
        )

        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            heightmapSnapshot = hillySnapshot,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 1,
        )
        val res = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = pose.eye.x,
            camY = pose.eye.y,
            camZ = pose.eye.z,
            drawDistanceMeters = 180f,
            culler = culler,
            filter = RenderDebugFilter(showTerrain = false),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            scratch = scratch,
            occlusionConfig = config,
        )
        assertEquals("Hidden terrain must not occlude objects behind hill", 0, res.occludedCount)
        assertTrue(res.candidates.any { it.obj.localId == 701L })
    }

    @Test
    fun undergroundAndGrazingCamerasKeepUndergroundObjectsVisibleWhileIndoorWallsStillOcclude() {
        val heights = FloatArray(Heightmap.SIZE * Heightmap.SIZE) { 20f }
        val flatSnapshot = HeightmapSnapshot(
            version = 13,
            heights = heights,
            have = BooleanArray(Heightmap.PATCHES_PER_EDGE * Heightmap.PATCHES_PER_EDGE) { true },
        )

        // Underground camera at z = 10m (10m below 20m flat terrain, well inside 64m terrain skirts).
        val undergroundPose = CameraPose(
            eye = Vec3(128f, 80f, 10f),
            center = Vec3(128f, 140f, 10f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val undergroundVp = buildViewProj(undergroundPose)
        val undergroundCuller = FrustumCuller.fromCamera(undergroundPose, aspect = 16f / 9f, near = 0.1f, far = 256f)

        val scene = SceneStore()
        // Open underground object 25m away (beyond 8m near guard) must remain visible.
        scene.putForTest(
            solidBox(801L, Vec3(112f, 105f, 10f), Vec3(2f, 2f, 2f), params = PrimParams(profileHollow = 0.5f)),
        )
        // Solid indoor wall on the right + object behind it must still be occluded by the wall.
        scene.putForTest(
            solidBox(802L, Vec3(138f, 98f, 10f), Vec3(12f, 0.5f, 10f)),
        )
        scene.putForTest(
            solidBox(803L, Vec3(144f, 110f, 10f), Vec3(1.5f, 1.5f, 1.5f), params = PrimParams(profileHollow = 0.5f)),
        )

        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
            enabled = true,
            viewProj = undergroundVp,
            heightmapSnapshot = flatSnapshot,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 1,
        )
        val undergroundRes = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = undergroundPose.eye.x,
            camY = undergroundPose.eye.y,
            camZ = undergroundPose.eye.z,
            drawDistanceMeters = 180f,
            culler = undergroundCuller,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            scratch = scratch,
            occlusionConfig = config,
        )
        assertEquals("Only object behind indoor wall should be occluded underground", 1, undergroundRes.occludedCount)
        assertTrue("Object behind solid indoor wall must still be occluded", 803L in undergroundRes.occludedLocalIds)
        assertTrue("Open underground object beyond 8m must remain visible", undergroundRes.candidates.any { it.obj.localId == 801L })

        // Grazing altitude right at surface + OCCLUSION_CAMERA_MARGIN_M (20f + 1.0f = 21f) skips terrain rasterization.
        val grazingPose = CameraPose(
            eye = Vec3(128f, 80f, 20f + HeightmapSnapshot.OCCLUSION_CAMERA_MARGIN_M),
            center = Vec3(128f, 140f, 20f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val grazingVp = buildViewProj(grazingPose)
        val grazingCuller = FrustumCuller.fromCamera(grazingPose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val grazingScene = SceneStore()
        grazingScene.putForTest(
            solidBox(804L, Vec3(128f, 110f, 18f), Vec3(2f, 2f, 2f), params = PrimParams(profileHollow = 0.5f)),
        )
        val grazingRes = SharedSceneCuller.collectCandidates(
            scene = grazingScene,
            camX = grazingPose.eye.x,
            camY = grazingPose.eye.y,
            camZ = grazingPose.eye.z,
            drawDistanceMeters = 180f,
            culler = grazingCuller,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            scratch = SharedSceneCuller.Scratch(),
            occlusionConfig = config.copy(viewProj = grazingVp),
        )
        assertEquals("Grazing-altitude camera within clearance margin must skip terrain occlusion", 0, grazingRes.occludedCount)
        assertTrue(grazingRes.candidates.any { it.obj.localId == 804L })
    }

    @Test
    fun kotlinRasterizerSkipsTerrainWhenCameraBelowCellMinHAndPreservesOutOfBoundsTerrain() {
        val w = KotlinSoftwareOcclusionRasterizer.DEFAULT_WIDTH
        val h = KotlinSoftwareOcclusionRasterizer.DEFAULT_HEIGHT
        val hiz = FloatArray(KotlinSoftwareOcclusionRasterizer.hizPyramidFloatCount(w, h))
        val gridDim = HeightmapSnapshot.OCCLUSION_GRID_DIM
        val cellSize = HeightmapSnapshot.OCCLUSION_CELL_SIZE_M
        val skirtDepth = HeightmapSnapshot.OCCLUSION_SKIRT_DEPTH_M
        val terrain = FloatArray(gridDim * gridDim) { 19.5f }
        for (gy in 15..16) {
            for (gx in 12..19) {
                terrain[gy * gridDim + gx] = 44.5f
            }
        }

        // Direct rasterizer call with underground camera skips terrain completely.
        val undergroundPose = CameraPose(
            eye = Vec3(128f, 80f, 10f),
            center = Vec3(128f, 140f, 10f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val undergroundVp = buildViewProj(undergroundPose)
        val undergroundRast = KotlinSoftwareOcclusionRasterizer.rasterizeWithTerrainAndBuildHiZ(
            width = w,
            height = h,
            viewProj = undergroundVp,
            occluderBoxes = FloatArray(0),
            occluderCount = 0,
            terrainMinHeights = terrain,
            terrainGridDim = gridDim,
            terrainCellSize = cellSize,
            terrainSkirtDepth = skirtDepth,
            camX = undergroundPose.eye.x,
            camY = undergroundPose.eye.y,
            camZ = undergroundPose.eye.z,
            cameraClearance = HeightmapSnapshot.OCCLUSION_CAMERA_MARGIN_M,
            hizPyramid = hiz,
        )
        assertEquals("Underground camera must skip terrain cells in Kotlin rasterizer", 0, undergroundRast)

        // Camera outside region bounds [0, 256) must NOT skip valid distant terrain occluders.
        val outsidePose = CameraPose(
            eye = Vec3(128f, -10f, 25f),
            center = Vec3(128f, 140f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val outsideVp = buildViewProj(outsidePose)
        val outsideRast = KotlinSoftwareOcclusionRasterizer.rasterizeWithTerrainAndBuildHiZ(
            width = w,
            height = h,
            viewProj = outsideVp,
            occluderBoxes = FloatArray(0),
            occluderCount = 0,
            terrainMinHeights = terrain,
            terrainGridDim = gridDim,
            terrainCellSize = cellSize,
            terrainSkirtDepth = skirtDepth,
            camX = outsidePose.eye.x,
            camY = outsidePose.eye.y,
            camZ = outsidePose.eye.z,
            cameraClearance = HeightmapSnapshot.OCCLUSION_CAMERA_MARGIN_M,
            hizPyramid = hiz,
        )
        assertTrue("Camera outside region bounds must still rasterize valid distant terrain", outsideRast > 0)
    }

    @Test
    fun steepSlopeCaveCameraAboveCellMinHButBelowOverheadSurfaceSkipsTerrainOcclusion() {
        val heights = FloatArray(Heightmap.SIZE * Heightmap.SIZE) { 40f }
        // Lower the southwest corner of cell (gx=16, gy=10) -> x in [128..135], y in [80..87]
        // so the cell's 8m conservative minH drops to 9.5m, while the surface at (132, 84) stays at 40m.
        heights[80 * Heightmap.SIZE + 128] = 10f
        val cliffSnapshot = HeightmapSnapshot(
            version = 14,
            heights = heights,
            have = BooleanArray(Heightmap.PATCHES_PER_EDGE * Heightmap.PATCHES_PER_EDGE) { true },
        )
        // Camera at (132, 84, 25): above cell minH (9.5 + 1.0 = 10.5m) but below overhead surface (40m).
        val cavePose = CameraPose(
            eye = Vec3(132f, 84f, 25f),
            center = Vec3(132f, 140f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val caveVp = buildViewProj(cavePose)
        val caveCuller = FrustumCuller.fromCamera(cavePose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val scene = SceneStore()
        scene.putForTest(
            solidBox(805L, Vec3(132f, 112f, 25f), Vec3(2f, 2f, 2f), params = PrimParams(profileHollow = 0.5f)),
        )

        val res = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = cavePose.eye.x,
            camY = cavePose.eye.y,
            camZ = cavePose.eye.z,
            drawDistanceMeters = 180f,
            culler = caveCuller,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            scratch = SharedSceneCuller.Scratch(),
            occlusionConfig = OcclusionCullingConfig(
                enabled = true,
                viewProj = caveVp,
                heightmapSnapshot = cliffSnapshot,
                backend = KotlinSoftwareOcclusionRasterizer,
                hysteresisFrames = 1,
            ),
        )
        assertEquals("Steep-slope cave camera below overhead surface must skip terrain occlusion", 0, res.occludedCount)
        assertTrue(res.candidates.any { it.obj.localId == 805L })
    }

    @Test
    fun policyDisablesOcclusionUnderThermalBatteryAndConserveLimits() {
        val enabledFilter = RenderDebugFilter(enableOcclusionCulling = true)
        val disabledFilter = RenderDebugFilter(enableOcclusionCulling = false)

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(
                SoftwareOcclusionPolicy.isEnabled(
                    deviceTier = tier,
                    filter = enabledFilter,
                    thermalTier = ThermalHeadroomTier.NORMAL,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )
            assertTrue(
                SoftwareOcclusionPolicy.isEnabled(
                    deviceTier = tier,
                    filter = enabledFilter,
                    thermalTier = ThermalHeadroomTier.NORMAL,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                ),
            )
            assertFalse(
                SoftwareOcclusionPolicy.isEnabled(
                    deviceTier = tier,
                    filter = enabledFilter,
                    thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )
            assertFalse(
                SoftwareOcclusionPolicy.isEnabled(
                    deviceTier = tier,
                    filter = enabledFilter,
                    thermalTier = ThermalHeadroomTier.THROTTLED,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )
            assertFalse(
                SoftwareOcclusionPolicy.isEnabled(
                    deviceTier = tier,
                    filter = enabledFilter,
                    thermalTier = ThermalHeadroomTier.NORMAL,
                    batterySaverEnabled = true,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )
            assertFalse(
                SoftwareOcclusionPolicy.isEnabled(
                    deviceTier = tier,
                    filter = enabledFilter,
                    thermalTier = ThermalHeadroomTier.NORMAL,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                ),
            )
            assertFalse(
                SoftwareOcclusionPolicy.isEnabled(
                    deviceTier = tier,
                    filter = disabledFilter,
                    thermalTier = ThermalHeadroomTier.NORMAL,
                    batterySaverEnabled = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )
        }

        assertFalse(
            SoftwareOcclusionPolicy.isEnabled(
                deviceTier = DeviceTier.CONSTRAINED,
                filter = enabledFilter,
                thermalTier = ThermalHeadroomTier.NORMAL,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
    }

    @Test
    fun collectCandidatesClearsOcclusionHysteresisWhenOcclusionConfigTransitionsToNull() {
        val pose = defaultPose()
        val vp = buildViewProj(pose)
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val scene = SceneStore()
        val wall = solidBox(901L, Vec3(128f, 112f, 25f), Vec3(16f, 1f, 10f))
        val hidden = solidBox(902L, Vec3(128f, 128f, 25f), Vec3(2f, 2f, 2f), params = PrimParams(profileHollow = 0.5f))
        scene.putForTest(wall)
        scene.putForTest(hidden)

        val scratch = SharedSceneCuller.Scratch()
        val config = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 2,
        )

        // Pass 1: records streak = 1 (< hysteresisFrames = 2), so hidden is not occluded yet.
        val pass1 = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = pose.eye.x,
            camY = pose.eye.y,
            camZ = pose.eye.z,
            drawDistanceMeters = 180f,
            culler = culler,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            scratch = scratch,
            occlusionConfig = config,
        )
        assertEquals(0, pass1.occludedCount)
        assertEquals(1, pass1.pendingOcclusionCount)
        assertTrue(pass1.candidates.any { it.obj.localId == 902L })

        // Pass 2: occlusion disabled (occlusionConfig == null) must clear stale hysteresis streaks.
        val disabledPass = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = pose.eye.x,
            camY = pose.eye.y,
            camZ = pose.eye.z,
            drawDistanceMeters = 180f,
            culler = culler,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            scratch = scratch,
            occlusionConfig = null,
        )
        assertEquals(0, disabledPass.occludedCount)
        assertEquals(0, disabledPass.pendingOcclusionCount)
        assertTrue(disabledPass.candidates.any { it.obj.localId == 902L })

        // Pass 3: re-enabling occlusion must start from streak 1 (not immediately occlude from stale streak).
        val reenabledPass1 = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = pose.eye.x,
            camY = pose.eye.y,
            camZ = pose.eye.z,
            drawDistanceMeters = 180f,
            culler = culler,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            scratch = scratch,
            occlusionConfig = config,
        )
        assertEquals("Re-enabled pass 1 must start fresh hysteresis streak", 0, reenabledPass1.occludedCount)
        assertEquals(1, reenabledPass1.pendingOcclusionCount)
        assertTrue(reenabledPass1.candidates.any { it.obj.localId == 902L })

        // Pass 4: second consecutive occluded pass reaches hysteresisFrames = 2 and occludes hidden prim.
        val reenabledPass2 = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = pose.eye.x,
            camY = pose.eye.y,
            camZ = pose.eye.z,
            drawDistanceMeters = 180f,
            culler = culler,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            scratch = scratch,
            occlusionConfig = config,
        )
        assertEquals(1, reenabledPass2.occludedCount)
        assertTrue(902L in reenabledPass2.occludedLocalIds)
    }
}
