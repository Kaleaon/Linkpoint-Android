package app.linkpoint.viewer.world

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ResolvedAlphaKind
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.SnapshotAttachment
import app.linkpoint.viewer.data.SnapshotQuat
import app.linkpoint.viewer.data.SnapshotVec3
import app.linkpoint.viewer.world.shared.TextureColorSpace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID
import kotlin.math.sqrt

class OfflineDressingRoomRendererTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun evaluateDressingRoomPreFlightHandlesVulkanGles3Gles2AndInitError() {
        val noVulkan = VulkanCapabilityInfo(
            supported = false,
            hardwareLevel = -1,
            sdkInt = 34,
        )
        val okDecision = evaluateDressingRoomPreFlight(
            vulkanCapability = noVulkan,
            glesMajor = 3,
            glesMinor = 2,
            filamentInitError = null,
        )
        assertTrue(okDecision.isFilamentSupported)

        val unsupportedDecision = evaluateDressingRoomPreFlight(
            vulkanCapability = noVulkan,
            glesMajor = 2,
            glesMinor = 0,
            filamentInitError = null,
        )
        assertFalse(unsupportedDecision.isFilamentSupported)
        assertNotNull(unsupportedDecision.fallbackReason)

        val erroredDecision = evaluateDressingRoomPreFlight(
            vulkanCapability = noVulkan,
            glesMajor = 3,
            glesMinor = 2,
            filamentInitError = IllegalStateException("EGL init failed"),
        )
        assertFalse(erroredDecision.isFilamentSupported)
        assertNotNull(erroredDecision.fallbackReason)
    }

    @Test
    fun cameraStateOrbitsClampsPitchAndZoomAndResetsCleanly() {
        val initial = DressingRoomCameraState()
        val initialEye = initial.eyePosition()
        assertTrue(initialEye.z > 0f)

        val pitchedUp = initial.orbit(deltaX = 50f, deltaY = 10_000f)
        assertTrue(pitchedUp.pitchDeg <= DressingRoomCameraState.MAX_PITCH_DEG + 1e-4f)

        val pitchedDown = pitchedUp.orbit(deltaX = 0f, deltaY = -20_000f)
        assertTrue(pitchedDown.pitchDeg >= DressingRoomCameraState.MIN_PITCH_DEG - 1e-4f)

        val zoomedIn = initial.zoom(100f)
        assertEquals(DressingRoomCameraState.MIN_DISTANCE_METERS, zoomedIn.distanceMeters, 1e-4f)

        val zoomedOut = initial.zoom(0.01f)
        assertEquals(DressingRoomCameraState.MAX_DISTANCE_METERS, zoomedOut.distanceMeters, 1e-4f)

        val invalidZoom = initial.zoom(Float.NaN)
        assertEquals(initial.distanceMeters, invalidZoom.distanceMeters, 1e-5f)
    }

    @Test
    fun poseAndLightingPresetsExposeValidRigOverridesAndStudioLighting() {
        assertTrue(DressingRoomPosePreset.NEUTRAL.resolveBoneOverrides().isEmpty())
        for (preset in DressingRoomPosePreset.entries) {
            val overrides = preset.resolveBoneOverrides()
            if (preset != DressingRoomPosePreset.NEUTRAL) {
                assertTrue("Pose ${preset.name} should provide bone overrides", overrides.isNotEmpty())
            }
        }

        for (light in DressingRoomLightingPreset.entries) {
            assertEquals(3, light.keyDirection.size)
            assertEquals(3, light.fillDirection.size)
            assertEquals(3, light.rimDirection.size)
            assertEquals(4, light.backdropRgba.size)
            assertTrue(light.keyIntensity > 0f)
            assertTrue(light.fillIntensity > 0f)
            assertTrue(light.rimIntensity > 0f)
            val keyLen = sqrt(
                light.keyDirection[0] * light.keyDirection[0] +
                    light.keyDirection[1] * light.keyDirection[1] +
                    light.keyDirection[2] * light.keyDirection[2],
            )
            assertEquals(1f, keyLen, 0.05f)
        }
    }

    @Test
    fun assetLoaderAuditsAndLoadsCachedAssetsStrictlyFromDiskWithoutGridSwitching() {
        val cache = AssetCacheManager(tempFolder.newFolder("asset_cache"), initialGridKey = "agni")
        val cachedTexId = UUID.randomUUID()
        val missingTexId = UUID.randomUUID()
        val missingMeshId = UUID.randomUUID()
        val missingMatId = UUID.randomUUID()

        // Encode a tiny 4x4 RGBA J2K texture into grid "aditi", then switch active grid back to "agni".
        val rgba = ByteArray(4 * 4 * 4) { 0x7F.toByte() }
        val j2kBytes = J2kEncoder.encode(width = 4, height = 4, components = 4, pixels = rgba).bytes
        val _ = cache.switchGrid("aditi")
        cache.textures.put("tex_$cachedTexId", j2kBytes)
        val _ = cache.switchGrid("agni")
        assertEquals("agni", cache.activeGridKey())

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "aditi",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            visualParams = ByteArray(0),
            bakedSlotTextures = mapOf(
                AvatarTextureSlots.HEAD_BAKED to cachedTexId,
                AvatarTextureSlots.UPPER_BAKED to missingTexId,
            ),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 100L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = missingMeshId,
                    sculptType = 5,
                    textureEntryBytes = TextureEntry(
                        default = FaceAppearance(
                            textureId = FaceAppearance.NULL_ID,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        faces = emptyMap(),
                    ).serialize(),
                    materialIds = listOf(missingMatId),
                    primParams = PrimParams(),
                ),
            ),
        )

        // Active grid must remain "agni" after reading from "aditi".
        val audit = OfflineDressingRoomAssetLoader.auditSnapshot(snapshot, "aditi", cache)
        assertEquals("agni", cache.activeGridKey())
        assertEquals(1, audit.totalMeshes)
        assertEquals(0, audit.cachedMeshes)
        assertEquals(2, audit.totalTextures)
        assertEquals(1, audit.cachedTextures)
        assertEquals(1, audit.totalMaterials)
        assertEquals(0, audit.cachedMaterials)
        assertTrue(audit.hasMissingAssets)
        assertEquals(1, audit.totalCached)

        val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(snapshot, "aditi", cache, maxTextureDim = 64)
        assertEquals("agni", cache.activeGridKey())
        assertEquals(1, loaded.textures.size)
        assertNotNull(loaded.textures[cachedTexId])
        assertEquals(4, loaded.textures[cachedTexId]?.width)
        assertEquals(4, loaded.textures[cachedTexId]?.height)

        // Reading a snapshot scoped to "agni" must not see "aditi"'s cached texture.
        val agniAudit = OfflineDressingRoomAssetLoader.auditSnapshot(snapshot.copy(gridKey = "agni"), "agni", cache)
        assertEquals(0, agniAudit.cachedTextures)
    }

    @Test
    fun readyAttachmentFilteringGatesBomClassicSlotHidingOnLoadedMeshes() {
        val loadedMeshId = UUID.randomUUID()
        val missingMeshId = UUID.randomUUID()
        val emptyMeshId = UUID.randomUUID()
        val avatarId = UUID.randomUUID()

        val headBomTe = TextureEntry(
            default = FaceAppearance(
                textureId = AvatarTextureSlots.BOM_HEAD,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = emptyMap(),
        ).serialize()
        val upperBomTe = TextureEntry(
            default = FaceAppearance(
                textureId = AvatarTextureSlots.BOM_UPPER,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = emptyMap(),
        ).serialize()
        val lowerBomTe = TextureEntry(
            default = FaceAppearance(
                textureId = AvatarTextureSlots.BOM_LOWER,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = emptyMap(),
        ).serialize()
        val eyesBomTe = TextureEntry(
            default = FaceAppearance(
                textureId = AvatarTextureSlots.BOM_EYES,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = emptyMap(),
        ).serialize()

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = avatarId,
            attachments = listOf(
                // Mesh attachment whose LlMesh.Decoded is loaded
                SnapshotAttachment(
                    localId = 101L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = loadedMeshId,
                    sculptType = 5,
                    textureEntryBytes = headBomTe,
                    primParams = PrimParams(),
                ),
                // Mesh attachment missing from disk cache
                SnapshotAttachment(
                    localId = 102L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = missingMeshId,
                    sculptType = 5,
                    textureEntryBytes = upperBomTe,
                    primParams = PrimParams(),
                ),
                // Non-mesh prim attachment (always renderable via PrimVolume)
                SnapshotAttachment(
                    localId = 103L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 3,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = null,
                    sculptType = 0,
                    textureEntryBytes = lowerBomTe,
                    primParams = PrimParams(),
                ),
                // Mesh attachment whose decoded asset has zero faces
                SnapshotAttachment(
                    localId = 104L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 4,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = emptyMeshId,
                    sculptType = 5,
                    textureEntryBytes = eyesBomTe,
                    primParams = PrimParams(),
                ),
            ),
        )

        val scene = SceneStore()
        val hydrated = snapshot.hydrateIntoScene(scene)
        val dummyFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val loadedMeshes = mapOf(
            loadedMeshId to LlMesh.Decoded(lod = "high_lod", faces = listOf(dummyFace), hasSkin = false),
            emptyMeshId to LlMesh.Decoded(lod = "high_lod", faces = emptyList(), hasSkin = false),
        )

        val loadedMeshLocalId = hydrated.attachmentLocalIds[0]
        val primLocalId = hydrated.attachmentLocalIds[2]

        // Before meshes finish loading, only the non-mesh prim attachment is ready.
        val beforeLoadReady = resolveReadyOfflineAttachmentIds(
            scene = scene,
            attachmentLocalIds = hydrated.attachmentLocalIds + 999_999L,
            loadedMeshes = emptyMap(),
        )
        assertEquals(setOf(primLocalId), beforeLoadReady)

        // After loading, loaded mesh + non-mesh prim are ready; missing and empty meshes are excluded.
        val afterLoadReady = resolveReadyOfflineAttachmentIds(
            scene = scene,
            attachmentLocalIds = hydrated.attachmentLocalIds + 999_999L,
            loadedMeshes = loadedMeshes,
        )
        assertEquals(setOf(loadedMeshLocalId, primLocalId), afterLoadReady)

        val attachments = hydrated.attachmentLocalIds.mapNotNull { scene.get(it) }
        val hiddenSlots = AvatarAppearanceResolver.hiddenClassicSlots(
            attachments = attachments,
            readyAttachmentIds = afterLoadReady,
        )
        assertTrue(AvatarTextureSlots.HEAD_BAKED in hiddenSlots)
        assertTrue(AvatarTextureSlots.LOWER_BAKED in hiddenSlots)
        assertFalse(AvatarTextureSlots.UPPER_BAKED in hiddenSlots)
        assertFalse(AvatarTextureSlots.EYES_BAKED in hiddenSlots)
    }

    @Test
    fun assetLoaderPropagatesIsFullyTransparentAndHasAlphaFromDecodedJ2k() {
        val cache = AssetCacheManager(tempFolder.newFolder("alpha_cache"), initialGridKey = "agni")
        val transparentId = UUID.randomUUID()
        val partialAlphaId = UUID.randomUUID()
        val opaqueId = UUID.randomUUID()

        val transparentPixels = ByteArray(4 * 4 * 4) { idx -> if (idx % 4 == 3) 0 else 0x50.toByte() }
        val partialAlphaPixels = ByteArray(4 * 4 * 4) { idx ->
            when {
                idx % 4 != 3 -> 0x60.toByte()
                idx < 4 * 2 * 4 -> 0
                else -> 0xFF.toByte()
            }
        }
        val opaquePixels = ByteArray(4 * 4 * 3) { 0x80.toByte() }

        cache.textures.put("tex_$transparentId", J2kEncoder.encode(4, 4, 4, transparentPixels).bytes)
        cache.textures.put("tex_$partialAlphaId", J2kEncoder.encode(4, 4, 4, partialAlphaPixels).bytes)
        cache.textures.put("tex_$opaqueId", J2kEncoder.encode(4, 4, 3, opaquePixels).bytes)

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            bakedSlotTextures = mapOf(
                AvatarTextureSlots.HEAD_BAKED to transparentId,
                AvatarTextureSlots.UPPER_BAKED to partialAlphaId,
                AvatarTextureSlots.LOWER_BAKED to opaqueId,
            ),
        )

        val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(snapshot, "agni", cache, maxTextureDim = 64)
        val transparentTex = loaded.textures[transparentId]
        val partialTex = loaded.textures[partialAlphaId]
        val opaqueTex = loaded.textures[opaqueId]

        assertNotNull(transparentTex)
        assertTrue(transparentTex!!.hasAlpha)
        assertTrue(transparentTex.isFullyTransparent)

        assertNotNull(partialTex)
        assertTrue(partialTex!!.hasAlpha)
        assertFalse(partialTex.isFullyTransparent)

        assertNotNull(opaqueTex)
        assertFalse(opaqueTex!!.hasAlpha)
        assertFalse(opaqueTex.isFullyTransparent)
    }

    @Test
    fun classicBodyFaceRoutingHonorsBomHidingInvisibleTexturesAndAlphaWearables() {
        val fullyTransparentId = UUID.randomUUID()
        val partialAlphaId = UUID.randomUUID()
        val opaqueId = UUID.randomUUID()
        val decodedTextures = mapOf(
            fullyTransparentId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = true),
            partialAlphaId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = false),
            opaqueId to TextureData(2, 2, hasAlpha = false, levels = listOf(ByteArray(16)), isFullyTransparent = false),
        )

        // BoM hidden slot skips face immediately.
        val bomHidden = resolveOfflineClassicBodyFace(
            isBomHidden = true,
            rawTextureId = opaqueId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
        )
        assertTrue(bomHidden.skip)

        // IMG_INVISIBLE skips classic body face.
        val invisible = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = AvatarTextureSlots.IMG_INVISIBLE,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
        )
        assertTrue(invisible.skip)

        // Full-slot classic alpha wearable (all alpha == 0) skips classic body face.
        val alphaHidden = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = fullyTransparentId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
        )
        assertTrue(alphaHidden.skip)

        // Partial-alpha cutout wearable enables masked = true with 0.5 cutoff.
        val masked = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = partialAlphaId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
        )
        assertFalse(masked.skip)
        assertEquals(partialAlphaId, masked.textureId)
        assertTrue(masked.masked)
        assertEquals(0.5f, masked.cutoff, 1e-5f)

        // Opaque classic baked texture stays unmasked.
        val opaque = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = opaqueId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
        )
        assertFalse(opaque.skip)
        assertEquals(opaqueId, opaque.textureId)
        assertFalse(opaque.masked)
    }

    @Test
    fun attachmentFaceRoutingDispatchesAlphaResolverShadersAndSecondaryPbrBom() {
        val bakedHeadId = UUID.randomUUID()
        val bakedUpperId = UUID.randomUUID()
        val bakedLowerId = UUID.randomUUID()
        val bakedSkirtId = UUID.randomUUID()
        val bakedHairId = UUID.randomUUID()
        val transparentTexId = UUID.randomUUID()
        val partialAlphaTexId = UUID.randomUUID()
        val opaqueTexId = UUID.randomUUID()

        val avatarTe = TextureEntry(
            default = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            faces = mapOf(
                AvatarTextureSlots.HEAD_BAKED to FaceAppearance(bakedHeadId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.UPPER_BAKED to FaceAppearance(bakedUpperId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.LOWER_BAKED to FaceAppearance(bakedLowerId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.SKIRT_BAKED to FaceAppearance(bakedSkirtId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.HAIR_BAKED to FaceAppearance(bakedHairId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            ),
        )
        val appearance = AvatarAppearanceState(
            avatarId = UUID.randomUUID(),
            textures = avatarTe,
            authoritativeTexturesReceived = true,
            authoritativeAppearanceReceived = true,
        )
        val decodedTextures = mapOf(
            transparentTexId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = true),
            partialAlphaTexId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = false),
            opaqueTexId to TextureData(2, 2, hasAlpha = false, levels = listOf(ByteArray(16)), isFullyTransparent = false),
            bakedHeadId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = true),
        )

        fun pbrWith(
            alphaMode: AlphaMode,
            alphaCutoff: Float = 0.5f,
            baseAlpha: Float = 1f,
            textures: Map<TextureSlot, UUID> = emptyMap(),
        ): ResolvedPbr = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, baseAlpha),
            metallic = 0.2f,
            roughness = 0.6f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = alphaMode,
            alphaCutoff = alphaCutoff,
            doubleSided = false,
            textures = textures,
            transforms = emptyMap(),
        )

        val defaultFace = FaceAppearance(opaqueTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)

        // 1. Secondary PBR BoM sentinels resolve across NORMAL, METALLIC_ROUGHNESS, OCCLUSION, and EMISSIVE,
        //    and AlphaMode.MASK routes to MASKED_LIT with the material's alphaCutoff.
        val maskedPbr = pbrWith(
            alphaMode = AlphaMode.MASK,
            alphaCutoff = 0.35f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to partialAlphaTexId,
                TextureSlot.NORMAL to AvatarTextureSlots.BOM_UPPER,
                TextureSlot.METALLIC_ROUGHNESS to AvatarTextureSlots.BOM_LOWER,
                TextureSlot.OCCLUSION to AvatarTextureSlots.BOM_SKIRT,
                TextureSlot.EMISSIVE to AvatarTextureSlots.BOM_HAIR,
            ),
        )
        val maskedDecision = resolveOfflineAttachmentFace(
            faceApp = defaultFace,
            pbr = maskedPbr,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, maskedDecision.shader)
        assertEquals(ResolvedAlphaKind.MASK, maskedDecision.resolvedAlpha.kind)
        assertEquals(0.35f, maskedDecision.resolvedAlpha.alphaCutoff, 1e-5f)
        assertEquals(partialAlphaTexId, maskedDecision.baseTextureId)
        assertEquals(bakedUpperId, maskedDecision.normalTextureId)
        assertEquals(bakedLowerId, maskedDecision.mrTextureId)
        assertEquals(bakedSkirtId, maskedDecision.occlusionTextureId)
        assertEquals(bakedHairId, maskedDecision.emissiveTextureId)

        // 2. AlphaMode.BLEND routes to BLEND_LIT (and UNLIT_BLEND when fullbright or unlit).
        val blendPbr = pbrWith(alphaMode = AlphaMode.BLEND, baseAlpha = 0.6f)
        val blendLitDecision = resolveOfflineAttachmentFace(
            faceApp = defaultFace,
            pbr = blendPbr,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.BLEND_LIT, blendLitDecision.shader)
        assertEquals(0.6f, blendLitDecision.effectiveAlpha, 1e-5f)

        val blendUnlitDecision = resolveOfflineAttachmentFace(
            faceApp = defaultFace.copy(fullbright = true),
            pbr = blendPbr,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND, blendUnlitDecision.shader)

        // 3. Combined faceApp.color[3] * pbr.baseColor[3] <= 0.01 hides the face.
        val hiddenByPbrAlpha = resolveOfflineAttachmentFace(
            faceApp = defaultFace,
            pbr = pbrWith(alphaMode = AlphaMode.BLEND, baseAlpha = 0.005f),
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertTrue(hiddenByPbrAlpha.isHidden)

        // 4. Non-BoM fully transparent texture hides, while BoM fully transparent baked texture stays visible.
        val hiddenNonBom = resolveOfflineAttachmentFace(
            faceApp = FaceAppearance(transparentTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            pbr = null,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertTrue(hiddenNonBom.isHidden)

        val visibleBom = resolveOfflineAttachmentFace(
            faceApp = FaceAppearance(AvatarTextureSlots.BOM_HEAD, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            pbr = null,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertFalse(visibleBom.isHidden)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, visibleBom.shader)
        assertEquals(bakedHeadId, visibleBom.baseTextureId)

        // 5. Unlit fallback routes MASK to UNLIT_MASK and OPAQUE to UNLIT_OPAQUE.
        val unlitMask = resolveOfflineAttachmentFace(
            faceApp = defaultFace,
            pbr = maskedPbr,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = false,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK, unlitMask.shader)
        assertEquals(0.35f, unlitMask.resolvedAlpha.alphaCutoff, 1e-5f)

        val unlitOpaque = resolveOfflineAttachmentFace(
            faceApp = defaultFace,
            pbr = pbrWith(alphaMode = AlphaMode.OPAQUE),
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = false,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE, unlitOpaque.shader)
        assertNull(unlitOpaque.normalTextureId)
    }

    @Test
    fun textureColorSpaceAndUploadSpecDistinguishSrgbAndLinearSlots() {
        assertEquals(TextureColorSpace.SRGB, resolveOfflineTextureColorSpace(TextureSlot.BASE_COLOR))
        assertEquals(TextureColorSpace.SRGB, resolveOfflineTextureColorSpace(TextureSlot.EMISSIVE))
        assertEquals(TextureColorSpace.LINEAR, resolveOfflineTextureColorSpace(TextureSlot.NORMAL))
        assertEquals(TextureColorSpace.LINEAR, resolveOfflineTextureColorSpace(TextureSlot.METALLIC_ROUGHNESS))
        assertEquals(TextureColorSpace.LINEAR, resolveOfflineTextureColorSpace(TextureSlot.OCCLUSION))

        val srgbHw = resolveOfflineTextureUploadSpec(TextureColorSpace.SRGB, srgbFormatSupported = true)
        assertTrue(srgbHw.useSrgbInternalFormat)
        assertFalse(srgbHw.requiresShaderSrgbDecode)

        val srgbFallback = resolveOfflineTextureUploadSpec(TextureColorSpace.SRGB, srgbFormatSupported = false)
        assertFalse(srgbFallback.useSrgbInternalFormat)
        assertTrue(srgbFallback.requiresShaderSrgbDecode)

        val linearWithSrgbHw = resolveOfflineTextureUploadSpec(TextureColorSpace.LINEAR, srgbFormatSupported = true)
        assertFalse(linearWithSrgbHw.useSrgbInternalFormat)
        assertFalse(linearWithSrgbHw.requiresShaderSrgbDecode)

        val linearWithoutSrgbHw = resolveOfflineTextureUploadSpec(TextureColorSpace.LINEAR, srgbFormatSupported = false)
        assertFalse(linearWithoutSrgbHw.useSrgbInternalFormat)
        assertFalse(linearWithoutSrgbHw.requiresShaderSrgbDecode)

        // Same texture UUID in sRGB and linear slots must produce distinct cache keys.
        val sharedId = UUID.randomUUID()
        val srgbKey = OfflineTextureKey(sharedId, TextureColorSpace.SRGB)
        val linearKey = OfflineTextureKey(sharedId, TextureColorSpace.LINEAR)
        assertNotEquals(srgbKey, linearKey)
    }
}
