package app.linkpoint.core.scene

import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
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
                name = "MyScript.lsl",
                assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                invType = 10,
                description = "",
                assetId = scriptAssetId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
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
    fun `export fails without emitting dangling inventory items when asset or content downloads return null or empty`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val emptyTexId = UUID.randomUUID()
        val missingScriptAssetId = UUID.randomUUID()

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 200L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(200L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(permittedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = mapOf(1 to FaceAppearance(emptyTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)),
                ),
            )
        }

        val folderId = UUID.randomUUID()
        val invItems = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Valid Tex",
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
                name = "Empty Tex",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = emptyTexId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "MissingScript.lsl",
                assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                invType = 10,
                description = "",
                assetId = missingScriptAssetId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
        )
        val missingScriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = rootFullId,
            assetId = missingScriptAssetId,
            name = "MissingScript.lsl",
            description = "",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            ownerId = creatorId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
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
                        name = "Incomplete Build",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(mapOf(rootFullId to listOf(missingScriptItem))),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(listOf(missingScriptItem)))),
            inventory = MutableStateFlow(InventoryState(items = mapOf(folderId to invItems))),
            textureBytes = mapOf(
                permittedTexId to byteArrayOf(1, 2, 3),
                emptyTexId to byteArrayOf(), // empty download must fail
            ),
            taskAssetBytes = emptyMap(), // null download must fail
        )

        val coordinator = OxpExportCoordinator(fakeSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(200L, includeContents = true)
        assertEquals(2, audit.permittedAssets.size)
        assertEquals(1, audit.permittedContents.size)

        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(audit, includeContents = true, output = out)
        assertTrue("Expected Failed outcome on missing/empty downloads, got $outcome", outcome is OxpExportOutcome.Failed)
        val failed = outcome as OxpExportOutcome.Failed
        assertEquals(1, failed.downloadedAssetsCount)
        assertEquals(3, failed.totalAssetsCount)
        assertEquals(1, failed.failedAssetsCount)
        assertEquals(1, failed.failedContentsCount)
        assertEquals(0, out.size())
    }

    @Test
    fun `audit records task inventory Failed and TimedOut states instead of collapsing to empty lists`() = runTest {
        val scene = SceneStore()
        val failedPrimId = UUID.randomUUID()
        val timedOutPrimId = UUID.randomUUID()

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 300L, fullId = failedPrimId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 301L, fullId = timedOutPrimId, position = Vec3(129f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(301L) { it.copy(parentId = 300L) }

        val fakeSession = FakeOxpExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            objectProperties = MutableStateFlow(
                mapOf(
                    failedPrimId to ObjectInspectInfo(
                        objectId = failedPrimId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        name = "Failed Inventory Prim",
                    ),
                    timedOutPrimId to ObjectInspectInfo(
                        objectId = timedOutPrimId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        name = "TimedOut Inventory Prim",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(
                mapOf(
                    failedPrimId to TaskInventoryLoadState.Failed("Xfer aborted"),
                    timedOutPrimId to TaskInventoryLoadState.Loading,
                ),
            ),
            inventory = MutableStateFlow(InventoryState()),
        )

        val coordinator = OxpExportCoordinator(fakeSession, metadataTimeoutMs = 50L)
        val audit = coordinator.auditLinkset(300L, includeContents = true)

        assertEquals(2, audit.inventoryLoadFailures.size)
        val failedEntry = audit.inventoryLoadFailures.first { it.primFullId == failedPrimId }
        assertEquals(OxpTaskInventoryFailureReason.FAILED, failedEntry.reason)
        assertEquals("Xfer aborted", failedEntry.detail)
        val timedOutEntry = audit.inventoryLoadFailures.first { it.primFullId == timedOutPrimId }
        assertEquals(OxpTaskInventoryFailureReason.TIMED_OUT, timedOutEntry.reason)
        assertFalse(audit.isFullyPermitted)
    }

    @Test
    fun `export maps 0x00000010L update flag to isTemporary true and ignores 0x00000800L`() = runTest {
        val scene = SceneStore()
        val tempFullId = UUID.randomUUID()
        val nonTempFullId = UUID.randomUUID()

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 400L, fullId = tempFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(400L) { it.copy(updateFlags = 0x00000010L) }
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 401L, fullId = nonTempFullId, position = Vec3(129f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(401L) { it.copy(parentId = 400L, updateFlags = 0x00000800L) }

        val fakeSession = FakeOxpExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            objectProperties = MutableStateFlow(
                mapOf(
                    tempFullId to ObjectInspectInfo(
                        objectId = tempFullId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        name = "Temporary Root",
                    ),
                    nonTempFullId to ObjectInspectInfo(
                        objectId = nonTempFullId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        name = "Permanent Child",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(
                mapOf(
                    tempFullId to TaskInventoryLoadState.Loaded(emptyList()),
                    nonTempFullId to TaskInventoryLoadState.Loaded(emptyList()),
                ),
            ),
            inventory = MutableStateFlow(InventoryState()),
        )

        val coordinator = OxpExportCoordinator(fakeSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(400L, includeContents = false)
        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(audit, includeContents = false, output = out)
        assertTrue(outcome is OxpExportOutcome.Completed)

        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertTrue(decoded.linkset[0].flags.isTemporary)
        assertFalse(decoded.linkset[1].flags.isTemporary)
    }

    @Test
    fun `export audits bundles permitted legacy Blinn-Phong materials and strips denied legacy materials`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val permittedLegacyMatId = UUID.randomUUID()
        val deniedLegacyMatId = UUID.randomUUID()
        val permittedNormId = UUID.randomUUID()
        val permittedSpecId = UUID.randomUUID()
        val thirdPartyNormId = UUID.randomUUID()

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 500L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(500L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(
                        textureId = permittedTexId,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                        materialId = permittedLegacyMatId,
                    ),
                    faces = mapOf(
                        1 to FaceAppearance(
                            textureId = permittedTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = deniedLegacyMatId,
                        ),
                    ),
                ),
            )
        }

        val folderId = UUID.randomUUID()
        val invItems = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Base Diffuse",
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
                name = "My Normal Map",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = permittedNormId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "My Specular Map",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = permittedSpecId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Store Normal Map",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = thirdPartyNormId,
                creatorId = thirdPartyId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
        )

        val permittedLegacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 120,
            normMap = permittedNormId,
            specMap = permittedSpecId,
            specExp = 80,
            envIntensity = 30,
        )
        val deniedLegacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.BLEND,
            normMap = thirdPartyNormId,
            specMap = permittedSpecId,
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
                        name = "Legacy Surface Prim",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(emptyList()))),
            inventory = MutableStateFlow(InventoryState(items = mapOf(folderId to invItems))),
            textureBytes = mapOf(
                permittedTexId to byteArrayOf(1, 2, 3),
                permittedNormId to byteArrayOf(4, 5, 6),
                permittedSpecId to byteArrayOf(7, 8, 9),
                thirdPartyNormId to byteArrayOf(9, 9, 9),
            ),
            legacyMaterials = mapOf(
                permittedLegacyMatId to permittedLegacyMat,
                deniedLegacyMatId to deniedLegacyMat,
            ),
        )

        val coordinator = OxpExportCoordinator(fakeSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(500L, includeContents = false)

        assertTrue(permittedLegacyMatId in audit.legacyMaterials)
        assertFalse(deniedLegacyMatId in audit.legacyMaterials)
        assertTrue(audit.permittedAssets.any { it.assetId == permittedNormId })
        assertTrue(audit.permittedAssets.any { it.assetId == permittedSpecId })
        assertTrue(audit.blockedAssets.any { it.assetId == thirdPartyNormId })

        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(audit, includeContents = false, output = out)
        assertTrue(outcome is OxpExportOutcome.Completed)

        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertEquals(permittedLegacyMat, decoded.legacyMaterials[permittedLegacyMatId])
        assertFalse(deniedLegacyMatId in decoded.legacyMaterials)
        assertTrue(permittedNormId in decoded.assets)
        assertTrue(permittedSpecId in decoded.assets)
        assertFalse(thirdPartyNormId in decoded.assets)
        assertEquals(permittedLegacyMatId, decoded.linkset[0].textures?.default?.materialId)
        assertEquals(FaceAppearance.NULL_ID, decoded.linkset[0].textures?.face(1)?.materialId)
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
        private val legacyMaterials: Map<UUID, LegacyMaterial> = emptyMap(),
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
        override suspend fun fetchLegacyMaterials(materialIds: List<UUID>): Map<UUID, LegacyMaterial> = materialIds.mapNotNull { id -> legacyMaterials[id]?.let { id to it } }.toMap()
    }

    private class FakeOxpImportSession(
        override val selfId: UUID?,
        private val disconnectAfterRezzes: Int = Int.MAX_VALUE,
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

        val copiedTaskItems = mutableListOf<Pair<Long, InventoryItem>>()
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

        private fun uploaded(): UploadedAssetResult {
            uploadCount++
            return UploadedAssetResult(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
        }

        override suspend fun uploadTexture(name: String, imageBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded()
        override suspend fun uploadMaterialAsset(name: String, gltfMaterialBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded()
        override suspend fun uploadSoundAsset(name: String, soundBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded()
        override suspend fun uploadAnimationAsset(name: String, animBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded()
        override suspend fun uploadNotecardAsset(name: String, notecardBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded()
        override suspend fun uploadScriptAsset(name: String, scriptBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded()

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
        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {}
        override fun renameObject(localId: Long, name: String, description: String) {}
        override fun updateObjectFlags(localId: Long, usePhysics: Boolean, isTemporary: Boolean, isPhantom: Boolean, castShadows: Boolean) {}
        override fun updateObjectLight(localId: Long, params: LightParams?) {}
        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) {}
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) {}
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) {}
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {}
        override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean = true
        override fun copyInventoryToTask(localId: Long, item: InventoryItem) {
            copiedTaskItems += localId to item
        }
        override fun linkObjects(localIds: List<Long>) {
            linkedLocalIds = localIds
        }
    }
}
