package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.login.Grid
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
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
        val normIdx = keys.indexOf(DressingRoomTextureKey(legacyNormId, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL))
        val specIdx = keys.indexOf(DressingRoomTextureKey(legacySpecId, TextureColorSpace.LINEAR))
        assertTrue(diffuseIdx >= 0)
        assertTrue(normIdx > diffuseIdx)
        assertTrue(specIdx > diffuseIdx)
    }

    @Test
    fun resolveOfflineAttachmentFaceInputsUsesSparseFaceIndexAcrossSkippedNoGeometrySlots() {
        val scene = SceneStore()
        val defaultTexId = UUID.randomUUID()
        val skippedFace0TexId = UUID.randomUUID()
        val face1BomBakedTexId = UUID.randomUUID()
        val face3DiffuseTexId = UUID.randomUUID()
        val face3LegacyMatId = UUID.randomUUID()
        val face0LegacyMatId = UUID.randomUUID()
        val face0PbrId = UUID.randomUUID()
        val face1PbrId = UUID.randomUUID()
        val face1OverrideTexId = UUID.randomUUID()
        val face3PbrId = UUID.randomUUID()
        val face3BaseTexId = UUID.randomUUID()
        val face3OverrideEmissiveTexId = UUID.randomUUID()

        val face0LegacyMat = LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.NONE)
        val face3LegacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 140,
        )
        val legacyMaterials = mapOf(
            face0LegacyMatId to face0LegacyMat,
            face3LegacyMatId to face3LegacyMat,
        )
        val gltfMaterials = mapOf(
            face0PbrId to GltfMaterial(
                metallicFactor = 0.9f,
                roughnessFactor = 0.1f,
                alphaMode = AlphaMode.OPAQUE,
            ),
            face1PbrId to GltfMaterial(
                metallicFactor = 0.2f,
                roughnessFactor = 0.7f,
                alphaMode = AlphaMode.MASK,
                alphaCutoff = 0.4f,
            ),
            face3PbrId to GltfMaterial(
                metallicFactor = 0.6f,
                roughnessFactor = 0.3f,
                alphaMode = AlphaMode.BLEND,
                textures = mapOf(TextureSlot.BASE_COLOR to face3BaseTexId),
            ),
        )

        val defaultFace = FaceAppearance(
            textureId = defaultTexId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val attachment = SimObject(
            localId = 42L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            attachmentPoint = 2,
            textures = TextureEntry(
                default = defaultFace,
                faces = mapOf(
                    // Skipped NoGeometry slot 0 — must NOT be picked when sparse faceIndex is 1.
                    0 to FaceAppearance(
                        textureId = skippedFace0TexId,
                        color = floatArrayOf(1f, 0f, 0f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                        materialId = face0LegacyMatId,
                    ),
                    // Renderable sparse faceIndex 1 (compacted list position 0): BoM upper texture + PBR.
                    1 to FaceAppearance(
                        textureId = AvatarTextureSlots.BOM_UPPER,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                    // Renderable sparse faceIndex 3 (compacted list position 1): diffuse + legacy + PBR + override.
                    3 to FaceAppearance(
                        textureId = face3DiffuseTexId,
                        color = floatArrayOf(0.8f, 0.9f, 1f, 1f),
                        repeatU = 2f,
                        repeatV = 2f,
                        glow = 0.25f,
                        materialId = face3LegacyMatId,
                    ),
                ),
            ),
            materialIds = listOf(
                face0PbrId,
                face1PbrId,
                FaceAppearance.NULL_ID,
                face3PbrId,
            ),
        )
        scene.putObject(attachment)
        scene.setLocalFaceOverride(
            localId = attachment.localId,
            faceIndex = 1,
            override = MaterialOverride(
                textures = listOf(face1OverrideTexId),
                roughnessFactor = 0.55f,
            ),
        )
        scene.setLocalFaceOverride(
            localId = attachment.localId,
            faceIndex = 3,
            override = MaterialOverride(
                textures = listOf(null, null, null, face3OverrideEmissiveTexId),
                doubleSided = true,
            ),
        )

        // Sparse faceIndex 1 (would wrongly read slot 0 if indexed by compacted list index 0).
        val face1Inputs = resolveOfflineAttachmentFaceInputs(
            obj = attachment,
            faceIndex = 1,
            scene = scene,
            materials = gltfMaterials,
            legacyMaterials = legacyMaterials,
        )
        assertEquals(AvatarTextureSlots.BOM_UPPER, face1Inputs.faceApp.textureId)
        assertNull(face1Inputs.legacyMaterial)
        assertNotNull(face1Inputs.pbr)
        assertEquals(0.2f, face1Inputs.pbr!!.metallic, 1e-5f)
        assertEquals(0.55f, face1Inputs.pbr.roughness, 1e-5f)
        assertEquals(AlphaMode.MASK, face1Inputs.pbr.alphaMode)
        assertEquals(face1OverrideTexId, face1Inputs.pbr.textures[TextureSlot.BASE_COLOR])

        // Verify BoM base texture resolution for sparse faceIndex 1 when no PBR base color overrides it.
        val face1BomDecision = resolveOfflineAttachmentFace(
            faceApp = face1Inputs.faceApp,
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            bakedSlotTextures = mapOf(AvatarTextureSlots.UPPER_BAKED to face1BomBakedTexId),
            legacyMaterial = face1Inputs.legacyMaterial,
        )
        assertEquals(face1BomBakedTexId, face1BomDecision.baseTextureId)

        // Sparse faceIndex 3 (would wrongly read slot 1 if indexed by compacted list index 1).
        val face3Inputs = resolveOfflineAttachmentFaceInputs(
            obj = attachment,
            faceIndex = 3,
            scene = scene,
            materials = gltfMaterials,
            legacyMaterials = legacyMaterials,
        )
        assertEquals(face3DiffuseTexId, face3Inputs.faceApp.textureId)
        assertEquals(face3LegacyMat, face3Inputs.legacyMaterial)
        assertNotNull(face3Inputs.pbr)
        assertEquals(0.6f, face3Inputs.pbr!!.metallic, 1e-5f)
        assertEquals(0.3f, face3Inputs.pbr.roughness, 1e-5f)
        assertEquals(AlphaMode.BLEND, face3Inputs.pbr.alphaMode)
        assertTrue(face3Inputs.pbr.doubleSided)
        assertEquals(face3BaseTexId, face3Inputs.pbr.textures[TextureSlot.BASE_COLOR])
        assertEquals(face3OverrideEmissiveTexId, face3Inputs.pbr.textures[TextureSlot.EMISSIVE])

        // Out-of-range faceIndex beyond materialIds.lastIndex and absent from textures.faces falls back cleanly.
        val outOfRangeInputs = resolveOfflineAttachmentFaceInputs(
            obj = attachment,
            faceIndex = 7,
            scene = scene,
            materials = gltfMaterials,
            legacyMaterials = legacyMaterials,
        )
        assertEquals(defaultFace, outOfRangeInputs.faceApp)
        assertNull(outOfRangeInputs.pbr)
        assertNull(outOfRangeInputs.legacyMaterial)

        // Attachment with null textures and negative/out-of-range faceIndex falls back to DEFAULT_OFFLINE_FACE_APPEARANCE.
        val bareAttachment = attachment.copy(localId = 43L, textures = null, materialIds = emptyList())
        scene.putObject(bareAttachment)
        val bareInputs = resolveOfflineAttachmentFaceInputs(
            obj = bareAttachment,
            faceIndex = 5,
            scene = scene,
            materials = gltfMaterials,
            legacyMaterials = legacyMaterials,
        )
        assertEquals(DEFAULT_OFFLINE_FACE_APPEARANCE, bareInputs.faceApp)
        assertNull(bareInputs.pbr)
        assertNull(bareInputs.legacyMaterial)
    }

    @Test
    fun resolveOfflineAttachmentFaceFollowsFourStepPbrPrecedenceAndSkinRoughnessFallback() {
        val diffuseTexId = UUID.randomUUID()
        val bakedUpperId = UUID.randomUUID()
        val bakedSlotTextures = mapOf(AvatarTextureSlots.UPPER_BAKED to bakedUpperId)

        val baseFace = FaceAppearance(
            textureId = diffuseTexId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            shininess = 2,
        )
        val legacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.NONE,
            specExp = 180,
            envIntensity = 40,
        )
        val gltfPbr = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallic = 0.75f,
            roughness = 0.25f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.OPAQUE,
            alphaCutoff = 0.5f,
            doubleSided = false,
            textures = emptyMap(),
            transforms = emptyMap(),
        )

        // 1. Explicit glTF PBR beats LegacyMaterial, FaceAppearance.shininess, and skin fallback.
        val pbrDecision = resolveOfflineAttachmentFace(
            faceApp = baseFace.copy(textureId = AvatarTextureSlots.BOM_UPPER),
            pbr = gltfPbr,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            bakedSlotTextures = bakedSlotTextures,
            legacyMaterial = legacyMat,
            isRigged = true,
        )
        assertEquals(gltfPbr, pbrDecision.effectivePbr)

        // 2. LegacyMaterial beats FaceAppearance.shininess and skin fallback.
        val expectedLegacyPbr = legacyMat.toDielectricPbr()
        val legacyDecision = resolveOfflineAttachmentFace(
            faceApp = baseFace.copy(textureId = AvatarTextureSlots.BOM_UPPER),
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            bakedSlotTextures = bakedSlotTextures,
            legacyMaterial = legacyMat,
            isRigged = true,
        )
        assertNotNull(legacyDecision.effectivePbr)
        assertEquals(expectedLegacyPbr.metallic, legacyDecision.effectivePbr!!.metallic, 1e-6f)
        assertEquals(expectedLegacyPbr.roughness, legacyDecision.effectivePbr.roughness, 1e-6f)
        assertEquals(expectedLegacyPbr.legacySpecular, legacyDecision.effectivePbr.legacySpecular)

        // 3. FaceAppearance.shininess (1..3) maps via LegacySurfaceMaterial and beats skin/prim fallback.
        for (shininess in 1..3) {
            val expectedShinyPbr = LegacySurfaceMaterial.toDielectricPbr(shininess)!!
            val shinyDecision = resolveOfflineAttachmentFace(
                faceApp = baseFace.copy(textureId = AvatarTextureSlots.BOM_UPPER, shininess = shininess),
                pbr = null,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = emptyMap(),
                bakedSlotTextures = bakedSlotTextures,
                legacyMaterial = null,
                isRigged = true,
            )
            assertNotNull(shinyDecision.effectivePbr)
            assertEquals(expectedShinyPbr.metallic, shinyDecision.effectivePbr!!.metallic, 1e-6f)
            assertEquals(expectedShinyPbr.roughness, shinyDecision.effectivePbr.roughness, 1e-6f)
            assertNull(shinyDecision.effectivePbr.legacySpecular)
        }

        // 4a. Non-PBR BoM face with shininess = 0 falls back to AVATAR_SKIN_PBR (roughness = 0.78f).
        val bomFallbackDecision = resolveOfflineAttachmentFace(
            faceApp = baseFace.copy(textureId = AvatarTextureSlots.BOM_UPPER, shininess = 0),
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            bakedSlotTextures = bakedSlotTextures,
            legacyMaterial = null,
            isRigged = false,
        )
        assertEquals(LitMaterial.AVATAR_SKIN_PBR, bomFallbackDecision.effectivePbr)

        // 4b. Non-PBR rigged non-BoM face with shininess = 0 falls back to AVATAR_SKIN_PBR.
        val riggedFallbackDecision = resolveOfflineAttachmentFace(
            faceApp = baseFace.copy(textureId = diffuseTexId, shininess = 0),
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            legacyMaterial = null,
            isRigged = true,
        )
        assertEquals(LitMaterial.AVATAR_SKIN_PBR, riggedFallbackDecision.effectivePbr)

        // 4c. Static non-PBR non-BoM face with shininess = 0 falls back to LEGACY_PRIM_PBR (roughness = 0.85f).
        val staticFallbackDecision = resolveOfflineAttachmentFace(
            faceApp = baseFace.copy(textureId = diffuseTexId, shininess = 0),
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            legacyMaterial = null,
            isRigged = false,
        )
        assertEquals(LitMaterial.LEGACY_PRIM_PBR, staticFallbackDecision.effectivePbr)
    }

    @Test
    fun resolveOfflineAttachmentFaceComputesUseBomSkinSubsurfaceAcrossSlotsAndExclusions() {
        val bakedTexId = UUID.randomUUID()
        val bakedSlots = mapOf(
            AvatarTextureSlots.HEAD_BAKED to bakedTexId,
            AvatarTextureSlots.UPPER_BAKED to bakedTexId,
            AvatarTextureSlots.LOWER_BAKED to bakedTexId,
            AvatarTextureSlots.LEFTARM_BAKED to bakedTexId,
            AvatarTextureSlots.LEFTLEG_BAKED to bakedTexId,
            AvatarTextureSlots.EYES_BAKED to bakedTexId,
            AvatarTextureSlots.HAIR_BAKED to bakedTexId,
            AvatarTextureSlots.SKIRT_BAKED to bakedTexId,
            AvatarTextureSlots.AUX1_BAKED to bakedTexId,
        )

        fun faceFor(
            textureId: UUID,
            fullbright: Boolean = false,
            shininess: Int = 0,
        ): FaceAppearance = FaceAppearance(
            textureId = textureId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            fullbright = fullbright,
            shininess = shininess,
        )

        val skinBomUuids = listOf(
            AvatarTextureSlots.BOM_HEAD,
            AvatarTextureSlots.BOM_UPPER,
            AvatarTextureSlots.BOM_LOWER,
            AvatarTextureSlots.BOM_LEFTARM,
            AvatarTextureSlots.BOM_LEFTLEG,
        )
        for (bomUuid in skinBomUuids) {
            val decision = resolveOfflineAttachmentFace(
                faceApp = faceFor(bomUuid),
                pbr = null,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = emptyMap(),
                bakedSlotTextures = bakedSlots,
                isRigged = true,
            )
            assertTrue("Expected useBomSkinSubsurface=true for skin BoM slot $bomUuid", decision.useBomSkinSubsurface)
        }

        val nonSkinBomUuids = listOf(
            AvatarTextureSlots.BOM_EYES,
            AvatarTextureSlots.BOM_HAIR,
            AvatarTextureSlots.BOM_SKIRT,
            AvatarTextureSlots.BOM_AUX1,
        )
        for (bomUuid in nonSkinBomUuids) {
            val decision = resolveOfflineAttachmentFace(
                faceApp = faceFor(bomUuid),
                pbr = null,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = emptyMap(),
                bakedSlotTextures = bakedSlots,
                isRigged = true,
            )
            assertFalse("Expected useBomSkinSubsurface=false for non-skin BoM slot $bomUuid", decision.useBomSkinSubsurface)
        }

        // Non-BoM rigged face must not enable BoM skin subsurface.
        assertFalse(
            resolveOfflineAttachmentFace(
                faceApp = faceFor(UUID.randomUUID()),
                pbr = null,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = emptyMap(),
                bakedSlotTextures = bakedSlots,
                isRigged = true,
            ).useBomSkinSubsurface,
        )

        // Fullbright and explicit PBR must disable BoM skin subsurface, while legacy shininess and
        // LegacyMaterial remain eligible (alpha-blended legacy materials still route to BLEND_LIT).
        assertFalse(
            resolveOfflineAttachmentFace(
                faceApp = faceFor(AvatarTextureSlots.BOM_HEAD, fullbright = true),
                pbr = null,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = emptyMap(),
                bakedSlotTextures = bakedSlots,
                isRigged = true,
            ).useBomSkinSubsurface,
        )
        assertTrue(
            resolveOfflineAttachmentFace(
                faceApp = faceFor(AvatarTextureSlots.BOM_HEAD, shininess = 1),
                pbr = null,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = emptyMap(),
                bakedSlotTextures = bakedSlots,
                isRigged = true,
            ).useBomSkinSubsurface,
        )
        assertFalse(
            resolveOfflineAttachmentFace(
                faceApp = faceFor(AvatarTextureSlots.BOM_HEAD),
                pbr = LitMaterial.AVATAR_SKIN_PBR,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = emptyMap(),
                bakedSlotTextures = bakedSlots,
                isRigged = true,
            ).useBomSkinSubsurface,
        )
        assertTrue(
            resolveOfflineAttachmentFace(
                faceApp = faceFor(AvatarTextureSlots.BOM_HEAD),
                pbr = null,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = emptyMap(),
                bakedSlotTextures = bakedSlots,
                legacyMaterial = LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.NONE),
                isRigged = true,
            ).useBomSkinSubsurface,
        )
        val blendedLegacySkin = resolveOfflineAttachmentFace(
            faceApp = faceFor(AvatarTextureSlots.BOM_HEAD),
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = mapOf(
                bakedTexId to TextureData(
                    width = 4,
                    height = 4,
                    hasAlpha = true,
                    levels = listOf(ByteArray(4 * 4 * 4) { 0x80.toByte() }),
                    isFullyTransparent = false,
                    isTopDown = true,
                ),
            ),
            bakedSlotTextures = bakedSlots,
            legacyMaterial = LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.BLEND),
            isRigged = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.BLEND_LIT, blendedLegacySkin.shader)
    }

    @Test
    fun selectDressingRoomAvatarSkinSubsurfaceMaterialNamesRespectsTierLitSupportAndLoadedSet() {
        val expectedBoth = listOf(
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
            RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
        )

        assertTrue(
            selectDressingRoomAvatarSkinSubsurfaceMaterialNames(
                deviceTier = DeviceTier.CONSTRAINED,
                allowLit = true,
            ).isEmpty(),
        )
        assertEquals(
            expectedBoth,
            selectDressingRoomAvatarSkinSubsurfaceMaterialNames(
                deviceTier = DeviceTier.STANDARD,
                allowLit = true,
            ),
        )
        assertEquals(
            expectedBoth,
            selectDressingRoomAvatarSkinSubsurfaceMaterialNames(
                deviceTier = DeviceTier.HIGH_END,
                allowLit = true,
            ),
        )
        assertTrue(
            selectDressingRoomAvatarSkinSubsurfaceMaterialNames(
                deviceTier = DeviceTier.HIGH_END,
                allowLit = false,
            ).isEmpty(),
        )
        assertEquals(
            listOf(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK),
            selectDressingRoomAvatarSkinSubsurfaceMaterialNames(
                deviceTier = DeviceTier.STANDARD,
                allowLit = true,
                loadedMaterialNames = setOf(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS),
            ),
        )
        assertTrue(
            selectDressingRoomAvatarSkinSubsurfaceMaterialNames(
                deviceTier = DeviceTier.HIGH_END,
                allowLit = true,
                loadedMaterialNames = expectedBoth.toSet(),
            ).isEmpty(),
        )
    }
}
