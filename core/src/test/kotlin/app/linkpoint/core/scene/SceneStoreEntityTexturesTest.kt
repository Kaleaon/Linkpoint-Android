package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SceneStoreEntityTexturesTest {

    private fun face(textureId: UUID): FaceAppearance = FaceAppearance(
        textureId = textureId,
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )

    @Test
    fun collectEntityTextureIdsGathersFullLinksetAndSkipsNullBlankAndLocalTextures() {
        val store = SceneStore()
        val texRootDefault = UUID.randomUUID()
        val texRootFace1 = UUID.randomUUID()
        val texChildDefault = UUID.randomUUID()
        val texSculpt = UUID.randomUUID()
        val texMeshNotSculpt = UUID.randomUUID()
        val texProjector = UUID.randomUUID()
        val texMedia = UUID.randomUUID()
        val localRegistry = LocalTextureRegistry()
        val localTexId = localRegistry.register(
            displayName = "local.png",
            width = 4,
            height = 4,
            rgbaBottomUp = ByteArray(4 * 4 * 4) { 0xFF.toByte() },
            hasAlpha = false,
        ).first.id

        val rootPrim = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            parentId = 0L,
            textures = TextureEntry(
                default = face(texRootDefault),
                faces = mapOf(
                    1 to face(texRootFace1),
                    2 to face(FaceAppearance.NULL_ID),
                    3 to face(FaceAppearance.BLANK_ID),
                    4 to face(localTexId),
                ),
            ),
            sculpt = SculptInfo(assetId = texSculpt, type = 1),
            lightImage = LightImageParams(texture = texProjector, fov = 1f, focus = 0f, ambiance = 0f),
        )
        val childPrim = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            textures = TextureEntry(default = face(texChildDefault), faces = emptyMap()),
            sculpt = SculptInfo(assetId = texMeshNotSculpt, type = 5), // Mesh, not sculpt texture
            mediaTextureIds = listOf(texMedia, FaceAppearance.NULL_ID, localTexId),
        )
        val unrelatedPrim = SimObject(
            localId = 200L,
            fullId = UUID.randomUUID(),
            parentId = 0L,
            textures = TextureEntry(default = face(UUID.randomUUID()), faces = emptyMap()),
        )

        store.putForTest(rootPrim)
        store.putForTest(childPrim)
        store.putForTest(unrelatedPrim)

        // Selecting a child prim resolves the full linkset (root + child) without unrelated prims.
        val collected = store.collectEntityTextureIds(childPrim)
        assertEquals(
            setOf(texRootDefault, texRootFace1, texChildDefault, texSculpt, texProjector, texMedia),
            collected,
        )
    }

    @Test
    fun collectEntityTextureIdsForAvatarIncludesAvatarBakedTexturesAndWornAttachments() {
        val store = SceneStore()
        val avatarId = UUID.randomUUID()
        val bakedHeadTex = UUID.randomUUID()
        val bakedUpperTex = UUID.randomUUID()
        val attachmentTex = UUID.randomUUID()
        val attachmentChildTex = UUID.randomUUID()

        val bomHeadSentinel = AvatarTextureSlots.BOM_UUID_TO_SLOT.entries
            .first { it.value == AvatarTextureSlots.HEAD_BAKED }
            .key
        val avatar = SimObject(
            localId = 1L,
            fullId = avatarId,
            pcode = PCode.AVATAR,
            textures = TextureEntry(
                default = face(FaceAppearance.NULL_ID),
                faces = mapOf(
                    AvatarTextureSlots.HEAD_BAKED to face(bakedHeadTex),
                    AvatarTextureSlots.UPPER_BAKED to face(bakedUpperTex),
                ),
            ),
        )
        val attachmentRoot = SimObject(
            localId = 20L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            attachmentPoint = 2,
            textures = TextureEntry(
                default = face(attachmentTex),
                faces = mapOf(
                    1 to face(bomHeadSentinel),
                    2 to face(AvatarTextureSlots.IMG_INVISIBLE),
                ),
            ),
        )
        val attachmentChild = SimObject(
            localId = 21L,
            fullId = UUID.randomUUID(),
            parentId = 20L,
            textures = TextureEntry(default = face(attachmentChildTex), faces = emptyMap()),
        )

        store.putForTest(avatar)
        store.putForTest(attachmentRoot)
        store.putForTest(attachmentChild)

        val collectedForAvatar = store.collectEntityTextureIds(avatar)
        assertEquals(
            setOf(bakedHeadTex, bakedUpperTex, attachmentTex, attachmentChildTex),
            collectedForAvatar,
        )

        // Selecting just the attachment prim collects only the attachment linkset + its resolved BoM texture.
        val collectedForAttachment = store.collectEntityTextureIds(attachmentChild)
        assertEquals(
            setOf(attachmentTex, bakedHeadTex, attachmentChildTex),
            collectedForAttachment,
        )
    }

    @Test
    fun collectEntityTextureIdsReturnsEmptyForUntexturedObject() {
        val store = SceneStore()
        val emptyObj = SimObject(
            localId = 50L,
            fullId = UUID.randomUUID(),
            textures = TextureEntry(default = face(FaceAppearance.NULL_ID), faces = emptyMap()),
        )
        store.putForTest(emptyObj)
        assertTrue(store.collectEntityTextureIds(emptyObj).isEmpty())
        assertTrue(store.collectEntityRefreshResources(emptyObj).isEmpty)
    }

    @Test
    fun collectEntityRefreshResourcesCollectsPbrOverridesGltfMaterialsAndLegacyMaterials() {
        val store = SceneStore()
        val pbrMatId = UUID.randomUUID()
        val legacyMatId = UUID.randomUUID()
        val overrideBaseTex = UUID.randomUUID()
        val overrideNormalTex = UUID.randomUUID()
        val overrideSpecTex = UUID.randomUUID()
        val gltfBaseTex = UUID.randomUUID()
        val gltfMrTex = UUID.randomUUID()
        val gltfSpecTex = UUID.randomUUID()
        val gltfSpecColorTex = UUID.randomUUID()
        val legacyNormTex = UUID.randomUUID()
        val legacySpecTex = UUID.randomUUID()

        val localRegistry = LocalTextureRegistry()
        val localTexId = localRegistry.register(
            displayName = "local-pbr.png",
            width = 4,
            height = 4,
            rgbaBottomUp = ByteArray(4 * 4 * 4) { 0xFF.toByte() },
            hasAlpha = false,
        ).first.id
        val localMatId = localRegistry.register(
            displayName = "local-mat-sentinel",
            width = 4,
            height = 4,
            rgbaBottomUp = ByteArray(4 * 4 * 4) { 0xFF.toByte() },
            hasAlpha = false,
        ).first.id

        val pbrObject = SimObject(
            localId = 300L,
            fullId = UUID.randomUUID(),
            textures = TextureEntry(
                default = face(FaceAppearance.NULL_ID).copy(materialId = legacyMatId),
                faces = mapOf(
                    1 to face(FaceAppearance.BLANK_ID).copy(materialId = localMatId),
                    2 to face(FaceAppearance.NULL_ID).copy(materialId = FaceAppearance.NULL_ID),
                ),
            ),
            materialIds = listOf(
                pbrMatId,
                FaceAppearance.NULL_ID,
                FaceAppearance.BLANK_ID,
                localMatId,
                AvatarTextureSlots.IMG_INVISIBLE,
                AvatarTextureSlots.IMG_DEFAULT_AVATAR,
                AvatarTextureSlots.BOM_UUID_TO_SLOT.keys.first(),
            ),
        )
        store.putForTest(pbrObject)
        store.setLocalFaceOverride(
            localId = 300L,
            faceIndex = 0,
            override = MaterialOverride(
                textures = listOf(
                    overrideBaseTex,
                    overrideNormalTex,
                    null,
                    localTexId,
                    overrideSpecTex,
                ),
            ),
        )

        val gltfAssets = mapOf(
            pbrMatId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to gltfBaseTex,
                    TextureSlot.METALLIC_ROUGHNESS to gltfMrTex,
                    TextureSlot.EMISSIVE to localTexId,
                ),
                specularTextureId = gltfSpecTex,
                specularColorTextureId = gltfSpecColorTex,
            ),
            localMatId to GltfMaterial(
                textures = mapOf(TextureSlot.BASE_COLOR to UUID.randomUUID()),
            ),
        )
        val legacyAssets = mapOf(
            legacyMatId to LegacyMaterial(
                normMap = legacyNormTex,
                specMap = legacySpecTex,
            ),
        )

        val resources = store.collectEntityRefreshResources(
            target = pbrObject,
            peekGltfMaterial = gltfAssets::get,
            peekLegacyMaterial = legacyAssets::get,
        )

        assertEquals(
            setOf(
                overrideBaseTex,
                overrideNormalTex,
                overrideSpecTex,
                gltfBaseTex,
                gltfMrTex,
                gltfSpecTex,
                gltfSpecColorTex,
                legacyNormTex,
                legacySpecTex,
            ),
            resources.textureIds,
        )
        assertEquals(setOf(pbrMatId), resources.gltfMaterialIds)
        assertEquals(setOf(legacyMatId), resources.legacyMaterialIds)
    }

    @Test
    fun collectEntityRefreshResourcesResolvesPbrOnlyBakesOnMeshSentinels() {
        val store = SceneStore()
        val avatarId = UUID.randomUUID()
        val bakedHeadTex = UUID.randomUUID()
        val bakedUpperTex = UUID.randomUUID()
        val gltfMatId = UUID.randomUUID()

        val bomHeadSentinel = AvatarTextureSlots.BOM_UUID_TO_SLOT.entries
            .first { it.value == AvatarTextureSlots.HEAD_BAKED }
            .key
        val bomUpperSentinel = AvatarTextureSlots.BOM_UUID_TO_SLOT.entries
            .first { it.value == AvatarTextureSlots.UPPER_BAKED }
            .key
        val bomLowerSentinel = AvatarTextureSlots.BOM_UUID_TO_SLOT.entries
            .first { it.value == AvatarTextureSlots.LOWER_BAKED }
            .key

        val avatar = SimObject(
            localId = 10L,
            fullId = avatarId,
            pcode = PCode.AVATAR,
            textures = TextureEntry(
                default = face(FaceAppearance.NULL_ID),
                faces = mapOf(
                    AvatarTextureSlots.HEAD_BAKED to face(bakedHeadTex),
                    AvatarTextureSlots.UPPER_BAKED to face(bakedUpperTex),
                ),
            ),
        )
        val pbrAttachment = SimObject(
            localId = 11L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            attachmentPoint = 2,
            textures = TextureEntry(default = face(FaceAppearance.NULL_ID), faces = emptyMap()),
            materialIds = listOf(gltfMatId),
        )
        store.putForTest(avatar)
        store.putForTest(pbrAttachment)
        // PBR override carries BoM head sentinel + invisible sentinel + unresolved lower bake sentinel.
        store.setLocalFaceOverride(
            localId = 11L,
            faceIndex = 0,
            override = MaterialOverride(
                textures = listOf(bomHeadSentinel, AvatarTextureSlots.IMG_INVISIBLE, bomLowerSentinel),
            ),
        )

        val gltfAssets = mapOf(
            gltfMatId to GltfMaterial(
                textures = mapOf(TextureSlot.BASE_COLOR to bomUpperSentinel),
            ),
        )

        val forAttachment = store.collectEntityRefreshResources(
            target = pbrAttachment,
            peekGltfMaterial = gltfAssets::get,
        )
        assertEquals(setOf(bakedHeadTex, bakedUpperTex), forAttachment.textureIds)
        assertEquals(setOf(gltfMatId), forAttachment.gltfMaterialIds)

        val forAvatar = store.collectEntityRefreshResources(
            target = avatar,
            peekGltfMaterial = gltfAssets::get,
        )
        assertEquals(setOf(bakedHeadTex, bakedUpperTex), forAvatar.textureIds)
        assertEquals(setOf(gltfMatId), forAvatar.gltfMaterialIds)
    }
}
