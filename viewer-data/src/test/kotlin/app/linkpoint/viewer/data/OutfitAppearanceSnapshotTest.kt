package app.linkpoint.viewer.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.TextureTransformOverride
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class OutfitAppearanceSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var prefs: Prefs
    private lateinit var store: OutfitLookbookStore

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        prefs = Prefs(app)
        store = OutfitLookbookStore(tempFolder.newFolder("lookbook_snapshots"), prefs)
    }

    @Test
    fun snapshotCodecRoundTripsShapeBakedSlotsAttachmentsAndPbrMaterials() {
        val folderId = UUID.randomUUID()
        val avatarId = UUID.randomUUID()
        val headTexId = UUID.randomUUID()
        val upperTexId = UUID.randomUUID()
        val meshAssetId = UUID.randomUUID()
        val pbrMatId = UUID.randomUUID()
        val faceTexId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val attFullId = UUID.randomUUID()

        val faceTe = TextureEntry(
            default = FaceAppearance(
                textureId = faceTexId,
                color = floatArrayOf(0.8f, 0.4f, 0.2f, 1.0f),
                repeatU = 2f,
                repeatV = 3f,
                glow = 0.05f,
            ),
            faces = emptyMap(),
        )

        val original = OutfitAppearanceSnapshot(
            folderId = folderId,
            gridKey = Grid.AGNI.key,
            capturedAtMs = 1_700_000_123_456L,
            avatarId = avatarId,
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.88f),
            appearanceVersion = 7,
            cofVersion = 19,
            hoverHeight = SnapshotVec3(0f, 0f, 0.04f),
            visualParams = byteArrayOf(120, 42, -10, 0, 127),
            persistedVisualParams = byteArrayOf(120, 42, -10, 0, 127),
            textureEntryBytes = byteArrayOf(1, 2, 3, 4),
            bakedSlotTextures = mapOf(
                AvatarTextureSlots.HEAD_BAKED to headTexId,
                AvatarTextureSlots.UPPER_BAKED to upperTexId,
            ),
            animations = listOf(animId),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 1001L,
                    parentId = 0L,
                    fullId = attFullId,
                    attachmentPoint = 2, // Skull
                    position = SnapshotVec3(0.01f, -0.02f, 0.15f),
                    rotation = SnapshotQuat(0f, 0f, 0.7071f, 0.7071f),
                    scale = SnapshotVec3(0.3f, 0.3f, 0.35f),
                    sculptAssetId = meshAssetId,
                    sculptType = 5, // SCULPT_TYPE_MESH
                    textureEntryBytes = faceTe.serialize(),
                    materialIds = listOf(pbrMatId),
                    primParams = PrimParams(),
                ),
            ),
        )

        val encoded = OutfitAppearanceSnapshotCodec.encode(original)
        val decoded = OutfitAppearanceSnapshotCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(original.folderId, decoded!!.folderId)
        assertEquals(original.gridKey, decoded.gridKey)
        assertEquals(original.capturedAtMs, decoded.capturedAtMs)
        assertEquals(original.avatarId, decoded.avatarId)
        assertEquals(original.avatarScale, decoded.avatarScale)
        assertEquals(original.hoverHeight, decoded.hoverHeight)
        assertArrayEquals(original.visualParams, decoded.visualParams)
        assertArrayEquals(original.persistedVisualParams, decoded.persistedVisualParams)
        assertArrayEquals(original.textureEntryBytes, decoded.textureEntryBytes)
        assertEquals(original.appearanceVersion, decoded.appearanceVersion)
        assertEquals(original.cofVersion, decoded.cofVersion)
        assertEquals(original.bakedSlotTextures, decoded.bakedSlotTextures)
        assertEquals(original.animations, decoded.animations)
        assertEquals(1, decoded.attachments.size)
        assertEquals(meshAssetId, decoded.attachments[0].sculptInfo?.assetId)
        assertEquals(SculptKind.MESH, decoded.attachments[0].sculptInfo?.kind)
        assertEquals(listOf(pbrMatId), decoded.attachments[0].materialIds)

        val refs = decoded.referencedAssets()
        assertTrue(meshAssetId in refs.meshIds)
        assertTrue(pbrMatId in refs.materialIds)
        assertTrue(headTexId in refs.textureIds)
        assertTrue(upperTexId in refs.textureIds)
        assertTrue(faceTexId in refs.textureIds)
        assertTrue(animId in refs.animationIds)
    }

    @Test
    fun captureFromSceneFiltersHudAttachmentsAndHydratesIsolatedSceneStore() {
        val sourceScene = SceneStore()
        val avatarId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val headTexId = UUID.randomUUID()
        val jacketMeshId = UUID.randomUUID()
        val hudMeshId = UUID.randomUUID()

        val avatarTe = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = mapOf(
                AvatarTextureSlots.HEAD_BAKED to FaceAppearance(
                    textureId = headTexId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
            ),
        )
        val avatarObj = SimObject(
            localId = 10L,
            fullId = avatarId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.45f, 0.6f, 1.92f),
            textures = avatarTe,
        )
        sourceScene.putObject(avatarObj)
        val _ = sourceScene.applyAvatarAppearance(
            avatarId = avatarId,
            textureEntryBytes = avatarTe.serialize(),
            visualParams = byteArrayOf(10, 20, 30),
            appearanceVersion = 4,
            cofVersion = 8,
            hoverHeight = Vec3(0f, 0f, 0.02f),
        )

        // Worn chest attachment (attachmentPoint = 1 -> non-HUD, must be captured).
        val chestAttachment = SimObject(
            localId = 20L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            position = Vec3(0f, 0f, 0.1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            attachmentPoint = 1,
            sculpt = SculptInfo(jacketMeshId, 5),
        )
        // Child prim of the chest attachment (must also be captured).
        val jacketButton = SimObject(
            localId = 21L,
            fullId = UUID.randomUUID(),
            parentId = 20L,
            position = Vec3(0.1f, 0f, 0.05f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.02f, 0.02f, 0.02f),
        )
        // HUD attachment (attachmentPoint = 31 -> HUD Center 2, must be filtered out).
        val hudAttachment = SimObject(
            localId = 30L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.1f, 0.1f, 0.1f),
            attachmentPoint = 31,
            sculpt = SculptInfo(hudMeshId, 5),
        )
        sourceScene.putObject(chestAttachment)
        sourceScene.putObject(jacketButton)
        sourceScene.putObject(hudAttachment)

        val snapshot = OutfitAppearanceSnapshot.captureFromScene(
            folderId = folderId,
            gridKey = Grid.AGNI.key,
            scene = sourceScene,
            selfAvatar = avatarObj,
            appearance = sourceScene.avatarAppearance(avatarId),
            capturedAtMs = 1_700_000_000_000L,
        )
        assertNotNull(snapshot)
        assertEquals(2, snapshot!!.attachments.size)
        assertTrue(snapshot.attachments.none { it.sculptInfo?.assetId == hudMeshId })
        assertTrue(snapshot.attachments.any { it.sculptInfo?.assetId == jacketMeshId })
        assertEquals(headTexId, snapshot.bakedSlotTextures[AvatarTextureSlots.HEAD_BAKED])

        // Hydrate into a fresh, isolated SceneStore.
        val offlineScene = SceneStore()
        val hydrated = snapshot.hydrateIntoScene(offlineScene)
        val hydratedAvatar = offlineScene.get(hydrated.avatarLocalId)
        assertNotNull(hydratedAvatar)
        assertTrue(hydratedAvatar!!.isAvatar)
        assertEquals(1.92f, hydratedAvatar.scale.z, 1e-4f)
        assertEquals(2, hydrated.attachmentLocalIds.size)
        assertNotNull(offlineScene.avatarAppearance(hydrated.avatarFullId))
        assertArrayEquals(byteArrayOf(10, 20, 30), offlineScene.avatarAppearance(hydrated.avatarFullId)?.visualParams)
    }

    @Test
    fun outfitLookbookStorePersistsIsolatesAndEvictsAppearanceSnapshotsByAccountScope() {
        val cappedStore = OutfitLookbookStore(
            rootDir = tempFolder.newFolder("lookbook_snapshot_caps"),
            prefs = prefs,
            maxTotalBytes = 10_000L,
            maxFilesPerAccount = 2,
        )
        val customGrid = Grid(
            key = "custom_dressing_grid",
            label = "Dressing Grid",
            loginUrl = "https://dressing.example.test/login",
        )
        val _ = prefs.addCustomGrid(customGrid)
        val scopeA = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val scopeB = prefs.canonicalAccountScope(customGrid.key, "Bob Resident")

        val pinnedOutfit = UUID.randomUUID()
        val unpinnedOld = UUID.randomUUID()
        val unpinnedNew = UUID.randomUUID()
        val bobOutfit = UUID.randomUUID()

        fun makeSnapshot(folderId: UUID, gridKey: String): OutfitAppearanceSnapshot = OutfitAppearanceSnapshot(
            folderId = folderId,
            gridKey = gridKey,
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            visualParams = byteArrayOf(1, 2, 3),
        )

        val _ = cappedStore.setPinned(scopeA, pinnedOutfit, pinned = true)
        assertTrue(cappedStore.saveAppearanceSnapshot(scopeA, makeSnapshot(pinnedOutfit, Grid.AGNI.key)))
        val _ = cappedStore.appearanceSnapshotFile(scopeA, pinnedOutfit).setLastModified(1_000L)

        assertTrue(cappedStore.saveAppearanceSnapshot(scopeA, makeSnapshot(unpinnedOld, Grid.AGNI.key)))
        val _ = cappedStore.appearanceSnapshotFile(scopeA, unpinnedOld).setLastModified(2_000L)

        // Third snapshot exceeds per-account cap of 2 -> unpinnedOld evicted, pinnedOutfit survives.
        assertTrue(cappedStore.saveAppearanceSnapshot(scopeA, makeSnapshot(unpinnedNew, Grid.AGNI.key)))
        assertTrue(cappedStore.hasAppearanceSnapshot(scopeA, pinnedOutfit))
        assertFalse(cappedStore.hasAppearanceSnapshot(scopeA, unpinnedOld))
        assertTrue(cappedStore.hasAppearanceSnapshot(scopeA, unpinnedNew))

        // Account isolation: scopeB cannot see scopeA's snapshots.
        assertFalse(cappedStore.hasAppearanceSnapshot(scopeB, pinnedOutfit))
        assertTrue(cappedStore.saveAppearanceSnapshot(scopeB, makeSnapshot(bobOutfit, customGrid.key)))
        assertNotNull(cappedStore.loadAppearanceSnapshot(scopeB, bobOutfit))

        // loadOfflineOutfits surfaces hasAppearanceSnapshot accurately.
        val offlineA = cappedStore.loadOfflineOutfits(scopeA)
        assertTrue(offlineA.any { it.folderId == pinnedOutfit && it.hasAppearanceSnapshot })
        assertTrue(offlineA.any { it.folderId == unpinnedNew && it.hasAppearanceSnapshot })

        // clearAccount / clearGrid remove snapshot files cleanly.
        assertTrue(cappedStore.clearAccount(scopeA))
        assertFalse(cappedStore.hasAppearanceSnapshot(scopeA, pinnedOutfit))
        assertTrue(cappedStore.hasAppearanceSnapshot(scopeB, bobOutfit))

        val gridCacheKey = GridCacheKey.fromGrid(customGrid)
        assertEquals(1, cappedStore.clearGrid(gridCacheKey))
        assertFalse(cappedStore.hasAppearanceSnapshot(scopeB, bobOutfit))
    }

    @Test
    fun decodeToleratesUnknownKeysLegacyPayloadsAndSkipsMalformedEntries() {
        val folderId = UUID.randomUUID()
        val avatarId = UUID.randomUUID()
        val headTexId = UUID.randomUUID()
        val validAnimId = UUID.randomUUID()
        val validMatId = UUID.randomUUID()
        val attachItemId = UUID.randomUUID()
        val sculptId = UUID.randomUUID()

        // Legacy payload: omits persistedVisualParams (must fall back to visualParams copy),
        // includes unknown fields at root/attachment/prim levels, malformed Base64, short/bad
        // vec3/quat arrays, and malformed sibling items in bakedSlots, animations, attachments, mats.
        val legacyJson = """
            {
              "v": 1,
              "futureTopLevelFlag": true,
              "folderId": "$folderId",
              "gridKey": "  agni  ",
              "capturedAtMs": 1700000123456,
              "avatarId": "$avatarId",
              "avatarScale": [0.45, 0.6, 1.9],
              "appearanceVersion": 3,
              "cofVersion": 11,
              "hoverHeight": [0.1],
              "visualParams": "AQID",
              "textureEntry": "%%%not-valid-base64%%%",
              "bakedSlots": {
                "${AvatarTextureSlots.HEAD_BAKED}": "$headTexId",
                "notAnInt": "$headTexId",
                "9": "not-a-uuid",
                "10": null
              },
              "animations": [
                "$validAnimId",
                "bad-uuid",
                123,
                null
              ],
              "attachments": [
                "not-an-object",
                {"localId": 0, "parentId": 0},
                {
                  "localId": 42,
                  "parentId": 10,
                  "fullId": "not-a-uuid",
                  "attachPt": 5,
                  "attachItemId": "$attachItemId",
                  "pos": [1.0, "bad", 3.0],
                  "rot": [0.0, 0.0],
                  "scale": [0.25, 0.5, 0.75],
                  "sculptId": "$sculptId",
                  "sculptType": 5,
                  "te": "!!!invalid!!!",
                  "mats": ["$validMatId", "bad-mat-uuid", null],
                  "prim": {
                    "pc": 32,
                    "prc": 2,
                    "prh": 0.5,
                    "futurePrimField": "ignored"
                  },
                  "animesh": true,
                  "unknownAttachmentMeta": {"nested": 1}
                }
              ]
            }
        """.trimIndent()

        val decoded = OutfitAppearanceSnapshotCodec.decode(legacyJson)
        assertNotNull(decoded)
        val snapshot = decoded!!
        assertEquals(folderId, snapshot.folderId)
        assertEquals(avatarId, snapshot.avatarId)
        assertEquals("agni", snapshot.gridKey)
        assertEquals(SnapshotVec3(0.45f, 0.6f, 1.9f), snapshot.avatarScale)
        assertEquals(SnapshotVec3.ZERO, snapshot.hoverHeight)
        assertArrayEquals(byteArrayOf(1, 2, 3), snapshot.visualParams)
        assertArrayEquals(byteArrayOf(1, 2, 3), snapshot.persistedVisualParams)
        assertArrayEquals(ByteArray(0), snapshot.textureEntryBytes)
        assertEquals(mapOf(AvatarTextureSlots.HEAD_BAKED to headTexId), snapshot.bakedSlotTextures)
        assertEquals(listOf(validAnimId), snapshot.animations)

        assertEquals(1, snapshot.attachments.size)
        val att = snapshot.attachments[0]
        assertEquals(42L, att.localId)
        assertEquals(10L, att.parentId)
        assertNull(att.fullId)
        assertEquals(5, att.attachmentPoint)
        assertEquals(attachItemId, att.attachItemId)
        assertEquals(SnapshotVec3(1f, 0f, 3f), att.position)
        assertEquals(SnapshotQuat.IDENTITY, att.rotation)
        assertEquals(SnapshotVec3(0.25f, 0.5f, 0.75f), att.scale)
        assertEquals(sculptId, att.sculptAssetId)
        assertEquals(5, att.sculptType)
        assertArrayEquals(ByteArray(0), att.textureEntryBytes)
        assertEquals(listOf(validMatId), att.materialIds)
        assertTrue(att.materialOverrides.isEmpty())
        assertEquals(32, att.primParams.pathCurve)
        assertEquals(2, att.primParams.profileCurve)
        assertEquals(0.5f, att.primParams.profileHollow, 1e-5f)
        assertTrue(att.isAnimesh)
    }

    @Test
    fun decodeFailsClosedOnCorruptUnsupportedOrMissingRequiredFields() {
        val validUuid = UUID.randomUUID()
        assertNull(OutfitAppearanceSnapshotCodec.decode(null))
        assertNull(OutfitAppearanceSnapshotCodec.decode("   "))
        assertNull(OutfitAppearanceSnapshotCodec.decode("{not valid json"))
        assertNull(OutfitAppearanceSnapshotCodec.decode("[]"))
        assertNull(OutfitAppearanceSnapshotCodec.decode("""{"v":99,"folderId":"$validUuid","avatarId":"$validUuid"}"""))
        assertNull(OutfitAppearanceSnapshotCodec.decode("""{"v":1,"avatarId":"$validUuid"}"""))
        assertNull(OutfitAppearanceSnapshotCodec.decode("""{"v":1,"folderId":"$validUuid","avatarId":"bad"}"""))
    }

    @Test
    fun materialOverridesCaptureRoundTripReferenceAssetsHydrateAndCompareByValue() {
        val sourceScene = SceneStore()
        val avatarId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val bakedUpperId = UUID.randomUUID()
        val bakedLowerId = UUID.randomUUID()
        val baseMatId = UUID.randomUUID()
        val overrideBaseTexId = UUID.randomUUID()
        val overrideNormalTexId = UUID.randomUUID()
        val overrideMrTexId = UUID.randomUUID()
        val overrideEmissiveTexId = UUID.randomUUID()
        val overrideSpecularTexId = UUID.randomUUID()
        val meshId = UUID.randomUUID()

        val avatarTe = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = mapOf(
                AvatarTextureSlots.UPPER_BAKED to FaceAppearance(
                    textureId = bakedUpperId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                AvatarTextureSlots.LOWER_BAKED to FaceAppearance(
                    textureId = bakedLowerId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
            ),
        )
        val avatarObj = SimObject(
            localId = 10L,
            fullId = avatarId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.45f, 0.6f, 1.85f),
            textures = avatarTe,
        )
        sourceScene.putObject(avatarObj)
        val _ = sourceScene.applyAvatarAppearance(
            avatarId = avatarId,
            textureEntryBytes = avatarTe.serialize(),
            visualParams = byteArrayOf(5, 10),
            appearanceVersion = 2,
            cofVersion = 3,
            hoverHeight = Vec3.ZERO,
        )

        val meshAttachment = SimObject(
            localId = 55L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            attachmentPoint = 1,
            sculpt = SculptInfo(meshId, 5),
            materialIds = listOf(baseMatId, FaceAppearance.NULL_ID),
        )
        sourceScene.putObject(meshAttachment)

        // Face 0: base glTF material + full per-face MaterialOverride with tints, alphaMode, doubleSided,
        // UV transforms, IOR/specular, and concrete override textures across all 5 wire slots.
        val face0Override = MaterialOverride(
            baseColor = floatArrayOf(0.85f, 0.45f, 0.25f, 0.9f),
            emissive = floatArrayOf(0.1f, 0.2f, 0.3f),
            metallicFactor = 0.75f,
            roughnessFactor = 0.35f,
            alphaMode = AlphaMode.MASK,
            alphaCutoff = 0.42f,
            doubleSided = true,
            textures = listOf(
                overrideBaseTexId,
                overrideNormalTexId,
                overrideMrTexId,
                overrideEmissiveTexId,
                overrideSpecularTexId,
            ),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to TextureTransformOverride(
                    offsetU = 0.1f,
                    offsetV = -0.2f,
                    scaleU = 2.0f,
                    scaleV = 3.0f,
                    rotation = 0.5f,
                ),
                TextureSlot.NORMAL to TextureTransformOverride(
                    scaleU = 4.0f,
                    scaleV = 4.0f,
                ),
            ),
            ior = 1.45f,
            specularFactor = 0.65f,
            specularColorFactor = floatArrayOf(0.9f, 0.8f, 0.7f),
        )
        // Face 1: override-only face (base material ID is NULL_ID) carrying BoM sentinels + sparse nulls.
        val face1Override = MaterialOverride(
            baseColor = floatArrayOf(1f, 0.9f, 0.8f, 1f),
            alphaMode = AlphaMode.BLEND,
            doubleSided = false,
            textures = listOf(
                AvatarTextureSlots.BOM_UPPER,
                null,
                AvatarTextureSlots.BOM_LOWER,
            ),
        )
        sourceScene.setLocalFaceOverride(55L, 0, face0Override)
        sourceScene.setLocalFaceOverride(55L, 1, face1Override)

        val captured = OutfitAppearanceSnapshot.captureFromScene(
            folderId = folderId,
            gridKey = Grid.AGNI.key,
            selfAvatar = avatarObj,
            appearance = sourceScene.avatarAppearance(avatarId),
            scene = sourceScene,
            capturedAtMs = 1_700_000_999_000L,
        )
        assertNotNull(captured)
        val snapshot = captured!!
        assertEquals(1, snapshot.attachments.size)
        assertEquals(setOf(0, 1), snapshot.attachments[0].materialOverrides.keys)

        // Encode -> Decode round-trip preserves all fields and value-based equals/hashCode.
        val encoded = OutfitAppearanceSnapshotCodec.encode(snapshot)
        val decoded = OutfitAppearanceSnapshotCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(snapshot, decoded)
        assertEquals(snapshot.hashCode(), decoded!!.hashCode())

        val decodedFace0 = decoded.attachments[0].materialOverrides[0]
        assertNotNull(decodedFace0)
        assertArrayEquals(face0Override.baseColor, decodedFace0!!.baseColor, 1e-5f)
        assertArrayEquals(face0Override.emissive, decodedFace0.emissive, 1e-5f)
        assertEquals(0.75f, decodedFace0.metallicFactor!!, 1e-5f)
        assertEquals(0.35f, decodedFace0.roughnessFactor!!, 1e-5f)
        assertEquals(AlphaMode.MASK, decodedFace0.alphaMode)
        assertEquals(0.42f, decodedFace0.alphaCutoff!!, 1e-5f)
        assertEquals(true, decodedFace0.doubleSided)
        assertEquals(face0Override.textures, decodedFace0.textures)
        assertEquals(face0Override.transforms, decodedFace0.transforms)
        assertEquals(1.45f, decodedFace0.ior!!, 1e-5f)
        assertEquals(0.65f, decodedFace0.specularFactor!!, 1e-5f)
        assertArrayEquals(face0Override.specularColorFactor, decodedFace0.specularColorFactor, 1e-5f)

        val decodedFace1 = decoded.attachments[0].materialOverrides[1]
        assertNotNull(decodedFace1)
        assertEquals(AlphaMode.BLEND, decodedFace1!!.alphaMode)
        assertEquals(false, decodedFace1.doubleSided)
        assertEquals(
            listOf(AvatarTextureSlots.BOM_UPPER, null, AvatarTextureSlots.BOM_LOWER),
            decodedFace1.textures,
        )

        // referencedAssets includes concrete override textures and resolved BoM bakes, never raw sentinels.
        val refs = decoded.referencedAssets()
        assertTrue(baseMatId in refs.materialIds)
        assertTrue(overrideBaseTexId in refs.textureIds)
        assertTrue(overrideNormalTexId in refs.textureIds)
        assertTrue(overrideMrTexId in refs.textureIds)
        assertTrue(overrideEmissiveTexId in refs.textureIds)
        assertTrue(overrideSpecularTexId in refs.textureIds)
        assertTrue(bakedUpperId in refs.textureIds)
        assertTrue(bakedLowerId in refs.textureIds)
        assertFalse(AvatarTextureSlots.BOM_UPPER in refs.textureIds)
        assertFalse(AvatarTextureSlots.BOM_LOWER in refs.textureIds)
        assertFalse(overrideBaseTexId in refs.auxiliaryPbrTextureIds)
        assertTrue(overrideNormalTexId in refs.auxiliaryPbrTextureIds)
        assertTrue(overrideMrTexId in refs.auxiliaryPbrTextureIds)
        assertTrue(overrideEmissiveTexId in refs.auxiliaryPbrTextureIds)
        assertTrue(overrideSpecularTexId in refs.auxiliaryPbrTextureIds)

        // hydrateIntoScene restores per-face overrides under the remapped offline localId.
        val offlineScene = SceneStore()
        val hydrated = decoded.hydrateIntoScene(offlineScene)
        assertEquals(1, hydrated.attachmentLocalIds.size)
        val mappedLocalId = hydrated.attachmentLocalIds[0]
        assertEquals(OutfitAppearanceSnapshot.OFFLINE_ATTACHMENT_BASE_LOCAL_ID, mappedLocalId)
        val hydratedOverrides = offlineScene.overridesFor(mappedLocalId)
        assertNotNull(hydratedOverrides)
        assertEquals(setOf(0, 1), hydratedOverrides!!.keys)
        assertArrayEquals(face0Override.baseColor, hydratedOverrides[0]?.baseColor, 1e-5f)
        assertEquals(AlphaMode.MASK, hydratedOverrides[0]?.alphaMode)
        assertEquals(true, hydratedOverrides[0]?.doubleSided)
        assertEquals(face0Override.transforms, hydratedOverrides[0]?.transforms)
        assertEquals(AvatarTextureSlots.BOM_UPPER, hydratedOverrides[1]?.textures?.get(0))
        assertNull(hydratedOverrides[1]?.textures?.get(1))
        assertEquals(AvatarTextureSlots.BOM_LOWER, hydratedOverrides[1]?.textures?.get(2))
    }

    @Test
    fun legacyMaterialsCaptureRoundTripReferenceAuxiliaryMapsAndEnforceBounds() {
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

        val hairTe = TextureEntry(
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
        )
        val hairAttachment = SimObject(
            localId = 20L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            attachmentPoint = 2, // Skull (non-HUD)
            sculpt = SculptInfo(meshId, 5),
            textures = hairTe,
        )
        val hudAttachment = SimObject(
            localId = 30L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            attachmentPoint = 31, // HUD Center 2 (must be excluded)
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
            normTransform = TextureTransform(
                offsetU = 0.25f,
                offsetV = -0.125f,
                scaleU = 2.0f,
                scaleV = 3.0f,
                rotation = 0.5f,
            ),
            specMap = specTexId,
            specTransform = TextureTransform(
                offsetU = -0.1f,
                offsetV = 0.2f,
                scaleU = 1.5f,
                scaleV = 1.5f,
                rotation = -0.25f,
            ),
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
        val hudLegacyMat = LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.NONE)
        val lookupMap = mapOf(
            hairMatId to hairLegacyMat,
            jacketMatId to jacketLegacyMat,
            hudMatId to hudLegacyMat,
        )

        val captured = OutfitAppearanceSnapshot.captureFromScene(
            folderId = folderId,
            gridKey = Grid.AGNI.key,
            selfAvatar = avatarObj,
            appearance = sourceScene.avatarAppearance(avatarId),
            scene = sourceScene,
            capturedAtMs = 1_700_000_555_000L,
            legacyMaterialLookup = lookupMap::get,
        )
        assertNotNull(captured)
        val snapshot = captured!!
        assertEquals(setOf(hairMatId, jacketMatId), snapshot.legacyMaterials.keys)
        assertFalse("HUD attachment legacy material must not be captured", hudMatId in snapshot.legacyMaterials)
        assertEquals(hairLegacyMat, snapshot.legacyMaterials[hairMatId])
        assertEquals(jacketLegacyMat, snapshot.legacyMaterials[jacketMatId])

        // JSON encode/decode round-trip preserves all LegacyMaterial fields and value equality.
        val encoded = OutfitAppearanceSnapshotCodec.encode(snapshot)
        val decoded = OutfitAppearanceSnapshotCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(snapshot, decoded)
        assertEquals(snapshot.hashCode(), decoded!!.hashCode())
        assertEquals(hairLegacyMat, decoded.legacyMaterials[hairMatId])
        assertEquals(jacketLegacyMat, decoded.legacyMaterials[jacketMatId])

        // referencedAssets includes legacy normMap/specMap in auxiliaryPbrTextureIds without demoting primary textures.
        val refs = decoded.referencedAssets()
        assertTrue(diffuseTexId in refs.textureIds)
        assertTrue(sharedDiffuseAndNormId in refs.textureIds)
        assertTrue(normTexId in refs.textureIds)
        assertTrue(specTexId in refs.textureIds)
        assertTrue(normTexId in refs.auxiliaryPbrTextureIds)
        assertTrue(specTexId in refs.auxiliaryPbrTextureIds)
        assertFalse(diffuseTexId in refs.auxiliaryPbrTextureIds)
        assertFalse(
            "Texture used as both diffuse and legacy normMap must remain primary",
            sharedDiffuseAndNormId in refs.auxiliaryPbrTextureIds,
        )

        // Bounded serialization cap enforces MAX_SNAPSHOT_LEGACY_MATERIALS.
        val oversizedLegacyMap = LinkedHashMap<UUID, LegacyMaterial>()
        repeat(OutfitAppearanceSnapshot.MAX_SNAPSHOT_LEGACY_MATERIALS + 25) { idx ->
            oversizedLegacyMap[UUID(0L, (idx + 1).toLong())] = LegacyMaterial(
                diffuseAlphaMode = LegacyAlphaMode.MASK,
                alphaMaskCutoff = idx % 256,
            )
        }
        val oversizedSnapshot = snapshot.copy(legacyMaterials = oversizedLegacyMap)
        val decodedBounded = OutfitAppearanceSnapshotCodec.decode(
            OutfitAppearanceSnapshotCodec.encode(oversizedSnapshot),
        )
        assertNotNull(decodedBounded)
        assertEquals(
            OutfitAppearanceSnapshot.MAX_SNAPSHOT_LEGACY_MATERIALS,
            decodedBounded!!.legacyMaterials.size,
        )
    }

    @Test
    fun decodeToleratesLegacyV1JsonWithoutLegacyMaterialsAndSkipsMalformedLegacyEntries() {
        val folderId = UUID.randomUUID()
        val avatarId = UUID.randomUUID()
        val validMatId = UUID.randomUUID()
        val normTexId = UUID.randomUUID()

        val v1WithoutLegacyJson = """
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
        val decodedV1 = OutfitAppearanceSnapshotCodec.decode(v1WithoutLegacyJson)
        assertNotNull(decodedV1)
        assertTrue(decodedV1!!.legacyMaterials.isEmpty())

        val malformedEntriesJson = """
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
              "attachments": [],
              "legacyMaterials": {
                "not-a-uuid": {"am": "MASK"},
                "${FaceAppearance.NULL_ID}": {"am": "MASK"},
                "$validMatId": {
                  "am": 2,
                  "ac": 999,
                  "nm": "$normTexId",
                  "sm": "bad-uuid",
                  "se": -5,
                  "ei": 300
                }
              }
            }
        """.trimIndent()
        val decodedMalformed = OutfitAppearanceSnapshotCodec.decode(malformedEntriesJson)
        assertNotNull(decodedMalformed)
        assertEquals(1, decodedMalformed!!.legacyMaterials.size)
        val parsed = decodedMalformed.legacyMaterials[validMatId]
        assertNotNull(parsed)
        assertEquals(LegacyAlphaMode.MASK, parsed!!.diffuseAlphaMode)
        assertEquals(255, parsed.alphaMaskCutoff)
        assertEquals(normTexId, parsed.normMap)
        assertNull(parsed.specMap)
        assertEquals(0, parsed.specExp)
        assertEquals(255, parsed.envIntensity)
    }
}
