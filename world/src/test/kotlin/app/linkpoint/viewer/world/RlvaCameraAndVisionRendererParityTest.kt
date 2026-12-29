package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentLightSpec
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ProjectorCandidate
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.core.scene.selectBoundProjectors
import app.linkpoint.core.tools.RlvaCameraTextureOverride
import app.linkpoint.viewer.world.shared.SceneCullingResult
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI

class RlvaCameraAndVisionRendererParityTest {
    private fun prim(
        localId: Long,
        fullId: UUID = UUID(0L, localId),
        parentId: Long = 0L,
        pos: Vec3 = Vec3(128f, 128f, 25f),
        attachmentPoint: Int = 0,
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        parentId = parentId,
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(1f, 1f, 1f),
        params = PrimParams(),
        attachmentPoint = attachmentPoint,
    )

    private fun avatar(
        localId: Long,
        fullId: UUID = UUID(1L, localId),
        pos: Vec3 = Vec3(128f, 128f, 25f),
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        parentId = 0L,
        pcode = PCode.AVATAR,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.5f, 0.5f, 1.8f),
        params = PrimParams(),
    )

    @Test
    fun camAvDistCullsRemoteAvatarsAndAttachmentsBeyondLimitWhilePreservingSelfAndWorldPrims() {
        val selfId = UUID.randomUUID()
        val nearId = UUID.randomUUID()
        val farId = UUID.randomUUID()

        // Camera at (128, 128, 25)
        val selfAv = avatar(localId = 1L, fullId = selfId, pos = Vec3(140f, 128f, 25f))
        val selfAtt = prim(localId = 2L, parentId = selfAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val nearAv = avatar(localId = 3L, fullId = nearId, pos = Vec3(131f, 128f, 25f)) // 3m away
        val nearAtt = prim(localId = 4L, parentId = nearAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val farAv = avatar(localId = 5L, fullId = farId, pos = Vec3(138f, 128f, 25f)) // 10m away
        val farAtt = prim(localId = 6L, parentId = farAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val farWorldPrim = prim(localId = 10L, pos = Vec3(142f, 128f, 25f)) // 14m away

        val scene = SceneStore().apply {
            putForTest(selfAv)
            putForTest(selfAtt)
            putForTest(nearAv)
            putForTest(nearAtt)
            putForTest(farAv)
            putForTest(farAtt)
            putForTest(farWorldPrim)
        }

        fun assertCamAvDistResult(result: SceneCullingResult) {
            val drawnIds = result.candidates.map { it.obj.localId }.toSet()
            assertTrue("Self avatar must stay visible even beyond camavdist", selfAv.localId in drawnIds)
            assertTrue("Self attachment must stay visible", selfAtt.localId in drawnIds)
            assertTrue("Near remote avatar within camavdist must stay visible", nearAv.localId in drawnIds)
            assertTrue("Near remote attachment within camavdist must stay visible", nearAtt.localId in drawnIds)
            assertTrue("World prim must not be culled by camavdist", farWorldPrim.localId in drawnIds)
            assertFalse("Far remote avatar beyond camavdist must be culled", farAv.localId in drawnIds)
            assertFalse("Far remote avatar attachment must be culled", farAtt.localId in drawnIds)
            assertTrue("Far remote avatar must be recorded in culledAvatarIds", farAv.localId in result.culledAvatarIds)
        }

        // Indexed overload
        assertCamAvDistResult(
            SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = 128f,
                camY = 128f,
                camZ = 25f,
                drawDistanceMeters = 128f,
                culler = null,
                filter = RenderDebugFilter(),
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfId,
                maxAvatarDistanceMeters = 5f,
            ),
        )

        // Flat-list overload
        assertCamAvDistResult(
            SharedSceneCuller.collectCandidates(
                all = scene.snapshot(),
                scene = scene,
                camX = 128f,
                camY = 128f,
                camZ = 25f,
                drawDistanceMeters = 128f,
                culler = null,
                filter = RenderDebugFilter(),
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfId,
                maxAvatarDistanceMeters = 5f,
            ),
        )
    }

    @Test
    fun camTexturesOverridesWorldFacesAndExemptsHuds() {
        val baseTex = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val overrideTex = UUID.fromString("11111111-2222-3333-4444-555555555555")

        // Inactive or null override passes through original texture.
        assertEquals(baseTex, resolveRlvaEffectiveTextureId(baseTex, null, isHud = false))
        assertEquals(baseTex, resolveRlvaEffectiveTextureId(baseTex, RlvaCameraTextureOverride(active = false), isHud = false))

        // Active blank override returns null for world faces, preserves HUD faces.
        assertNull(resolveRlvaEffectiveTextureId(baseTex, RlvaCameraTextureOverride(active = true, textureId = null), isHud = false))
        assertEquals(baseTex, resolveRlvaEffectiveTextureId(baseTex, RlvaCameraTextureOverride(active = true, textureId = null), isHud = true))

        // Active UUID override substitutes texture for world faces, preserves HUD faces.
        assertEquals(
            overrideTex,
            resolveRlvaEffectiveTextureId(baseTex, RlvaCameraTextureOverride(active = true, textureId = overrideTex), isHud = false),
        )
        assertEquals(
            baseTex,
            resolveRlvaEffectiveTextureId(baseTex, RlvaCameraTextureOverride(active = true, textureId = overrideTex), isHud = true),
        )
    }

    @Test
    fun filamentPrimSecondaryMapsAndLuminanceBumpRespectCamTexturesAndExemptHuds() {
        val overrideTex = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val normalTex = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val inactive = RlvaCameraTextureOverride(active = false)
        val blank = RlvaCameraTextureOverride(active = true, textureId = null)
        val uuid = RlvaCameraTextureOverride(active = true, textureId = overrideTex)

        // World prims allow secondary maps, emissive maps, and legacy bumpiness when inactive.
        for (off in listOf(null, inactive)) {
            val allowSecondary = !shouldSuppressRlvaSecondaryMaps(off, isHud = false)
            assertTrue(allowSecondary)
            assertTrue(shouldAllowEmissiveMap(hud = false, allowSecondaryMaps = allowSecondary))
            assertEquals(normalTex, resolveRlvaSecondaryTextureId(normalTex, off, isHud = false))
            assertEquals(
                LegacySurfaceMaterial.BUMP_BRIGHTNESS,
                resolveEffectiveLegacyBumpiness(
                    pbr = null,
                    legacyMaterial = null,
                    bumpiness = LegacySurfaceMaterial.BUMP_BRIGHTNESS,
                    hud = false,
                    allowSecondaryMaps = allowSecondary,
                ),
            )
        }

        // Blank and UUID @camtextures suppress secondary maps, emissive maps, and luminance bump on world prims.
        for (active in listOf(blank, uuid)) {
            val worldAllowSecondary = !shouldSuppressRlvaSecondaryMaps(active, isHud = false)
            assertFalse(worldAllowSecondary)
            assertFalse(shouldAllowEmissiveMap(hud = false, allowSecondaryMaps = worldAllowSecondary))
            assertNull(resolveRlvaSecondaryTextureId(normalTex, active, isHud = false))
            assertEquals(
                LegacySurfaceMaterial.BUMP_NONE,
                resolveEffectiveLegacyBumpiness(
                    pbr = null,
                    legacyMaterial = null,
                    bumpiness = LegacySurfaceMaterial.BUMP_BRIGHTNESS,
                    hud = false,
                    allowSecondaryMaps = worldAllowSecondary,
                ),
            )

            // HUD prims stay exempt from secondary map and emissive map suppression.
            val hudAllowSecondary = !shouldSuppressRlvaSecondaryMaps(active, isHud = true)
            assertTrue(hudAllowSecondary)
            assertTrue(shouldAllowEmissiveMap(hud = true, allowSecondaryMaps = hudAllowSecondary))
            assertEquals(normalTex, resolveRlvaSecondaryTextureId(normalTex, active, isHud = true))
        }
    }

    @Test
    fun filamentSharedMediaRespectsCamTexturesAndExemptsHuds() {
        val faceTex = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001")
        val mediaTex = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002")
        val overrideTex = UUID.fromString("cccccccc-0000-0000-0000-000000000003")
        val inactive = RlvaCameraTextureOverride(active = false)
        val blank = RlvaCameraTextureOverride(active = true, textureId = null)
        val uuid = RlvaCameraTextureOverride(active = true, textureId = overrideTex)

        // Unrestricted world face uses Shared Media texture.
        val unrestrictedMedia = resolveRlvaEffectiveMediaId(mediaTex, inactive, isHud = false)
        assertEquals(mediaTex, unrestrictedMedia)
        val unrestrictedBase = effectiveBaseColorTexture(null, faceTex, unrestrictedMedia)
        assertEquals(mediaTex, unrestrictedBase)
        assertTrue(isSyntheticMediaTextureId(unrestrictedBase, unrestrictedMedia))

        // Blank @camtextures suppresses Shared Media on world faces and clears base texture.
        val blankWorldMedia = resolveRlvaEffectiveMediaId(mediaTex, blank, isHud = false)
        assertNull(blankWorldMedia)
        val blankWorldRawBase = effectiveBaseColorTexture(null, faceTex, blankWorldMedia)
        val blankWorldEffective = resolveRlvaEffectiveTextureId(blankWorldRawBase, blank, isHud = false)
        assertNull(blankWorldEffective)
        assertFalse(isSyntheticMediaTextureId(blankWorldEffective, blankWorldMedia))

        // UUID @camtextures suppresses Shared Media on world faces and substitutes override UUID.
        val uuidWorldMedia = resolveRlvaEffectiveMediaId(mediaTex, uuid, isHud = false)
        assertNull(uuidWorldMedia)
        val uuidWorldRawBase = effectiveBaseColorTexture(null, faceTex, uuidWorldMedia)
        val uuidWorldEffective = resolveRlvaEffectiveTextureId(uuidWorldRawBase, uuid, isHud = false)
        assertEquals(overrideTex, uuidWorldEffective)
        assertFalse(isSyntheticMediaTextureId(uuidWorldEffective, uuidWorldMedia))

        // HUD Shared Media remains exempt under both blank and UUID @camtextures.
        for (active in listOf(blank, uuid)) {
            val hudMedia = resolveRlvaEffectiveMediaId(mediaTex, active, isHud = true)
            assertEquals(mediaTex, hudMedia)
            val hudRawBase = effectiveBaseColorTexture(null, faceTex, hudMedia)
            val hudEffective = resolveRlvaEffectiveTextureId(hudRawBase, active, isHud = true)
            assertEquals(mediaTex, hudEffective)
            assertTrue(isSyntheticMediaTextureId(hudEffective, hudMedia))
        }
    }

    @Test
    fun filamentClassicAvatarTextureResolutionRespectsCamTexturesAndPreservesHiddenSlots() {
        val bakedTex = UUID.fromString("dddddddd-0000-0000-0000-000000000001")
        val overrideTex = UUID.fromString("eeeeeeee-0000-0000-0000-000000000002")
        val inactive = RlvaCameraTextureOverride(active = false)
        val blank = RlvaCameraTextureOverride(active = true, textureId = null)
        val uuid = RlvaCameraTextureOverride(active = true, textureId = overrideTex)

        // Visible classic avatar slot follows inactive, blank, and UUID @camtextures.
        assertEquals(
            bakedTex,
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = bakedTex,
                isJelly = false,
                isHiddenByBomOrMouselook = false,
                isInvisible = false,
                override = inactive,
            ),
        )
        assertNull(
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = bakedTex,
                isJelly = false,
                isHiddenByBomOrMouselook = false,
                isInvisible = false,
                override = blank,
            ),
        )
        assertEquals(
            overrideTex,
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = bakedTex,
                isJelly = false,
                isHiddenByBomOrMouselook = false,
                isInvisible = false,
                override = uuid,
            ),
        )

        // Hidden BoM / mouselook head slots, invisible textures, and jellydolls stay null even under UUID override.
        assertNull(
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = bakedTex,
                isJelly = false,
                isHiddenByBomOrMouselook = true,
                isInvisible = false,
                override = uuid,
            ),
        )
        assertNull(
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = bakedTex,
                isJelly = false,
                isHiddenByBomOrMouselook = false,
                isInvisible = true,
                override = uuid,
            ),
        )
        assertNull(
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = bakedTex,
                isJelly = true,
                isHiddenByBomOrMouselook = false,
                isInvisible = false,
                override = uuid,
            ),
        )
    }

    @Test
    fun filamentTerrainDetailReconciliationRespectsCamTexturesAndRestoresOnRelease() {
        val matId = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val baseTex = UUID.fromString("10000000-0000-0000-0000-000000000002")
        val normalTex = UUID.fromString("10000000-0000-0000-0000-000000000003")
        val mrTex = UUID.fromString("10000000-0000-0000-0000-000000000004")
        val occTex = UUID.fromString("10000000-0000-0000-0000-000000000005")
        val emissiveTex = UUID.fromString("10000000-0000-0000-0000-000000000006")
        val overrideTex = UUID.fromString("10000000-0000-0000-0000-000000000007")

        val state = TerrainPbrLayerState()
        val pbrMaterial = GltfMaterial(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            emissive = floatArrayOf(0.4f, 0.4f, 0.4f),
            occlusionStrength = 0.75f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseTex,
                TextureSlot.NORMAL to normalTex,
                TextureSlot.METALLIC_ROUGHNESS to mrTex,
                TextureSlot.OCCLUSION to occTex,
                TextureSlot.EMISSIVE to emissiveTex,
            ),
        )
        val info = TerrainInfo(
            detailTextureIds = listOf(baseTex, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = listOf(matId, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID),
        )
        val dummyRgba = ByteArray(16)
        val requestedDetail = mutableListOf<UUID>()
        val requestedSecondary = mutableListOf<UUID>()

        fun reconcile(override: RlvaCameraTextureOverride?) {
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = {},
                peekMaterial = { id -> if (id == matId) pbrMaterial else null },
                resolveDetailSlice = { id ->
                    requestedDetail += id
                    dummyRgba
                },
                resolveNormalSlice = { id ->
                    requestedSecondary += id
                    dummyRgba
                },
                resolveMrSlice = { id ->
                    requestedSecondary += id
                    dummyRgba
                },
                resolveOcclusionSlice = { id ->
                    requestedSecondary += id
                    dummyRgba
                },
                resolveEmissiveSlice = { id ->
                    requestedSecondary += id
                    dummyRgba
                },
                uploadDetailSlice = { _, _ -> },
                uploadNormalSlice = { _, _ -> },
                uploadMrSlice = { _, _ -> },
                uploadOcclusionSlice = { _, _ -> },
                uploadEmissiveSlice = { _, _ -> },
                updateDetailUse = {},
                updateNormalUse = {},
                updateMrUse = {},
                updateOcclusionUse = {},
                updateEmissiveUse = {},
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateEmissiveFactor = { _, _, _, _ -> },
                updateRoughnessFactors = {},
                updateMetallicFactors = {},
                updateNormalScales = {},
                updateOcclusionStrengths = {},
                updateBaseTransform = { _, _ -> },
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                updateOcclusionTransform = { _, _ -> },
                updateOcclusionOffsets = {},
                updateEmissiveTransform = { _, _ -> },
                updateEmissiveOffsets = {},
                pbrEnabled = true,
                allowSecondaryMaps = true,
                rlvaCameraTextureOverride = override,
            )
        }

        // 1. Unrestricted binds detail and all secondary PBR slices.
        reconcile(null)
        assertTrue(state.detailApplied[0])
        assertEquals(baseTex, state.detailIds[0])
        assertTrue(state.normalApplied[0])
        assertTrue(state.mrApplied[0])
        assertTrue(state.occlusionApplied[0])
        assertTrue(state.emissiveApplied[0])

        // 2. Blank @camtextures suppresses detail and secondary slices without fetching any texture.
        requestedDetail.clear()
        requestedSecondary.clear()
        reconcile(RlvaCameraTextureOverride(active = true, textureId = null))
        assertFalse(state.detailApplied[0])
        assertNull(state.detailIds[0])
        assertFalse(state.normalApplied[0])
        assertFalse(state.mrApplied[0])
        assertFalse(state.occlusionApplied[0])
        assertFalse(state.emissiveApplied[0])
        assertTrue("Blank @camtextures must not fetch terrain detail slices", requestedDetail.isEmpty())
        assertTrue("Blank @camtextures must not fetch terrain secondary slices", requestedSecondary.isEmpty())

        // 3. UUID @camtextures binds override detail slice across all 4 terrain slots while keeping secondary slices suppressed.
        requestedDetail.clear()
        requestedSecondary.clear()
        reconcile(RlvaCameraTextureOverride(active = true, textureId = overrideTex))
        for (slot in 0..3) {
            assertTrue(state.detailApplied[slot])
            assertEquals(overrideTex, state.detailIds[slot])
        }
        assertFalse(state.normalApplied[0])
        assertFalse(state.mrApplied[0])
        assertFalse(state.occlusionApplied[0])
        assertFalse(state.emissiveApplied[0])
        assertEquals(List(4) { overrideTex }, requestedDetail)
        assertTrue("UUID @camtextures must not fetch terrain secondary slices", requestedSecondary.isEmpty())

        // 4. Releasing @camtextures restores original detail and secondary PBR slices.
        reconcile(RlvaCameraTextureOverride(active = false))
        assertTrue(state.detailApplied[0])
        assertEquals(baseTex, state.detailIds[0])
        assertTrue(state.normalApplied[0])
        assertTrue(state.mrApplied[0])
        assertTrue(state.occlusionApplied[0])
        assertTrue(state.emissiveApplied[0])
    }

    @Test
    fun filamentSpotProjectorRespectsCamTexturesAndSkipsBlankPrefetch() {
        val goboTex = UUID.fromString("20000000-0000-0000-0000-000000000001")
        val overrideTex = UUID.fromString("20000000-0000-0000-0000-000000000002")
        val spotSpec = FilamentLightSpec(
            localId = 42L,
            isSpot = true,
            position = Vec3(0f, 0f, 0f),
            direction = Vec3(0f, 0f, -1f),
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            intensityCandela = 10f,
            falloff = 15f,
            lightFalloff = 0.375f,
            radius = 10f,
            spotInner = 0.7853982f,
            spotOuter = 0.7853982f,
            projectionTexture = goboTex,
        )
        val plainSpotSpec = spotSpec.copy(localId = 43L, projectionTexture = null)
        val image = LightImageParams(goboTex, (PI / 2).toFloat(), 2f, 0.25f)
        val specs = listOf(spotSpec, plainSpotSpec)

        fun runFilamentProjectorPass(override: RlvaCameraTextureOverride?): Pair<List<UUID>, List<UUID>> {
            val prefetched = mutableListOf<UUID>()
            for (s in specs) {
                val tex = resolveFilamentSpotProjectorTextureId(s.projectionTexture, override) ?: continue
                prefetched += tex
            }
            val candidates = mutableListOf<ProjectorCandidate>()
            for (s in specs) {
                if (!s.isSpot) continue
                val effectiveTex = resolveFilamentSpotProjectorTextureId(s.projectionTexture, override) ?: continue
                val effectiveSpec = if (effectiveTex == s.projectionTexture) s else s.copy(projectionTexture = effectiveTex)
                candidates += ProjectorCandidate(effectiveSpec, image, Quat.IDENTITY, Vec3(2f, 4f, 6f))
            }
            val bound = selectBoundProjectors(
                candidates = candidates,
                maxProjectors = 2,
                textureWidth = { 256 },
            )
            return prefetched to bound.map { it.texture }
        }

        // 1. Unrestricted: prefetches and selects original gobo texture; plain spot stays skipped.
        val (unrestrictedPrefetch, unrestrictedBound) = runFilamentProjectorPass(null)
        assertEquals(listOf(goboTex), unrestrictedPrefetch)
        assertEquals(listOf(goboTex), unrestrictedBound)

        // 2. Blank @camtextures: skips prefetching and projector selection completely.
        val (blankPrefetch, blankBound) = runFilamentProjectorPass(RlvaCameraTextureOverride(active = true, textureId = null))
        assertTrue("Blank @camtextures must not prefetch spotlight gobos", blankPrefetch.isEmpty())
        assertTrue("Blank @camtextures must not bind spotlight projectors", blankBound.isEmpty())

        // 3. UUID @camtextures: prefetches and binds override texture only for textured spots, not plain spots.
        val (uuidPrefetch, uuidBound) = runFilamentProjectorPass(RlvaCameraTextureOverride(active = true, textureId = overrideTex))
        assertEquals(listOf(overrideTex), uuidPrefetch)
        assertEquals(listOf(overrideTex), uuidBound)
        assertNull(resolveFilamentSpotProjectorTextureId(null, RlvaCameraTextureOverride(active = true, textureId = overrideTex)))

        // 4. Release restores original gobo texture.
        val (releasedPrefetch, releasedBound) = runFilamentProjectorPass(RlvaCameraTextureOverride(active = false))
        assertEquals(listOf(goboTex), releasedPrefetch)
        assertEquals(listOf(goboTex), releasedBound)
    }
}
