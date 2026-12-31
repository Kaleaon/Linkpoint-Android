package app.linkpoint.core.benchmark

import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.net.Msg
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterialCodec
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.ObjectChange
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class CanonicalLoopbackEngineTest {

    @Test
    fun allCanonicalTiersEmitExactCanonicalObjectAndAssetCounts() {
        for (tier in CanonicalWorkloads.tiers) {
            val engine = CanonicalLoopbackEngine(tierSpec = tier)
            assertEquals("Tier '${tier.id}' region count", tier.regionCount, engine.regions.size)

            val region = engine.regions.first()
            assertEquals(tier.textureBudgetPerRegion, region.primTextureIds.size)
            assertEquals(tier.pbrMaterialCount, region.pbrMaterialIds.size)
            assertEquals(tier.textureDimensions.toSet(), region.primTextureDimensions.toSet())

            val plan = engine.buildRegionScene(region)
            assertEquals(
                "Tier '${tier.id}' object update count",
                CanonicalLoopbackEngine.expectedRegionObjectCount(tier),
                plan.objectUpdateCount,
            )
            assertEquals("Tier '${tier.id}' animesh count", tier.animeshCount, plan.animeshObjectCount)
            assertEquals("Tier '${tier.id}' particle count", tier.particleEmitterCount, plan.particleObjectCount)
            assertEquals(
                "Tier '${tier.id}' avatar appearance count",
                tier.remoteAvatarCount + 1,
                plan.avatarAppearancePacketCount,
            )
            assertEquals(
                "Tier '${tier.id}' avatar animation count",
                tier.remoteAvatarCount + 1,
                plan.avatarAnimationPacketCount,
            )

            // Decode every ObjectUpdate packet and verify canonical geometry counts.
            var rootPrimCount = 0
            var childPrimCount = 0
            var meshCount = 0
            var rootMeshCount = 0
            var sculptCount = 0
            var animeshCount = 0
            var particleCount = 0
            var avatarCount = 0
            var attachmentCount = 0

            for (pkt in plan.packets) {
                if (pkt.id != Msg.ObjectUpdate) continue
                val changes = ObjectDecoder.decode(pkt.id, pkt.body)
                assertEquals(1, changes.size)
                val obj = (changes.first() as ObjectChange.Full).obj
                if (obj.pcode == PCode.AVATAR) {
                    avatarCount += 1
                    continue
                }
                if (obj.attachmentPoint != 0) {
                    attachmentCount += 1
                    continue
                }
                if (obj.parentId == 0L) {
                    rootPrimCount += 1
                } else {
                    childPrimCount += 1
                }
                if (obj.sculpt?.kind == SculptKind.MESH) {
                    meshCount += 1
                    if (obj.parentId == 0L) rootMeshCount += 1
                } else if (obj.sculpt != null) {
                    sculptCount += 1
                }
                if (obj.isAnimesh) animeshCount += 1
                if (obj.particles != null) particleCount += 1
            }

            assertEquals("Tier '${tier.id}' rootPrimCount", tier.rootPrimCount, rootPrimCount)
            assertEquals("Tier '${tier.id}' linksetChildPrimCount", tier.linksetChildPrimCount, childPrimCount)
            assertEquals("Tier '${tier.id}' totalPrimCount", tier.totalPrimCount, rootPrimCount + childPrimCount)
            assertEquals("Tier '${tier.id}' meshCount", tier.meshCount, meshCount)
            assertEquals("Tier '${tier.id}' rootMeshCount", tier.rootMeshCount, rootMeshCount)
            assertEquals("Tier '${tier.id}' sculptCount", tier.sculptCount, sculptCount)
            assertEquals("Tier '${tier.id}' animeshCount", tier.animeshCount, animeshCount)
            assertEquals("Tier '${tier.id}' particleEmitterCount", tier.particleEmitterCount, particleCount)
            assertEquals("Tier '${tier.id}' avatarCount", tier.remoteAvatarCount + 1, avatarCount)
            assertEquals("Tier '${tier.id}' attachmentCount", tier.remoteAvatarCount, attachmentCount)

            if (tier.terseUpdateIntervalMs > 0L) {
                assertTrue("Tier '${tier.id}' should resolve terse update targets", plan.dynamicTargets.isNotEmpty())
                val tersePackets = engine.encodeTerseUpdateStep(region, plan.dynamicTargets, step = 1)
                assertEquals(plan.dynamicTargets.size, tersePackets.size)
                for (terse in tersePackets) {
                    assertEquals(Msg.ImprovedTerseObjectUpdate, terse.id)
                    val decoded = ObjectDecoder.decode(terse.id, terse.body)
                    assertEquals(1, decoded.size)
                    assertTrue(decoded.first() is ObjectChange.Motion)
                }
            } else {
                assertTrue("Tier '${tier.id}' should have no terse targets", plan.dynamicTargets.isEmpty())
            }
        }
    }

    @Test
    fun multiRegionLocalIdsNeverCollideAcrossTwentyRegions() {
        for (tier in CanonicalWorkloads.tiers) {
            val engine = CanonicalLoopbackEngine(tierSpec = tier, regionCount = 20)
            val seenNonAgentIds = HashSet<Long>()
            for (region in engine.regions) {
                val plan = engine.buildRegionScene(region)
                val nonAgentIds = plan.assignedLocalIds.filter { it != CanonicalLoopbackEngine.LOCAL_AGENT_LOCAL_ID }
                assertEquals(
                    "Tier '${tier.id}' region ${region.index} has duplicate local IDs within region",
                    nonAgentIds.size,
                    nonAgentIds.toSet().size,
                )
                for (id in nonAgentIds) {
                    assertTrue(
                        "Tier '${tier.id}' region ${region.index} localId=$id collided with another region",
                        seenNonAgentIds.add(id),
                    )
                }
            }
        }
    }

    @Test
    fun assetsDecodeCleanlyForJ2kMeshesMaterialsAndBomVisualParams() {
        val denseTier = CanonicalWorkloads.tierById(CanonicalWorkloads.DENSE_PBR_ID)
        val engine = CanonicalLoopbackEngine(tierSpec = denseTier)
        val region = engine.regions.first()

        // Verify mixed texture dimensions decode cleanly.
        val tex0 = engine.resolveTexturePayload(region.primTextureIds[0])
        val tex1 = engine.resolveTexturePayload(region.primTextureIds[1])
        assertNotNull(tex0)
        assertNotNull(tex1)
        val img0 = J2kDecoder.decode(tex0!!)
        val img1 = J2kDecoder.decode(tex1!!)
        assertEquals(256, img0.width)
        assertEquals(512, img1.width)

        // Verify static and rigged multi-LOD LLMesh decode cleanly.
        val staticPayload = engine.resolveMeshPayload(region.staticMeshAssetIds.first())!!
        val staticMesh = LlMesh.decode(staticPayload)
        assertTrue(staticMesh.faces.isNotEmpty())
        val riggedPayload = engine.resolveMeshPayload(region.riggedMeshAssetIds.first())!!
        val riggedMesh = LlMesh.decode(riggedPayload)
        assertTrue(riggedMesh.faces.isNotEmpty())
        assertTrue(riggedMesh.hasSkin)
        assertNotNull(riggedMesh.skin)

        // Verify PBR glTF material and Legacy RenderMaterials decode cleanly.
        val pbrBytes = engine.resolvePbrMaterialPayload(region.pbrMaterialIds.first())!!
        val gltf = GltfMaterial.parseAsset(pbrBytes)
        assertTrue(TextureSlot.BASE_COLOR in gltf.textures)
        assertTrue(TextureSlot.NORMAL in gltf.textures)

        val legacyReq = LegacyMaterialCodec.encodeRequest(region.legacyMaterialIds)
        val legacyResp = engine.buildRenderMaterialsResponse(legacyReq)
        val decodedLegacy = LegacyMaterialCodec.decodeResponse(legacyResp)
        assertEquals(region.legacyMaterialIds.size, decodedLegacy.size)

        // Verify BoM wearable visual params on crowded-avatars.
        val crowdedTier = CanonicalWorkloads.tierById(CanonicalWorkloads.CROWDED_AVATARS_ID)
        assertTrue(crowdedTier.usesWearableBakedVisualParams)
        val visualParams = CanonicalLoopbackCodec.buildBomVisualParams(
            textures = region.primTextureIds,
            ownerId = UUID.randomUUID(),
            offset = 1,
        )
        assertEquals(VisualParams.STANDARD_PARAM_COUNT, visualParams.size)
        assertFalse(visualParams.all { it == 128.toByte() })

        // Verify heavy-combined 256/512/1024px J2K textures decode cleanly and expectedSceneAssetsForRegion tracks all assets.
        val heavyTier = CanonicalWorkloads.tierById(CanonicalWorkloads.HEAVY_COMBINED_ID)
        val heavyEngine = CanonicalLoopbackEngine(tierSpec = heavyTier)
        val heavyRegion = heavyEngine.regions.first()
        val decodedWidths = heavyRegion.primTextureIds.take(3).map { texId ->
            val payload = heavyEngine.resolveTexturePayload(texId)
            assertNotNull(payload)
            J2kDecoder.decode(payload!!).width
        }
        assertEquals(listOf(256, 512, 1024), decodedWidths)
        val expectedAssets = heavyEngine.expectedSceneAssetsForRegion(0)
        assertTrue(expectedAssets.textureIds.containsAll(heavyRegion.primTextureIds))
        assertTrue(expectedAssets.meshIds.containsAll(heavyRegion.staticMeshAssetIds))
        assertTrue(expectedAssets.meshIds.containsAll(heavyRegion.riggedMeshAssetIds))
        assertEquals(heavyRegion.pbrMaterialIds.toSet(), expectedAssets.pbrMaterialIds)
        assertEquals(heavyRegion.legacyMaterialIds.toSet(), expectedAssets.legacyMaterialIds)
        assertEquals(0, heavyEngine.pbrMaterialRegionFor(heavyRegion.pbrMaterialIds.first()))
        assertEquals(0, heavyEngine.legacyMaterialRegionFor(heavyRegion.legacyMaterialIds.first()))
    }

    @Test
    fun contractForReturnsMatchingManifestAndTierFingerprint() {
        val manifestSha = CanonicalWorkloads.manifestSha256()
        val fingerprints = CanonicalWorkloads.tierFingerprints()
        for (tier in CanonicalWorkloads.tiers) {
            val contract = CanonicalWorkloads.contractFor(tier.id)
            assertEquals(CanonicalWorkloads.MANIFEST_REPO_PATH, contract.manifest)
            assertEquals(CanonicalWorkloads.SCHEMA_VERSION, contract.schemaVersion)
            assertEquals(tier.id, contract.tierId)
            assertEquals(manifestSha, contract.manifestSha256)
            assertEquals(fingerprints[tier.id], contract.tierFingerprint)
        }
    }

    @Test
    fun teleportChurnFixturePositionsAreFramedAtPortraitAndSquareAspects() {
        val tier = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID)
        val positions = CanonicalLoopbackEngine.fixtureObjectPositions(tier)
        assertEquals(tier.totalPrimCount + tier.remoteAvatarCount, positions.size)

        val avatar = Vec3(122f, 122f, 26f)
        val defaultFrustum = FrustumCuller.fromCamera(CameraRig().resolveMono(avatar), aspect = 0.5f)
        assertTrue(
            "Default avatar-centered view should exclude some canonical soak objects",
            positions.any { !defaultFrustum.intersectsSphere(it, 2f) },
        )

        val center = Vec3(
            (positions.minOf { it.x } + positions.maxOf { it.x }) * 0.5f,
            (positions.minOf { it.y } + positions.maxOf { it.y }) * 0.5f,
            (positions.minOf { it.z } + positions.maxOf { it.z }) * 0.5f,
        )
        val rig = CameraRig()
        rig.focusOn(center, focusDistance = 40f)
        rig.yaw = (Math.PI / 2.0).toFloat()
        rig.pitch = 1.1f
        rig.fovDegrees = 60f
        rig.rollDegrees = 0f

        for (aspect in listOf(0.5f, 1f)) {
            val frustum = FrustumCuller.fromCamera(rig.resolveMono(avatar), aspect = aspect)
            assertTrue(
                "Framed view must include all ${positions.size} teleport-churn objects at aspect $aspect",
                positions.all { frustum.intersectsSphere(it, 0f) },
            )
        }
    }

    @Test
    fun textureDimensionsOverrideCapsServedTexturesAndUncompressedFootprint() {
        val teleportChurnTier = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID)
        val defaultEngine = CanonicalLoopbackEngine(tierSpec = teleportChurnTier, regionCount = 2)
        val constrainedEngine = CanonicalLoopbackEngine(
            tierSpec = teleportChurnTier,
            regionCount = 2,
            textureDimensionsOverride = listOf(128),
        )

        assertEquals(listOf(256, 512), defaultEngine.effectiveTextureDimensions)
        assertEquals(listOf(128), constrainedEngine.effectiveTextureDimensions)

        val defaultRegion = defaultEngine.regions.first()
        val constrainedRegion = constrainedEngine.regions.first()
        assertEquals(listOf(256, 512), defaultRegion.primTextureDimensions.distinct())
        assertEquals(listOf(128), constrainedRegion.primTextureDimensions.distinct())
        assertEquals(128, constrainedRegion.terrainTextureDimension)
        assertEquals(19_398_656L, defaultRegion.uncompressedTotalTextureBytes)
        assertEquals(2_097_152L, constrainedRegion.uncompressedTotalTextureBytes)

        val decodedPrim0 = J2kDecoder.decode(constrainedEngine.resolveTexturePayload(constrainedRegion.primTextureIds[0])!!)
        val decodedPrim1 = J2kDecoder.decode(constrainedEngine.resolveTexturePayload(constrainedRegion.primTextureIds[1])!!)
        val decodedTerrain = J2kDecoder.decode(constrainedEngine.resolveTexturePayload(constrainedRegion.terrainTextureIds[0])!!)
        assertEquals(128, decodedPrim0.width)
        assertEquals(128, decodedPrim1.width)
        assertEquals(128, decodedTerrain.width)
    }

    @Test
    fun allCanonicalTiersAssignEveryRegionPrimTextureAcrossObjectUpdates() {
        for (tier in CanonicalWorkloads.tiers) {
            val engine = CanonicalLoopbackEngine(tierSpec = tier)
            for (region in engine.regions) {
                val plan = engine.buildRegionScene(region)
                val assignedTextures = LinkedHashSet<UUID>()
                for (pkt in plan.packets) {
                    if (pkt.id != Msg.ObjectUpdate) continue
                    val changes = ObjectDecoder.decode(pkt.id, pkt.body)
                    assertEquals(1, changes.size)
                    val obj = (changes.first() as ObjectChange.Full).obj
                    val textures = obj.textures ?: continue
                    assignedTextures += textures.default.textureId
                    for (faceIdx in textures.explicitFaces) {
                        assignedTextures += textures.face(faceIdx).textureId
                    }
                }
                val missingTextures = region.primTextureIds.filterNot { it in assignedTextures }
                assertTrue(
                    "Tier '${tier.id}' region ${region.index} missed ${missingTextures.size}/${region.primTextureIds.size} prim textures: $missingTextures",
                    missingTextures.isEmpty(),
                )
            }
        }
    }

    @Test
    fun buildRegionSceneFailsFastWhenPrimTextureBudgetIsEmpty() {
        val tier = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID)
        val engine = CanonicalLoopbackEngine(tierSpec = tier)
        val emptyTextureRegion = engine.regions.first().copy(primTextureIds = emptyList())
        try {
            val _ = engine.buildRegionScene(emptyTextureRegion)
            throw AssertionError("Expected IllegalArgumentException for empty primTextureIds")
        } catch (_: IllegalArgumentException) {
            // Expected fast-fail guard.
        }
    }
}
