package app.linkpoint.viewer.world

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.login.Grid
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedAlphaKind
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.OutfitAppearanceSnapshotCodec
import app.linkpoint.viewer.data.SnapshotAttachment
import app.linkpoint.viewer.data.SnapshotQuat
import app.linkpoint.viewer.data.SnapshotVec3
import app.linkpoint.viewer.world.shared.TextureColorSpace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

/**
 * Behavioral unit tests for legacy `RenderMaterials` embedding in [OutfitAppearanceSnapshot],
 * offline face alpha/map resolution in [resolveOfflineAttachmentFace], and auxiliary texture
 * budget prioritization in [OfflineDressingRoomAssetLoader].
 */
class OfflineDressingRoomLegacyMaterialTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun snapshotCaptureCodecReferencedAssetsAndBoundsPreserveLegacyMaterials() {
        val sourceScene = SceneStore()
        val avatarId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val meshId = UUID.randomUUID()
        val diffuseTexId = UUID.randomUUID()
        val sharedDiffuseAndNormId = UUID.randomUUID()
        val hairMatId = UUID.randomUUID()
        val jacketMatId = UUID.randomUUID()
        val hudMatId = UUID.randomUUID()
        val normTexId = UUID.randomUUID()
        val specTexId = UUID.randomUUID()

        val avatarObj = SimObject(
            localId = 10L,
            fullId = avatarId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.45f, 0.6f, 1.85f),
        )
        sourceScene.putObject(avatarObj)
        val _ = sourceScene.applyAvatarAppearance(
            avatarId = avatarId,
            textureEntryBytes = ByteArray(0),
            visualParams = byteArrayOf(1, 2),
            appearanceVersion = 1,
            cofVersion = 1,
            hoverHeight = Vec3.ZERO,
        )

        val hairAttachment = SimObject(
            localId = 20L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            attachmentPoint = 2,
            sculpt = SculptInfo(meshId, 5),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = diffuseTexId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                    materialId = hairMatId,
                ),
                faces = mapOf(
                    1 to FaceAppearance(
                        textureId = sharedDiffuseAndNormId,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                        materialId = jacketMatId,
                    ),
                ),
            ),
        )
        val hudAttachment = SimObject(
            localId = 30L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            attachmentPoint = 31,
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = diffuseTexId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                    materialId = hudMatId,
                ),
                faces = emptyMap(),
            ),
        )
        sourceScene.putObject(hairAttachment)
        sourceScene.putObject(hudAttachment)

        val hairLegacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = normTexId,
            normTransform = TextureTransform(0.25f, -0.125f, 2f, 3f, 0.5f),
            specMap = specTexId,
            specTransform = TextureTransform(-0.1f, 0.2f, 1.5f, 1.5f, -0.25f),
            specColorR = 0.9f,
            specColorG = 0.7f,
            specColorB = 0.5f,
            specColorA = 0.8f,
            specExp = 120,
            envIntensity = 42,
        )
        val jacketLegacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
            normMap = sharedDiffuseAndNormId,
        )
        val lookupMap = mapOf(
            hairMatId to hairLegacyMat,
            jacketMatId to jacketLegacyMat,
            hudMatId to LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.NONE),
        )

        val snapshot = OutfitAppearanceSnapshot.captureFromScene(
            folderId = folderId,
            gridKey = Grid.AGNI.key,
            selfAvatar = avatarObj,
            appearance = sourceScene.avatarAppearance(avatarId),
            scene = sourceScene,
            capturedAtMs = 1_700_000_555_000L,
            legacyMaterialLookup = lookupMap::get,
        )
        assertNotNull(snapshot)
        assertEquals(setOf(hairMatId, jacketMatId), snapshot!!.legacyMaterials.keys)
        assertFalse(hudMatId in snapshot.legacyMaterials)

        val decoded = OutfitAppearanceSnapshotCodec.decode(OutfitAppearanceSnapshotCodec.encode(snapshot))
        assertNotNull(decoded)
        assertEquals(snapshot, decoded)
        assertEquals(snapshot.hashCode(), decoded!!.hashCode())

        val refs = decoded.referencedAssets()
        assertTrue(normTexId in refs.auxiliaryPbrTextureIds)
        assertTrue(specTexId in refs.auxiliaryPbrTextureIds)
        assertFalse(diffuseTexId in refs.auxiliaryPbrTextureIds)
        assertFalse(sharedDiffuseAndNormId in refs.auxiliaryPbrTextureIds)

        // Legacy v1 JSON lacking legacyMaterials decodes cleanly.
        val v1Json = """
            {
              "v": 1,
              "folderId": "$folderId",
              "gridKey": "agni",
              "capturedAtMs": 1700000123456,
              "avatarId": "$avatarId",
              "avatarScale": [0.45, 0.6, 1.85],
              "appearanceVersion": 1,
              "cofVersion": 0,
              "hoverHeight": [0.0, 0.0, 0.0],
              "attachments": []
            }
        """.trimIndent()
        val decodedV1 = OutfitAppearanceSnapshotCodec.decode(v1Json)
        assertNotNull(decodedV1)
        assertTrue(decodedV1!!.legacyMaterials.isEmpty())

        // Bounded serialization cap enforces MAX_SNAPSHOT_LEGACY_MATERIALS.
        val oversized = LinkedHashMap<UUID, LegacyMaterial>()
        repeat(OutfitAppearanceSnapshot.MAX_SNAPSHOT_LEGACY_MATERIALS + 16) { idx ->
            oversized[UUID(0L, (idx + 1).toLong())] = LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.MASK)
        }
        val decodedBounded = OutfitAppearanceSnapshotCodec.decode(
            OutfitAppearanceSnapshotCodec.encode(snapshot.copy(legacyMaterials = oversized)),
        )
        assertNotNull(decodedBounded)
        assertEquals(OutfitAppearanceSnapshot.MAX_SNAPSHOT_LEGACY_MATERIALS, decodedBounded!!.legacyMaterials.size)
    }

    @Test
    fun resolveOfflineAttachmentFaceRoutesLegacyAlphaModesMapsAndEnforcesGltfPrecedence() {
        val diffuseTexId = UUID.randomUUID()
        val transparentDiffuseTexId = UUID.randomUUID()
        val legacyNormId = UUID.randomUUID()
        val legacySpecId = UUID.randomUUID()
        val gltfNormId = UUID.randomUUID()
        val gltfMrId = UUID.randomUUID()
        val legacyMatId = UUID.randomUUID()

        val decodedTextures = mapOf(
            diffuseTexId to TextureData(
                width = 4,
                height = 4,
                hasAlpha = true,
                levels = listOf(ByteArray(4 * 4 * 4) { 0x80.toByte() }),
                isFullyTransparent = false,
                isTopDown = true,
            ),
            transparentDiffuseTexId to TextureData(
                width = 4,
                height = 4,
                hasAlpha = true,
                levels = listOf(ByteArray(4 * 4 * 4) { 0 }),
                isFullyTransparent = true,
                isTopDown = true,
            ),
        )

        val normTransform = TextureTransform(0.1f, 0.2f, 2f, 3f, 0.5f)
        val specTransform = TextureTransform(-0.2f, 0.3f, 4f, 4f, 0.25f)
        val maskMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = legacyNormId,
            normTransform = normTransform,
            specMap = legacySpecId,
            specTransform = specTransform,
        )
        val faceApp = FaceAppearance(
            textureId = diffuseTexId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            materialId = legacyMatId,
        )
        val transparentFaceApp = faceApp.copy(textureId = transparentDiffuseTexId)

        assertEquals(maskMat, resolveOfflineAttachmentLegacyMaterial(faceApp, mapOf(legacyMatId to maskMat)))
        assertNull(resolveOfflineAttachmentLegacyMaterial(faceApp.copy(materialId = FaceAppearance.NULL_ID), mapOf(legacyMatId to maskMat)))

        val maskDecision = resolveOfflineAttachmentFace(
            faceApp = faceApp,
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            legacyMaterial = maskMat,
        )
        assertEquals(ResolvedAlphaKind.MASK, maskDecision.resolvedAlpha.kind)
        assertEquals(128f / 255f, maskDecision.resolvedAlpha.alphaCutoff, 1e-5f)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, maskDecision.shader)
        assertEquals(legacyNormId, maskDecision.normalTextureId)
        assertEquals(legacySpecId, maskDecision.mrTextureId)
        assertTrue(maskDecision.legacyNormalUv)
        assertFalse(maskDecision.emissiveMask)
        assertEquals(normTransform, maskDecision.effectivePbr?.transforms?.get(TextureSlot.NORMAL))
        assertEquals(specTransform, maskDecision.effectivePbr?.legacySpecular?.specTransform)

        val noneDecision = resolveOfflineAttachmentFace(
            faceApp = transparentFaceApp,
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            legacyMaterial = LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.NONE),
        )
        assertFalse(noneDecision.isHidden)
        assertEquals(ResolvedAlphaKind.OPAQUE, noneDecision.resolvedAlpha.kind)
        assertFalse(noneDecision.emissiveMask)

        val emissiveDecision = resolveOfflineAttachmentFace(
            faceApp = transparentFaceApp,
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            legacyMaterial = LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.EMISSIVE),
        )
        assertFalse(emissiveDecision.isHidden)
        assertEquals(ResolvedAlphaKind.OPAQUE, emissiveDecision.resolvedAlpha.kind)
        assertTrue(emissiveDecision.emissiveMask)

        val gltfPbr = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallic = 0.8f,
            roughness = 0.2f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.BLEND,
            alphaCutoff = 0.5f,
            doubleSided = false,
            textures = mapOf(
                TextureSlot.NORMAL to gltfNormId,
                TextureSlot.METALLIC_ROUGHNESS to gltfMrId,
            ),
            transforms = emptyMap(),
        )
        val gltfDecision = resolveOfflineAttachmentFace(
            faceApp = faceApp,
            pbr = gltfPbr,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            legacyMaterial = maskMat,
        )
        assertEquals(ResolvedAlphaKind.BLEND, gltfDecision.resolvedAlpha.kind)
        assertEquals(gltfNormId, gltfDecision.normalTextureId)
        assertEquals(gltfMrId, gltfDecision.mrTextureId)
        assertEquals(gltfPbr, gltfDecision.effectivePbr)
        assertFalse(gltfDecision.legacyNormalUv)
        assertFalse(gltfDecision.emissiveMask)
    }

    @Test
    fun assetLoaderPrioritizesBaseTexturesOverLegacyMapsUnderTightBudget() {
        val cache = AssetCacheManager(tempFolder.newFolder("world_legacy_budget"), initialGridKey = "agni")
        val bomHeadId = UUID.randomUUID()
        val diffuseTexId = UUID.randomUUID()
        val legacyNormId = UUID.randomUUID()
        val legacySpecId = UUID.randomUUID()
        val legacyMatId = UUID.randomUUID()

        val rgba = ByteArray(4 * 4 * 4) { 0x66.toByte() }
        val j2kBytes = J2kEncoder.encode(width = 4, height = 4, components = 4, pixels = rgba).bytes
        cache.textures.put("tex_$bomHeadId", j2kBytes)
        cache.textures.put("tex_$diffuseTexId", j2kBytes)
        cache.textures.put("tex_$legacyNormId", j2kBytes)
        cache.textures.put("tex_$legacySpecId", j2kBytes)

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            bakedSlotTextures = mapOf(AvatarTextureSlots.HEAD_BAKED to bomHeadId),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 100L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2,
                    position = SnapshotVec3.ZERO,
                    rotation = SnapshotQuat.IDENTITY,
                    scale = SnapshotVec3(1f, 1f, 1f),
                    textureEntryBytes = TextureEntry(
                        default = FaceAppearance(
                            textureId = diffuseTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = legacyMatId,
                        ),
                        faces = emptyMap(),
                    ).serialize(),
                ),
            ),
            legacyMaterials = mapOf(
                legacyMatId to LegacyMaterial(
                    diffuseAlphaMode = LegacyAlphaMode.MASK,
                    alphaMaskCutoff = 100,
                    normMap = legacyNormId,
                    specMap = legacySpecId,
                ),
            ),
        )

        val tightLoaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
            snapshot = snapshot,
            gridKey = "agni",
            assetCacheManager = cache,
            maxTextureDim = 64,
            maxDecodedBytes = 128L,
        )
        assertTrue(bomHeadId in tightLoaded.textures)
        assertTrue(diffuseTexId in tightLoaded.textures)
        assertFalse(legacyNormId in tightLoaded.textures)
        assertFalse(legacySpecId in tightLoaded.textures)
        assertEquals(setOf(legacyNormId, legacySpecId), tightLoaded.nonEssentialPbrTextureIds)

        val keys = collectDressingRoomTextureKeys(snapshot, emptyMap()).toList()
        val diffuseIdx = keys.indexOf(DressingRoomTextureKey(diffuseTexId, TextureColorSpace.SRGB))
        val normIdx = keys.indexOf(DressingRoomTextureKey(legacyNormId, TextureColorSpace.LINEAR))
        val specIdx = keys.indexOf(DressingRoomTextureKey(legacySpecId, TextureColorSpace.LINEAR))
        assertTrue(diffuseIdx >= 0)
        assertTrue(normIdx > diffuseIdx)
        assertTrue(specIdx > diffuseIdx)
    }
}
