package app.linkpoint.core.scene

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID

class OxpExportImportCoordinatorTest {
    private val creatorId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val thirdPartyId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val permittedTexId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val restrictedTexId = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val scriptAssetId = UUID.fromString("55555555-5555-5555-5555-555555555555")
    private val blockedScriptAssetId = UUID.fromString("66666666-6666-6666-6666-666666666666")
    private val notecardAssetId = UUID.fromString("77777777-7777-7777-7777-777777777777")

    @Test
    fun `export excludes restricted textures and third-party scripts while archiving permitted linkset`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val childFullId = UUID.randomUUID()

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 100L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 30f),
                        scale = Vec3(2f, 2f, 0.5f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(100L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(permittedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = mapOf(1 to FaceAppearance(restrictedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)),
                ),
            )
        }
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 101L,
                        fullId = childFullId,
                        position = Vec3(1f, 0f, 0.5f),
                        scale = Vec3(0.5f, 0.5f, 2f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(101L) { it.copy(parentId = 100L) }

        val folderId = UUID.randomUUID()
        val invItems = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "My Texture",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = permittedTexId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "No-Transfer Store Texture",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = restrictedTexId,
                creatorId = thirdPartyId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MODIFY,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Third Party Script",
                assetType = 10,
                invType = 10,
                description = "",
                assetId = blockedScriptAssetId,
                creatorId = thirdPartyId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_COPY,
            ),
        )

        val fakeSession = FakeOxpExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            objectProperties = MutableStateFlow(
                mapOf(
                    rootFullId to ObjectInspectInfo(
                        objectId = rootFullId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        name = "Creator Pavilion",
                    ),
                    childFullId to ObjectInspectInfo(
                        objectId = childFullId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        name = "Pavilion Pillar",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(
                mapOf(
                    rootFullId to listOf(
                        TaskInventoryItem(
                            itemId = UUID.randomUUID(),
                            parentId = rootFullId,
                            assetId = scriptAssetId,
                            name = "MyScript.lsl",
                            description = "",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                            ownerId = creatorId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        ),
                        TaskInventoryItem(
                            itemId = UUID.randomUUID(),
                            parentId = rootFullId,
                            assetId = blockedScriptAssetId,
                            name = "VendorScript.lsl",
                            description = "",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                            ownerId = creatorId,
                            ownerMask = ObjectPermissionsLogic.PERM_COPY,
                        ),
                    ),
                    childFullId to emptyList(),
                ),
            ),
            taskInventoryStates = MutableStateFlow(
                mapOf(
                    rootFullId to TaskInventoryLoadState.Loaded(emptyList()),
                    childFullId to TaskInventoryLoadState.Loaded(emptyList()),
                ),
            ),
            inventory = MutableStateFlow(InventoryState(items = mapOf(folderId to invItems))),
            textureBytes = mapOf(
                permittedTexId to byteArrayOf(10, 20, 30),
                restrictedTexId to byteArrayOf(99, 99, 99),
            ),
            taskAssetBytes = mapOf(
                scriptAssetId to "default { state_entry() {} }".toByteArray(),
                blockedScriptAssetId to "SECRET".toByteArray(),
            ),
        )
        // Ensure taskInventoryStates has the actual loaded items for rootFullId.
        fakeSession.taskInventoryStates.value = mapOf(
            rootFullId to TaskInventoryLoadState.Loaded(fakeSession.taskInventories.value.getValue(rootFullId)),
            childFullId to TaskInventoryLoadState.Loaded(emptyList()),
        )

        val coordinator = OxpExportCoordinator(fakeSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(100L, includeContents = true)

        assertEquals(2, audit.permittedPrims.size)
        assertEquals(0, audit.blockedPrims.size)
        assertEquals(1, audit.permittedAssets.size)
        assertEquals(1, audit.blockedAssets.size)
        assertEquals(ObjectPermissionsLogic.ExportDenyReason.NOT_CREATOR, audit.blockedAssets.first().eligibility.denyReason)
        assertEquals(1, audit.permittedContents.size)
        assertEquals(1, audit.blockedContents.size)
        assertFalse(audit.isFullyPermitted)

        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(audit, includeContents = true, output = out)
        assertTrue(outcome is OxpExportOutcome.Completed)
        val completed = outcome as OxpExportOutcome.Completed
        assertEquals(2, completed.writeResult.primCount)
        assertEquals(1, completed.skippedAssetsCount)
        assertEquals(1, completed.skippedContentsCount)

        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertTrue(permittedTexId in decoded.assets)
        assertFalse(restrictedTexId in decoded.assets)
        assertTrue(scriptAssetId in decoded.assets)
        assertFalse(blockedScriptAssetId in decoded.assets)
        // Restricted face texture must be sanitized back to BLANK_ID in exported manifest.
        assertEquals(FaceAppearance.BLANK_ID, decoded.linkset[0].textures?.face(1)?.textureId)
    }

    @Test
    fun `import quotes fees uploads assets rezzes prims restores contents and links root first`() = runTest {
        val archive = OxpArchive(
            name = "CrossGrid Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root Base",
                    position = Vec3(10f, 20f, 30f),
                    textures = TextureEntry(
                        default = FaceAppearance(permittedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = scriptAssetId,
                            name = "Init.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = notecardAssetId,
                            name = "Notes",
                            assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
                            invType = 7,
                        ),
                    ),
                ),
                OxpPrim(
                    linkNumber = 2,
                    isRoot = false,
                    name = "Child Cap",
                    position = Vec3(10f, 20f, 32f),
                ),
            ),
            assets = mapOf(
                permittedTexId to OxpBundledAsset(permittedTexId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Wood", "j2c", byteArrayOf(1, 2, 3)),
                scriptAssetId to OxpBundledAsset(scriptAssetId, OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, "Init.lsl", "lsl", "default{}".toByteArray()),
                notecardAssetId to OxpBundledAsset(notecardAssetId, OxpArchiveCodec.ASSET_TYPE_NOTECARD, "Notes", "notecard", "Hi".toByteArray()),
            ),
        )

        val fakeImportSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)

        val preflight = coordinator.evaluatePreflight(archive)
        assertTrue(preflight.canRez)

        val quote = coordinator.quoteAssetUploads(archive, uploadBundledAssets = true, restoreScriptsAndNotecards = true)
        assertEquals(3, quote.quotedAssetsCount)
        assertEquals(10, quote.totalUploadPrice) // 10 for texture, 0 for script & notecard

        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            restoreScriptsAndNotecards = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(2, completed.rezzedPrimsCount)
        assertEquals(3, completed.uploadedAssetsCount)
        assertEquals(2, completed.restoredItemsCount)
        assertTrue(completed.linked)
        assertEquals(2, fakeImportSession.copiedTaskItems.size)
        assertEquals(listOf(500L, 501L), fakeImportSession.linkedLocalIds)
    }

    @Test
    fun `import halts cleanly on mid-stream disconnect and reports partial completion`() = runTest {
        val archive = OxpArchive(
            name = "Disconnect Build",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Prim 1"),
                OxpPrim(linkNumber = 2, isRoot = false, name = "Prim 2"),
            ),
        )
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId, disconnectAfterRezzes = 1)
        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)

        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false)
        assertTrue(outcome is OxpImportOutcome.Interrupted)
        val interrupted = outcome as OxpImportOutcome.Interrupted
        assertEquals(1, interrupted.rezzedPrimsCount)
        assertTrue(fakeImportSession.linkedLocalIds.isEmpty())
    }

    @Test
    fun `import applies remapped sculpt map and flags for sculpted prims and skips mesh sculpt records`() = runTest {
        val sculptTexId = UUID.fromString("88888888-8888-8888-8888-888888888888")
        val meshAssetId = UUID.fromString("99999999-9999-9999-9999-999999999999")
        val uploadedSculptTexId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val sculptTypeWithFlags = 1 or 0x40 or 0x80 // SPHERE + INVERT + MIRROR

        val archive = OxpArchive(
            name = "Sculpted Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Sculpted Prim",
                    sculpt = SculptInfo(assetId = sculptTexId, type = sculptTypeWithFlags),
                ),
                OxpPrim(
                    linkNumber = 2,
                    isRoot = false,
                    name = "Mesh Prim",
                    sculpt = SculptInfo(assetId = meshAssetId, type = 5), // SculptKind.MESH
                ),
            ),
            assets = mapOf(
                sculptTexId to OxpBundledAsset(sculptTexId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "SculptMap", "j2c", byteArrayOf(7, 8, 9)),
            ),
        )

        val fakeImportSession = FakeOxpImportSession(
            selfId = creatorId,
            uploadedAssetIdOverrides = mapOf("SculptMap" to uploadedSculptTexId),
        )
        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)

        val quoteSummary = coordinator.quoteAssetUploads(archive, uploadBundledAssets = true)
        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            prequotedUploads = quoteSummary.quotesByAssetId,
        )
        assertTrue(outcome is OxpImportOutcome.Completed)
        assertEquals(1, fakeImportSession.appliedSculpts.size)
        val (localId, appliedSculpt) = fakeImportSession.appliedSculpts.single()
        assertEquals(500L, localId)
        assertEquals(SculptInfo(assetId = uploadedSculptTexId, type = sculptTypeWithFlags), appliedSculpt)
    }

    @Test
    fun `cross-grid PBR import uploads textures before materials rewrites glTF texture UUIDs and applies uploaded material asset_id`() = runTest {
        // Material UUIDs intentionally sort lexicographically BEFORE texture UUID to verify upload tier ordering.
        val envelopeMatId = UUID.fromString("00000001-0000-0000-0000-000000000000")
        val rawJsonMatId = UUID.fromString("00000002-0000-0000-0000-000000000000")
        val baseTexId = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff")

        val uploadedTexId = UUID.fromString("11111111-aaaa-bbbb-cccc-222222222222")
        val uploadedEnvelopeMatId = UUID.fromString("33333333-aaaa-bbbb-cccc-444444444444")
        val uploadedRawMatId = UUID.fromString("55555555-aaaa-bbbb-cccc-666666666666")

        val originalGltfJson = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.7f, 0.6f, 1f),
            metallicFactor = 0.25f,
            roughnessFactor = 0.5f,
            textures = mapOf(TextureSlot.BASE_COLOR to baseTexId),
        ).toGltfJson()
        val llsdEnvelopeBytes = LlsdBinary.encode(
            mapOf(
                "version" to "1.1",
                "type" to GltfMaterial.ASSET_TYPE,
                "data" to originalGltfJson,
            ),
        )

        val archive = OxpArchive(
            name = "PBR Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "PBR Cube",
                    pbrMaterialIds = listOf(envelopeMatId, rawJsonMatId),
                ),
            ),
            assets = mapOf(
                envelopeMatId to OxpBundledAsset(envelopeMatId, OxpArchiveCodec.ASSET_TYPE_MATERIAL, "EnvelopeMat", "gltf", llsdEnvelopeBytes),
                rawJsonMatId to OxpBundledAsset(rawJsonMatId, OxpArchiveCodec.ASSET_TYPE_MATERIAL, "RawJsonMat", "gltf", originalGltfJson.toByteArray(Charsets.UTF_8)),
                baseTexId to OxpBundledAsset(baseTexId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "AlbedoTex", "j2c", byteArrayOf(1, 2, 3, 4)),
            ),
        )

        val fakeImportSession = FakeOxpImportSession(
            selfId = creatorId,
            uploadedAssetIdOverrides = mapOf(
                "AlbedoTex" to uploadedTexId,
                "EnvelopeMat" to uploadedEnvelopeMatId,
                "RawJsonMat" to uploadedRawMatId,
            ),
        )
        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)

        val quoteSummary = coordinator.quoteAssetUploads(archive, uploadBundledAssets = true)
        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            prequotedUploads = quoteSummary.quotesByAssetId,
        )
        assertTrue(outcome is OxpImportOutcome.Completed)

        // Textures must upload before materials.
        assertEquals(
            listOf("texture:AlbedoTex", "material:EnvelopeMat", "material:RawJsonMat"),
            fakeImportSession.uploadOrder,
        )

        // Both LLSD-enveloped and raw glTF JSON material uploads must reference the remapped texture UUID.
        assertEquals(2, fakeImportSession.uploadedMaterialPayloads.size)
        val uploadedEnvelopeBytes = fakeImportSession.uploadedMaterialPayloads.first { it.first == "EnvelopeMat" }.second
        val parsedUploadedEnvelope = GltfMaterial.parseAsset(uploadedEnvelopeBytes)
        assertEquals(uploadedTexId, parsedUploadedEnvelope.textures[TextureSlot.BASE_COLOR])

        val uploadedRawBytes = fakeImportSession.uploadedMaterialPayloads.first { it.first == "RawJsonMat" }.second
        val parsedUploadedRaw = GltfMaterial.parseGltf(uploadedRawBytes.toString(Charsets.UTF_8))
        assertEquals(uploadedTexId, parsedUploadedRaw.textures[TextureSlot.BASE_COLOR])

        // Phase 2 must apply uploaded base material asset IDs via applyFaceMaterial, never raw gltf_json overrides.
        assertTrue(fakeImportSession.committedFaceMaterialEdits.isEmpty())
        assertEquals(2, fakeImportSession.appliedFaceMaterials.size)
        assertEquals(0, fakeImportSession.appliedFaceMaterials[0].second)
        assertEquals(uploadedEnvelopeMatId, fakeImportSession.appliedFaceMaterials[0].third)
        assertEquals(1, fakeImportSession.appliedFaceMaterials[1].second)
        assertEquals(uploadedRawMatId, fakeImportSession.appliedFaceMaterials[1].third)
    }

    @Test
    fun `same-grid import applies base PBR material directly and restores only verified non-library agent inventory items`() = runTest {
        val personalFolderId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val libraryFolderId = UUID.randomUUID()

        val validAssetId = UUID.randomUUID()
        val libraryAssetId = UUID.randomUUID()
        val nilParentAssetId = UUID.randomUUID()
        val missingAssetId = UUID.randomUUID()
        val sameGridMaterialId = UUID.randomUUID()
        val sameGridSculptId = UUID.randomUUID()

        val validInventoryItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalFolderId,
            name = "Real Agent Script",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "Personal copy",
            assetId = validAssetId,
            creatorId = creatorId,
            ownerId = creatorId,
        )
        val libraryInventoryItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libraryFolderId,
            name = "Library Script",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "Read-only library",
            assetId = libraryAssetId,
            creatorId = thirdPartyId,
            ownerId = thirdPartyId,
        )
        val nilParentInventoryItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = Llsd.NIL_UUID,
            name = "Orphan Script",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "Invalid parent",
            assetId = nilParentAssetId,
            creatorId = creatorId,
            ownerId = creatorId,
        )

        val inventoryState = InventoryState(
            rootId = personalFolderId,
            libraryRootId = libraryRootId,
            libraryOwnerId = thirdPartyId,
            folders = mapOf(
                personalFolderId to InventoryFolder(id = personalFolderId, parentId = Llsd.NIL_UUID, name = "My Inventory", typeDefault = 8, version = 1),
                libraryRootId to InventoryFolder(id = libraryRootId, parentId = Llsd.NIL_UUID, name = "Library", typeDefault = 8, version = 1),
                libraryFolderId to InventoryFolder(id = libraryFolderId, parentId = libraryRootId, name = "Scripts", typeDefault = 10, version = 1),
            ),
            items = mapOf(
                personalFolderId to listOf(validInventoryItem, nilParentInventoryItem),
                libraryFolderId to listOf(libraryInventoryItem),
            ),
        )

        val archive = OxpArchive(
            name = "SameGrid Restore",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root Prim",
                    sculpt = SculptInfo(assetId = sameGridSculptId, type = 2),
                    pbrMaterialIds = listOf(sameGridMaterialId),
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(), // stale task item UUID from export
                            assetId = validAssetId,
                            name = "Real Agent Script",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = libraryAssetId,
                            name = "Library Script",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = nilParentAssetId,
                            name = "Orphan Script",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = missingAssetId,
                            name = "Missing Script",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                    ),
                ),
            ),
        )

        val fakeImportSession = FakeOxpImportSession(
            selfId = creatorId,
            initialInventory = inventoryState,
        )
        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)

        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false)
        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(0, completed.uploadedAssetsCount)
        assertEquals(1, completed.restoredItemsCount)
        assertEquals(3, completed.skippedItemsCount)

        // Original sculpt and base PBR material UUIDs applied directly on same-grid restore.
        assertEquals(listOf(500L to SculptInfo(sameGridSculptId, 2)), fakeImportSession.appliedSculpts)
        assertEquals(1, fakeImportSession.appliedFaceMaterials.size)
        assertEquals(sameGridMaterialId, fakeImportSession.appliedFaceMaterials.single().third)

        // Only the verified personal inventory item with real itemId and non-NIL parentId is copied.
        assertEquals(1, fakeImportSession.copiedTaskItems.size)
        val (copiedLocalId, copiedItem) = fakeImportSession.copiedTaskItems.single()
        assertEquals(500L, copiedLocalId)
        assertEquals(validInventoryItem.id, copiedItem.id)
        assertEquals(personalFolderId, copiedItem.parentId)
        assertEquals(validAssetId, copiedItem.assetId)
    }

    @Test
    fun `SculptInfo encode produces 17-byte PARAMS_SCULPT payload`() {
        val assetId = UUID.fromString("12345678-9abc-def0-1234-56789abcdef0")
        val typeFlags = 3 or 0x40
        val encoded = SculptInfo(assetId, typeFlags).encode()
        assertEquals(17, encoded.size)
        assertEquals(typeFlags, encoded[16].toInt() and 0xFF)
        var msb = 0L
        var lsb = 0L
        for (i in 0 until 8) {
            msb = (msb shl 8) or (encoded[i].toLong() and 0xFF)
            lsb = (lsb shl 8) or (encoded[8 + i].toLong() and 0xFF)
        }
        assertEquals(assetId, UUID(msb, lsb))
    }

    @Test
    fun `import preserves varregion coordinates beyond 256m and clamps standard regions`() = runTest {
        val archive = OxpArchive(
            name = "Varregion Tower",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Base", position = Vec3(10f, 20f, 30f)),
                OxpPrim(linkNumber = 2, isRoot = false, name = "Top", position = Vec3(22f, 45f, 35f)),
            ),
        )

        val varSession = FakeOxpImportSession(
            selfId = creatorId,
            regionSizeX = 512f,
            regionSizeY = 512f,
        )
        varSession.agentPosition.value = Vec3(400f, 350f, 30f)
        val varOutcome = OxpImportCoordinator(varSession, rezObjectTimeoutMs = 500L).importArchive(
            archive = archive,
            uploadBundledAssets = false,
            anchorOverride = Vec3(400f, 350f, 30f),
        )
        assertTrue(varOutcome is OxpImportOutcome.Completed)
        assertEquals(
            listOf(
                500L to Vec3(400f, 350f, 30f),
                501L to Vec3(412f, 375f, 35f),
            ),
            varSession.sentTransforms,
        )

        val stdSession = FakeOxpImportSession(selfId = creatorId)
        val stdOutcome = OxpImportCoordinator(stdSession, rezObjectTimeoutMs = 500L).importArchive(
            archive = archive,
            uploadBundledAssets = false,
            anchorOverride = Vec3(400f, 350f, 30f),
        )
        assertTrue(stdOutcome is OxpImportOutcome.Completed)
        assertEquals(
            listOf(
                500L to Vec3(256f, 256f, 30f),
                501L to Vec3(256f, 256f, 35f),
            ),
            stdSession.sentTransforms,
        )
    }

    @Test
    fun `multi-prim physical and temporary import defers dynamic flags until after linkObjects`() = runTest {
        val scriptAssetId = UUID.randomUUID()
        val archive = OxpArchive(
            name = "Physical Rover",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Body",
                    flags = StudioPlanFlags(
                        usePhysics = true,
                        isTemporary = false,
                        isPhantom = true,
                        castShadows = true,
                    ),
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = scriptAssetId,
                            name = "Drive.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                    ),
                ),
                OxpPrim(
                    linkNumber = 2,
                    isRoot = false,
                    name = "Wheel",
                    flags = StudioPlanFlags(
                        usePhysics = false,
                        isTemporary = true,
                        isPhantom = false,
                        castShadows = false,
                    ),
                ),
            ),
            assets = mapOf(
                scriptAssetId to OxpBundledAsset(scriptAssetId, OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, "Drive.lsl", "lsl", "default{}".toByteArray()),
            ),
        )

        val fakeImportSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)
        val quote = coordinator.quoteAssetUploads(archive, uploadBundledAssets = true, restoreScriptsAndNotecards = true)
        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            restoreScriptsAndNotecards = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue(outcome is OxpImportOutcome.Completed)
        assertTrue((outcome as OxpImportOutcome.Completed).linked)

        val linkIdx = fakeImportSession.eventLog.indexOf("link:500,501")
        assertTrue("Expected linkObjects call in ${fakeImportSession.eventLog}", linkIdx >= 0)

        val preLinkEvents = fakeImportSession.eventLog.subList(0, linkIdx)
        val postLinkEvents = fakeImportSession.eventLog.subList(linkIdx + 1, fakeImportSession.eventLog.size)

        assertTrue(preLinkEvents.contains("flags:500:phys=false:temp=false:phantom=true:shadows=true"))
        assertTrue(preLinkEvents.contains("copyContent:500:Drive.lsl"))
        assertTrue(preLinkEvents.contains("flags:501:phys=false:temp=false:phantom=false:shadows=false"))
        assertFalse(
            "Dynamic physics/temporary flags must not be applied before linking: $preLinkEvents",
            preLinkEvents.any { it.contains("phys=true") || it.contains("temp=true") },
        )
        assertEquals(
            listOf(
                "flags:500:phys=true:temp=false:phantom=true:shadows=true",
                "flags:501:phys=false:temp=true:phantom=false:shadows=false",
            ),
            postLinkEvents,
        )
    }

    @Test
    fun `single-prim physical import applies dynamic flags after content restore`() = runTest {
        val notecardAssetId = UUID.randomUUID()
        val archive = OxpArchive(
            name = "Temp Crate",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Crate",
                    flags = StudioPlanFlags(
                        usePhysics = true,
                        isTemporary = true,
                        isPhantom = false,
                        castShadows = true,
                    ),
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = notecardAssetId,
                            name = "Readme",
                            assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
                            invType = 7,
                        ),
                    ),
                ),
            ),
            assets = mapOf(
                notecardAssetId to OxpBundledAsset(notecardAssetId, OxpArchiveCodec.ASSET_TYPE_NOTECARD, "Readme", "notecard", "Hello".toByteArray()),
            ),
        )

        val fakeImportSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)
        val quote = coordinator.quoteAssetUploads(archive, uploadBundledAssets = true, restoreScriptsAndNotecards = true)
        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            restoreScriptsAndNotecards = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue(outcome is OxpImportOutcome.Completed)
        assertFalse((outcome as OxpImportOutcome.Completed).linked)
        assertTrue(fakeImportSession.linkedLocalIds.isEmpty())
        assertEquals(
            listOf(
                "flags:500:phys=false:temp=false:phantom=false:shadows=true",
                "copyContent:500:Readme",
                "flags:500:phys=true:temp=true:phantom=false:shadows=true",
            ),
            fakeImportSession.eventLog,
        )
    }

    @Test
    fun `disconnect before linking skips deferred physics flag finalization`() = runTest {
        val archive = OxpArchive(
            name = "Disconnected Physical Build",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Root", flags = StudioPlanFlags(usePhysics = true)),
                OxpPrim(linkNumber = 2, isRoot = false, name = "Child", flags = StudioPlanFlags(isTemporary = true)),
            ),
        )
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId, disconnectAfterRezzes = 1)
        val outcome = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L).importArchive(
            archive = archive,
            uploadBundledAssets = false,
        )
        assertTrue(outcome is OxpImportOutcome.Interrupted)
        assertTrue(fakeImportSession.linkedLocalIds.isEmpty())
        assertFalse(
            "Deferred physics/temporary flags must not run after disconnect",
            fakeImportSession.eventLog.any { it.contains("phys=true") || it.contains("temp=true") },
        )
    }

    @Test
    fun `import fails fast when required asset upload quote is missing from prequotedUploads`() = runTest {
        val archive = OxpArchive(
            name = "Unquoted Build",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Root Base"),
            ),
            assets = mapOf(
                permittedTexId to OxpBundledAsset(
                    permittedTexId,
                    OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                    "Wood",
                    "j2c",
                    byteArrayOf(1, 2, 3),
                ),
            ),
        )
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)

        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            restoreScriptsAndNotecards = true,
            prequotedUploads = emptyMap(),
        )
        assertTrue(outcome is OxpImportOutcome.Failed)
        val failed = outcome as OxpImportOutcome.Failed
        assertEquals(0, failed.uploadedAssetsCount)
        assertEquals(0, failed.rezzedPrimsCount)
        assertEquals(0, fakeImportSession.uploadCount)
        assertTrue(failed.cause is IllegalStateException)
    }

    private class FakeOxpExportSession(
        override val selfId: UUID?,
        override val gridPlatform: GridPlatform,
        override val scene: SceneStore,
        override val objectProperties: MutableStateFlow<Map<UUID, ObjectInspectInfo>>,
        override val taskInventories: MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>,
        override val taskInventoryStates: MutableStateFlow<Map<UUID, TaskInventoryLoadState>>,
        override val inventory: MutableStateFlow<InventoryState>,
        private val textureBytes: Map<UUID, ByteArray> = emptyMap(),
        private val taskAssetBytes: Map<UUID, ByteArray> = emptyMap(),
    ) : OxpExportSession {
        override val state: StateFlow<ConnectionState> = MutableStateFlow(ConnectionState.CONNECTED)
        override val gridName: String = "TestGrid"

        override fun requestObjectProperties(localId: Long, fullId: UUID?, force: Boolean) {}
        override fun requestTaskInventory(localId: Long) {}
        override suspend fun fetchRawTextureBytes(textureId: UUID): ByteArray? = textureBytes[textureId]
        override suspend fun fetchRawAssetBytes(assetId: UUID, assetType: Int): ByteArray? = textureBytes[assetId] ?: taskAssetBytes[assetId]
        override suspend fun fetchTaskAssetBytes(
            taskId: UUID,
            itemId: UUID,
            assetType: Int,
            ownerId: UUID?,
            assetId: UUID?,
        ): ByteArray? = assetId?.let { taskAssetBytes[it] } ?: taskAssetBytes[itemId]
    }

    private class FakeOxpImportSession(
        override val selfId: UUID?,
        private val disconnectAfterRezzes: Int = Int.MAX_VALUE,
        initialInventory: InventoryState = InventoryState(),
        private val uploadedAssetIdOverrides: Map<String, UUID> = emptyMap(),
        override val regionSizeX: Float = 256f,
        override val regionSizeY: Float = 256f,
    ) : OxpImportSession {
        private var nextLocalId = 500L
        private var rezCount = 0

        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val parcel = MutableStateFlow<ParcelInfo?>(
            ParcelInfo(
                localId = 1,
                name = "Sandbox Island",
                description = "",
                areaSqm = 4096,
                ownerId = selfId ?: UUID(0L, 0L),
                maxPrims = 500,
                totalPrims = 88,
                musicUrl = "",
                mediaUrl = "",
                parcelFlags = ParcelFlags.CREATE_OBJECTS,
                groupId = UUID(0L, 0L),
                ownerIsGroup = false,
            ),
        )
        override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 30f))
        override val activeGroupId = MutableStateFlow<UUID?>(null)
        override val groups = MutableStateFlow<List<GroupInfo>>(emptyList())
        override val rlvaAllowsRez: Boolean = true
        override val scene = SceneStore()
        override val inventory = MutableStateFlow(initialInventory)

        val uploadOrder = mutableListOf<String>()
        val uploadedMaterialPayloads = mutableListOf<Pair<String, ByteArray>>()
        val appliedSculpts = mutableListOf<Pair<Long, SculptInfo?>>()
        val appliedFaceMaterials = mutableListOf<Triple<UUID, Int, UUID>>()
        val committedFaceMaterialEdits = mutableListOf<Triple<UUID, Int, GltfMaterial>>()
        val copiedTaskItems = mutableListOf<Pair<Long, InventoryItem>>()
        val sentTransforms = mutableListOf<Pair<Long, Vec3?>>()
        val eventLog = mutableListOf<String>()
        var linkedLocalIds: List<Long> = emptyList()
        var uploadCount = 0

        private fun quote(price: Int, assetType: String, assetTypeCode: Int) = AssetUploadQuote(
            assetType = assetType,
            inventoryType = assetType,
            assetTypeCode = assetTypeCode,
            invTypeCode = assetTypeCode,
            folderId = UUID.randomUUID(),
            name = "Asset",
            description = "Imported",
            nextOwnerMask = 581632,
            uploaderUrl = "https://example.invalid/upload",
            uploadPrice = price,
        )

        override suspend fun requestTextureUploadQuote(name: String, description: String) = quote(10, "texture", 0)
        override suspend fun requestMaterialUploadQuote(name: String, description: String) = quote(0, "material", 57)
        override suspend fun requestSoundUploadQuote(name: String, description: String) = quote(10, "sound", 1)
        override suspend fun requestAnimationUploadQuote(name: String, description: String) = quote(10, "animation", 20)
        override suspend fun requestNotecardUploadQuote(name: String, description: String) = quote(0, "notecard", 7)
        override suspend fun requestScriptUploadQuote(name: String, description: String) = quote(0, "lsltext", 10)

        private fun uploaded(name: String): UploadedAssetResult {
            uploadCount++
            return UploadedAssetResult(
                assetId = uploadedAssetIdOverrides[name] ?: UUID.randomUUID(),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override suspend fun uploadTexture(name: String, imageBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "texture:$name"
            return uploaded(name)
        }

        override suspend fun uploadMaterialAsset(name: String, gltfMaterialBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "material:$name"
            uploadedMaterialPayloads += name to gltfMaterialBytes.copyOf()
            return uploaded(name)
        }

        override suspend fun uploadSoundAsset(name: String, soundBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "sound:$name"
            return uploaded(name)
        }

        override suspend fun uploadAnimationAsset(name: String, animBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "animation:$name"
            return uploaded(name)
        }

        override suspend fun uploadNotecardAsset(name: String, notecardBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "notecard:$name"
            return uploaded(name)
        }

        override suspend fun uploadScriptAsset(name: String, scriptBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "script:$name"
            return uploaded(name)
        }

        override fun rezPrim(preset: PrimPreset): Boolean {
            val id = nextLocalId++
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(ObjectSpec(localId = id, fullId = UUID.randomUUID(), position = Vec3(128f, 128f, 30f))),
                ),
            )
            rezCount++
            if (rezCount >= disconnectAfterRezzes) {
                state.value = ConnectionState.DISCONNECTED
            }
            return true
        }

        override fun updateObjectShape(localId: Long, params: PrimParams) {}
        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {
            sentTransforms += localId to position
        }
        override fun renameObject(localId: Long, name: String, description: String) {}
        override fun updateObjectFlags(localId: Long, usePhysics: Boolean, isTemporary: Boolean, isPhantom: Boolean, castShadows: Boolean) {
            eventLog += "flags:$localId:phys=$usePhysics:temp=$isTemporary:phantom=$isPhantom:shadows=$castShadows"
        }
        override fun updateObjectLight(localId: Long, params: LightParams?) {}
        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) {}
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) {}
        override fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) {
            appliedSculpts += localId to sculpt
        }
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) {}
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {}
        override suspend fun applyFaceMaterial(objectId: UUID, side: Int, assetId: UUID): Boolean {
            appliedFaceMaterials += Triple(objectId, side, assetId)
            return true
        }
        override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean {
            committedFaceMaterialEdits += Triple(objectId, side, material)
            return true
        }
        override fun copyInventoryToTask(localId: Long, item: InventoryItem) {
            copiedTaskItems += localId to item
            eventLog += "copyContent:$localId:${item.name}"
        }
        override fun linkObjects(localIds: List<Long>) {
            linkedLocalIds = localIds
            eventLog += "link:${localIds.joinToString(",")}"
        }
    }
}
