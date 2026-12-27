package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                val deadline = System.nanoTime() + 2_000_000_000L
                while (System.nanoTime() < deadline) {
                    val consumed = worker.consumeIfFresh(
                        sceneVersion = scene.structuralVersion,
                        camPos = pose.eye,
                        drawDistanceMeters = 128f,
                        isMouselook = false,
                        filter = RenderDebugFilter(),
                        selfLocalId = null,
                        camForward = fwd,
                    )
                    if (consumed != null) return consumed
                    Thread.sleep(5)
                }
                throw AssertionError("Timed out waiting for BackgroundFramePrepWorker")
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
}
