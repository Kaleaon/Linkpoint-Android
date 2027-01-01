package app.linkpoint.core.scene

import app.linkpoint.core.RlvaViewRestrictedException
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.createTestViewerSession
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
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.recordIn
import app.linkpoint.core.scriptAssetCacheKey
import app.linkpoint.core.textureAssetCacheKey
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.abs

class OxpExportImportCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val creatorId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val thirdPartyId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val permittedTexId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val restrictedTexId = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val scriptAssetId = UUID.fromString("55555555-5555-5555-5555-555555555555")
    private val blockedScriptAssetId = UUID.fromString("66666666-6666-6666-6666-666666666666")
    private val notecardAssetId = UUID.fromString("77777777-7777-7777-7777-777777777777")

    @Test
    fun `import without agent position fails closed instead of fabricating region centre`() = runTest {
        val archive = OxpArchive(
            name = "Unanchored Build",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Root", position = Vec3(10f, 20f, 30f)),
            ),
            assets = emptyMap(),
        )
        val session = FakeOxpImportSession(selfId = creatorId)
        session.agentPosition.value = null
        val coordinator = OxpImportCoordinator(session, rezObjectTimeoutMs = 500L)

        val preflight = coordinator.evaluatePreflight(archive)
        assertFalse(preflight.canRez)
        assertTrue(StudioPlanPreflightBlocker.AnchorUnavailable in preflight.blockers)

        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false)
        assertTrue("Expected Blocked, got $outcome", outcome is OxpImportOutcome.Blocked)
        val blocked = outcome as OxpImportOutcome.Blocked
        assertTrue(StudioPlanPreflightBlocker.AnchorUnavailable in blocked.preflight.blockers)
        assertTrue(session.uploadOrder.isEmpty())

        // An explicit anchor override resolves the anchor and unblocks preflight.
        assertTrue(
            coordinator.evaluatePreflight(archive, anchorOverride = Vec3(10f, 20f, 30f)).canRez,
        )
    }

    @Test
    fun `import and preflight block with RlvaEditRestricted when edit is locked despite rez allowed`() = runTest {
        val archive = OxpArchive(
            name = "EditLockedBuild",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Root", position = Vec3(10f, 20f, 30f)),
            ),
            assets = emptyMap(),
        )
        val session = FakeOxpImportSession(selfId = creatorId)
        session.rlvaAllowsEdit = false
        val coordinator = OxpImportCoordinator(session, rezObjectTimeoutMs = 500L)

        val directPreflight = evaluateOxpImportPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = session.parcel.value,
            selfId = creatorId,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = false,
            archive = archive,
        )
        assertFalse(directPreflight.canRez)
        assertTrue(StudioPlanPreflightBlocker.RlvaEditRestricted in directPreflight.blockers)
        assertFalse(StudioPlanPreflightBlocker.RlvaRezRestricted in directPreflight.blockers)

        val preflight = coordinator.evaluatePreflight(archive)
        assertFalse(preflight.canRez)
        assertTrue(StudioPlanPreflightBlocker.RlvaEditRestricted in preflight.blockers)

        val outcome = coordinator.importArchive(archive, uploadBundledAssets = true)
        assertTrue("Expected Blocked, got $outcome", outcome is OxpImportOutcome.Blocked)
        val blocked = outcome as OxpImportOutcome.Blocked
        assertTrue(StudioPlanPreflightBlocker.RlvaEditRestricted in blocked.preflight.blockers)
        assertTrue(session.uploadOrder.isEmpty())
        assertTrue(session.rezFlags.isEmpty())
    }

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
    fun `export audit ignores sentinel material and BoM texture ids but keeps blank and invisible textures`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val sentinelMaterialIds = listOf(
            FaceAppearance.NULL_ID,
            FaceAppearance.BLANK_ID,
            AvatarTextureSlots.IMG_INVISIBLE,
            AvatarTextureSlots.IMG_DEFAULT_AVATAR,
            AvatarTextureSlots.BOM_HEAD,
        )
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 510L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(510L) {
            it.copy(
                materialIds = sentinelMaterialIds,
                textures = TextureEntry(
                    default = FaceAppearance(
                        textureId = FaceAppearance.BLANK_ID,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                        materialId = AvatarTextureSlots.BOM_HEAD,
                    ),
                    faces = mapOf(
                        1 to FaceAppearance(
                            textureId = AvatarTextureSlots.BOM_HEAD,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = FaceAppearance.BLANK_ID,
                        ),
                        2 to FaceAppearance(
                            textureId = AvatarTextureSlots.IMG_INVISIBLE,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = AvatarTextureSlots.IMG_INVISIBLE,
                        ),
                    ),
                ),
            )
        }
        // Even inventory records claiming the sentinels as owned assets must
        // not make them auditable or fetchable as materials.
        val folderId = UUID.randomUUID()
        val invItems = sentinelMaterialIds.map { sentinel ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Sentinel $sentinel",
                assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                invType = 0,
                description = "",
                assetId = sentinel,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            )
        }
        val fetchedRaw = ArrayList<UUID>()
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
                        name = "Sentinel Prim",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(emptyList()))),
            inventory = MutableStateFlow(InventoryState(items = mapOf(folderId to invItems))),
            textureBytes = mapOf(
                FaceAppearance.BLANK_ID to byteArrayOf(1, 2, 3),
                AvatarTextureSlots.IMG_INVISIBLE to byteArrayOf(4, 5, 6),
                AvatarTextureSlots.BOM_HEAD to byteArrayOf(9, 9, 9),
            ),
            legacyMaterials = sentinelMaterialIds.associateWith { LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.MASK, alphaMaskCutoff = 120) },
        )
        fakeSession.onFetchRawAsset = { id, _ -> fetchedRaw += id }
        val coordinator = OxpExportCoordinator(fakeSession, metadataTimeoutMs = 200L)
        val poisonedAudit = coordinator.auditLinkset(510L, includeContents = false)
        assertEquals(
            setOf(FaceAppearance.BLANK_ID, AvatarTextureSlots.IMG_INVISIBLE),
            poisonedAudit.assetEntries.map { it.assetId }.toSet(),
        )
        assertTrue("Wrong-type ownership records cannot authorize textures", poisonedAudit.permittedAssets.isEmpty())
        assertTrue(poisonedAudit.legacyMaterials.isEmpty())
        assertTrue(fetchedRaw.isEmpty())
        val textureItems = invItems.filter { it.assetId == FaceAppearance.BLANK_ID || it.assetId == AvatarTextureSlots.IMG_INVISIBLE }
            .map { it.copy(id = UUID.randomUUID(), assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE) }
        fakeSession.inventory.value = InventoryState(items = mapOf(folderId to (invItems + textureItems)))
        val audit = coordinator.auditLinkset(510L, includeContents = false)

        // Only the real blank/invisible textures are audited; no sentinel
        // material or BoM texture entry, legacy resolution, or raw fetch.
        assertEquals(
            setOf(FaceAppearance.BLANK_ID, AvatarTextureSlots.IMG_INVISIBLE),
            audit.assetEntries.map { it.assetId }.toSet(),
        )
        assertTrue(audit.assetEntries.all { it.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE })
        assertEquals(
            setOf(FaceAppearance.BLANK_ID, AvatarTextureSlots.IMG_INVISIBLE),
            audit.permittedAssets.map { it.assetId }.toSet(),
        )
        assertTrue(audit.legacyMaterials.isEmpty())
        assertTrue("sentinel materials must not be fetched: $fetchedRaw", fetchedRaw.isEmpty())

        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(audit, includeContents = false, output = out)
        assertTrue(outcome is OxpExportOutcome.Completed)
        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertEquals(
            setOf(FaceAppearance.BLANK_ID, AvatarTextureSlots.IMG_INVISIBLE),
            decoded.assets.keys,
        )
        assertTrue(decoded.legacyMaterials.isEmpty())
        assertEquals(List(sentinelMaterialIds.size) { Llsd.NIL_UUID }, decoded.linkset[0].pbrMaterialIds)
        assertEquals(FaceAppearance.NULL_ID, decoded.linkset[0].textures?.default?.materialId)
        assertEquals(FaceAppearance.BLANK_ID, decoded.linkset[0].textures?.face(1)?.textureId)
    }

    @Test
    fun `export task-fetches sentinel-asset contents and bundles them under item ids`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 520L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        // Non-script content whose asset id is a BoM sentinel and a script
        // whose asset id is the blank sentinel: both asset ids are masked,
        // so the payloads must come from the task transfer and bundle
        // under the item ids, never under a sentinel or a raw fetch.
        val soundItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = rootFullId,
            assetId = AvatarTextureSlots.BOM_HEAD,
            name = "Masked Sound",
            description = "",
            assetType = 1,
            invType = 1,
            ownerId = creatorId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val scriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = rootFullId,
            assetId = FaceAppearance.BLANK_ID,
            name = "MaskedScript.lsl",
            description = "",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            ownerId = creatorId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val fetchedRaw = ArrayList<UUID>()
        val fetchedTaskItems = ArrayList<UUID>()
        val fakeSession = FakeOxpExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.OPENSIM,
            scene = scene,
            objectProperties = MutableStateFlow(
                mapOf(
                    rootFullId to ObjectInspectInfo(
                        objectId = rootFullId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        name = "Masked Contents Prim",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(mapOf(rootFullId to listOf(soundItem, scriptItem))),
            taskInventoryStates = MutableStateFlow(
                mapOf(rootFullId to TaskInventoryLoadState.Loaded(listOf(soundItem, scriptItem))),
            ),
            inventory = MutableStateFlow(InventoryState()),
            taskAssetBytes = mapOf(
                AvatarTextureSlots.BOM_HEAD to byteArrayOf(7, 7, 7),
                FaceAppearance.BLANK_ID to "default { state_entry() {} }".toByteArray(),
            ),
        )
        fakeSession.onFetchRawAsset = { id, _ -> fetchedRaw += id }
        fakeSession.onFetchTaskAsset = { _, itemId, _ -> fetchedTaskItems += itemId }
        val coordinator = OxpExportCoordinator(fakeSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(520L, includeContents = true)
        assertEquals(2, audit.permittedContents.size)

        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(audit, includeContents = true, output = out)
        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpExportOutcome.Completed)
        assertEquals(setOf(soundItem.itemId, scriptItem.itemId), fetchedTaskItems.toSet())
        assertTrue("sentinel contents must not be raw-fetched: $fetchedRaw", fetchedRaw.isEmpty())
        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertEquals(setOf(soundItem.itemId, scriptItem.itemId), decoded.assets.keys)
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
    fun `import rejects malformed face indices before upload or rez`() = runTest {
        val legacyId = UUID.randomUUID()
        val face = FaceAppearance(
            textureId = permittedTexId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            materialId = legacyId,
        )
        val root = OxpPrim(
            linkNumber = 1,
            isRoot = true,
            name = "Malformed Mesh",
            position = Vec3(128f, 128f, 30f),
            sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 5),
            textures = TextureEntry(default = face, faces = emptyMap()),
        )
        val invalidPrims = listOf(-1, 64, 100_000_000, Int.MAX_VALUE).map { index ->
            root.copy(textures = TextureEntry(default = face, faces = mapOf(index to face)))
        } + root.copy(pbrMaterialIds = List(65) { Llsd.NIL_UUID })
        for (prim in invalidPrims) {
            val archive = OxpArchive(
                name = "Malformed Face Archive",
                linkset = listOf(prim),
                assets = mapOf(
                    permittedTexId to OxpBundledAsset(
                        assetId = permittedTexId,
                        assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                        name = "Diffuse",
                        extension = "j2c",
                        bytes = byteArrayOf(1, 2, 3),
                    ),
                ),
                legacyMaterials = mapOf(legacyId to LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.MASK)),
            )
            val session = FakeOxpImportSession(selfId = creatorId)
            val coordinator = OxpImportCoordinator(session, rezObjectTimeoutMs = 500L)
            val quote = coordinator.quoteAssetUploads(archive)
            val outcome = coordinator.importArchive(archive, prequotedUploads = quote.quotesByAssetId)
            assertTrue("Expected Failed, got $outcome", outcome is OxpImportOutcome.Failed)
            assertTrue((outcome as OxpImportOutcome.Failed).cause.message.orEmpty().contains("face indices"))
            assertEquals(0, session.uploadCount)
            assertTrue(session.sentAddFlags.isEmpty())
            assertTrue(session.committedLegacyMaterials.isEmpty())
        }
    }

    @Test
    fun `import round-trip restores remapped legacy materials to default and explicit faces`() = runTest {
        val rootFullId = UUID.randomUUID()
        val normTexId = UUID.randomUUID()
        val specTexId = UUID.randomUUID()
        val face2NormTexId = UUID.randomUUID()
        val defaultLegacyMatId = UUID.randomUUID()
        val face2LegacyMatId = UUID.randomUUID()

        val defaultLegacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = normTexId,
            normTransform = TextureTransform(scaleU = 2f, scaleV = 3f, offsetU = 0.25f, offsetV = -0.1f, rotation = 0.5f),
            specMap = specTexId,
            specTransform = TextureTransform(scaleU = 1.5f, scaleV = 1.5f, offsetU = 0.1f, offsetV = 0.2f, rotation = 0.25f),
            specColorR = 0.8f,
            specColorG = 0.6f,
            specColorB = 0.4f,
            specColorA = 1.0f,
            specExp = 110,
            envIntensity = 42,
        )
        val face2LegacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
            alphaMaskCutoff = 0,
            normMap = face2NormTexId,
            specMap = null,
            specExp = 200,
            envIntensity = 80,
        )

        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 510L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 30f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(510L) { obj ->
            obj.copy(
                textures = TextureEntry(
                    default = FaceAppearance(
                        textureId = permittedTexId,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                        materialId = defaultLegacyMatId,
                    ),
                    faces = mapOf(
                        2 to FaceAppearance(
                            textureId = permittedTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = face2LegacyMatId,
                        ),
                        4 to FaceAppearance(
                            textureId = permittedTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = FaceAppearance.NULL_ID,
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
                name = "Diffuse Tex",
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
                name = "Default Norm",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = normTexId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Default Spec",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = specTexId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Face2 Norm",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = face2NormTexId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
        )
        val exportSession = FakeOxpExportSession(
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
                        name = "Legacy Surface Box",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(emptyList()))),
            inventory = MutableStateFlow(InventoryState(items = mapOf(folderId to invItems))),
            textureBytes = mapOf(
                permittedTexId to byteArrayOf(1, 2, 3),
                normTexId to byteArrayOf(4, 5, 6),
                specTexId to byteArrayOf(7, 8, 9),
                face2NormTexId to byteArrayOf(10, 11, 12),
            ),
            legacyMaterials = mapOf(
                defaultLegacyMatId to defaultLegacyMat,
                face2LegacyMatId to face2LegacyMat,
            ),
        )

        val exportCoordinator = OxpExportCoordinator(exportSession, metadataTimeoutMs = 200L)
        val audit = exportCoordinator.auditLinkset(510L, includeContents = false)
        val out = ByteArrayOutputStream()
        assertTrue(exportCoordinator.exportLinkset(audit, includeContents = false, output = out) is OxpExportOutcome.Completed)
        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())

        val remappedNormId = UUID.randomUUID()
        val remappedSpecId = UUID.randomUUID()
        val remappedFace2NormId = UUID.randomUUID()
        val importSession = FakeOxpImportSession(
            selfId = creatorId,
            supportsLegacyMaterials = true,
            uploadedAssetIdOverrides = mapOf(
                "Default Norm" to remappedNormId,
                "Default Spec" to remappedSpecId,
                "Face2 Norm" to remappedFace2NormId,
            ),
        )
        val importCoordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val quote = importCoordinator.quoteAssetUploads(decoded, uploadBundledAssets = true)
        assertEquals(4, quote.quotedAssetsCount)
        assertEquals(40, quote.totalUploadPrice)
        assertEquals(0, quote.skippedUnsupportedCount)

        val outcome = importCoordinator.importArchive(
            archive = decoded,
            uploadBundledAssets = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue("Expected Completed, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(0, completed.skippedUnsupportedAssetsCount)
        assertTrue("Expected no warnings, got ${completed.warnings}", completed.warnings.isEmpty())

        assertEquals(2, importSession.committedLegacyMaterials.size)
        val defaultCommit = importSession.committedLegacyMaterials[0]
        assertEquals(500L, defaultCommit.localId)
        assertEquals(listOf(0, 1, 3, 5), defaultCommit.faceIndices)
        assertEquals(
            defaultLegacyMat.copy(normMap = remappedNormId, specMap = remappedSpecId),
            defaultCommit.material,
        )

        val face2Commit = importSession.committedLegacyMaterials[1]
        assertEquals(500L, face2Commit.localId)
        assertEquals(listOf(2), face2Commit.faceIndices)
        assertEquals(
            face2LegacyMat.copy(normMap = remappedFace2NormId),
            face2Commit.material,
        )
    }

    @Test
    fun `import without bundled uploads applies legacy materials using original texture UUIDs`() = runTest {
        val normTexId = UUID.randomUUID()
        val specTexId = UUID.randomUUID()
        val legacyMatId = UUID.randomUUID()
        val legacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 96,
            normMap = normTexId,
            specMap = specTexId,
            specExp = 150,
            envIntensity = 25,
        )
        val archive = OxpArchive(
            name = "SameGrid Backup",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Origin Prim",
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = permittedTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = legacyMatId,
                        ),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                normTexId to OxpBundledAsset(normTexId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Norm", "j2c", byteArrayOf(1, 2)),
                specTexId to OxpBundledAsset(specTexId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Spec", "j2c", byteArrayOf(3, 4)),
            ),
            legacyMaterials = mapOf(legacyMatId to legacyMat),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, supportsLegacyMaterials = true)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(archive = archive, uploadBundledAssets = false)
        assertTrue("Expected Completed, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(0, completed.uploadedAssetsCount)
        assertEquals(0, importSession.uploadCount)
        assertTrue(completed.warnings.isEmpty())
        assertEquals(1, importSession.committedLegacyMaterials.size)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), importSession.committedLegacyMaterials[0].faceIndices)
        assertEquals(legacyMat, importSession.committedLegacyMaterials[0].material)
    }

    @Test
    fun `import excludes legacy-only textures when RenderMaterials capability is absent while keeping shared textures`() = runTest {
        val diffuseTexId = UUID.randomUUID()
        val legacyOnlyNormId = UUID.randomUUID()
        val legacyOnlySpecId = UUID.randomUUID()
        val sharedDiffuseNormId = UUID.randomUUID()
        val sharedSculptSpecId = UUID.randomUUID()
        val sharedLightNormId = UUID.randomUUID()
        val sharedPbrSpecId = UUID.randomUUID()
        val sharedInvNormId = UUID.randomUUID()
        val pbrMatId = UUID.randomUUID()
        val legacyMat1Id = UUID.randomUUID()
        val legacyMat2Id = UUID.randomUUID()
        val legacyMat3Id = UUID.randomUUID()

        val pbrJson = """{"asset":{"version":"2.0"},"images":[{"uri":"$sharedPbrSpecId"}],"materials":[{"name":"SharedPbr"}]}"""
        val archive = OxpArchive(
            name = "OpenSim Legacy Fallback",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root Prim",
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = diffuseTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = legacyMat1Id,
                        ),
                        faces = mapOf(
                            1 to FaceAppearance(
                                textureId = sharedDiffuseNormId,
                                color = floatArrayOf(1f, 1f, 1f, 1f),
                                repeatU = 1f,
                                repeatV = 1f,
                                glow = 0f,
                                materialId = legacyMat2Id,
                            ),
                        ),
                    ),
                    sculpt = SculptInfo(assetId = sharedSculptSpecId, type = 1),
                    lightImage = LightImageParams(texture = sharedLightNormId, fov = 1.5f, focus = 0f, ambiance = 0f),
                    pbrMaterialIds = listOf(pbrMatId),
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = sharedInvNormId,
                            name = "Shared Inv Tex",
                            assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            invType = 0,
                        ),
                    ),
                ),
            ),
            assets = mapOf(
                diffuseTexId to OxpBundledAsset(diffuseTexId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Diffuse", "j2c", byteArrayOf(1)),
                legacyOnlyNormId to OxpBundledAsset(legacyOnlyNormId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "LegacyOnlyNorm", "j2c", byteArrayOf(2)),
                legacyOnlySpecId to OxpBundledAsset(legacyOnlySpecId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "LegacyOnlySpec", "j2c", byteArrayOf(3)),
                sharedDiffuseNormId to OxpBundledAsset(sharedDiffuseNormId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "SharedDiffuseNorm", "j2c", byteArrayOf(4)),
                sharedSculptSpecId to OxpBundledAsset(sharedSculptSpecId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "SharedSculptSpec", "j2c", byteArrayOf(5)),
                sharedLightNormId to OxpBundledAsset(sharedLightNormId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "SharedLightNorm", "j2c", byteArrayOf(6)),
                sharedPbrSpecId to OxpBundledAsset(sharedPbrSpecId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "SharedPbrSpec", "j2c", byteArrayOf(7)),
                sharedInvNormId to OxpBundledAsset(sharedInvNormId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "SharedInvNorm", "j2c", byteArrayOf(8)),
                pbrMatId to OxpBundledAsset(pbrMatId, OxpArchiveCodec.ASSET_TYPE_MATERIAL, "SharedPbr", "gltf", pbrJson.toByteArray(Charsets.UTF_8)),
            ),
            legacyMaterials = mapOf(
                legacyMat1Id to LegacyMaterial(normMap = legacyOnlyNormId, specMap = legacyOnlySpecId),
                legacyMat2Id to LegacyMaterial(normMap = sharedDiffuseNormId, specMap = sharedSculptSpecId),
                legacyMat3Id to LegacyMaterial(normMap = sharedLightNormId, specMap = sharedPbrSpecId),
                UUID.randomUUID() to LegacyMaterial(normMap = sharedInvNormId),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, supportsLegacyMaterials = false)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)

        val quote = coordinator.quoteAssetUploads(archive, uploadBundledAssets = true)
        assertEquals(7, quote.quotedAssetsCount) // 6 non-legacy-only textures + 1 PBR material
        assertEquals(60, quote.totalUploadPrice) // 6 textures * L$10 + 1 PBR material * L$0 (0 L$ for 2 legacy-only textures)
        assertEquals(2, quote.skippedUnsupportedCount)
        assertFalse(legacyOnlyNormId in quote.quotesByAssetId)
        assertFalse(legacyOnlySpecId in quote.quotesByAssetId)
        assertTrue(sharedDiffuseNormId in quote.quotesByAssetId)
        assertTrue(sharedSculptSpecId in quote.quotesByAssetId)
        assertTrue(sharedLightNormId in quote.quotesByAssetId)
        assertTrue(sharedPbrSpecId in quote.quotesByAssetId)
        assertTrue(sharedInvNormId in quote.quotesByAssetId)

        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue("Expected Completed, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(7, completed.uploadedAssetsCount)
        assertEquals(2, completed.skippedUnsupportedAssetsCount)
        assertTrue(importSession.committedLegacyMaterials.isEmpty())
        assertFalse(importSession.uploadOrder.any { it.contains("LegacyOnlyNorm") || it.contains("LegacyOnlySpec") })
        assertTrue(
            "Expected RenderMaterials warning, got ${completed.warnings}",
            completed.warnings.any { it.contains("RenderMaterials") && it.contains("2") },
        )
    }

    @Test
    fun `import completes with warning naming affected prim when RenderMaterials PUT fails`() = runTest {
        val normTexId = UUID.randomUUID()
        val legacyMatId = UUID.randomUUID()
        val archive = OxpArchive(
            name = "Put Failure Test",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Legacy Brick Prim",
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = permittedTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = legacyMatId,
                        ),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                normTexId to OxpBundledAsset(normTexId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "BrickNorm", "j2c", byteArrayOf(1, 2, 3)),
            ),
            legacyMaterials = mapOf(
                legacyMatId to LegacyMaterial(normMap = normTexId, specExp = 90),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, supportsLegacyMaterials = true).apply {
            commitLegacyMaterialsResult = false
        }
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val quote = coordinator.quoteAssetUploads(archive, uploadBundledAssets = true)
        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue("Expected Completed, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(1, completed.rezzedPrimsCount)
        assertEquals(1, importSession.committedLegacyMaterials.size)
        assertTrue(
            "Expected warning naming affected prim, got ${completed.warnings}",
            completed.warnings.any { it.contains("Legacy Brick Prim") },
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `import 255-prim archive batches legacy and PBR materials into minimal capability calls with proportional speedup`() = runTest {
        val normTexId = UUID.fromString("88880000-0000-4000-8000-000000000001")
        val legacyMatId = UUID.fromString("88880000-0000-4000-8000-000000000002")
        val pbrMatId = UUID.fromString("88880000-0000-4000-8000-000000000003")
        val legacyMat = LegacyMaterial(normMap = normTexId, specExp = 120, envIntensity = 32)
        val primCount = OxpImportCoordinator.MAX_LINKSET_PRIMS

        val prims = (0 until primCount).map { idx ->
            OxpPrim(
                linkNumber = idx + 1,
                isRoot = idx == 0,
                name = "Prim ${idx + 1}",
                textures = TextureEntry(
                    default = FaceAppearance(
                        textureId = permittedTexId,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                        materialId = FaceAppearance.NULL_ID,
                    ),
                    faces = mapOf(
                        0 to FaceAppearance(
                            textureId = permittedTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = legacyMatId,
                        ),
                    ),
                ),
                pbrMaterialIds = listOf(pbrMatId),
            )
        }
        val archive = OxpArchive(
            name = "255 Prim Material Batch Benchmark",
            linkset = prims,
            legacyMaterials = mapOf(legacyMatId to legacyMat),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, supportsLegacyMaterials = true).apply {
            onCommitLegacyBatch = {
                delay(100L)
                true
            }
            onFlushMaterialUpdates = {
                delay(100L)
                true
            }
        }
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val startMs = testScheduler.currentTime
        val outcome = coordinator.importArchive(archive = archive, uploadBundledAssets = false)
        val elapsedMs = testScheduler.currentTime - startMs

        assertTrue("Expected Completed, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(primCount, completed.rezzedPrimsCount)
        assertTrue(completed.linked)
        assertTrue("Expected zero warnings, got ${completed.warnings}", completed.warnings.isEmpty())

        // 255 prims * 1 face each -> 1 legacy PUT (<= 2) and 1 PBR POST (<= 2), taking 200 ms vs 51,000 ms serial.
        assertEquals(1, importSession.committedLegacyMaterialBatches.size)
        assertEquals(primCount, importSession.committedLegacyMaterialBatches.single().size)
        assertEquals(1, importSession.flushCount)
        assertEquals(listOf(primCount), importSession.flushedPbrBatchSizes)
        assertEquals(primCount, importSession.queuedMaterialApplies.size)
        assertEquals(200L, elapsedMs)
    }

    @Test
    fun `import splits legacy and PBR material batches at 255-entry boundary and flushes before linking and deferred flags`() = runTest {
        val normTexId = UUID.fromString("88880000-0000-4000-8000-000000000011")
        val legacyMatId = UUID.fromString("88880000-0000-4000-8000-000000000012")
        val pbrMatId = UUID.fromString("88880000-0000-4000-8000-000000000013")
        val legacyMat = LegacyMaterial(normMap = normTexId, specExp = 110)

        // 60 boxes * 6 legacy faces = 360 legacy entries ([255, 105])
        // 60 boxes * 5 PBR faces = 300 PBR updates ([255, 45])
        val primCount = 60
        val prims = (0 until primCount).map { idx ->
            OxpPrim(
                linkNumber = idx + 1,
                isRoot = idx == 0,
                name = "ChunkPrim ${idx + 1}",
                flags = StudioPlanFlags(usePhysics = idx == 0, isTemporary = false, isPhantom = false, castShadows = true),
                textures = TextureEntry(
                    default = FaceAppearance(
                        textureId = permittedTexId,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                        materialId = legacyMatId,
                    ),
                    faces = emptyMap(),
                ),
                pbrMaterialIds = List(5) { pbrMatId },
            )
        }
        val archive = OxpArchive(
            name = "Chunk Boundary Build",
            linkset = prims,
            legacyMaterials = mapOf(legacyMatId to legacyMat),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, supportsLegacyMaterials = true)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(archive = archive, uploadBundledAssets = false)

        assertTrue("Expected Completed, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(primCount, completed.rezzedPrimsCount)
        assertTrue(completed.warnings.isEmpty())

        assertEquals(listOf(255, 105), importSession.committedLegacyMaterialBatches.map { it.size })
        val appliedLegacyPairs = importSession.committedLegacyMaterialBatches
            .flatten()
            .map { it.localId to it.face }
            .toSet()
        assertEquals(360, appliedLegacyPairs.size)
        for (localId in completed.localIds) {
            for (face in 0 until 6) {
                assertTrue("Missing legacy face ($localId, $face)", (localId to face) in appliedLegacyPairs)
            }
        }

        assertEquals(listOf(255, 45), importSession.flushedPbrBatchSizes)
        assertEquals(300, importSession.queuedMaterialApplies.size)

        // All material flushes must occur before Phase 4 linking and Phase 5 deferred physics flag updates.
        val linkIdx = importSession.materialOrderingLog.indexOfFirst { it.startsWith("link:") }
        assertTrue("Expected link event in materialOrderingLog", linkIdx > 0)
        val lastLegacyIdx = importSession.materialOrderingLog.indexOfLast { it.startsWith("legacyBatch:") }
        val lastPbrIdx = importSession.materialOrderingLog.indexOfLast { it.startsWith("pbrFlush:") }
        val firstPhysTrueIdx = importSession.materialOrderingLog.indexOfFirst { it.contains("phys=true") }
        assertTrue("Legacy batches must flush before linking", lastLegacyIdx in 0 until linkIdx)
        assertTrue("PBR batches must flush before linking", lastPbrIdx in 0 until linkIdx)
        assertTrue("Deferred physics flags must apply after linking", firstPhysTrueIdx > linkIdx)
    }

    @Test
    fun `import emits per-prim warnings naming every affected prim in failed legacy and PBR chunks`() = runTest {
        val normTexId = UUID.fromString("88880000-0000-4000-8000-000000000021")
        val legacyMatId = UUID.fromString("88880000-0000-4000-8000-000000000022")
        val pbrMatId = UUID.fromString("88880000-0000-4000-8000-000000000023")
        val legacyMat = LegacyMaterial(normMap = normTexId, specExp = 100)

        val names = listOf("Alpha Prim", "Beta Prim", "Gamma Prim")
        val archive = OxpArchive(
            name = "Failed Batch Warnings",
            linkset = names.mapIndexed { idx, name ->
                OxpPrim(
                    linkNumber = idx + 1,
                    isRoot = idx == 0,
                    name = name,
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = permittedTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = legacyMatId,
                        ),
                        faces = emptyMap(),
                    ),
                    pbrMaterialIds = listOf(pbrMatId, pbrMatId),
                )
            },
            legacyMaterials = mapOf(legacyMatId to legacyMat),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, supportsLegacyMaterials = true).apply {
            commitLegacyMaterialsResult = false
            flushResult = false
        }
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(archive = archive, uploadBundledAssets = false)

        assertTrue("Expected Completed, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(3, completed.rezzedPrimsCount)
        assertEquals(
            listOf(
                "Failed to apply legacy materials to prim 'Alpha Prim'.",
                "Failed to apply legacy materials to prim 'Beta Prim'.",
                "Failed to apply legacy materials to prim 'Gamma Prim'.",
                "Failed to apply PBR materials to prim 'Alpha Prim'.",
                "Failed to apply PBR materials to prim 'Beta Prim'.",
                "Failed to apply PBR materials to prim 'Gamma Prim'.",
            ),
            completed.warnings,
        )
    }

    @Test
    fun `import cancellation halts before subsequent legacy material chunk flush and returns Cancelled`() = runTest {
        val normTexId = UUID.fromString("88880000-0000-4000-8000-000000000031")
        val legacyMatId = UUID.fromString("88880000-0000-4000-8000-000000000032")
        val legacyMat = LegacyMaterial(normMap = normTexId, specExp = 100)

        // 50 boxes * 6 faces = 300 legacy entries (chunk 1 = 255, chunk 2 = 45).
        val archive = OxpArchive(
            name = "Cancel Mid-Batch",
            linkset = (0 until 50).map { idx ->
                OxpPrim(
                    linkNumber = idx + 1,
                    isRoot = idx == 0,
                    name = "CancelPrim ${idx + 1}",
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = permittedTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = legacyMatId,
                        ),
                        faces = emptyMap(),
                    ),
                )
            },
            legacyMaterials = mapOf(legacyMatId to legacyMat),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, supportsLegacyMaterials = true)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        var outcome: OxpImportOutcome? = null
        val job = launch {
            outcome = coordinator.importArchive(archive = archive, uploadBundledAssets = false)
        }
        importSession.onCommitLegacyBatch = {
            job.cancel()
            delay(1L)
            true
        }
        job.join()

        assertTrue("Expected Cancelled, got $outcome", outcome is OxpImportOutcome.Cancelled)
        assertEquals(1, importSession.committedLegacyMaterialBatches.size)
        assertEquals(255, importSession.committedLegacyMaterialBatches.single().size)
    }

    @Test
    fun `import disconnect before material batch flush returns Interrupted`() = runTest {
        val normTexId = UUID.fromString("88880000-0000-4000-8000-000000000041")
        val legacyMatId = UUID.fromString("88880000-0000-4000-8000-000000000042")
        val pbrMatId = UUID.fromString("88880000-0000-4000-8000-000000000043")
        val legacyMat = LegacyMaterial(normMap = normTexId, specExp = 100)

        val archive = OxpArchive(
            name = "Disconnect Before PBR Flush",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root Prim",
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = permittedTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = legacyMatId,
                        ),
                        faces = emptyMap(),
                    ),
                    pbrMaterialIds = listOf(pbrMatId),
                ),
            ),
            legacyMaterials = mapOf(legacyMatId to legacyMat),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, supportsLegacyMaterials = true)
        importSession.onCommitLegacyBatch = {
            // Simulate dropping connection right after legacy batch completes and before PBR batch flushes.
            importSession.state.value = ConnectionState.DISCONNECTED
            true
        }
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(archive = archive, uploadBundledAssets = false)

        assertTrue("Expected Interrupted, got $outcome", outcome is OxpImportOutcome.Interrupted)
        assertEquals(1, importSession.committedLegacyMaterialBatches.size)
        assertEquals(0, importSession.flushCount)
    }

    @Test
    fun `OxpImportSession default commitLegacyFaceMaterialsBatch fallback groups by localId and material`() = runTest {
        val matA = LegacyMaterial(normMap = UUID.randomUUID(), specExp = 80)
        val matB = LegacyMaterial(normMap = UUID.randomUUID(), specExp = 160)
        val delegate = FakeOxpImportSession(selfId = creatorId, supportsLegacyMaterials = true)
        val fallbackSession = object : OxpImportSession by delegate {
            override suspend fun commitLegacyFaceMaterialsBatch(
                entries: List<LegacyMaterialPutEntry>,
            ): Boolean {
                // Delegate explicitly to OxpImportSession's default interface implementation.
                return super.commitLegacyFaceMaterialsBatch(entries)
            }
        }

        val ok = fallbackSession.commitLegacyFaceMaterialsBatch(
            listOf(
                LegacyMaterialPutEntry(localId = 10L, face = 0, material = matA),
                LegacyMaterialPutEntry(localId = 10L, face = 2, material = matA),
                LegacyMaterialPutEntry(localId = 10L, face = 1, material = matB),
                LegacyMaterialPutEntry(localId = 11L, face = 0, material = matA),
            ),
        )
        assertTrue(ok)
        assertEquals(
            listOf(
                LegacyMaterialCommit(localId = 10L, faceIndices = listOf(0, 2), material = matA),
                LegacyMaterialCommit(localId = 10L, faceIndices = listOf(1), material = matB),
                LegacyMaterialCommit(localId = 11L, faceIndices = listOf(0), material = matA),
            ),
            delegate.committedLegacyMaterials,
        )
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
        assertEquals(listOf(SimObject.FLAGS_CREATE_SELECTED, SimObject.FLAGS_CREATE_SELECTED), fakeImportSession.sentAddFlags)
        assertEquals(listOf(500L, 501L), fakeImportSession.deselectedLocalIds)
    }

    @Test
    fun `import ignores unrelated streaming prims children attachments out-of-radius and foreign-owned prims`() = runTest {
        val archive = OxpArchive(
            name = "Busy Sandbox Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Safe Box",
                    params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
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
                notecardAssetId to OxpBundledAsset(
                    assetId = notecardAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
                    name = "Readme",
                    extension = "notecard",
                    bytes = "Safe".toByteArray(),
                ),
            ),
        )

        val target = Vec3(130f, 128f, 30f)
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId)
        fakeImportSession.autoEmitObjectUpdate = false
        fakeImportSession.rezTargetOverride = target

        val foreignId = 8001L
        val foreignFullId = UUID(0x4444, foreignId)
        val childId = 8002L
        val attachmentId = 8003L
        val distantId = 8004L
        val realId = 8005L

        val rezStarted = CompletableDeferred<Unit>()
        fakeImportSession.onRezPrim = {
            fakeImportSession.emitSimObject(localId = foreignId, fullId = foreignFullId, updateFlags = SimObject.FLAGS_CREATE_SELECTED, position = target)
            fakeImportSession.emitOwnerProperty(foreignFullId, thirdPartyId)
            fakeImportSession.emitSimObject(localId = childId, parent = 999L, updateFlags = SimObject.FLAGS_CREATE_SELECTED, position = target)
            fakeImportSession.emitSimObject(localId = attachmentId, state = 0x10, updateFlags = SimObject.FLAGS_CREATE_SELECTED, position = target)
            fakeImportSession.emitSimObject(
                localId = distantId,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = Vec3(target.x + 20f, target.y, target.z),
            )
            val _ = rezStarted.complete(Unit)
        }

        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 5_000L)
        val quote = coordinator.quoteAssetUploads(archive, uploadBundledAssets = true)
        var outcome: OxpImportOutcome? = null
        val job = launch {
            outcome = coordinator.importArchive(
                archive = archive,
                uploadBundledAssets = true,
                prequotedUploads = quote.quotesByAssetId,
            )
        }

        rezStarted.await()
        testScheduler.runCurrent()
        assertTrue(fakeImportSession.mutatedLocalIds.isEmpty())
        assertTrue(fakeImportSession.copiedTaskItems.isEmpty())

        fakeImportSession.emitSimObject(
            localId = realId,
            updateFlags = SimObject.FLAGS_CREATE_SELECTED,
            position = Vec3(target.x + 0.5f, target.y, target.z),
            params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
        )
        job.join()

        assertTrue("Expected Completed, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(listOf(realId), completed.localIds)
        assertEquals(setOf(realId), fakeImportSession.mutatedLocalIds.toSet())
        assertEquals(listOf(realId), fakeImportSession.copiedTaskItems.map { it.first })
        assertEquals(listOf(realId), fakeImportSession.deselectedLocalIds)
    }

    @Test
    fun `import inspects nearby unknown-owner prims when create-selected flag is cleared early`() = runTest {
        val archive = OxpArchive(
            name = "OpenSim Fallback Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Fallback Pillar",
                    params = PrimParams(pathCurve = PrimPreset.CYLINDER.pathCurve, profileCurve = PrimPreset.CYLINDER.profileCurve),
                ),
            ),
        )

        val target = Vec3(130f, 128f, 30f)
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId)
        fakeImportSession.autoEmitObjectUpdate = false
        fakeImportSession.rezTargetOverride = target

        val foreignCylinderId = 9001L
        val foreignCylinderFullId = UUID(0x5555, foreignCylinderId)
        val selfCylinderId = 9002L
        val selfCylinderFullId = UUID(0x5555, selfCylinderId)

        val inspectedBoth = CompletableDeferred<Unit>()
        fakeImportSession.onInspectObject = { localId ->
            if (localId == foreignCylinderId) {
                fakeImportSession.emitOwnerProperty(foreignCylinderFullId, thirdPartyId)
            }
            if (foreignCylinderId in fakeImportSession.inspectedLocalIds && selfCylinderId in fakeImportSession.inspectedLocalIds) {
                val _ = inspectedBoth.complete(Unit)
            }
        }
        fakeImportSession.onRezPrim = {
            fakeImportSession.emitSimObject(
                localId = foreignCylinderId,
                fullId = foreignCylinderFullId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.CYLINDER.pathCurve, profileCurve = PrimPreset.CYLINDER.profileCurve),
            )
            fakeImportSession.emitSimObject(
                localId = selfCylinderId,
                fullId = selfCylinderFullId,
                updateFlags = 0L,
                position = Vec3(target.x + 1.0f, target.y, target.z),
                params = PrimParams(pathCurve = PrimPreset.CYLINDER.pathCurve, profileCurve = PrimPreset.CYLINDER.profileCurve),
            )
        }

        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 5_000L)
        var outcome: OxpImportOutcome? = null
        val job = launch {
            outcome = coordinator.importArchive(archive, uploadBundledAssets = false)
        }

        inspectedBoth.await()
        assertTrue(fakeImportSession.mutatedLocalIds.isEmpty())

        fakeImportSession.emitOwnerProperty(selfCylinderFullId, creatorId)
        job.join()

        assertTrue("Expected Completed, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(listOf(selfCylinderId), completed.localIds)
        assertEquals(setOf(selfCylinderId), fakeImportSession.mutatedLocalIds.toSet())
        assertEquals(listOf(selfCylinderId), fakeImportSession.deselectedLocalIds)
    }

    @Test
    fun `import times out without mutating or copying inventory into unowned or foreign prims`() = runTest {
        val archive = OxpArchive(
            name = "Timeout Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Untouched Box",
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = notecardAssetId,
                            name = "Secret",
                            assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
                            invType = 7,
                        ),
                    ),
                ),
            ),
        )

        val target = Vec3(130f, 128f, 30f)
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId)
        fakeImportSession.autoEmitObjectUpdate = false
        fakeImportSession.rezTargetOverride = target

        val unownedId = 9501L
        fakeImportSession.onRezPrim = {
            fakeImportSession.emitSimObject(
                localId = unownedId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
            )
        }

        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 50L)
        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false)
        assertTrue("Expected Failed, got $outcome", outcome is OxpImportOutcome.Failed)
        assertTrue(fakeImportSession.mutatedLocalIds.isEmpty())
        assertTrue(fakeImportSession.copiedTaskItems.isEmpty())
        assertTrue(fakeImportSession.deselectedLocalIds.isEmpty())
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
    fun `export aborts with LimitExceeded when cumulative downloaded bytes exceed maxTotalExportBytes`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val tex1 = UUID.randomUUID()
        val tex2 = UUID.randomUUID()
        val tex3 = UUID.randomUUID()

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 300L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 30f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(300L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(tex1, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = mapOf(
                        1 to FaceAppearance(tex2, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        2 to FaceAppearance(tex3, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    ),
                ),
            )
        }

        val folderId = UUID.randomUUID()
        val fetchedIds = mutableListOf<UUID>()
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
                        name = "Heavy Build",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(emptyList()))),
            inventory = MutableStateFlow(
                InventoryState(
                    items = mapOf(
                        folderId to listOf(tex1, tex2, tex3).mapIndexed { index, texId ->
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "Heavy Texture ${index + 1}",
                                assetType = 0,
                                invType = 0,
                                description = "",
                                assetId = texId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            )
                        },
                    ),
                ),
            ),
            textureBytes = mapOf(
                tex1 to ByteArray(600) { 1 },
                tex2 to ByteArray(600) { 2 },
                tex3 to ByteArray(600) { 3 },
            ),
            onTextureFetched = { fetchedIds += it },
        )

        val coordinator = OxpExportCoordinator(fakeSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(300L, includeContents = false)
        assertEquals(3, audit.permittedAssets.size)

        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(
            audit = audit,
            includeContents = false,
            output = out,
            maxTotalExportBytes = 1_000L,
            maxEntryBytes = 800L,
        )

        assertTrue("Expected LimitExceeded outcome, got $outcome", outcome is OxpExportOutcome.LimitExceeded)
        val exceeded = outcome as OxpExportOutcome.LimitExceeded
        assertFalse(exceeded.isEntryLimit)
        assertEquals(1_000L, exceeded.maxBytes)
        assertEquals(1_200L, exceeded.accumulatedBytes)
        assertEquals(1, exceeded.downloadedAssetsCount)
        assertEquals(3, exceeded.totalAssetsCount)
        // Must abort immediately on tex2 without downloading tex3 or writing partial ZIP bytes.
        assertEquals(listOf(tex1, tex2), fetchedIds)
        assertEquals(0, out.size())
    }

    @Test
    fun `export aborts with LimitExceeded when single asset exceeds maxEntryBytes`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val hugeTex = UUID.randomUUID()

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 301L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 30f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(301L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(hugeTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = emptyMap(),
                ),
            )
        }

        val folderId = UUID.randomUUID()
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
                        name = "Single Oversized Texture",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(emptyList()))),
            inventory = MutableStateFlow(
                InventoryState(
                    items = mapOf(
                        folderId to listOf(
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "Oversized Texture",
                                assetType = 0,
                                invType = 0,
                                description = "",
                                assetId = hugeTex,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                        ),
                    ),
                ),
            ),
            textureBytes = mapOf(hugeTex to ByteArray(1_024) { 7 }),
        )

        val coordinator = OxpExportCoordinator(fakeSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(301L, includeContents = false)
        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(
            audit = audit,
            includeContents = false,
            output = out,
            maxTotalExportBytes = 4_096L,
            maxEntryBytes = 512L,
        )

        assertTrue("Expected LimitExceeded outcome, got $outcome", outcome is OxpExportOutcome.LimitExceeded)
        val exceeded = outcome as OxpExportOutcome.LimitExceeded
        assertTrue(exceeded.isEntryLimit)
        assertEquals(512L, exceeded.maxBytes)
        assertEquals(1_024L, exceeded.accumulatedBytes)
        assertEquals(0, out.size())
    }

    @Test
    fun `rotated multi-prim linkset export writes region-space transforms and round-trips within 0_01m`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val child1FullId = UUID.randomUUID()
        val child2FullId = UUID.randomUUID()

        val rootPos = Vec3(140f, 110f, 35f)
        // 90 degrees around Z axis: local (2, 0, 1) -> world offset (0, 2, 1)
        val rootRot = Quat.aroundZ((Math.PI / 2.0).toFloat())
        val child1LocalPos = Vec3(2f, 0f, 1f)
        val child1LocalRot = Quat.aroundZ((Math.PI / 4.0).toFloat())
        val child2LocalPos = Vec3(-1.5f, 3f, -0.5f)
        val child2LocalRot = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (Math.PI / 3.0).toFloat())

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 200L,
                        fullId = rootFullId,
                        position = rootPos,
                        rotation = rootRot,
                        scale = Vec3(2f, 2f, 0.5f),
                    ),
                ),
            ),
        )
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 201L,
                        fullId = child1FullId,
                        position = child1LocalPos,
                        rotation = child1LocalRot,
                        scale = Vec3(0.5f, 0.5f, 2f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(201L) { it.copy(parentId = 200L) }
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 202L,
                        fullId = child2FullId,
                        position = child2LocalPos,
                        rotation = child2LocalRot,
                        scale = Vec3(1f, 0.5f, 0.5f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(202L) { it.copy(parentId = 200L) }

        val fakeExportSession = FakeOxpExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            objectProperties = MutableStateFlow(
                mapOf(
                    rootFullId to ObjectInspectInfo(objectId = rootFullId, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL, name = "Rotated Root"),
                    child1FullId to ObjectInspectInfo(objectId = child1FullId, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL, name = "Wing A"),
                    child2FullId to ObjectInspectInfo(objectId = child2FullId, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL, name = "Wing B"),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(emptyMap()),
            inventory = MutableStateFlow(InventoryState()),
        )

        val exportCoordinator = OxpExportCoordinator(fakeExportSession, metadataTimeoutMs = 200L)
        val audit = exportCoordinator.auditLinkset(200L, includeContents = false)
        val out = ByteArrayOutputStream()
        val exportOutcome = exportCoordinator.exportLinkset(audit, includeContents = false, output = out)
        assertTrue(exportOutcome is OxpExportOutcome.Completed)

        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertEquals(OxpArchiveCodec.COORDINATE_SPACE_REGION, decoded.coordinateSpace)
        assertTrue(decoded.hasRegionCoordinateSpace)
        assertFalse(detectLegacyParentLocalOxpArchive(decoded))
        assertEquals(3, decoded.linkset.size)

        val expectedChild1WorldPos = rootPos + rootRot.rotate(child1LocalPos)
        val expectedChild1WorldRot = (rootRot * child1LocalRot).normalized()
        val expectedChild2WorldPos = rootPos + rootRot.rotate(child2LocalPos)
        val expectedChild2WorldRot = (rootRot * child2LocalRot).normalized()

        assertVec3Near(rootPos, decoded.linkset[0].position, 0.01f)
        assertVec3Near(expectedChild1WorldPos, decoded.linkset[1].position, 0.01f)
        assertQuatEquivalent(expectedChild1WorldRot, decoded.linkset[1].rotation, 0.002f)
        assertVec3Near(expectedChild2WorldPos, decoded.linkset[2].position, 0.01f)
        assertQuatEquivalent(expectedChild2WorldRot, decoded.linkset[2].rotation, 0.002f)

        // Round-trip import at a different anchor and verify relative offsets & rotations.
        val importAnchor = Vec3(80f, 95f, 42f)
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId)
        val importCoordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)
        val importOutcome = importCoordinator.importArchive(
            archive = decoded,
            uploadBundledAssets = false,
            anchorOverride = importAnchor,
        )
        assertTrue(importOutcome is OxpImportOutcome.Completed)
        val completed = importOutcome as OxpImportOutcome.Completed
        assertTrue(completed.linked)
        assertEquals(3, completed.localIds.size)

        val rezzedRootPos = fakeImportSession.recordedTransforms[completed.localIds[0]]!!.first!!
        val rezzedChild1Pos = fakeImportSession.recordedTransforms[completed.localIds[1]]!!.first!!
        val rezzedChild1RotXyz = fakeImportSession.recordedTransforms[completed.localIds[1]]!!.second!!
        val rezzedChild2Pos = fakeImportSession.recordedTransforms[completed.localIds[2]]!!.first!!
        val rezzedChild2RotXyz = fakeImportSession.recordedTransforms[completed.localIds[2]]!!.second!!

        assertVec3Near(importAnchor, rezzedRootPos, 0.01f)
        assertVec3Near(rootRot.rotate(child1LocalPos), rezzedChild1Pos - rezzedRootPos, 0.01f)
        assertVec3Near(rootRot.rotate(child2LocalPos), rezzedChild2Pos - rezzedRootPos, 0.01f)
        assertQuatEquivalent(
            expectedChild1WorldRot,
            Quat.fromPacked(rezzedChild1RotXyz.x, rezzedChild1RotXyz.y, rezzedChild1RotXyz.z),
            0.002f,
        )
        assertQuatEquivalent(
            expectedChild2WorldRot,
            Quat.fromPacked(rezzedChild2RotXyz.x, rezzedChild2RotXyz.y, rezzedChild2RotXyz.z),
            0.002f,
        )
    }

    @Test
    fun `export falls back to composing against audited root when intermediate parent is missing`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val childFullId = UUID.randomUUID()
        val rootPos = Vec3(120f, 130f, 28f)
        val rootRot = Quat.aroundZ((Math.PI / 2.0).toFloat())
        val childLocalPos = Vec3(3f, -1f, 0.5f)
        val childLocalRot = Quat.aroundZ((Math.PI / 6.0).toFloat())

        val rootObj = SimObject(
            localId = 300L,
            fullId = rootFullId,
            pcode = PCode.PRIM,
            parentId = 0L,
            position = rootPos,
            rotation = rootRot,
            scale = Vec3(1f, 1f, 1f),
        )
        val orphanedChildObj = SimObject(
            localId = 301L,
            fullId = childFullId,
            pcode = PCode.PRIM,
            parentId = 9999L, // Missing intermediate parent -> SceneStore.worldTransform returns null
            position = childLocalPos,
            rotation = childLocalRot,
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        val audit = OxpExportAuditReport(
            rootName = "Fallback Build",
            gridPlatform = GridPlatform.SECOND_LIFE,
            gridName = "TestGrid",
            primEntries = listOf(
                OxpPrimAuditEntry(
                    prim = rootObj,
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    properties = ObjectInspectInfo(objectId = rootFullId, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL, name = "Root"),
                    eligibility = ObjectPermissionsLogic.ExportEligibility(allowed = true),
                ),
                OxpPrimAuditEntry(
                    prim = orphanedChildObj,
                    linkNumber = 2,
                    isRoot = false,
                    name = "Orphaned Child",
                    properties = ObjectInspectInfo(objectId = childFullId, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL, name = "Orphaned Child"),
                    eligibility = ObjectPermissionsLogic.ExportEligibility(allowed = true),
                ),
            ),
            assetEntries = emptyList(),
            contentEntries = emptyList(),
        )
        val fakeExportSession = FakeOxpExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            objectProperties = MutableStateFlow(emptyMap()),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(emptyMap()),
            inventory = MutableStateFlow(InventoryState()),
        )

        val out = ByteArrayOutputStream()
        val outcome = OxpExportCoordinator(fakeExportSession).exportLinkset(audit, includeContents = false, output = out)
        assertTrue(outcome is OxpExportOutcome.Completed)

        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertEquals(2, decoded.linkset.size)
        assertVec3Near(rootPos + rootRot.rotate(childLocalPos), decoded.linkset[1].position, 0.01f)
        assertQuatEquivalent((rootRot * childLocalRot).normalized(), decoded.linkset[1].rotation, 0.002f)
    }

    @Test
    fun `legacy unmarked Linkpoint archive with parent-local children recovers cleanly on import`() = runTest {
        val rootPos = Vec3(128f, 128f, 30f)
        val rootRot = Quat.aroundZ((Math.PI / 2.0).toFloat())
        val childLocalPos = Vec3(2f, 0f, 1f)
        val childLocalRot = Quat.aroundZ((Math.PI / 4.0).toFloat())

        val legacyArchive = OxpArchive(
            name = "Legacy Linkpoint Build",
            client = OxpArchiveCodec.DEFAULT_CLIENT_NAME,
            coordinateSpace = null,
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    position = rootPos,
                    rotation = rootRot,
                ),
                OxpPrim(
                    linkNumber = 2,
                    isRoot = false,
                    name = "Child",
                    position = childLocalPos,
                    rotation = childLocalRot,
                ),
            ),
        )

        assertTrue(detectLegacyParentLocalOxpArchive(legacyArchive))

        val anchor = Vec3(100f, 100f, 25f)
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(
            archive = legacyArchive,
            uploadBundledAssets = false,
            anchorOverride = anchor,
        )
        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertTrue(completed.linked)

        val rezzedRootPos = fakeImportSession.recordedTransforms[completed.localIds[0]]!!.first!!
        val rezzedChildPos = fakeImportSession.recordedTransforms[completed.localIds[1]]!!.first!!
        val rezzedChildRotXyz = fakeImportSession.recordedTransforms[completed.localIds[1]]!!.second!!

        assertVec3Near(anchor, rezzedRootPos, 0.01f)
        assertVec3Near(anchor + rootRot.rotate(childLocalPos), rezzedChildPos, 0.01f)
        assertQuatEquivalent(
            (rootRot * childLocalRot).normalized(),
            Quat.fromPacked(rezzedChildRotXyz.x, rezzedChildRotXyz.y, rezzedChildRotXyz.z),
            0.002f,
        )
    }

    @Test
    fun `firestorm marked Linkpoint and near-origin archives do not trigger legacy recovery`() = runTest {
        val firestormArchive = OxpArchive(
            name = "Firestorm Build",
            client = "Firestorm",
            coordinateSpace = null,
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Root", position = Vec3(128f, 128f, 30f)),
                OxpPrim(linkNumber = 2, isRoot = false, name = "Far Child", position = Vec3(1f, 0f, 0f)),
            ),
        )
        assertFalse(detectLegacyParentLocalOxpArchive(firestormArchive))

        val unknownClientArchive = firestormArchive.copy(client = "")
        assertFalse(detectLegacyParentLocalOxpArchive(unknownClientArchive))

        val markedLinkpointArchive = firestormArchive.copy(
            client = OxpArchiveCodec.DEFAULT_CLIENT_NAME,
            coordinateSpace = OxpArchiveCodec.COORDINATE_SPACE_REGION,
        )
        assertFalse(detectLegacyParentLocalOxpArchive(markedLinkpointArchive))

        val nearOriginArchive = OxpArchive(
            name = "Near Origin Build",
            client = OxpArchiveCodec.DEFAULT_CLIENT_NAME,
            coordinateSpace = null,
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    position = Vec3(2f, 2f, 20f),
                    rotation = Quat.aroundZ((Math.PI / 2.0).toFloat()),
                ),
                OxpPrim(
                    linkNumber = 2,
                    isRoot = false,
                    name = "Child",
                    position = Vec3(4f, 3f, 21f),
                    rotation = Quat.IDENTITY,
                ),
            ),
        )
        assertFalse(detectLegacyParentLocalOxpArchive(nearOriginArchive))

        val anchor = Vec3(150f, 150f, 40f)
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(
            archive = nearOriginArchive,
            uploadBundledAssets = false,
            anchorOverride = anchor,
        )
        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        val rezzedChildPos = fakeImportSession.recordedTransforms[completed.localIds[1]]!!.first!!
        // Region-space offset is (4-2, 3-2, 21-20) = (2, 1, 1)
        assertVec3Near(anchor + Vec3(2f, 1f, 1f), rezzedChildPos, 0.01f)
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

        // Phase 2 must apply uploaded base material asset IDs via queueFaceMaterialApply + flushMaterialUpdates.
        assertEquals(2, fakeImportSession.queuedMaterialApplies.size)
        assertEquals(0, fakeImportSession.queuedMaterialApplies[0].second)
        assertEquals(uploadedEnvelopeMatId, fakeImportSession.queuedMaterialApplies[0].third)
        assertEquals(1, fakeImportSession.queuedMaterialApplies[1].second)
        assertEquals(uploadedRawMatId, fakeImportSession.queuedMaterialApplies[1].third)
        assertEquals(1, fakeImportSession.flushCount)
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
        assertEquals(3, completed.skippedContentsCount)

        // Original sculpt and base PBR material UUIDs applied directly on same-grid restore.
        assertEquals(listOf(500L to SculptInfo(sameGridSculptId, 2)), fakeImportSession.appliedSculpts)
        assertEquals(1, fakeImportSession.queuedMaterialApplies.size)
        assertEquals(sameGridMaterialId, fakeImportSession.queuedMaterialApplies.single().third)
        assertEquals(1, fakeImportSession.flushCount)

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
    fun `export and import round trip preserves rotated child world position and rotation`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val childFullId = UUID.randomUUID()
        val rootPos = Vec3(100f, 120f, 30f)
        val rootRot = Quat.aroundZ((PI / 2.0).toFloat())
        val childLocalPos = Vec3(2f, 0f, 1f)
        val childLocalRot = Quat.aroundZ((PI / 4.0).toFloat())

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 10L, fullId = rootFullId, position = rootPos)),
            ),
        )
        scene.updateObjectLocal(10L) { it.copy(rotation = rootRot) }

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 11L, fullId = childFullId, position = childLocalPos)),
            ),
        )
        scene.updateObjectLocal(11L) { it.copy(parentId = 10L, rotation = childLocalRot) }

        val exportSession = FakeOxpExportSession(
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
                        name = "Rotated Root",
                    ),
                    childFullId to ObjectInspectInfo(
                        objectId = childFullId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        name = "Rotated Child",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(emptyMap()),
            inventory = MutableStateFlow(InventoryState()),
        )

        val exportCoordinator = OxpExportCoordinator(exportSession, metadataTimeoutMs = 200L)
        val audit = exportCoordinator.auditLinkset(10L, includeContents = false)
        val out = ByteArrayOutputStream()
        val exportOutcome = exportCoordinator.exportLinkset(audit, includeContents = false, output = out)
        assertTrue(exportOutcome is OxpExportOutcome.Completed)

        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        val expectedChildWorldPos = rootPos + rootRot.rotate(childLocalPos)
        val expectedChildWorldRot = (rootRot * childLocalRot).normalized()

        assertVec3Near(rootPos, decoded.linkset[0].position)
        assertVec3Near(expectedChildWorldPos, decoded.linkset[1].position)
        assertQuatEquivalent(expectedChildWorldRot, decoded.linkset[1].rotation)

        val anchor = Vec3(50f, 60f, 25f)
        val importSession = FakeOxpImportSession(selfId = creatorId)
        val importCoordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val importOutcome = importCoordinator.importArchive(
            archive = decoded,
            uploadBundledAssets = false,
            anchorOverride = anchor,
        )
        assertTrue(importOutcome is OxpImportOutcome.Completed)
        assertEquals(2, importSession.transformEdits.size)

        val rootEdit = importSession.transformEdits[0]
        val childEdit = importSession.transformEdits[1]
        assertVec3Near(anchor, rootEdit.position!!)
        assertVec3Near(anchor + rootRot.rotate(childLocalPos), childEdit.position!!)
        val importedChildRot = Quat.fromPacked(
            childEdit.rotationXyz!!.x,
            childEdit.rotationXyz.y,
            childEdit.rotationXyz.z,
        )
        assertQuatEquivalent(expectedChildWorldRot, importedChildRot)
    }

    @Test
    fun `import ignores concurrent unrelated ObjectUpdate and edits only matched FLAGS_CREATE_SELECTED prim`() = runTest {
        val archive = OxpArchive(
            name = "Safe Match Build",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Target Root"),
                OxpPrim(linkNumber = 2, isRoot = false, name = "Target Child", position = Vec3(0f, 0f, 1f)),
            ),
        )
        val unrelatedLocalId = 9999L
        val importSession = FakeOxpImportSession(selfId = creatorId)
        importSession.onBeforeRez = { rezIdx ->
            if (rezIdx == 0) {
                // Concurrent unrelated prim owned by someone else arrives before our rez reply.
                importSession.scene.process(
                    Received(
                        Msg.ObjectUpdate,
                        ObjectPackets.full(
                            ObjectSpec(
                                localId = unrelatedLocalId,
                                fullId = UUID.randomUUID(),
                                position = Vec3(128.5f, 128f, 30f),
                            ),
                        ),
                    ),
                )
                importSession.scene.updateObjectLocal(unrelatedLocalId) {
                    it.copy(ownerId = thirdPartyId, updateFlags = 0L)
                }
            }
        }

        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false)
        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(listOf(500L, 501L), completed.localIds)
        assertFalse(unrelatedLocalId in completed.localIds)
        assertTrue(importSession.transformEdits.none { it.localId == unrelatedLocalId })
        assertEquals(listOf(500L, 501L), importSession.linkedLocalIds)
        assertTrue(importSession.rezFlags.all { (it and SimObject.FLAGS_CREATE_SELECTED) != 0L })
        assertEquals(listOf(500L, 501L), importSession.deselectedLocalIds)
    }

    @Test
    fun `import defers usePhysics activation until after linkObjects completes`() = runTest {
        val archive = OxpArchive(
            name = "Physical Linkset",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Phys Root",
                    flags = StudioPlanFlags(usePhysics = true, isPhantom = false, castShadows = true),
                ),
                OxpPrim(
                    linkNumber = 2,
                    isRoot = false,
                    name = "Phys Child",
                    position = Vec3(0f, 0f, 1f),
                    flags = StudioPlanFlags(usePhysics = true, isPhantom = true, castShadows = false),
                ),
            ),
        )
        val importSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false)
        assertTrue(outcome is OxpImportOutcome.Completed)

        val linkIdx = importSession.eventLog.indexOf("link:500,501")
        assertTrue("Expected linkObjects to be recorded", linkIdx >= 0)
        val firstPhysTrueIdx = importSession.eventLog.indexOfFirst { it.contains("phys=true") }
        assertTrue("Expected deferred physics enable after linking", firstPhysTrueIdx > linkIdx)
        assertTrue(
            "No prim should have usePhysics=true before linking",
            importSession.eventLog.subList(0, linkIdx).none { it.contains("phys=true") },
        )
        assertEquals(2, importSession.flagUpdates.count { it.usePhysics })
        assertEquals(2, importSession.flagUpdates.count { !it.usePhysics })
    }

    @Test
    fun `import applies clickAction and remapped sculpt and warns on script-only hoverText and particles`() = runTest {
        val sculptTexId = UUID.fromString("88888888-8888-8888-8888-888888888888")
        val archive = OxpArchive(
            name = "Feature Prim",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Sculpted Bench",
                    clickAction = ClickAction.SIT,
                    sculpt = SculptInfo(assetId = sculptTexId, type = 1),
                    hoverText = "Sit Here",
                    hoverTextColor = 0xFFFFFFFF.toInt(),
                    particles = ParticleParams(
                        partFlags = 0L,
                        pattern = 1,
                        maxAge = 0f,
                        startAge = 0f,
                        innerAngle = 0f,
                        outerAngle = 0f,
                        burstRate = 0.5f,
                        burstRadius = 0f,
                        burstSpeedMin = 0.1f,
                        burstSpeedMax = 0.5f,
                        burstPartCount = 1,
                        angularVelocity = Vec3.ZERO,
                        partAcceleration = Vec3.ZERO,
                        textureId = UUID(0L, 0L),
                        targetId = UUID(0L, 0L),
                        dataFlags = 0L,
                        partMaxAge = 2f,
                        startColor = floatArrayOf(1f, 1f, 1f, 1f),
                        endColor = floatArrayOf(1f, 1f, 1f, 0f),
                        startScaleX = 0.2f,
                        startScaleY = 0.2f,
                        endScaleX = 0.5f,
                        endScaleY = 0.5f,
                    ),
                ),
            ),
            assets = mapOf(
                sculptTexId to OxpBundledAsset(
                    assetId = sculptTexId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                    name = "SculptMap",
                    extension = "j2c",
                    bytes = byteArrayOf(1, 2, 3, 4),
                ),
            ),
        )
        val importSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val quote = coordinator.quoteAssetUploads(archive)
        val outcome = coordinator.importArchive(
            archive,
            uploadBundledAssets = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed

        assertEquals(listOf(500L to ClickAction.SIT), importSession.clickActionUpdates)
        assertEquals(1, importSession.sculptUpdates.size)
        val (sculptLocalId, appliedSculpt) = importSession.sculptUpdates.single()
        assertEquals(500L, sculptLocalId)
        assertNotNull(appliedSculpt)
        assertEquals(1, appliedSculpt!!.type)
        assertEquals(importSession.uploadedAssetIdByName["SculptMap"], appliedSculpt.assetId)
        assertTrue(completed.warnings.any { it.contains("hover text", ignoreCase = true) })
        assertTrue(completed.warnings.any { it.contains("particle", ignoreCase = true) })
    }

    @Test
    fun `export bundles permitted PBR material images and import rewrites and applies uploaded material via queueFaceMaterialApply`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val matId = UUID.fromString("99999999-9999-9999-9999-999999999999")
        val baseTexId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val normalTexId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")

        val sourceMaterial = GltfMaterial(
            metallicFactor = 0.7f,
            roughnessFactor = 0.3f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseTexId,
                TextureSlot.NORMAL to normalTexId,
            ),
        )
        val matBytes = LlsdBinary.encode(
            mapOf(
                "version" to "1.1",
                "type" to GltfMaterial.ASSET_TYPE,
                "data" to sourceMaterial.toGltfJson(),
            ),
        )

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 200L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(200L) { it.copy(materialIds = listOf(matId)) }

        val folderId = UUID.randomUUID()
        val exportSession = FakeOxpExportSession(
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
                        name = "PBR Cube",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(emptyMap()),
            inventory = MutableStateFlow(
                InventoryState(
                    items = mapOf(
                        folderId to listOf(
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "PbrMaterial",
                                assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                                invType = 0,
                                description = "",
                                assetId = matId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "BaseTex",
                                assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                                invType = 0,
                                description = "",
                                assetId = baseTexId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "PermittedNormal",
                                assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                                invType = 0,
                                description = "",
                                assetId = normalTexId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                        ),
                    ),
                ),
            ),
            textureBytes = mapOf(
                baseTexId to byteArrayOf(7, 8, 9),
                normalTexId to byteArrayOf(1, 1, 1),
            ),
            taskAssetBytes = mapOf(matId to matBytes),
        )

        val exportCoordinator = OxpExportCoordinator(exportSession, metadataTimeoutMs = 200L)
        val audit = exportCoordinator.auditLinkset(200L, includeContents = false)
        assertTrue(audit.permittedAssets.any { it.assetId == matId })
        assertTrue(audit.permittedAssets.any { it.assetId == baseTexId })
        assertTrue(audit.permittedAssets.any { it.assetId == normalTexId })
        assertTrue(audit.blockedAssets.isEmpty())

        val out = ByteArrayOutputStream()
        val exportOutcome = exportCoordinator.exportLinkset(audit, includeContents = false, output = out)
        assertTrue(exportOutcome is OxpExportOutcome.Completed)
        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertTrue(matId in decoded.assets)
        assertTrue(baseTexId in decoded.assets)
        assertTrue(normalTexId in decoded.assets)
        assertEquals(listOf(matId), decoded.linkset.single().pbrMaterialIds)

        val importSession = FakeOxpImportSession(selfId = creatorId)
        val importCoordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val quote = importCoordinator.quoteAssetUploads(decoded)
        val importOutcome = importCoordinator.importArchive(
            decoded,
            uploadBundledAssets = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue(importOutcome is OxpImportOutcome.Completed)

        val texUploadIdx = importSession.uploadLog.indexOfFirst { it.startsWith("uploadTex:") }
        val matUploadIdx = importSession.uploadLog.indexOfFirst { it.startsWith("uploadMat:") }
        assertTrue("Textures must be uploaded before PBR materials", texUploadIdx >= 0 && matUploadIdx > texUploadIdx)

        val uploadedMatBytes = importSession.uploadedMaterials.single().second
        val parsedUploadedMat = GltfMaterial.parseAsset(uploadedMatBytes)
        val newBaseTexId = importSession.uploadedAssetIdByName["BaseTex"]!!
        val newNormalTexId = importSession.uploadedAssetIdByName["PermittedNormal"]!!
        assertEquals(newBaseTexId, parsedUploadedMat.textures[TextureSlot.BASE_COLOR])
        assertEquals(newNormalTexId, parsedUploadedMat.textures[TextureSlot.NORMAL])

        val newMatId = importSession.uploadedAssetIdByName[decoded.assets.getValue(matId).name]!!
        assertEquals(1, importSession.queuedMaterialApplies.size)
        val (_, side, appliedMatId) = importSession.queuedMaterialApplies.single()
        assertEquals(0, side)
        assertEquals(newMatId, appliedMatId)
        assertEquals(1, importSession.flushCount)
    }

    @Test
    fun `export blocks PBR material when embedded texture is denied and sanitizes pbrMaterialIds`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val allowedMatId = UUID.fromString("99010000-0000-4000-8000-000000000001")
        val blockedNormalMatId = UUID.fromString("99010000-0000-4000-8000-000000000002")
        val blockedTransmissionMatId = UUID.fromString("99010000-0000-4000-8000-000000000003")
        val blockedThicknessMatId = UUID.fromString("99010000-0000-4000-8000-000000000004")
        val allowedBaseTexId = UUID.fromString("aa010000-0000-4000-8000-000000000001")
        val restrictedNormalTexId = UUID.fromString("aa010000-0000-4000-8000-000000000002")
        val restrictedTransmissionTexId = UUID.fromString("aa010000-0000-4000-8000-000000000003")
        val restrictedThicknessTexId = UUID.fromString("aa010000-0000-4000-8000-000000000004")

        fun encodeMat(material: GltfMaterial): ByteArray = LlsdBinary.encode(
            mapOf(
                "version" to "1.1",
                "type" to GltfMaterial.ASSET_TYPE,
                "data" to material.toGltfJson(),
            ),
        )

        val allowedMatBytes = encodeMat(
            GltfMaterial(textures = mapOf(TextureSlot.BASE_COLOR to allowedBaseTexId)),
        )
        val blockedNormalMatBytes = encodeMat(
            GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to allowedBaseTexId,
                    TextureSlot.NORMAL to restrictedNormalTexId,
                ),
            ),
        )
        val blockedTransmissionMatBytes = encodeMat(
            GltfMaterial(
                transmissionFactor = 0.5f,
                transmissionTextureId = restrictedTransmissionTexId,
            ),
        )
        val blockedThicknessMatBytes = encodeMat(
            GltfMaterial(
                thicknessFactor = 0.25f,
                thicknessTextureId = restrictedThicknessTexId,
            ),
        )

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 210L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(210L) {
            it.copy(
                materialIds = listOf(
                    allowedMatId,
                    blockedNormalMatId,
                    blockedTransmissionMatId,
                    blockedThicknessMatId,
                ),
            )
        }

        val folderId = UUID.randomUUID()
        val exportSession = FakeOxpExportSession(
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
                        name = "PBR Gated Prim",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(emptyMap()),
            inventory = MutableStateFlow(
                InventoryState(
                    items = mapOf(
                        folderId to listOf(
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "AllowedMat",
                                assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                                invType = 0,
                                description = "",
                                assetId = allowedMatId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "BlockedNormalMat",
                                assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                                invType = 0,
                                description = "",
                                assetId = blockedNormalMatId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "BlockedTransmissionMat",
                                assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                                invType = 0,
                                description = "",
                                assetId = blockedTransmissionMatId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "BlockedThicknessMat",
                                assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                                invType = 0,
                                description = "",
                                assetId = blockedThicknessMatId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "AllowedBase",
                                assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                                invType = 0,
                                description = "",
                                assetId = allowedBaseTexId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "RestrictedNormal",
                                assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                                invType = 0,
                                description = "",
                                assetId = restrictedNormalTexId,
                                creatorId = thirdPartyId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_COPY,
                            ),
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "RestrictedTransmission",
                                assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                                invType = 0,
                                description = "",
                                assetId = restrictedTransmissionTexId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_COPY,
                            ),
                            // restrictedThicknessTexId intentionally omitted from inventory -> MISSING_METADATA
                        ),
                    ),
                ),
            ),
            textureBytes = mapOf(
                allowedBaseTexId to byteArrayOf(7, 8, 9),
                restrictedNormalTexId to byteArrayOf(1, 1, 1),
                restrictedTransmissionTexId to byteArrayOf(2, 2, 2),
                restrictedThicknessTexId to byteArrayOf(3, 3, 3),
            ),
            taskAssetBytes = mapOf(
                allowedMatId to allowedMatBytes,
                blockedNormalMatId to blockedNormalMatBytes,
                blockedTransmissionMatId to blockedTransmissionMatBytes,
                blockedThicknessMatId to blockedThicknessMatBytes,
            ),
        )

        val coordinator = OxpExportCoordinator(exportSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(210L, includeContents = false)

        assertTrue(audit.permittedAssets.any { it.assetId == allowedMatId })
        assertTrue(audit.permittedAssets.any { it.assetId == allowedBaseTexId })
        assertEquals(
            ObjectPermissionsLogic.ExportDenyReason.NOT_CREATOR,
            audit.blockedAssets.first { it.assetId == restrictedNormalTexId }.eligibility.denyReason,
        )
        assertEquals(
            ObjectPermissionsLogic.ExportDenyReason.NOT_CREATOR,
            audit.blockedAssets.first { it.assetId == blockedNormalMatId }.eligibility.denyReason,
        )
        assertEquals(
            ObjectPermissionsLogic.ExportDenyReason.MISSING_FULL_PERMISSIONS,
            audit.blockedAssets.first { it.assetId == restrictedTransmissionTexId }.eligibility.denyReason,
        )
        assertEquals(
            ObjectPermissionsLogic.ExportDenyReason.MISSING_FULL_PERMISSIONS,
            audit.blockedAssets.first { it.assetId == blockedTransmissionMatId }.eligibility.denyReason,
        )
        assertEquals(
            ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA,
            audit.blockedAssets.first { it.assetId == restrictedThicknessTexId }.eligibility.denyReason,
        )
        assertEquals(
            ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA,
            audit.blockedAssets.first { it.assetId == blockedThicknessMatId }.eligibility.denyReason,
        )

        val downloadedDuringExport = ArrayList<UUID>()
        exportSession.onFetchRawAsset = { id, _ -> downloadedDuringExport += id }

        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(audit, includeContents = false, output = out)
        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpExportOutcome.Completed)
        assertEquals(listOf(allowedMatId), downloadedDuringExport)

        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertEquals(setOf(allowedMatId, allowedBaseTexId), decoded.assets.keys)
        assertEquals(
            listOf(allowedMatId, Llsd.NIL_UUID, Llsd.NIL_UUID, Llsd.NIL_UUID),
            decoded.linkset.single().pbrMaterialIds,
        )
    }

    @Test
    fun `export blocks PBR material with MISSING_METADATA when raw bytes are missing empty or unparseable`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val missingMatId = UUID.fromString("99020000-0000-4000-8000-000000000001")
        val emptyMatId = UUID.fromString("99020000-0000-4000-8000-000000000002")
        val corruptMatId = UUID.fromString("99020000-0000-4000-8000-000000000003")

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 211L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(211L) {
            it.copy(materialIds = listOf(missingMatId, emptyMatId, corruptMatId))
        }

        val folderId = UUID.randomUUID()
        val invItems = listOf(missingMatId, emptyMatId, corruptMatId).mapIndexed { index, id ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "UnreadableMat_$index",
                assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                invType = 0,
                description = "",
                assetId = id,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            )
        }
        val exportSession = FakeOxpExportSession(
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
                        name = "Unreadable PBR Prim",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(emptyMap()),
            inventory = MutableStateFlow(InventoryState(items = mapOf(folderId to invItems))),
            taskAssetBytes = mapOf(
                emptyMatId to ByteArray(0),
                corruptMatId to "not valid gltf or llsd {{{".toByteArray(Charsets.UTF_8),
            ),
        )

        val coordinator = OxpExportCoordinator(exportSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(211L, includeContents = false)

        assertTrue(audit.permittedAssets.isEmpty())
        for (matId in listOf(missingMatId, emptyMatId, corruptMatId)) {
            val blocked = audit.blockedAssets.firstOrNull { it.assetId == matId }
            assertNotNull("Expected $matId to be blocked", blocked)
            assertEquals(ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA, blocked!!.eligibility.denyReason)
        }

        val downloadedDuringExport = ArrayList<UUID>()
        exportSession.onFetchRawAsset = { id, _ -> downloadedDuringExport += id }

        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(audit, includeContents = false, output = out)
        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpExportOutcome.Completed)
        assertTrue("Blocked materials must not be downloaded during export", downloadedDuringExport.isEmpty())

        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertTrue(decoded.assets.isEmpty())
        assertEquals(
            listOf(Llsd.NIL_UUID, Llsd.NIL_UUID, Llsd.NIL_UUID),
            decoded.linkset.single().pbrMaterialIds,
        )
    }

    @Test
    fun `export upgrades shared embedded texture and PBR material from denied to allowed across prims`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val childFullId = UUID.randomUUID()
        val sharedTexId = UUID.fromString("aa030000-0000-4000-8000-000000000001")
        val sharedMatId = UUID.fromString("99030000-0000-4000-8000-000000000001")

        val matBytes = LlsdBinary.encode(
            mapOf(
                "version" to "1.1",
                "type" to GltfMaterial.ASSET_TYPE,
                "data" to GltfMaterial(
                    textures = mapOf(TextureSlot.BASE_COLOR to sharedTexId),
                ).toGltfJson(),
            ),
        )

        // Prim 1 (root) is NOT exportable (owned by thirdPartyId) and references both sharedTexId on a face and sharedMatId.
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 212L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(212L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(sharedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = emptyMap(),
                ),
                materialIds = listOf(sharedMatId),
            )
        }

        // Prim 2 (child) IS exportable and references sharedMatId (which embeds sharedTexId).
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 213L,
                        fullId = childFullId,
                        parent = 212L,
                        position = Vec3(1f, 0f, 0f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(213L) {
            it.copy(materialIds = listOf(sharedMatId))
        }

        val folderId = UUID.randomUUID()
        val exportSession = FakeOxpExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            objectProperties = MutableStateFlow(
                mapOf(
                    rootFullId to ObjectInspectInfo(
                        objectId = rootFullId,
                        creatorId = thirdPartyId,
                        ownerId = thirdPartyId,
                        ownerMask = ObjectPermissionsLogic.PERM_COPY,
                        name = "Unexportable Root",
                    ),
                    childFullId to ObjectInspectInfo(
                        objectId = childFullId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        name = "Exportable Child",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(emptyMap()),
            inventory = MutableStateFlow(
                InventoryState(
                    items = mapOf(
                        folderId to listOf(
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "SharedPbrMat",
                                assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                                invType = 0,
                                description = "",
                                assetId = sharedMatId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                            InventoryItem(
                                id = UUID.randomUUID(),
                                parentId = folderId,
                                name = "SharedEmbeddedTex",
                                assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                                invType = 0,
                                description = "",
                                assetId = sharedTexId,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            ),
                        ),
                    ),
                ),
            ),
            textureBytes = mapOf(sharedTexId to byteArrayOf(5, 6, 7)),
            taskAssetBytes = mapOf(sharedMatId to matBytes),
        )

        val coordinator = OxpExportCoordinator(exportSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(212L, includeContents = false)

        assertEquals(1, audit.blockedPrims.size)
        assertEquals(1, audit.permittedPrims.size)
        assertTrue("Shared embedded texture must be upgraded to permitted", audit.permittedAssets.any { it.assetId == sharedTexId })
        assertTrue("Shared PBR material must be upgraded to permitted", audit.permittedAssets.any { it.assetId == sharedMatId })
        assertTrue("Neither upgraded asset should remain blocked", audit.blockedAssets.isEmpty())

        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(audit, includeContents = false, output = out)
        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpExportOutcome.Completed)

        val decoded = OxpArchiveCodec.readBytes(out.toByteArray())
        assertEquals(setOf(sharedTexId, sharedMatId), decoded.assets.keys)
        assertEquals(listOf(sharedMatId), decoded.linkset.single().pbrMaterialIds)
    }

    @Test
    fun `import with uploadBundledAssets false skips task contents without calling copyInventoryToTask`() = runTest {
        val archive = OxpArchive(
            name = "No Upload Contents Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Scripted Root",
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = scriptAssetId,
                            name = "Init.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                    ),
                ),
            ),
            assets = mapOf(
                scriptAssetId to OxpBundledAsset(
                    assetId = scriptAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    name = "Init.lsl",
                    extension = "lsl",
                    bytes = "default{}".toByteArray(),
                ),
            ),
        )
        val importSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false, restoreScriptsAndNotecards = true)
        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(0, completed.restoredItemsCount)
        assertEquals(1, completed.skippedContentsCount)
        assertTrue(importSession.copiedTaskItems.isEmpty())
    }

    @Test
    fun `import with uploadBundledAssets false skips no-copy Current Outfit and non-droppable inventory items`() = runTest {
        val personalRootId = UUID.randomUUID()
        val currentOutfitId = UUID.randomUUID()
        val currentOutfitSubfolderId = UUID.randomUUID()

        val noCopyOnlyAssetId = UUID.randomUUID()
        val outfitDirectAssetId = UUID.randomUUID()
        val outfitNestedAssetId = UUID.randomUUID()
        val callingCardAssetId = UUID.randomUUID()
        val sharedCopyableAssetId = UUID.randomUUID()
        val validCopyableAssetId = UUID.randomUUID()

        val noCopyOnlyItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalRootId,
            name = "NoCopy Script",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "",
            assetId = noCopyOnlyAssetId,
            creatorId = creatorId,
            ownerId = creatorId,
            ownerMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        val outfitDirectItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = currentOutfitId,
            name = "Worn Jacket",
            assetType = 5, // AT_CLOTHING (droppable, copyable, but inside Current Outfit)
            invType = 5,
            description = "",
            assetId = outfitDirectAssetId,
            creatorId = creatorId,
            ownerId = creatorId,
        )
        val outfitNestedItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = currentOutfitSubfolderId,
            name = "Nested Outfit Texture",
            assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
            invType = 0,
            description = "",
            assetId = outfitNestedAssetId,
            creatorId = creatorId,
            ownerId = creatorId,
        )
        val callingCardItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalRootId,
            name = "Friend Card",
            assetType = 2, // AT_CALLINGCARD (non-task-droppable)
            invType = 2,
            description = "",
            assetId = callingCardAssetId,
            creatorId = creatorId,
            ownerId = creatorId,
        )
        val sharedNoCopyItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalRootId,
            name = "Shared NoCopy",
            assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
            invType = 7,
            description = "",
            assetId = sharedCopyableAssetId,
            creatorId = creatorId,
            ownerId = creatorId,
            ownerMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        val sharedCopyableItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalRootId,
            name = "Shared Copyable",
            assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
            invType = 7,
            description = "",
            assetId = sharedCopyableAssetId,
            creatorId = creatorId,
            ownerId = creatorId,
        )
        val validCopyableItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalRootId,
            name = "Safe Script",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "",
            assetId = validCopyableAssetId,
            creatorId = creatorId,
            ownerId = creatorId,
        )

        val inventoryState = InventoryState(
            rootId = personalRootId,
            folders = mapOf(
                personalRootId to InventoryFolder(id = personalRootId, parentId = Llsd.NIL_UUID, name = "My Inventory", typeDefault = 8, version = 1),
                currentOutfitId to InventoryFolder(id = currentOutfitId, parentId = personalRootId, name = "Current Outfit", typeDefault = 46, version = 1),
                currentOutfitSubfolderId to InventoryFolder(id = currentOutfitSubfolderId, parentId = currentOutfitId, name = "Layers", typeDefault = -1, version = 1),
            ),
            items = mapOf(
                personalRootId to listOf(noCopyOnlyItem, callingCardItem, sharedNoCopyItem, sharedCopyableItem, validCopyableItem),
                currentOutfitId to listOf(outfitDirectItem),
                currentOutfitSubfolderId to listOf(outfitNestedItem),
            ),
        )

        val archive = OxpArchive(
            name = "Filtered Personal Inventory Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root Prim",
                    contents = listOf(
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = noCopyOnlyAssetId, name = "NoCopy Script", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = outfitDirectAssetId, name = "Worn Jacket", assetType = 5, invType = 5),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = outfitNestedAssetId, name = "Nested Outfit Texture", assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE, invType = 0),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = callingCardAssetId, name = "Friend Card", assetType = 2, invType = 2),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = sharedCopyableAssetId, name = "Shared Note", assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD, invType = 7),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = validCopyableAssetId, name = "Safe Script", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                    ),
                ),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, initialInventory = inventoryState)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false, restoreScriptsAndNotecards = true)
        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(2, completed.restoredItemsCount)
        assertEquals(4, completed.skippedItemsCount)
        assertEquals(4, completed.skippedContentsCount)
        assertEquals(listOf(sharedCopyableItem.id, validCopyableItem.id), importSession.copiedTaskItems.map { it.second.id })
        assertTrue(importSession.copiedTaskItems.all { it.second.canOwnerCopy })
    }

    @Test
    fun `import isolates copyInventoryToTask rejection and still links prims and applies deferred flags`() = runTest {
        val rejectedAssetId = UUID.randomUUID()
        val goodRootAssetId = UUID.randomUUID()
        val goodChildAssetId = UUID.randomUUID()

        val archive = OxpArchive(
            name = "Resilient Multi-Prim Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root Prim",
                    flags = StudioPlanFlags(usePhysics = true),
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = rejectedAssetId,
                            name = "Blocked.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = goodRootAssetId,
                            name = "AllowedRoot.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                    ),
                ),
                OxpPrim(
                    linkNumber = 2,
                    isRoot = false,
                    name = "Child Prim",
                    position = Vec3(0f, 0f, 1f),
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = goodChildAssetId,
                            name = "AllowedChild.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                    ),
                ),
            ),
            assets = mapOf(
                rejectedAssetId to OxpBundledAsset(
                    assetId = rejectedAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    name = "Blocked.lsl",
                    extension = "lsl",
                    bytes = "default{}".toByteArray(),
                ),
                goodRootAssetId to OxpBundledAsset(
                    assetId = goodRootAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    name = "AllowedRoot.lsl",
                    extension = "lsl",
                    bytes = "default{}".toByteArray(),
                ),
                goodChildAssetId to OxpBundledAsset(
                    assetId = goodChildAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    name = "AllowedChild.lsl",
                    extension = "lsl",
                    bytes = "default{}".toByteArray(),
                ),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId)
        importSession.onCopyInventoryToTask = { _, item ->
            if (item.name == "Blocked.lsl") {
                throw IllegalArgumentException("Rezzing objects is blocked by RLVa restrictions.")
            }
        }
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val quote = coordinator.quoteAssetUploads(archive)
        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            restoreScriptsAndNotecards = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(2, completed.rezzedPrimsCount)
        assertEquals(2, completed.restoredItemsCount)
        assertEquals(1, completed.skippedItemsCount)
        assertEquals(1, completed.skippedContentsCount)
        assertTrue("Expected linkset to be linked after Phase 3 rejection", completed.linked)
        assertEquals(2, importSession.linkedLocalIds.size)
        assertEquals(listOf("AllowedRoot.lsl", "AllowedChild.lsl"), importSession.copiedTaskItems.map { it.second.name })
        assertTrue(
            "Expected warning describing rejected content item, got ${completed.warnings}",
            completed.warnings.any { it.contains("Blocked.lsl") && it.contains("RLVa") },
        )
        assertTrue(
            "Expected deferred physics flag finalization to run after linking",
            importSession.flagUpdates.any { it.localId == completed.localIds.first() && it.usePhysics },
        )
    }

    @Test
    fun `import returns Interrupted when copyInventoryToTask throws after disconnect`() = runTest {
        val archive = OxpArchive(
            name = "Disconnect During Copy Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root Prim",
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = scriptAssetId,
                            name = "Init.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                    ),
                ),
            ),
            assets = mapOf(
                scriptAssetId to OxpBundledAsset(
                    assetId = scriptAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    name = "Init.lsl",
                    extension = "lsl",
                    bytes = "default{}".toByteArray(),
                ),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId)
        importSession.onCopyInventoryToTask = { _, _ ->
            importSession.state.value = ConnectionState.DISCONNECTED
            throw IllegalStateException("Session disconnected")
        }
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val quote = coordinator.quoteAssetUploads(archive)
        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            restoreScriptsAndNotecards = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue("Expected Interrupted outcome, got $outcome", outcome is OxpImportOutcome.Interrupted)
        val interrupted = outcome as OxpImportOutcome.Interrupted
        assertEquals("Session disconnected", interrupted.reason)
        assertEquals(0, interrupted.restoredItemsCount)
    }

    @Test
    fun `import returns Cancelled when copyInventoryToTask throws CancellationException`() = runTest {
        val archive = OxpArchive(
            name = "Cancel During Copy Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root Prim",
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = scriptAssetId,
                            name = "Init.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                    ),
                ),
            ),
            assets = mapOf(
                scriptAssetId to OxpBundledAsset(
                    assetId = scriptAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    name = "Init.lsl",
                    extension = "lsl",
                    bytes = "default{}".toByteArray(),
                ),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId)
        importSession.onCopyInventoryToTask = { _, _ ->
            throw CancellationException("Cancelled during content copy")
        }
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val quote = coordinator.quoteAssetUploads(archive)
        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            restoreScriptsAndNotecards = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue("Expected Cancelled outcome, got $outcome", outcome is OxpImportOutcome.Cancelled)
        val cancelled = outcome as OxpImportOutcome.Cancelled
        assertEquals(0, cancelled.restoredItemsCount)
    }

    @Test
    fun `quote and import skip raw WAV audio without crashing and report unsupported counts`() = runTest {
        val wavAssetId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")
        val rawWavBytes = "RIFF\u0024\u0000\u0000\u0000WAVEfmt ".toByteArray(Charsets.ISO_8859_1)
        val archive = OxpArchive(
            name = "Wav Audio Build",
            linkset = listOf(OxpPrim(linkNumber = 1, isRoot = true, name = "Speaker")),
            assets = mapOf(
                wavAssetId to OxpBundledAsset(
                    assetId = wavAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_SOUND_WAV,
                    name = "Chime.wav",
                    extension = "wav",
                    bytes = rawWavBytes,
                ),
            ),
        )
        val importSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)

        val quote = coordinator.quoteAssetUploads(archive, uploadBundledAssets = true)
        assertEquals(0, quote.quotedAssetsCount)
        assertEquals(1, quote.skippedUnsupportedCount)
        assertEquals(0, importSession.soundQuoteCount)

        val outcome = coordinator.importArchive(archive, uploadBundledAssets = true)
        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(0, completed.uploadedAssetsCount)
        assertEquals(1, completed.skippedUnsupportedAssetsCount)
        assertEquals(0, importSession.soundUploadCount)
        assertTrue(completed.warnings.any { it.contains("Chime.wav") })
    }

    @Test
    fun `preflight blocks archives exceeding 255 prims before any upload or rez`() = runTest {
        val archive = OxpArchive(
            name = "Oversized Linkset",
            linkset = (1..256).map { i ->
                OxpPrim(linkNumber = i, isRoot = i == 1, name = "Prim $i")
            },
            assets = mapOf(
                permittedTexId to OxpBundledAsset(
                    assetId = permittedTexId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                    name = "Brick",
                    extension = "j2c",
                    bytes = byteArrayOf(1, 2, 3),
                ),
            ),
        )
        val importSession = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)

        val preflight = coordinator.evaluatePreflight(archive)
        assertFalse(preflight.canRez)
        assertTrue(
            preflight.blockers.any {
                it is StudioPlanPreflightBlocker.LinksetLimitExceeded &&
                    it.primCount == 256 &&
                    it.maxPrims == 255
            },
        )

        val outcome = coordinator.importArchive(archive, uploadBundledAssets = true)
        assertTrue(outcome is OxpImportOutcome.Blocked)
        assertTrue(importSession.eventLog.isEmpty())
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
    fun `multi-prim import waits for async parentId confirmation before enabling deferred flags`() = runTest {
        val archive = OxpArchive(
            name = "Async Confirmed Vehicle",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Hull", flags = StudioPlanFlags(usePhysics = true)),
                OxpPrim(linkNumber = 2, isRoot = false, name = "Seat", flags = StudioPlanFlags(isTemporary = true)),
            ),
        )
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId).apply {
            autoApplyLinkToScene = false
        }
        val linkSent = CompletableDeferred<List<Long>>()
        fakeImportSession.onLinkObjects = { ids ->
            val _ = linkSent.complete(ids)
        }

        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 500L)
        val importResult = CompletableDeferred<OxpImportOutcome>()
        val importJob = launch {
            val _ = importResult.complete(
                coordinator.importArchive(
                    archive = archive,
                    uploadBundledAssets = false,
                ),
            )
        }

        val linkedIds = linkSent.await()
        assertEquals(listOf(500L, 501L), linkedIds)
        delay(50L)
        assertFalse(
            "Deferred flags must not be applied before simulator parentId confirmation",
            fakeImportSession.eventLog.any { it.contains("phys=true") || it.contains("temp=true") },
        )
        assertFalse("Import must still be waiting for link confirmation", importResult.isCompleted)

        fakeImportSession.eventLog += "confirmLink:501->500"
        fakeImportSession.scene.updateObjectLocal(501L) { it.copy(parentId = 500L) }

        val outcome = importResult.await()
        importJob.join()

        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertTrue("Expected linked=true after simulator confirmation", completed.linked)
        assertTrue("Expected no warnings after confirmed link: ${completed.warnings}", completed.warnings.isEmpty())

        val confirmIdx = fakeImportSession.eventLog.indexOf("confirmLink:501->500")
        assertTrue("Expected confirmation marker in ${fakeImportSession.eventLog}", confirmIdx >= 0)
        val postConfirmEvents = fakeImportSession.eventLog.subList(confirmIdx + 1, fakeImportSession.eventLog.size)
        assertEquals(
            listOf(
                "flags:500:phys=true:temp=false:phantom=false:shadows=false",
                "flags:501:phys=false:temp=true:phantom=false:shadows=false",
            ),
            postConfirmEvents,
        )
    }

    @Test
    fun `unconfirmed link timeout marks unlinked, skips deferred flags, and emits warning`() = runTest {
        val archive = OxpArchive(
            name = "Dropped Link Build",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Root", flags = StudioPlanFlags(usePhysics = true)),
                OxpPrim(linkNumber = 2, isRoot = false, name = "Child", flags = StudioPlanFlags(isTemporary = true)),
            ),
        )
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId).apply {
            autoApplyLinkToScene = false
        }
        val outcome = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 200L).importArchive(
            archive = archive,
            uploadBundledAssets = false,
        )

        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(listOf(500L, 501L), fakeImportSession.linkedLocalIds)
        assertFalse("Expected linked=false when link confirmation times out", completed.linked)
        assertTrue(
            "Expected link confirmation timeout warning, got ${completed.warnings}",
            completed.warnings.any { it.contains("Linkset confirmation timed out") },
        )
        assertFalse(
            "Deferred physics/temporary flags must be skipped when link does not confirm: ${fakeImportSession.eventLog}",
            fakeImportSession.eventLog.any { it.contains("phys=true") || it.contains("temp=true") },
        )
    }

    @Test
    fun `partial linkset confirmation marks unlinked, skips deferred flags, and emits warning`() = runTest {
        val archive = OxpArchive(
            name = "Partially Linked Build",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Root", flags = StudioPlanFlags(usePhysics = true)),
                OxpPrim(linkNumber = 2, isRoot = false, name = "Child A", flags = StudioPlanFlags(isTemporary = true)),
                OxpPrim(linkNumber = 3, isRoot = false, name = "Child B"),
            ),
        )
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId).apply {
            autoApplyLinkToScene = false
            onLinkObjects = { ids ->
                // Only confirm the first child; leave the second child unlinked.
                scene.updateObjectLocal(ids[1]) { it.copy(parentId = ids.first()) }
            }
        }
        val outcome = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 200L).importArchive(
            archive = archive,
            uploadBundledAssets = false,
        )

        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(listOf(500L, 501L, 502L), fakeImportSession.linkedLocalIds)
        assertFalse("Expected linked=false when only part of the linkset confirms", completed.linked)
        assertTrue(
            "Expected warning for partial linkset confirmation, got ${completed.warnings}",
            completed.warnings.any { it.contains("Linkset confirmation timed out") },
        )
        assertFalse(
            "Deferred physics/temporary flags must be skipped on partial link: ${fakeImportSession.eventLog}",
            fakeImportSession.eventLog.any { it.contains("phys=true") || it.contains("temp=true") },
        )
    }

    @Test
    fun `disconnect during link confirmation returns Interrupted and skips deferred flags`() = runTest {
        val archive = OxpArchive(
            name = "Disconnect During Link Wait",
            linkset = listOf(
                OxpPrim(linkNumber = 1, isRoot = true, name = "Root", flags = StudioPlanFlags(usePhysics = true)),
                OxpPrim(linkNumber = 2, isRoot = false, name = "Child", flags = StudioPlanFlags(isTemporary = true)),
            ),
        )
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId).apply {
            autoApplyLinkToScene = false
        }
        val linkSent = CompletableDeferred<Unit>()
        fakeImportSession.onLinkObjects = { _ ->
            val _ = linkSent.complete(Unit)
        }

        val coordinator = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 5_000L)
        val importResult = CompletableDeferred<OxpImportOutcome>()
        val importJob = launch {
            val _ = importResult.complete(
                coordinator.importArchive(
                    archive = archive,
                    uploadBundledAssets = false,
                ),
            )
        }

        linkSent.await()
        delay(25L)
        fakeImportSession.state.value = ConnectionState.DISCONNECTED

        val outcome = importResult.await()
        importJob.join()

        assertTrue("Expected Interrupted on disconnect during link confirmation, got $outcome", outcome is OxpImportOutcome.Interrupted)
        assertEquals(listOf(500L, 501L), fakeImportSession.linkedLocalIds)
        assertFalse(
            "Deferred physics/temporary flags must not run after disconnect during link wait",
            fakeImportSession.eventLog.any { it.contains("phys=true") || it.contains("temp=true") },
        )
    }

    @Test
    fun `single-prim import applies deferred flags without link confirmation`() = runTest {
        val archive = OxpArchive(
            name = "Single Physical Prim",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Crate",
                    flags = StudioPlanFlags(usePhysics = true, isTemporary = true),
                ),
            ),
        )
        val fakeImportSession = FakeOxpImportSession(selfId = creatorId).apply {
            autoApplyLinkToScene = false
        }
        val outcome = OxpImportCoordinator(fakeImportSession, rezObjectTimeoutMs = 200L).importArchive(
            archive = archive,
            uploadBundledAssets = false,
        )

        assertTrue(outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertFalse(completed.linked)
        assertTrue("Expected no warnings for single-prim import, got ${completed.warnings}", completed.warnings.isEmpty())
        assertTrue(fakeImportSession.linkedLocalIds.isEmpty())
        assertEquals(
            listOf(
                "flags:500:phys=false:temp=false:phantom=false:shadows=false",
                "flags:500:phys=true:temp=true:phantom=false:shadows=false",
            ),
            fakeImportSession.eventLog,
        )
    }

    private fun assertVec3Near(expected: Vec3, actual: Vec3, eps: Float = 1e-3f) {
        assertEquals(expected.x, actual.x, eps)
        assertEquals(expected.y, actual.y, eps)
        assertEquals(expected.z, actual.z, eps)
    }

    private fun assertQuatEquivalent(expected: Quat, actual: Quat, eps: Float = 1e-3f) {
        val dot = abs(expected.normalized().dot(actual.normalized()))
        assertTrue("Expected equivalent quaternions (dot=$dot, expected=$expected, actual=$actual)", dot >= 1f - eps)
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

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `bounded parallel quoting and uploads match sequential quote summary and remapped asset ids`() = runTest {
        val texIds = (1..4).map { UUID.fromString("30000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", it)}") }
        val soundId = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val animId = UUID.fromString("40000000-0000-4000-8000-000000000002")
        val scriptId = UUID.fromString("40000000-0000-4000-8000-000000000003")
        val noteId = UUID.fromString("40000000-0000-4000-8000-000000000004")

        val faces = texIds.mapIndexed { idx, id ->
            idx to FaceAppearance(id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
        }.toMap()
        val assets = linkedMapOf(
            texIds[0] to OxpBundledAsset(texIds[0], OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Tex1", "j2c", byteArrayOf(1, 2)),
            texIds[1] to OxpBundledAsset(texIds[1], OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Tex2", "j2c", byteArrayOf(2, 3)),
            texIds[2] to OxpBundledAsset(texIds[2], OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Tex3", "j2c", byteArrayOf(3, 4)),
            texIds[3] to OxpBundledAsset(texIds[3], OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Tex4", "j2c", byteArrayOf(4, 5)),
            soundId to OxpBundledAsset(soundId, OxpArchiveCodec.ASSET_TYPE_ANIMATION, "ChimeAnim", "anim", byteArrayOf(5, 6)),
            animId to OxpBundledAsset(animId, OxpArchiveCodec.ASSET_TYPE_ANIMATION, "Wave", "anim", byteArrayOf(6, 7)),
            scriptId to OxpBundledAsset(scriptId, OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, "Run.lsl", "lsl", "default{}".toByteArray()),
            noteId to OxpBundledAsset(noteId, OxpArchiveCodec.ASSET_TYPE_NOTECARD, "Readme", "notecard", "hello".toByteArray()),
        )
        val archive = OxpArchive(
            name = "Parallel Parity Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    position = Vec3(10f, 20f, 30f),
                    textures = TextureEntry(
                        default = FaceAppearance(texIds[0], floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = faces,
                    ),
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = scriptId,
                            name = "Run.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = noteId,
                            name = "Readme",
                            assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
                            invType = 7,
                        ),
                    ),
                ),
            ),
            assets = assets,
        )

        val deterministicRemap = { name: String ->
            UUID.nameUUIDFromBytes("uploaded:$name".toByteArray(Charsets.UTF_8))
        }
        val fixedFolderId = UUID.fromString("99999999-9999-4999-8999-999999999999")

        // Sequential baseline (concurrency = 1)
        val seqSession = FakeOxpImportSession(
            selfId = creatorId,
            fixedFolderId = fixedFolderId,
            deterministicAssetIdForName = deterministicRemap,
        )
        val seqCoordinator = OxpImportCoordinator(seqSession, rezObjectTimeoutMs = 500L, assetBatchConcurrency = 1)
        val seqQuote = seqCoordinator.quoteAssetUploads(archive)
        val seqOutcome = seqCoordinator.importArchive(archive, prequotedUploads = seqQuote.quotesByAssetId)
        assertTrue(seqOutcome is OxpImportOutcome.Completed)

        // Bounded-parallel run (default concurrency = 4) with simulated network latency
        val parSession = FakeOxpImportSession(
            selfId = creatorId,
            fixedFolderId = fixedFolderId,
            deterministicAssetIdForName = deterministicRemap,
        )
        val quoteInFlight = AtomicInteger(0)
        val maxQuoteInFlight = AtomicInteger(0)
        parSession.onQuoteAsset = {
            val cur = quoteInFlight.incrementAndGet()
            maxQuoteInFlight.accumulateAndGet(cur, ::maxOf)
            try {
                delay(100L)
            } finally {
                quoteInFlight.decrementAndGet()
            }
        }
        val uploadInFlight = AtomicInteger(0)
        val maxUploadInFlight = AtomicInteger(0)
        parSession.onUploadAsset = {
            val cur = uploadInFlight.incrementAndGet()
            maxUploadInFlight.accumulateAndGet(cur, ::maxOf)
            try {
                delay(100L)
            } finally {
                uploadInFlight.decrementAndGet()
            }
        }

        val parCoordinator = OxpImportCoordinator(parSession, rezObjectTimeoutMs = 500L)
        val quoteStart = testScheduler.currentTime
        val parQuote = parCoordinator.quoteAssetUploads(archive)
        val quoteElapsed = testScheduler.currentTime - quoteStart

        assertEquals(seqQuote, parQuote)
        assertEquals(seqQuote.quotesByAssetId.keys.toList(), parQuote.quotesByAssetId.keys.toList())
        assertEquals(4, maxQuoteInFlight.get())
        // 8 assets at concurrency 4 -> 2 waves * 100ms = 200ms (vs 800ms sequential).
        assertEquals(200L, quoteElapsed)

        val progressEvents = ArrayList<OxpImportProgress>()
        val uploadStart = testScheduler.currentTime
        val parOutcome = parCoordinator.importArchive(
            archive = archive,
            prequotedUploads = parQuote.quotesByAssetId,
            onProgress = { progressEvents += it },
        )
        val uploadElapsed = testScheduler.currentTime - uploadStart

        assertTrue(parOutcome is OxpImportOutcome.Completed)
        val parCompleted = parOutcome as OxpImportOutcome.Completed
        assertEquals(8, parCompleted.uploadedAssetsCount)
        assertEquals(4, maxUploadInFlight.get())
        assertEquals(200L, uploadElapsed)

        // Exact same remapped textures and restored task inventory asset IDs as sequential execution.
        assertEquals(seqSession.updatedTextureEntries.size, parSession.updatedTextureEntries.size)
        val seqTe = seqSession.updatedTextureEntries.single().second
        val parTe = parSession.updatedTextureEntries.single().second
        assertEquals(seqTe.default.textureId, parTe.default.textureId)
        for (idx in texIds.indices) {
            assertEquals(seqTe.face(idx).textureId, parTe.face(idx).textureId)
        }
        assertEquals(
            seqSession.copiedTaskItems.map { it.second.name to it.second.assetId },
            parSession.copiedTaskItems.map { it.second.name to it.second.assetId },
        )
        for (i in 1 until progressEvents.size) {
            assertTrue(progressEvents[i].currentStep >= progressEvents[i - 1].currentStep)
            assertTrue(progressEvents[i].uploadedAssetsCount >= progressEvents[i - 1].uploadedAssetsCount)
        }
    }

    @Test
    fun `import halts bounded parallel asset uploads cleanly on disconnect`() = runTest {
        val texIds = (1..8).map { UUID.fromString("50000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", it)}") }
        val assets = texIds.mapIndexed { idx, id ->
            id to OxpBundledAsset(id, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "Tex${idx + 1}", "j2c", byteArrayOf(1, 2))
        }.toMap(LinkedHashMap())
        val archive = OxpArchive(
            name = "Disconnect Upload Build",
            linkset = listOf(OxpPrim(linkNumber = 1, isRoot = true, name = "Root")),
            assets = assets,
        )
        val session = FakeOxpImportSession(selfId = creatorId)
        val coordinator = OxpImportCoordinator(session, rezObjectTimeoutMs = 500L)
        val quote = coordinator.quoteAssetUploads(archive)

        val started = AtomicInteger(0)
        session.onUploadAsset = {
            if (started.incrementAndGet() == 1) {
                session.state.value = ConnectionState.DISCONNECTED
            }
            delay(50L)
        }

        val outcome = coordinator.importArchive(archive, prequotedUploads = quote.quotesByAssetId)
        assertTrue("Expected Interrupted, got $outcome", outcome is OxpImportOutcome.Interrupted)
        assertTrue("Expected remaining queued assets not to start after disconnect", started.get() < 8)
    }

    private fun readZipEntryNames(zipBytes: ByteArray): List<String> {
        val names = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                names += entry.name
                entry = zis.nextEntry
            }
        }
        return names
    }

    private fun assertMonotonicExportProgress(events: List<OxpExportProgress>) {
        assertTrue("Expected non-empty progress events", events.isNotEmpty())
        val lastStepByPhase = HashMap<OxpExportPhase, Int>()
        var lastDownloaded = 0
        for (event in events) {
            val prevStep = lastStepByPhase[event.phase] ?: 0
            assertTrue(
                "Expected monotonic currentStep in phase ${event.phase}: prev=$prevStep, curr=${event.currentStep}",
                event.currentStep >= prevStep,
            )
            lastStepByPhase[event.phase] = event.currentStep
            if (event.phase == OxpExportPhase.DOWNLOADING_ASSETS || event.phase == OxpExportPhase.WRITING_ARCHIVE) {
                assertTrue(
                    "Expected monotonic downloadedAssetsCount: prev=$lastDownloaded, curr=${event.downloadedAssetsCount}",
                    event.downloadedAssetsCount >= lastDownloaded,
                )
                lastDownloaded = event.downloadedAssetsCount
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `bounded parallel export matches sequential audit report, archive linkset, and bundledAssets key order`() = runTest {
        val primCount = 12
        val folderId = UUID.fromString("a1000000-0000-4000-8000-000000000001")
        val rootLocalId = 1000L

        fun buildFixture(scope: kotlinx.coroutines.CoroutineScope): Triple<FakeOxpExportSession, Map<UUID, ObjectInspectInfo>, Map<UUID, List<TaskInventoryItem>>> {
            val scene = SceneStore()
            val expectedProps = LinkedHashMap<UUID, ObjectInspectInfo>()
            val expectedInventories = LinkedHashMap<UUID, List<TaskInventoryItem>>()
            val invItems = ArrayList<InventoryItem>()
            val texBytes = LinkedHashMap<UUID, ByteArray>()
            val taskBytes = LinkedHashMap<UUID, ByteArray>()
            val legacyMats = LinkedHashMap<UUID, LegacyMaterial>()

            for (i in 0 until primCount) {
                val localId = rootLocalId + i
                val fullId = UUID.fromString("b1000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}")
                val texId = UUID.fromString("b2000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}")
                val matId = UUID.fromString("b3000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}")
                val embTexId = UUID.fromString("b4000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}")
                val scriptItemId = UUID.fromString("b5000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}")
                val scriptId = UUID.fromString("b6000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}")

                val material = GltfMaterial(textures = mapOf(TextureSlot.BASE_COLOR to embTexId))
                val matBytes = LlsdBinary.encode(
                    mapOf(
                        "version" to "1.1",
                        "type" to GltfMaterial.ASSET_TYPE,
                        "data" to material.toGltfJson(),
                    ),
                )
                texBytes[texId] = ByteArray(16) { (i + 1).toByte() }
                texBytes[embTexId] = ByteArray(20) { (i + 33).toByte() }
                taskBytes[matId] = matBytes
                taskBytes[scriptId] = "default { state_entry() { llOwnerSay(\"prim-$i\"); } }".toByteArray(Charsets.UTF_8)

                scene.process(
                    Received(
                        Msg.ObjectUpdate,
                        ObjectPackets.full(
                            ObjectSpec(
                                localId = localId,
                                fullId = fullId,
                                parent = if (i == 0) 0L else rootLocalId,
                                position = Vec3(128f + i, 128f, 30f),
                                scale = Vec3(1f, 1f, 1f),
                            ),
                        ),
                    ),
                )
                scene.updateObjectLocal(localId) {
                    it.copy(
                        textures = TextureEntry(
                            default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            faces = emptyMap(),
                        ),
                        materialIds = listOf(matId),
                    )
                }

                expectedProps[fullId] = ObjectInspectInfo(
                    objectId = fullId,
                    creatorId = creatorId,
                    ownerId = creatorId,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    name = "LinkPrim ${i + 1}",
                    description = "Desc ${i + 1}",
                )
                expectedInventories[fullId] = listOf(
                    TaskInventoryItem(
                        itemId = scriptItemId,
                        parentId = fullId,
                        name = "Script_${i + 1}.lsl",
                        description = "",
                        assetId = scriptId,
                        assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                        invType = 10,
                        ownerId = creatorId,
                        baseMask = ObjectPermissionsLogic.PERM_ALL,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    ),
                )
                invItems += listOf(
                    InventoryItem(
                        id = UUID.fromString("b7000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}"),
                        parentId = folderId,
                        name = "Tex_${i + 1}",
                        assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                        invType = 0,
                        description = "",
                        assetId = texId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    ),
                    InventoryItem(
                        id = UUID.fromString("b8000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}"),
                        parentId = folderId,
                        name = "Mat_${i + 1}",
                        assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                        invType = 0,
                        description = "",
                        assetId = matId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    ),
                    InventoryItem(
                        id = UUID.fromString("b9000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}"),
                        parentId = folderId,
                        name = "EmbTex_${i + 1}",
                        assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                        invType = 0,
                        description = "",
                        assetId = embTexId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    ),
                    InventoryItem(
                        id = UUID.fromString("ba000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}"),
                        parentId = folderId,
                        name = "Script_${i + 1}.lsl",
                        assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                        invType = 10,
                        description = "",
                        assetId = scriptId,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    ),
                )
            }

            val objectPropsFlow = MutableStateFlow<Map<UUID, ObjectInspectInfo>>(emptyMap())
            val taskInvFlow = MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>(emptyMap())
            val taskInvStateFlow = MutableStateFlow<Map<UUID, TaskInventoryLoadState>>(emptyMap())
            val session = FakeOxpExportSession(
                selfId = creatorId,
                gridPlatform = GridPlatform.SECOND_LIFE,
                scene = scene,
                objectProperties = objectPropsFlow,
                taskInventories = taskInvFlow,
                taskInventoryStates = taskInvStateFlow,
                inventory = MutableStateFlow(InventoryState(items = mapOf(folderId to invItems))),
                textureBytes = texBytes,
                taskAssetBytes = taskBytes,
                legacyMaterials = legacyMats,
            )
            // Deliver responses out-of-order (reverse delay) to prove deterministic ordering despite completion skew.
            session.onRequestObjectProperties = { localId, fullId ->
                if (fullId != null) {
                    val idx = (localId - rootLocalId).toInt()
                    val delayMs = ((primCount - idx) * 5L).coerceAtLeast(5L)
                    val _ = scope.launch {
                        delay(delayMs)
                        expectedProps[fullId]?.let { info ->
                            objectPropsFlow.value = objectPropsFlow.value + (fullId to info)
                        }
                    }
                }
            }
            session.onRequestTaskInventory = { localId ->
                val fullId = scene.get(localId)?.fullId
                if (fullId != null) {
                    val idx = (localId - rootLocalId).toInt()
                    val delayMs = ((primCount - idx) * 5L).coerceAtLeast(5L)
                    val _ = scope.launch {
                        delay(delayMs)
                        val items = expectedInventories[fullId].orEmpty()
                        taskInvFlow.value = taskInvFlow.value + (fullId to items)
                        taskInvStateFlow.value = taskInvStateFlow.value + (fullId to TaskInventoryLoadState.Loaded(items))
                    }
                }
            }
            session.onFetchRawTexture = { id ->
                delay(((id.leastSignificantBits and 7L) + 1L) * 5L)
            }
            session.onFetchRawAsset = { id, _ ->
                delay(((id.leastSignificantBits and 7L) + 1L) * 5L)
            }
            session.onFetchTaskAsset = { _, itemId, _ ->
                delay(((itemId.leastSignificantBits and 7L) + 1L) * 5L)
            }
            return Triple(session, expectedProps, expectedInventories)
        }

        // Sequential baseline (concurrency = 1 for both asset and metadata phases)
        val (seqSession, _, _) = buildFixture(this)
        val seqCoordinator = OxpExportCoordinator(
            session = seqSession,
            metadataTimeoutMs = 5_000L,
            assetBatchConcurrency = 1,
            metadataBatchConcurrency = 1,
        )
        val seqAudit = seqCoordinator.auditLinkset(rootLocalId, includeContents = true)
        val seqOut = ByteArrayOutputStream()
        val seqOutcome = seqCoordinator.exportLinkset(seqAudit, includeContents = true, output = seqOut)
        assertTrue("Expected sequential export Completed, got $seqOutcome", seqOutcome is OxpExportOutcome.Completed)

        // Bounded-parallel run (default concurrency)
        val (parSession, _, _) = buildFixture(this)
        val parCoordinator = OxpExportCoordinator(
            session = parSession,
            metadataTimeoutMs = 5_000L,
        )
        val parProgress = ArrayList<OxpExportProgress>()
        val parAudit = parCoordinator.auditLinkset(
            targetLocalId = rootLocalId,
            includeContents = true,
            onProgress = { parProgress += it },
        )
        val parOut = ByteArrayOutputStream()
        val parOutcome = parCoordinator.exportLinkset(
            audit = parAudit,
            includeContents = true,
            output = parOut,
            onProgress = { parProgress += it },
        )
        assertTrue("Expected parallel export Completed, got $parOutcome", parOutcome is OxpExportOutcome.Completed)

        // Exact audit parity
        assertEquals(seqAudit.rootName, parAudit.rootName)
        assertEquals(seqAudit.gridPlatform, parAudit.gridPlatform)
        assertEquals(seqAudit.gridName, parAudit.gridName)
        assertEquals(
            seqAudit.primEntries.map { listOf(it.prim.localId, it.linkNumber, it.isRoot, it.name, it.properties, it.eligibility) },
            parAudit.primEntries.map { listOf(it.prim.localId, it.linkNumber, it.isRoot, it.name, it.properties, it.eligibility) },
        )
        assertEquals(seqAudit.assetEntries, parAudit.assetEntries)
        assertEquals(seqAudit.contentEntries, parAudit.contentEntries)
        assertEquals(seqAudit.inventoryLoadFailures, parAudit.inventoryLoadFailures)
        assertEquals(seqAudit.legacyMaterials, parAudit.legacyMaterials)
        assertEquals(primCount, parAudit.permittedContents.size)

        // Exact archive & ZIP manifest parity
        val seqZipBytes = seqOut.toByteArray()
        val parZipBytes = parOut.toByteArray()
        assertEquals(readZipEntryNames(seqZipBytes), readZipEntryNames(parZipBytes))

        val seqArchive = OxpArchiveCodec.readBytes(seqZipBytes)
        val parArchive = OxpArchiveCodec.readBytes(parZipBytes)
        assertEquals(seqArchive.linkset.size, parArchive.linkset.size)
        for (i in seqArchive.linkset.indices) {
            val s = seqArchive.linkset[i]
            val p = parArchive.linkset[i]
            assertEquals(s.linkNumber, p.linkNumber)
            assertEquals(s.isRoot, p.isRoot)
            assertEquals(s.name, p.name)
            assertEquals(s.description, p.description)
            assertEquals(s.position, p.position)
            assertEquals(s.rotation, p.rotation)
            assertEquals(s.scale, p.scale)
            assertEquals(s.pbrMaterialIds, p.pbrMaterialIds)
            assertEquals(s.permissions, p.permissions)
            assertEquals(s.contents, p.contents)
            assertEquals(s.textures?.default?.textureId, p.textures?.default?.textureId)
        }
        assertEquals(seqArchive.assets.keys.toList(), parArchive.assets.keys.toList())
        for ((assetId, seqAsset) in seqArchive.assets) {
            val parAsset = parArchive.assets[assetId]
            assertNotNull("Missing asset $assetId in parallel archive", parAsset)
            assertEquals(seqAsset.assetType, parAsset!!.assetType)
            assertEquals(seqAsset.name, parAsset.name)
            assertEquals(seqAsset.extension, parAsset.extension)
            assertTrue("Mismatched bytes for $assetId", seqAsset.bytes.contentEquals(parAsset.bytes))
        }
        assertMonotonicExportProgress(parProgress)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `bounded parallel export 64-prim virtual-time benchmark cuts elapsed time by at least 3x across all four phases`() = runTest {
        val primCount = 64
        val pbrMaterialCount = 16
        val rttMs = 100L
        val folderId = UUID.fromString("c1000000-0000-4000-8000-000000000001")
        val rootLocalId = 2000L

        class BenchmarkCounters {
            val propsInFlight = AtomicInteger(0)
            val maxPropsInFlight = AtomicInteger(0)
            val pbrInFlight = AtomicInteger(0)
            val maxPbrInFlight = AtomicInteger(0)
            val invInFlight = AtomicInteger(0)
            val maxInvInFlight = AtomicInteger(0)
            val assetDownloadInFlight = AtomicInteger(0)
            val maxAssetDownloadInFlight = AtomicInteger(0)
            val contentDownloadInFlight = AtomicInteger(0)
            val maxContentDownloadInFlight = AtomicInteger(0)

            @Volatile
            var inExportPhase: Boolean = false
        }

        fun buildBenchSession(scope: kotlinx.coroutines.CoroutineScope): Pair<FakeOxpExportSession, BenchmarkCounters> {
            val counters = BenchmarkCounters()
            val scene = SceneStore()
            val expectedProps = LinkedHashMap<UUID, ObjectInspectInfo>()
            val expectedInventories = LinkedHashMap<UUID, List<TaskInventoryItem>>()
            val invItems = ArrayList<InventoryItem>()
            val texBytes = LinkedHashMap<UUID, ByteArray>()
            val taskBytes = LinkedHashMap<UUID, ByteArray>()

            val materialIds = (0 until pbrMaterialCount).map { m ->
                val matId = UUID.fromString("c3000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", m + 1)}")
                val embTexId = UUID.fromString("c4000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", m + 1)}")
                val material = GltfMaterial(textures = mapOf(TextureSlot.BASE_COLOR to embTexId))
                taskBytes[matId] = LlsdBinary.encode(
                    mapOf(
                        "version" to "1.1",
                        "type" to GltfMaterial.ASSET_TYPE,
                        "data" to material.toGltfJson(),
                    ),
                )
                texBytes[embTexId] = ByteArray(16) { (m + 1).toByte() }
                invItems += InventoryItem(
                    id = UUID.fromString("c8000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", m + 1)}"),
                    parentId = folderId,
                    name = "BenchMat_${m + 1}",
                    assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                    invType = 0,
                    description = "",
                    assetId = matId,
                    creatorId = creatorId,
                    ownerId = creatorId,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                invItems += InventoryItem(
                    id = UUID.fromString("c9000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", m + 1)}"),
                    parentId = folderId,
                    name = "BenchEmbTex_${m + 1}",
                    assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                    invType = 0,
                    description = "",
                    assetId = embTexId,
                    creatorId = creatorId,
                    ownerId = creatorId,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                matId
            }

            for (i in 0 until primCount) {
                val localId = rootLocalId + i
                val fullId = UUID.fromString("c2000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}")
                val texId = UUID.fromString("c5000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}")
                val scriptItemId = UUID.fromString("c6000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}")
                val scriptId = UUID.fromString("c7000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}")

                texBytes[texId] = ByteArray(16) { (i + 1).toByte() }
                taskBytes[scriptId] = "default { state_entry() {} } // $i".toByteArray(Charsets.UTF_8)

                scene.process(
                    Received(
                        Msg.ObjectUpdate,
                        ObjectPackets.full(
                            ObjectSpec(
                                localId = localId,
                                fullId = fullId,
                                parent = if (i == 0) 0L else rootLocalId,
                                position = Vec3(128f + i, 128f, 30f),
                                scale = Vec3(1f, 1f, 1f),
                            ),
                        ),
                    ),
                )
                scene.updateObjectLocal(localId) {
                    it.copy(
                        textures = TextureEntry(
                            default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            faces = emptyMap(),
                        ),
                        materialIds = if (i < pbrMaterialCount) listOf(materialIds[i]) else emptyList(),
                    )
                }

                expectedProps[fullId] = ObjectInspectInfo(
                    objectId = fullId,
                    creatorId = creatorId,
                    ownerId = creatorId,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    name = "BenchPrim ${i + 1}",
                )
                expectedInventories[fullId] = listOf(
                    TaskInventoryItem(
                        itemId = scriptItemId,
                        parentId = fullId,
                        name = "BenchScript_${i + 1}.lsl",
                        description = "",
                        assetId = scriptId,
                        assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                        invType = 10,
                        ownerId = creatorId,
                        baseMask = ObjectPermissionsLogic.PERM_ALL,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    ),
                )
                invItems += InventoryItem(
                    id = UUID.fromString("ca000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}"),
                    parentId = folderId,
                    name = "BenchTex_${i + 1}",
                    assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                    invType = 0,
                    description = "",
                    assetId = texId,
                    creatorId = creatorId,
                    ownerId = creatorId,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
                invItems += InventoryItem(
                    id = UUID.fromString("cb000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", i + 1)}"),
                    parentId = folderId,
                    name = "BenchScript_${i + 1}.lsl",
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    invType = 10,
                    description = "",
                    assetId = scriptId,
                    creatorId = creatorId,
                    ownerId = creatorId,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                )
            }

            val objectPropsFlow = MutableStateFlow<Map<UUID, ObjectInspectInfo>>(emptyMap())
            val taskInvFlow = MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>(emptyMap())
            val taskInvStateFlow = MutableStateFlow<Map<UUID, TaskInventoryLoadState>>(emptyMap())
            val session = FakeOxpExportSession(
                selfId = creatorId,
                gridPlatform = GridPlatform.SECOND_LIFE,
                scene = scene,
                objectProperties = objectPropsFlow,
                taskInventories = taskInvFlow,
                taskInventoryStates = taskInvStateFlow,
                inventory = MutableStateFlow(InventoryState(items = mapOf(folderId to invItems))),
                textureBytes = texBytes,
                taskAssetBytes = taskBytes,
            )
            session.onRequestObjectProperties = { _, fullId ->
                if (fullId != null) {
                    val cur = counters.propsInFlight.incrementAndGet()
                    counters.maxPropsInFlight.accumulateAndGet(cur, ::maxOf)
                    val _ = scope.launch {
                        try {
                            delay(rttMs)
                            expectedProps[fullId]?.let { info ->
                                objectPropsFlow.value = objectPropsFlow.value + (fullId to info)
                            }
                        } finally {
                            counters.propsInFlight.decrementAndGet()
                        }
                    }
                }
            }
            session.onRequestTaskInventory = { localId ->
                val fullId = scene.get(localId)?.fullId
                if (fullId != null) {
                    val cur = counters.invInFlight.incrementAndGet()
                    counters.maxInvInFlight.accumulateAndGet(cur, ::maxOf)
                    val _ = scope.launch {
                        try {
                            delay(rttMs)
                            val items = expectedInventories[fullId].orEmpty()
                            taskInvFlow.value = taskInvFlow.value + (fullId to items)
                            taskInvStateFlow.value = taskInvStateFlow.value + (fullId to TaskInventoryLoadState.Loaded(items))
                        } finally {
                            counters.invInFlight.decrementAndGet()
                        }
                    }
                }
            }
            session.onFetchRawTexture = {
                val cur = counters.assetDownloadInFlight.incrementAndGet()
                counters.maxAssetDownloadInFlight.accumulateAndGet(cur, ::maxOf)
                try {
                    delay(rttMs)
                } finally {
                    counters.assetDownloadInFlight.decrementAndGet()
                }
            }
            session.onFetchRawAsset = { _, _ ->
                if (!counters.inExportPhase) {
                    val cur = counters.pbrInFlight.incrementAndGet()
                    counters.maxPbrInFlight.accumulateAndGet(cur, ::maxOf)
                    try {
                        delay(rttMs)
                    } finally {
                        counters.pbrInFlight.decrementAndGet()
                    }
                } else {
                    val cur = counters.assetDownloadInFlight.incrementAndGet()
                    counters.maxAssetDownloadInFlight.accumulateAndGet(cur, ::maxOf)
                    try {
                        delay(rttMs)
                    } finally {
                        counters.assetDownloadInFlight.decrementAndGet()
                    }
                }
            }
            session.onFetchTaskAsset = { _, _, _ ->
                val cur = counters.contentDownloadInFlight.incrementAndGet()
                counters.maxContentDownloadInFlight.accumulateAndGet(cur, ::maxOf)
                try {
                    delay(rttMs)
                } finally {
                    counters.contentDownloadInFlight.decrementAndGet()
                }
            }
            return session to counters
        }

        // Sequential baseline (concurrency = 1)
        val (seqSession, seqCounters) = buildBenchSession(this)
        val seqCoordinator = OxpExportCoordinator(
            session = seqSession,
            metadataTimeoutMs = 5_000L,
            assetBatchConcurrency = 1,
            metadataBatchConcurrency = 1,
        )
        val seqStart = testScheduler.currentTime
        val seqAudit = seqCoordinator.auditLinkset(rootLocalId, includeContents = true)
        seqCounters.inExportPhase = true
        val seqOutcome = seqCoordinator.exportLinkset(seqAudit, includeContents = true, output = ByteArrayOutputStream())
        val seqElapsed = testScheduler.currentTime - seqStart
        assertTrue(seqOutcome is OxpExportOutcome.Completed)

        // Default bounded-parallel run
        val (parSession, parCounters) = buildBenchSession(this)
        val parCoordinator = OxpExportCoordinator(
            session = parSession,
            metadataTimeoutMs = 5_000L,
        )
        val parProgress = ArrayList<OxpExportProgress>()
        val parStart = testScheduler.currentTime
        val parAudit = parCoordinator.auditLinkset(
            targetLocalId = rootLocalId,
            includeContents = true,
            onProgress = { parProgress += it },
        )
        parCounters.inExportPhase = true
        val parOutcome = parCoordinator.exportLinkset(
            audit = parAudit,
            includeContents = true,
            output = ByteArrayOutputStream(),
            onProgress = { parProgress += it },
        )
        val parElapsed = testScheduler.currentTime - parStart
        assertTrue(parOutcome is OxpExportOutcome.Completed)

        // Verify >= 3x virtual-time speedup over sequential baseline.
        assertTrue(
            "Expected >= 3x virtual-time reduction (seq=${seqElapsed}ms, par=${parElapsed}ms)",
            parElapsed > 0L && seqElapsed >= parElapsed * 3L,
        )

        // Verify 1 < maxInFlight <= configuredBound for EVERY network phase (fails if any phase reverts to sequential).
        val metaBound = OxpExportCoordinator.DEFAULT_METADATA_BATCH_CONCURRENCY
        val assetBound = DEFAULT_ASSET_BATCH_CONCURRENCY
        assertTrue(
            "Expected 1 < maxPropsInFlight <= $metaBound, got ${parCounters.maxPropsInFlight.get()}",
            parCounters.maxPropsInFlight.get() in 2..metaBound,
        )
        assertTrue(
            "Expected 1 < maxPbrInFlight <= $assetBound, got ${parCounters.maxPbrInFlight.get()}",
            parCounters.maxPbrInFlight.get() in 2..assetBound,
        )
        assertTrue(
            "Expected 1 < maxInvInFlight <= $metaBound, got ${parCounters.maxInvInFlight.get()}",
            parCounters.maxInvInFlight.get() in 2..metaBound,
        )
        assertTrue(
            "Expected 1 < maxAssetDownloadInFlight <= $assetBound, got ${parCounters.maxAssetDownloadInFlight.get()}",
            parCounters.maxAssetDownloadInFlight.get() in 2..assetBound,
        )
        assertTrue(
            "Expected 1 < maxContentDownloadInFlight <= $assetBound, got ${parCounters.maxContentDownloadInFlight.get()}",
            parCounters.maxContentDownloadInFlight.get() in 2..assetBound,
        )
        assertMonotonicExportProgress(parProgress)
    }

    @Test
    fun `export halts bounded parallel downloads cleanly on disconnect with monotonic progress`() = runTest {
        val texIds = (1..12).map { UUID.fromString("d1000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", it)}") }
        val rootFullId = UUID.fromString("d2000000-0000-4000-8000-000000000001")
        val folderId = UUID.fromString("d3000000-0000-4000-8000-000000000001")
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 3000L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(3000L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(texIds[0], floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = texIds.drop(1).mapIndexed { idx, id ->
                        (idx + 1) to FaceAppearance(id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
                    }.toMap(),
                ),
            )
        }
        val session = FakeOxpExportSession(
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
                        name = "Disconnect Build",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(emptyList()))),
            inventory = MutableStateFlow(
                InventoryState(
                    items = mapOf(
                        folderId to texIds.mapIndexed { idx, id ->
                            InventoryItem(
                                id = UUID.fromString("d4000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", idx + 1)}"),
                                parentId = folderId,
                                name = "Tex${idx + 1}",
                                assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                                invType = 0,
                                description = "",
                                assetId = id,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            )
                        },
                    ),
                ),
            ),
            textureBytes = texIds.associateWith { ByteArray(64) { 1 } },
        )
        val started = AtomicInteger(0)
        session.onFetchRawTexture = {
            if (started.incrementAndGet() == 1) {
                session.state.value = ConnectionState.DISCONNECTED
            }
            delay(50L)
        }

        val coordinator = OxpExportCoordinator(session, metadataTimeoutMs = 500L)
        val audit = coordinator.auditLinkset(3000L, includeContents = false)
        assertEquals(12, audit.permittedAssets.size)

        val progressEvents = ArrayList<OxpExportProgress>()
        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(
            audit = audit,
            includeContents = false,
            output = out,
            onProgress = { progressEvents += it },
        )

        assertTrue("Expected Interrupted, got $outcome", outcome is OxpExportOutcome.Interrupted)
        assertTrue("Expected queued downloads not to start after disconnect (started=${started.get()})", started.get() < 12)
        assertEquals(0, out.size())
        assertMonotonicExportProgress(progressEvents)
    }

    @Test
    fun `export halts bounded parallel downloads cleanly on cancellation with monotonic progress`() = runTest {
        val texIds = (1..12).map { UUID.fromString("e1000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", it)}") }
        val rootFullId = UUID.fromString("e2000000-0000-4000-8000-000000000001")
        val folderId = UUID.fromString("e3000000-0000-4000-8000-000000000001")
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 3100L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(3100L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(texIds[0], floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = texIds.drop(1).mapIndexed { idx, id ->
                        (idx + 1) to FaceAppearance(id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
                    }.toMap(),
                ),
            )
        }
        val session = FakeOxpExportSession(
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
                        name = "Cancel Build",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(emptyList()))),
            inventory = MutableStateFlow(
                InventoryState(
                    items = mapOf(
                        folderId to texIds.mapIndexed { idx, id ->
                            InventoryItem(
                                id = UUID.fromString("e4000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", idx + 1)}"),
                                parentId = folderId,
                                name = "CancelTex${idx + 1}",
                                assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                                invType = 0,
                                description = "",
                                assetId = id,
                                creatorId = creatorId,
                                ownerId = creatorId,
                                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            )
                        },
                    ),
                ),
            ),
            textureBytes = texIds.associateWith { ByteArray(64) { 2 } },
        )

        val firstStarted = CompletableDeferred<Unit>()
        val started = AtomicInteger(0)
        session.onFetchRawTexture = {
            if (started.incrementAndGet() == 1) {
                val _ = firstStarted.complete(Unit)
            }
            delay(500L)
        }

        val coordinator = OxpExportCoordinator(session, metadataTimeoutMs = 500L)
        val audit = coordinator.auditLinkset(3100L, includeContents = false)
        val progressEvents = ArrayList<OxpExportProgress>()
        val out = ByteArrayOutputStream()
        var capturedOutcome: OxpExportOutcome? = null

        val exportJob = launch {
            capturedOutcome = coordinator.exportLinkset(
                audit = audit,
                includeContents = false,
                output = out,
                onProgress = { progressEvents += it },
            )
        }
        firstStarted.await()
        exportJob.cancel()
        exportJob.join()

        assertTrue("Expected Cancelled, got $capturedOutcome", capturedOutcome is OxpExportOutcome.Cancelled)
        assertTrue("Expected queued downloads not to start after cancellation (started=${started.get()})", started.get() < 12)
        assertEquals(0, out.size())
        assertMonotonicExportProgress(progressEvents)
    }

    @Test
    fun `export halts bounded parallel downloads cleanly on entry and total byte limits with monotonic progress`() = runTest {
        val texIds = (1..12).map { UUID.fromString("f1000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", it)}") }
        val rootFullId = UUID.fromString("f2000000-0000-4000-8000-000000000001")
        val folderId = UUID.fromString("f3000000-0000-4000-8000-000000000001")
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(localId = 3200L, fullId = rootFullId, position = Vec3(128f, 128f, 30f))),
            ),
        )
        scene.updateObjectLocal(3200L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(texIds[0], floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = texIds.drop(1).mapIndexed { idx, id ->
                        (idx + 1) to FaceAppearance(id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
                    }.toMap(),
                ),
            )
        }
        val baseInventory = InventoryState(
            items = mapOf(
                folderId to texIds.mapIndexed { idx, id ->
                    InventoryItem(
                        id = UUID.fromString("f4000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", idx + 1)}"),
                        parentId = folderId,
                        name = "LimitTex${idx + 1}",
                        assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                        invType = 0,
                        description = "",
                        assetId = id,
                        creatorId = creatorId,
                        ownerId = creatorId,
                        ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    )
                },
            ),
        )
        val baseProps = mapOf(
            rootFullId to ObjectInspectInfo(
                objectId = rootFullId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
                name = "Limit Build",
            ),
        )

        // 1) Entry byte limit violation under bounded concurrency
        val entryStarted = AtomicInteger(0)
        val entrySession = FakeOxpExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            objectProperties = MutableStateFlow(baseProps),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(emptyList()))),
            inventory = MutableStateFlow(baseInventory),
            textureBytes = texIds.mapIndexed { idx, id ->
                id to ByteArray(if (idx == 0) 900 else 200) { 3 }
            }.toMap(),
        )
        entrySession.onFetchRawTexture = {
            val _ = entryStarted.incrementAndGet()
            delay(50L)
        }
        val entryCoordinator = OxpExportCoordinator(entrySession, metadataTimeoutMs = 500L)
        val entryAudit = entryCoordinator.auditLinkset(3200L, includeContents = false)
        val entryProgress = ArrayList<OxpExportProgress>()
        val entryOut = ByteArrayOutputStream()
        val entryOutcome = entryCoordinator.exportLinkset(
            audit = entryAudit,
            includeContents = false,
            output = entryOut,
            maxTotalExportBytes = 10_000L,
            maxEntryBytes = 512L,
            onProgress = { entryProgress += it },
        )
        assertTrue("Expected LimitExceeded (entry), got $entryOutcome", entryOutcome is OxpExportOutcome.LimitExceeded)
        val entryExceeded = entryOutcome as OxpExportOutcome.LimitExceeded
        assertTrue(entryExceeded.isEntryLimit)
        assertEquals(512L, entryExceeded.maxBytes)
        assertEquals(900L, entryExceeded.accumulatedBytes)
        assertTrue("Expected queued downloads to abort on entry limit (started=${entryStarted.get()})", entryStarted.get() < 12)
        assertEquals(0, entryOut.size())
        assertMonotonicExportProgress(entryProgress)

        // 2) Total export byte limit violation under bounded concurrency
        val totalStarted = AtomicInteger(0)
        val totalSession = FakeOxpExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            objectProperties = MutableStateFlow(baseProps),
            taskInventories = MutableStateFlow(emptyMap()),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(emptyList()))),
            inventory = MutableStateFlow(baseInventory),
            textureBytes = texIds.associateWith { ByteArray(400) { 4 } },
        )
        totalSession.onFetchRawTexture = {
            val _ = totalStarted.incrementAndGet()
            delay(50L)
        }
        val totalCoordinator = OxpExportCoordinator(totalSession, metadataTimeoutMs = 500L)
        val totalAudit = totalCoordinator.auditLinkset(3200L, includeContents = false)
        val totalProgress = ArrayList<OxpExportProgress>()
        val totalOut = ByteArrayOutputStream()
        val totalOutcome = totalCoordinator.exportLinkset(
            audit = totalAudit,
            includeContents = false,
            output = totalOut,
            maxTotalExportBytes = 1_000L,
            maxEntryBytes = 800L,
            onProgress = { totalProgress += it },
        )
        assertTrue("Expected LimitExceeded (total), got $totalOutcome", totalOutcome is OxpExportOutcome.LimitExceeded)
        val totalExceeded = totalOutcome as OxpExportOutcome.LimitExceeded
        assertFalse(totalExceeded.isEntryLimit)
        assertEquals(1_000L, totalExceeded.maxBytes)
        assertTrue(totalExceeded.accumulatedBytes > 1_000L)
        assertTrue("Expected queued downloads to abort on total limit (started=${totalStarted.get()})", totalStarted.get() < 12)
        assertEquals(0, totalOut.size())
        assertMonotonicExportProgress(totalProgress)
    }

    @Test
    fun `import with uploadBundledAssets false preserves exact-type priority, first-match fallback, and exclusion filters`() = runTest {
        val rootFolderId = UUID.randomUUID()
        val personalFolderA = UUID.randomUUID()
        val personalFolderB = UUID.randomUUID()
        val trashFolderId = UUID.randomUUID()
        val trashSubfolderId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val librarySubfolderId = UUID.randomUUID()
        val unlistedLibraryFolderId = UUID.randomUUID()

        val exactPriorityAssetId = UUID.randomUUID()
        val fallbackOnlyAssetId = UUID.randomUUID()
        val duplicateExactAssetId = UUID.randomUUID()
        val excludedNilFolderAssetId = UUID.randomUUID()
        val excludedLibraryFolderAssetId = UUID.randomUUID()
        val excludedTrashAssetId = UUID.randomUUID()
        val excludedNilItemIdAssetId = UUID.randomUUID()
        val excludedNilParentAssetId = UUID.randomUUID()
        val excludedLibraryOwnerAssetId = UUID.randomUUID()

        val exactPriorityFallbackItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalFolderA,
            name = "Earlier Wrong Type",
            assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
            invType = 7,
            description = "",
            assetId = exactPriorityAssetId,
            ownerId = creatorId,
        )
        val exactPriorityItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalFolderB,
            name = "Later Exact Type",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "",
            assetId = exactPriorityAssetId,
            ownerId = creatorId,
        )
        val fallbackOnlyFirst = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalFolderA,
            name = "First Fallback",
            assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
            invType = 7,
            description = "",
            assetId = fallbackOnlyAssetId,
            ownerId = creatorId,
        )
        val fallbackOnlySecond = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalFolderB,
            name = "Second Fallback",
            assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
            invType = 0,
            description = "",
            assetId = fallbackOnlyAssetId,
            ownerId = creatorId,
        )
        val exactFirst = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalFolderA,
            name = "First Exact",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "",
            assetId = duplicateExactAssetId,
            ownerId = creatorId,
        )
        val exactSecond = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalFolderB,
            name = "Second Exact",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "",
            assetId = duplicateExactAssetId,
            ownerId = creatorId,
        )

        val folders = linkedMapOf(
            rootFolderId to InventoryFolder(rootFolderId, null, "My Inventory", typeDefault = 8, version = 1),
            personalFolderA to InventoryFolder(personalFolderA, rootFolderId, "Folder A", typeDefault = -1, version = 1),
            personalFolderB to InventoryFolder(personalFolderB, rootFolderId, "Folder B", typeDefault = -1, version = 1),
            trashFolderId to InventoryFolder(trashFolderId, rootFolderId, "Trash", typeDefault = 14, version = 1),
            trashSubfolderId to InventoryFolder(trashSubfolderId, trashFolderId, "Old Scripts", typeDefault = -1, version = 1),
            libraryRootId to InventoryFolder(libraryRootId, null, "Library", typeDefault = -1, version = 1),
            librarySubfolderId to InventoryFolder(librarySubfolderId, libraryRootId, "Lib Scripts", typeDefault = -1, version = 1),
        )
        val items = linkedMapOf(
            Llsd.NIL_UUID to listOf(
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalFolderA,
                    name = "Nil Folder Item",
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    invType = 10,
                    description = "",
                    assetId = excludedNilFolderAssetId,
                    ownerId = creatorId,
                ),
            ),
            librarySubfolderId to listOf(
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = librarySubfolderId,
                    name = "Library Subfolder Item",
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    invType = 10,
                    description = "",
                    assetId = excludedLibraryFolderAssetId,
                    ownerId = thirdPartyId,
                ),
            ),
            trashSubfolderId to listOf(
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = trashSubfolderId,
                    name = "Trash Subfolder Item",
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    invType = 10,
                    description = "",
                    assetId = excludedTrashAssetId,
                    ownerId = creatorId,
                ),
            ),
            personalFolderA to listOf(
                InventoryItem(
                    id = Llsd.NIL_UUID,
                    parentId = personalFolderA,
                    name = "Nil Item Id",
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    invType = 10,
                    description = "",
                    assetId = excludedNilItemIdAssetId,
                    ownerId = creatorId,
                ),
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = Llsd.NIL_UUID,
                    name = "Nil Parent Id",
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    invType = 10,
                    description = "",
                    assetId = excludedNilParentAssetId,
                    ownerId = creatorId,
                ),
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = personalFolderA,
                    name = "Inventory Link",
                    assetType = 24,
                    invType = 24,
                    description = "",
                    assetId = exactPriorityAssetId,
                    ownerId = creatorId,
                ),
                InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = unlistedLibraryFolderId,
                    name = "Unlisted Library Owner Item",
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    invType = 10,
                    description = "",
                    assetId = excludedLibraryOwnerAssetId,
                    ownerId = thirdPartyId,
                ),
                exactPriorityFallbackItem,
                fallbackOnlyFirst,
                exactFirst,
            ),
            personalFolderB to listOf(
                exactPriorityItem,
                fallbackOnlySecond,
                exactSecond,
            ),
        )
        val inventoryState = InventoryState(
            rootId = rootFolderId,
            folders = folders,
            items = items,
            libraryRootId = libraryRootId,
            libraryOwnerId = thirdPartyId,
        )

        val archive = OxpArchive(
            name = "Equivalence Restore",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    contents = listOf(
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = exactPriorityAssetId, name = "ExactPriority", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = fallbackOnlyAssetId, name = "FallbackOnly", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = duplicateExactAssetId, name = "DuplicateExact", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = excludedNilFolderAssetId, name = "NilFolder", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = excludedLibraryFolderAssetId, name = "LibFolder", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = excludedTrashAssetId, name = "TrashSubfolder", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = excludedNilItemIdAssetId, name = "NilItemId", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = excludedNilParentAssetId, name = "NilParentId", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = excludedLibraryOwnerAssetId, name = "LibOwner", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = null, name = "NullAssetId", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = Llsd.NIL_UUID, name = "NilAssetId", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                    ),
                ),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, initialInventory = inventoryState)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false)

        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(3, completed.restoredItemsCount)
        assertEquals(8, completed.skippedItemsCount)
        assertEquals(
            listOf(exactPriorityItem.id, fallbackOnlyFirst.id, exactFirst.id),
            importSession.copiedTaskItems.map { it.second.id },
        )
    }

    @Test
    fun `import with uploadBundledAssets false rebuilds inventory index when snapshot updates mid-import`() = runTest {
        val rootFolderId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val assetA = UUID.randomUUID()
        val assetB = UUID.randomUUID()

        val itemA1 = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Script A v1",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "",
            assetId = assetA,
            ownerId = creatorId,
        )
        val itemA2 = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Script A v2",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "",
            assetId = assetA,
            ownerId = creatorId,
        )
        val itemB2 = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Script B v2",
            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
            invType = 10,
            description = "",
            assetId = assetB,
            ownerId = creatorId,
        )

        val folders = mapOf(
            rootFolderId to InventoryFolder(rootFolderId, null, "My Inventory", typeDefault = 8, version = 1),
            folderId to InventoryFolder(folderId, rootFolderId, "Scripts", typeDefault = -1, version = 1),
        )
        val initialItems = CountingInventoryMap(mapOf(folderId to listOf(itemA1)))
        val updatedItems = CountingInventoryMap(mapOf(folderId to listOf(itemA2, itemB2)))

        val initialSnapshot = InventoryState(rootId = rootFolderId, folders = folders, items = initialItems)
        val updatedSnapshot = InventoryState(rootId = rootFolderId, folders = folders, items = updatedItems)

        val archive = OxpArchive(
            name = "Mid-Import Snapshot Update",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Prim 1",
                    contents = listOf(
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = assetA, name = "Script A", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = assetB, name = "Script B", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                    ),
                ),
                OxpPrim(
                    linkNumber = 2,
                    isRoot = false,
                    name = "Prim 2",
                    contents = listOf(
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = assetA, name = "Script A", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = assetB, name = "Script B", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                    ),
                ),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, initialInventory = initialSnapshot)
        importSession.onBeforeRez = { rezIndex ->
            if (rezIndex == 1) {
                importSession.inventory.value = updatedSnapshot
            }
        }

        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false)

        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(3, completed.restoredItemsCount)
        assertEquals(1, completed.skippedItemsCount)
        assertEquals(
            listOf(
                500L to itemA1.id,
                501L to itemA2.id,
                501L to itemB2.id,
            ),
            importSession.copiedTaskItems.map { it.first to it.second.id },
        )
        assertEquals("Initial snapshot should be indexed once", 1, initialItems.entryIterationCount)
        assertEquals("Updated snapshot should be indexed once", 1, updatedItems.entryIterationCount)
    }

    @Test
    fun `import skips inventory indexing when uploadBundledAssets is true or no restorable contents exist`() = runTest {
        val rootFolderId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val countingItems = CountingInventoryMap(
            mapOf(
                folderId to listOf(
                    InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = folderId,
                        name = "Unused Script",
                        assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                        invType = 10,
                        description = "",
                        assetId = scriptAssetId,
                        ownerId = creatorId,
                    ),
                ),
            ),
        )
        val inventoryState = InventoryState(
            rootId = rootFolderId,
            folders = mapOf(
                rootFolderId to InventoryFolder(rootFolderId, null, "My Inventory", typeDefault = 8, version = 1),
                folderId to InventoryFolder(folderId, rootFolderId, "Scripts", typeDefault = -1, version = 1),
            ),
            items = countingItems,
        )

        val bundledArchive = OxpArchive(
            name = "Bundled Upload",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    contents = listOf(
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = scriptAssetId, name = "Init.lsl", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                    ),
                ),
            ),
            assets = mapOf(
                scriptAssetId to OxpBundledAsset(
                    assetId = scriptAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    name = "Init.lsl",
                    extension = "lsl",
                    bytes = "default{}".toByteArray(),
                ),
            ),
        )
        val uploadSession = FakeOxpImportSession(selfId = creatorId, initialInventory = inventoryState)
        val uploadCoordinator = OxpImportCoordinator(uploadSession, rezObjectTimeoutMs = 500L)
        val quote = uploadCoordinator.quoteAssetUploads(bundledArchive, uploadBundledAssets = true)
        val uploadOutcome = uploadCoordinator.importArchive(
            archive = bundledArchive,
            uploadBundledAssets = true,
            prequotedUploads = quote.quotesByAssetId,
        )
        assertTrue("Expected Completed, got $uploadOutcome", uploadOutcome is OxpImportOutcome.Completed)
        assertEquals("uploadBundledAssets=true must not scan agent inventory", 0, countingItems.entryIterationCount)

        val noValidAssetArchive = OxpArchive(
            name = "No Valid Content Assets",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Empty Prim",
                    contents = listOf(
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = null, name = "NullAsset", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = Llsd.NIL_UUID, name = "NilAsset", assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, invType = 10),
                    ),
                ),
            ),
        )
        val noAssetSession = FakeOxpImportSession(selfId = creatorId, initialInventory = inventoryState)
        val noAssetOutcome = OxpImportCoordinator(noAssetSession, rezObjectTimeoutMs = 500L)
            .importArchive(noValidAssetArchive, uploadBundledAssets = false)
        assertTrue(noAssetOutcome is OxpImportOutcome.Completed)
        assertEquals("Null/nil asset content items must not build inventory index", 0, countingItems.entryIterationCount)
    }

    @Test
    fun `import with uploadBundledAssets true falls back to lazy inventory for non-bundled and unsupported contents and warns on unresolved items`() = runTest {
        val rootFolderId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val nestedObjectAssetId = UUID.randomUUID()
        val landmarkAssetId = UUID.randomUUID()
        val unsupportedSoundAssetId = UUID.randomUUID()
        val nonCopyableAssetId = UUID.randomUUID()
        val missingAssetId = UUID.randomUUID()

        val nestedObjectInvItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Prop Crate",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = nestedObjectAssetId,
            ownerId = creatorId,
        )
        val landmarkInvItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Home Landmark",
            assetType = 3,
            invType = 3,
            description = "",
            assetId = landmarkAssetId,
            ownerId = creatorId,
        )
        val soundInvItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Legacy Chime",
            assetType = OxpArchiveCodec.ASSET_TYPE_SOUND,
            invType = 1,
            description = "",
            assetId = unsupportedSoundAssetId,
            ownerId = creatorId,
        )
        val nonCopyableInvItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "NoCopy Gift",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = nonCopyableAssetId,
            ownerId = creatorId,
            ownerMask = 0,
        )
        val countingItems = CountingInventoryMap(
            mapOf(
                folderId to listOf(
                    nestedObjectInvItem,
                    landmarkInvItem,
                    soundInvItem,
                    nonCopyableInvItem,
                ),
            ),
        )
        val inventoryState = InventoryState(
            rootId = rootFolderId,
            folders = mapOf(
                rootFolderId to InventoryFolder(rootFolderId, null, "My Inventory", typeDefault = 8, version = 1),
                folderId to InventoryFolder(folderId, rootFolderId, "Objects", typeDefault = -1, version = 1),
            ),
            items = countingItems,
        )

        val archive = OxpArchive(
            name = "Mixed Bundled And Inventory Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Vendor Box",
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = scriptAssetId,
                            name = "Bundled.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = 10,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = nestedObjectAssetId,
                            name = "Prop Crate",
                            assetType = 6,
                            invType = 6,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = landmarkAssetId,
                            name = "Home Landmark",
                            assetType = 3,
                            invType = 3,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = unsupportedSoundAssetId,
                            name = "Legacy Chime",
                            assetType = OxpArchiveCodec.ASSET_TYPE_SOUND,
                            invType = 1,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = nonCopyableAssetId,
                            name = "NoCopy Gift",
                            assetType = 6,
                            invType = 6,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = missingAssetId,
                            name = "Missing Gesture",
                            assetType = 21,
                            invType = 21,
                        ),
                    ),
                ),
            ),
            assets = mapOf(
                scriptAssetId to OxpBundledAsset(
                    assetId = scriptAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    name = "Bundled.lsl",
                    extension = "lsl",
                    bytes = "default{}".toByteArray(),
                ),
                unsupportedSoundAssetId to OxpBundledAsset(
                    assetId = unsupportedSoundAssetId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_SOUND,
                    name = "Legacy Chime",
                    extension = "wav",
                    bytes = "RIFF0000WAVEfmt ".toByteArray(),
                ),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, initialInventory = inventoryState)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
        val quote = coordinator.quoteAssetUploads(archive, uploadBundledAssets = true)
        val outcome = coordinator.importArchive(
            archive = archive,
            uploadBundledAssets = true,
            prequotedUploads = quote.quotesByAssetId,
        )

        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(1, completed.uploadedAssetsCount)
        assertEquals(4, completed.restoredItemsCount)
        assertEquals(2, completed.skippedItemsCount)
        assertEquals(2, completed.skippedContentsCount)
        assertEquals("Expected single lazy inventory index build", 1, countingItems.entryIterationCount)
        assertEquals(4, importSession.copiedTaskItems.size)
        assertEquals("Bundled.lsl", importSession.copiedTaskItems[0].second.name)
        assertEquals(
            listOf(nestedObjectInvItem.id, landmarkInvItem.id, soundInvItem.id),
            importSession.copiedTaskItems.drop(1).map { it.second.id },
        )
        assertTrue(
            "Expected warning naming NoCopy Gift and Vendor Box, got ${completed.warnings}",
            completed.warnings.any { it.contains("NoCopy Gift") && it.contains("Vendor Box") },
        )
        assertTrue(
            "Expected warning naming Missing Gesture and Vendor Box, got ${completed.warnings}",
            completed.warnings.any { it.contains("Missing Gesture") && it.contains("Vendor Box") },
        )
    }

    @Test
    fun `import with uploadBundledAssets true skips inventory scan for null or nil asset IDs while recording warnings`() = runTest {
        val rootFolderId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val countingItems = CountingInventoryMap(
            mapOf(
                folderId to listOf(
                    InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = folderId,
                        name = "Unused Script",
                        assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                        invType = 10,
                        description = "",
                        assetId = scriptAssetId,
                        ownerId = creatorId,
                    ),
                ),
            ),
        )
        val inventoryState = InventoryState(
            rootId = rootFolderId,
            folders = mapOf(
                rootFolderId to InventoryFolder(rootFolderId, null, "My Inventory", typeDefault = 8, version = 1),
                folderId to InventoryFolder(folderId, rootFolderId, "Scripts", typeDefault = -1, version = 1),
            ),
            items = countingItems,
        )
        val archive = OxpArchive(
            name = "Null And Nil Content Assets",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Empty Prim",
                    contents = listOf(
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = null, name = "NullAsset", assetType = 6, invType = 6),
                        OxpInventoryItem(itemId = UUID.randomUUID(), assetId = Llsd.NIL_UUID, name = "NilAsset", assetType = 3, invType = 3),
                    ),
                ),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId, initialInventory = inventoryState)
        val outcome = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
            .importArchive(archive, uploadBundledAssets = true)

        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(0, completed.restoredItemsCount)
        assertEquals(2, completed.skippedItemsCount)
        assertEquals("Null/nil asset IDs must not scan agent inventory", 0, countingItems.entryIterationCount)
        assertEquals(2, completed.warnings.size)
        assertTrue(
            "Expected warning for NullAsset on Empty Prim, got ${completed.warnings}",
            completed.warnings.any { it.contains("NullAsset") && it.contains("Empty Prim") },
        )
        assertTrue(
            "Expected warning for NilAsset on Empty Prim, got ${completed.warnings}",
            completed.warnings.any { it.contains("NilAsset") && it.contains("Empty Prim") },
        )
    }

    @Test
    fun `import caps detailed skipped content warnings and appends one overflow summary`() = runTest {
        val overflowCount = 3
        val totalMissing = OxpImportCoordinator.MAX_SKIPPED_CONTENT_WARNINGS + overflowCount
        val archive = OxpArchive(
            name = "Many Unresolved Contents",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Crate",
                    contents = List(totalMissing) { index ->
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = UUID.randomUUID(),
                            name = "MissingItem-${index + 1}",
                            assetType = 6,
                            invType = 6,
                        )
                    },
                ),
            ),
        )

        val importSession = FakeOxpImportSession(selfId = creatorId)
        val outcome = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)
            .importArchive(archive, uploadBundledAssets = true)

        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(0, completed.restoredItemsCount)
        assertEquals(totalMissing, completed.skippedItemsCount)
        assertEquals(
            "Expected ${OxpImportCoordinator.MAX_SKIPPED_CONTENT_WARNINGS} detailed warnings plus 1 overflow summary, got ${completed.warnings}",
            OxpImportCoordinator.MAX_SKIPPED_CONTENT_WARNINGS + 1,
            completed.warnings.size,
        )
        for (i in 0 until OxpImportCoordinator.MAX_SKIPPED_CONTENT_WARNINGS) {
            val warning = completed.warnings[i]
            assertTrue(
                "Expected detailed warning #$i to name MissingItem-${i + 1} and Crate, got $warning",
                warning.contains("MissingItem-${i + 1}") && warning.contains("Crate"),
            )
        }
        assertTrue(
            "Expected final warning to summarize $overflowCount additional skipped items, got ${completed.warnings.last()}",
            completed.warnings.last().contains("$overflowCount additional content items"),
        )
    }

    @Test
    fun `import with uploadBundledAssets false indexes large inventory once across many content items`() = runTest {
        val rootFolderId = UUID.randomUUID()
        val folderCount = 50
        val itemsPerFolder = 500
        val folders = LinkedHashMap<UUID, InventoryFolder>(folderCount + 1)
        folders[rootFolderId] = InventoryFolder(rootFolderId, null, "My Inventory", typeDefault = 8, version = 1)

        val exactTargetAssets = ArrayList<UUID>(80)
        val fallbackTargetAssets = ArrayList<UUID>(80)
        val rawItems = LinkedHashMap<UUID, List<InventoryItem>>(folderCount)

        var globalIndex = 0
        for (folderIdx in 0 until folderCount) {
            val folderId = UUID(0x1000L, folderIdx.toLong() + 1L)
            folders[folderId] = InventoryFolder(folderId, rootFolderId, "Folder $folderIdx", typeDefault = -1, version = 1)
            val folderItems = ArrayList<InventoryItem>(itemsPerFolder)
            for (itemIdx in 0 until itemsPerFolder) {
                val itemId = UUID(0x2000L, globalIndex.toLong() + 1L)
                val assetId = UUID(0x3000L, globalIndex.toLong() + 1L)
                val assetType = when {
                    exactTargetAssets.size < 80 && itemIdx == itemsPerFolder - 2 && folderIdx >= 10 -> {
                        exactTargetAssets += assetId
                        OxpArchiveCodec.ASSET_TYPE_LSL_TEXT
                    }

                    fallbackTargetAssets.size < 80 && itemIdx == itemsPerFolder - 1 && folderIdx >= 10 -> {
                        fallbackTargetAssets += assetId
                        OxpArchiveCodec.ASSET_TYPE_NOTECARD
                    }

                    else -> OxpArchiveCodec.ASSET_TYPE_TEXTURE
                }
                folderItems += InventoryItem(
                    id = itemId,
                    parentId = folderId,
                    name = "Item $globalIndex",
                    assetType = assetType,
                    invType = assetType,
                    description = "",
                    assetId = assetId,
                    ownerId = creatorId,
                )
                globalIndex++
            }
            rawItems[folderId] = folderItems
        }

        // Fill remaining target lists up to 80 each from the final folders.
        val lastFolderId = UUID(0x1000L, folderCount.toLong())
        val lastFolderItems = rawItems.getValue(lastFolderId).toMutableList()
        while (exactTargetAssets.size < 80) {
            val assetId = UUID(0x4000L, exactTargetAssets.size.toLong() + 1L)
            exactTargetAssets += assetId
            lastFolderItems += InventoryItem(
                id = UUID(0x4100L, exactTargetAssets.size.toLong() + 1L),
                parentId = lastFolderId,
                name = "Exact Tail ${exactTargetAssets.size}",
                assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                invType = 10,
                description = "",
                assetId = assetId,
                ownerId = creatorId,
            )
        }
        while (fallbackTargetAssets.size < 80) {
            val assetId = UUID(0x5000L, fallbackTargetAssets.size.toLong() + 1L)
            fallbackTargetAssets += assetId
            lastFolderItems += InventoryItem(
                id = UUID(0x5100L, fallbackTargetAssets.size.toLong() + 1L),
                parentId = lastFolderId,
                name = "Fallback Tail ${fallbackTargetAssets.size}",
                assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
                invType = 7,
                description = "",
                assetId = assetId,
                ownerId = creatorId,
            )
        }
        rawItems[lastFolderId] = lastFolderItems

        val countingItems = CountingInventoryMap(rawItems)
        val inventoryState = InventoryState(
            rootId = rootFolderId,
            folders = folders,
            items = countingItems,
        )

        val allContentItems = ArrayList<OxpInventoryItem>(250)
        for ((idx, assetId) in exactTargetAssets.withIndex()) {
            allContentItems += OxpInventoryItem(
                itemId = UUID(0x6000L, idx.toLong() + 1L),
                assetId = assetId,
                name = "Exact $idx",
                assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                invType = 10,
            )
        }
        for ((idx, assetId) in fallbackTargetAssets.withIndex()) {
            allContentItems += OxpInventoryItem(
                itemId = UUID(0x7000L, idx.toLong() + 1L),
                assetId = assetId,
                name = "Fallback $idx",
                assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                invType = 10,
            )
        }
        for (idx in 0 until 90) {
            allContentItems += OxpInventoryItem(
                itemId = UUID(0x8000L, idx.toLong() + 1L),
                assetId = UUID(0x9000L, idx.toLong() + 1L),
                name = "Missing $idx",
                assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                invType = 10,
            )
        }

        val prims = allContentItems.chunked(50).mapIndexed { primIdx, chunk ->
            OxpPrim(
                linkNumber = primIdx + 1,
                isRoot = primIdx == 0,
                name = "Prim ${primIdx + 1}",
                contents = chunk,
            )
        }
        val archive = OxpArchive(name = "Large Inventory Scaling Import", linkset = prims)
        val importSession = FakeOxpImportSession(selfId = creatorId, initialInventory = inventoryState)
        val coordinator = OxpImportCoordinator(importSession, rezObjectTimeoutMs = 500L)

        val startNanos = System.nanoTime()
        val outcome = coordinator.importArchive(archive, uploadBundledAssets = false)
        val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L

        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpImportOutcome.Completed)
        val completed = outcome as OxpImportOutcome.Completed
        assertEquals(160, completed.restoredItemsCount)
        assertEquals(90, completed.skippedItemsCount)
        assertEquals(
            "Expected single-pass inventory indexing across 250 content items (elapsed=${elapsedMs}ms)",
            1,
            countingItems.entryIterationCount,
        )
        assertTrue(
            "Expected large-inventory import to finish within 2000ms, took ${elapsedMs}ms",
            elapsedMs < 2_000L,
        )
    }

    @Test
    fun `export skips RLVa-blocked notecards, scripts, and textures without raw fallback while exporting unrestricted assets`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val texId = UUID.fromString("31313131-3131-4313-8313-313131313131")
        val pbrMatId = UUID.fromString("41414141-4141-4414-8414-414141414141")
        val soundId = UUID.fromString("51515151-5151-4515-8515-515151515151")
        val animId = UUID.fromString("61616161-6161-4616-8616-616161616161")

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 300L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 30f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(300L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = emptyMap(),
                ),
                materialIds = listOf(pbrMatId),
            )
        }

        val folderId = UUID.randomUUID()
        val invItems = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "LockedTex",
                assetType = 0,
                invType = 0,
                description = "",
                assetId = texId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "OpenPbrMaterial",
                assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                invType = 57,
                description = "",
                assetId = pbrMatId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "SecretNote",
                assetType = 7,
                invType = 7,
                description = "",
                assetId = notecardAssetId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "SecretScript.lsl",
                assetType = 10,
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
                name = "Chime.ogg",
                assetType = 1,
                invType = 1,
                description = "",
                assetId = soundId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Wave.anim",
                assetType = 20,
                invType = 19,
                description = "",
                assetId = animId,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
        )
        val taskItems = listOf(
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = rootFullId,
                assetId = notecardAssetId,
                name = "SecretNote",
                description = "",
                assetType = 7,
                invType = 7,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = rootFullId,
                assetId = scriptAssetId,
                name = "SecretScript.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = rootFullId,
                assetId = soundId,
                name = "Chime.ogg",
                description = "",
                assetType = 1,
                invType = 1,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = rootFullId,
                assetId = animId,
                name = "Wave.anim",
                description = "",
                assetType = 20,
                invType = 19,
                creatorId = creatorId,
                ownerId = creatorId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
        )

        val rawFallbackCalls = Collections.synchronizedList(mutableListOf<Pair<UUID, Int>>())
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
                        name = "RlvaLinkset",
                    ),
                ),
            ),
            taskInventories = MutableStateFlow(mapOf(rootFullId to taskItems)),
            taskInventoryStates = MutableStateFlow(mapOf(rootFullId to TaskInventoryLoadState.Loaded(taskItems))),
            inventory = MutableStateFlow(InventoryState(items = mapOf(folderId to invItems))),
            textureBytes = mapOf(texId to byteArrayOf(1, 2, 3)),
            taskAssetBytes = mapOf(
                pbrMatId to """{"asset":{"version":"2.0"},"materials":[{"name":"OpenPbrMaterial"}]}""".toByteArray(),
                soundId to "OggS".toByteArray(),
                animId to "ANIM".toByteArray(),
                notecardAssetId to "TOP SECRET NOTE".toByteArray(),
                scriptAssetId to "default { state_entry() { llOwnerSay(\"SECRET\"); } }".toByteArray(),
            ),
        )
        fakeSession.onFetchRawTexture = {
            throw RlvaViewRestrictedException(SessionNoticeReason.RlvaViewTextureRestricted, "Texture blocked")
        }
        fakeSession.onFetchTaskAsset = { _, _, assetType ->
            when (assetType) {
                7 -> throw RlvaViewRestrictedException(SessionNoticeReason.RlvaViewNoteRestricted, "Note blocked")
                10 -> throw RlvaViewRestrictedException(SessionNoticeReason.RlvaViewScriptRestricted, "Script blocked")
                else -> Unit
            }
        }
        fakeSession.onFetchRawAsset = { assetId, assetType ->
            val _ = rawFallbackCalls.add(assetId to assetType)
        }

        val coordinator = OxpExportCoordinator(fakeSession, metadataTimeoutMs = 200L)
        val audit = coordinator.auditLinkset(300L, includeContents = true)
        assertEquals(0, audit.blockedAssets.size)
        assertEquals(0, audit.blockedContents.size)
        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(audit, includeContents = true, output = out)

        assertTrue("Expected Completed outcome, got $outcome", outcome is OxpExportOutcome.Completed)
        val completed = outcome as OxpExportOutcome.Completed
        assertEquals(1, completed.skippedAssetsCount)
        assertEquals(2, completed.skippedContentsCount)

        // Never fell back to fetchRawAssetBytes for RLVa-blocked notecard or script.
        assertFalse(rawFallbackCalls.any { it.second == 7 || it.second == 10 })

        val archive = OxpArchiveCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertFalse("Restricted texture must not be bundled", texId in archive.assets)
        assertFalse("Restricted notecard must not be bundled", notecardAssetId in archive.assets)
        assertFalse("Restricted script must not be bundled", scriptAssetId in archive.assets)
        assertTrue("Unrestricted PBR material must be bundled", pbrMatId in archive.assets)
        assertTrue("Unrestricted sound must be bundled", soundId in archive.assets)
        assertTrue("Unrestricted animation must be bundled", animId in archive.assets)
        assertEquals(1, archive.linkset.size)
        assertEquals(listOf("Chime.ogg", "Wave.anim"), archive.linkset.single().contents.map { it.name })
        assertEquals(FaceAppearance.BLANK_ID, archive.linkset.single().textures?.default?.textureId)
    }

    @Test
    fun `live ViewerSessionOxpExportAdapter blocks cached assets under RLVa, deduplicates notices, and resumes when RLVa disabled`() = runBlocking {
        val cacheDir = Files.createTempDirectory("oxp-live-rlva-cache").toFile()
        val cache = DiskByteCache(cacheDir, initialMaxBytes = 1024 * 1024)
        val controllerId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val rootFullId = UUID.randomUUID()
        val tex1 = UUID.fromString("71717171-7171-4717-8717-717171717171")
        val tex2 = UUID.fromString("81818181-8181-4818-8818-818181818181")
        val note1 = UUID.fromString("91919191-9191-4919-8919-919191919191")
        val note2 = UUID.fromString("92929292-9292-4929-8929-929292929292")
        val script1 = UUID.fromString("a1a1a1a1-a1a1-4a1a-8a1a-a1a1a1a1a1a1")
        val script2 = UUID.fromString("a2a2a2a2-a2a2-4a2a-8a2a-a2a2a2a2a2a2")
        val soundId = UUID.fromString("b1b1b1b1-b1b1-4b1b-8b1b-b1b1b1b1b1b1")

        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val session = createTestViewerSession(
                UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL),
                scope,
                assetDiskCache = cache,
            )
            cache.put(session.textureAssetCacheKey(tex1), byteArrayOf(11, 22, 33))
            cache.put(session.textureAssetCacheKey(tex2), byteArrayOf(44, 55, 66))
            cache.put("notecard_id_$note1", "Note 1".toByteArray())
            cache.put("notecard_id_$note2", "Note 2".toByteArray())
            cache.put(session.scriptAssetCacheKey(script1), "default { /* 1 */ }".toByteArray())
            cache.put(session.scriptAssetCacheKey(script2), "default { /* 2 */ }".toByteArray())
            cache.put("sound_id_$soundId", "OggS-live".toByteArray())
            session._state.value = ConnectionState.CONNECTED
            session.agentIdBacking = creatorId
            val notices = session.notices.recordIn(scope)

            session.scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = 400L,
                            fullId = rootFullId,
                            position = Vec3(128f, 128f, 30f),
                            scale = Vec3(1f, 1f, 1f),
                        ),
                    ),
                ),
            )
            session.scene.updateObjectLocal(400L) {
                it.copy(
                    textures = TextureEntry(
                        default = FaceAppearance(tex1, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = mapOf(1 to FaceAppearance(tex2, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)),
                    ),
                )
            }
            val folderId = UUID.randomUUID()
            session._inventory.value = InventoryState(
                items = mapOf(
                    folderId to listOf(
                        InventoryItem(UUID.randomUUID(), folderId, "Tex1", 0, 0, "", tex1, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                        InventoryItem(UUID.randomUUID(), folderId, "Tex2", 0, 0, "", tex2, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                        InventoryItem(UUID.randomUUID(), folderId, "Note1", 7, 7, "", note1, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                        InventoryItem(UUID.randomUUID(), folderId, "Note2", 7, 7, "", note2, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                        InventoryItem(UUID.randomUUID(), folderId, "Script1.lsl", 10, 10, "", script1, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                        InventoryItem(UUID.randomUUID(), folderId, "Script2.lsl", 10, 10, "", script2, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                        InventoryItem(UUID.randomUUID(), folderId, "Sound.ogg", 1, 1, "", soundId, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                    ),
                ),
            )
            val taskItems = listOf(
                TaskInventoryItem(UUID.randomUUID(), rootFullId, note1, "Note1", "", 7, 7, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                TaskInventoryItem(UUID.randomUUID(), rootFullId, note2, "Note2", "", 7, 7, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                TaskInventoryItem(UUID.randomUUID(), rootFullId, script1, "Script1.lsl", "", 10, 10, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                TaskInventoryItem(UUID.randomUUID(), rootFullId, script2, "Script2.lsl", "", 10, 10, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
                TaskInventoryItem(UUID.randomUUID(), rootFullId, soundId, "Sound.ogg", "", 1, 1, creatorId = creatorId, ownerId = creatorId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
            )
            session._objectProperties.value = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    creatorId = creatorId,
                    ownerId = creatorId,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    name = "LiveRlvaLinkset",
                ),
            )
            session._taskInventories.value = mapOf(rootFullId to taskItems)
            session._taskInventoryStates.value = mapOf(rootFullId to TaskInventoryLoadState.Loaded(taskItems))

            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(controllerId, "Collar", "@viewtexture=n,viewnote=n,viewscript=n")

            val coordinator = OxpExportCoordinator(ViewerSessionOxpExportAdapter(session), metadataTimeoutMs = 200L)
            val audit = coordinator.auditLinkset(400L, includeContents = true)
            assertEquals(0, audit.blockedAssets.size)
            assertEquals(0, audit.blockedContents.size)
            val lockedOut = ByteArrayOutputStream()
            val lockedOutcome = coordinator.exportLinkset(audit, includeContents = true, output = lockedOut)

            assertTrue("Expected Completed outcome under RLVa, got $lockedOutcome", lockedOutcome is OxpExportOutcome.Completed)
            val lockedCompleted = lockedOutcome as OxpExportOutcome.Completed
            assertEquals(2, lockedCompleted.skippedAssetsCount)
            assertEquals(4, lockedCompleted.skippedContentsCount)

            val lockedArchive = OxpArchiveCodec.read(ByteArrayInputStream(lockedOut.toByteArray()))
            assertEquals(setOf(soundId), lockedArchive.assets.keys)
            assertEquals(listOf("Sound.ogg"), lockedArchive.linkset.single().contents.map { it.name })

            yield()
            val errorReasons = notices.value.filterIsInstance<ViewerNotice.Error>().map { it.typedReason }
            assertEquals(1, errorReasons.count { it == SessionNoticeReason.RlvaViewTextureRestricted })
            assertEquals(1, errorReasons.count { it == SessionNoticeReason.RlvaViewNoteRestricted })
            assertEquals(1, errorReasons.count { it == SessionNoticeReason.RlvaViewScriptRestricted })

            // Disabling RLVa restores full export of cached textures, notecards, and scripts.
            session.setRlvaEnabled(false)
            val unlockedOut = ByteArrayOutputStream()
            val unlockedOutcome = coordinator.exportLinkset(audit, includeContents = true, output = unlockedOut)
            assertTrue("Expected Completed outcome after RLVa disabled, got $unlockedOutcome", unlockedOutcome is OxpExportOutcome.Completed)
            val unlockedCompleted = unlockedOutcome as OxpExportOutcome.Completed
            assertEquals(0, unlockedCompleted.skippedAssetsCount)
            assertEquals(0, unlockedCompleted.skippedContentsCount)
            val unlockedArchive = OxpArchiveCodec.read(ByteArrayInputStream(unlockedOut.toByteArray()))
            assertEquals(setOf(tex1, tex2, note1, note2, script1, script2, soundId), unlockedArchive.assets.keys)
        } finally {
            scope.cancel()
            val _ = cacheDir.deleteRecursively()
        }
    }

    private class CountingInventoryMap(
        private val delegate: Map<UUID, List<InventoryItem>>,
    ) : Map<UUID, List<InventoryItem>> by delegate {
        var entryIterationCount: Int = 0
            private set

        override val entries: Set<Map.Entry<UUID, List<InventoryItem>>> =
            object : AbstractSet<Map.Entry<UUID, List<InventoryItem>>>() {
                override val size: Int
                    get() = delegate.size

                override fun iterator(): Iterator<Map.Entry<UUID, List<InventoryItem>>> {
                    entryIterationCount++
                    return delegate.entries.iterator()
                }
            }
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
        private val onTextureFetched: (UUID) -> Unit = {},
        private val legacyMaterials: Map<UUID, LegacyMaterial> = emptyMap(),
    ) : OxpExportSession {
        override val state: MutableStateFlow<ConnectionState> = MutableStateFlow(ConnectionState.CONNECTED)
        override val gridName: String = "TestGrid"
        var onRequestObjectProperties: ((Long, UUID?) -> Unit)? = null
        var onRequestTaskInventory: ((Long) -> Unit)? = null
        var onFetchRawTexture: (suspend (UUID) -> Unit)? = null
        var onFetchRawAsset: (suspend (UUID, Int) -> Unit)? = null
        var onFetchTaskAsset: (suspend (UUID, UUID, Int) -> Unit)? = null

        override fun requestObjectProperties(localId: Long, fullId: UUID?, force: Boolean) {
            onRequestObjectProperties?.invoke(localId, fullId)
        }
        override fun requestTaskInventory(localId: Long) {
            onRequestTaskInventory?.invoke(localId)
        }
        override suspend fun fetchRawTextureBytes(textureId: UUID): ByteArray? {
            onFetchRawTexture?.invoke(textureId)
            onTextureFetched(textureId)
            return textureBytes[textureId]
        }
        override suspend fun fetchRawAssetBytes(assetId: UUID, assetType: Int): ByteArray? {
            onFetchRawAsset?.invoke(assetId, assetType)
            return textureBytes[assetId] ?: taskAssetBytes[assetId]
        }
        override suspend fun fetchTaskAssetBytes(
            taskId: UUID,
            itemId: UUID,
            assetType: Int,
            ownerId: UUID?,
            assetId: UUID?,
        ): ByteArray? {
            onFetchTaskAsset?.invoke(taskId, itemId, assetType)
            return assetId?.let { taskAssetBytes[it] } ?: taskAssetBytes[itemId]
        }
        override suspend fun fetchLegacyMaterials(materialIds: List<UUID>): Map<UUID, LegacyMaterial> = materialIds.mapNotNull { id -> legacyMaterials[id]?.let { id to it } }.toMap()
    }

    private data class TransformEdit(
        val localId: Long,
        val position: Vec3?,
        val rotationXyz: Vec3?,
        val scale: Vec3?,
    )

    private data class FlagUpdate(
        val localId: Long,
        val usePhysics: Boolean,
        val isTemporary: Boolean,
        val isPhantom: Boolean,
        val castShadows: Boolean,
    )

    private data class LegacyMaterialCommit(
        val localId: Long,
        val faceIndices: List<Int>,
        val material: LegacyMaterial?,
    )

    private class FakeOxpImportSession(
        override val selfId: UUID?,
        private val disconnectAfterRezzes: Int = Int.MAX_VALUE,
        private val fixedFolderId: UUID? = null,
        private val deterministicAssetIdForName: ((String) -> UUID)? = null,
        initialInventory: InventoryState = InventoryState(),
        private val uploadedAssetIdOverrides: Map<String, UUID> = emptyMap(),
        override val regionSizeX: Float = 256f,
        override val regionSizeY: Float = 256f,
        override val supportsLegacyMaterials: Boolean = true,
    ) : OxpImportSession {
        private var nextLocalId = 500L
        private var rezCount = 0
        private val uploadCounter = AtomicInteger(0)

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
        override var rlvaAllowsEdit: Boolean = true
        override val scene = SceneStore()
        override val inventory = MutableStateFlow(initialInventory)
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

        val uploadOrder: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val uploadedMaterialPayloads: MutableList<Pair<String, ByteArray>> = Collections.synchronizedList(mutableListOf())
        val appliedSculpts = mutableListOf<Pair<Long, SculptInfo?>>()
        val copiedTaskItems: MutableList<Pair<Long, InventoryItem>> = Collections.synchronizedList(mutableListOf())
        val updatedTextureEntries: MutableList<Pair<Long, TextureEntry>> = Collections.synchronizedList(mutableListOf())
        val sentAddFlags = mutableListOf<Long>()
        val inspectedLocalIds = mutableListOf<Long>()
        val deselectedLocalIds = mutableListOf<Long>()
        val mutatedLocalIds = mutableListOf<Long>()
        val sentTransforms = mutableListOf<Pair<Long, Vec3?>>()
        val eventLog = mutableListOf<String>()
        val uploadLog: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var linkedLocalIds: List<Long> = emptyList()
        val recordedTransforms = LinkedHashMap<Long, Pair<Vec3?, Vec3?>>()
        val rezFlags = mutableListOf<Long>()
        val transformEdits = mutableListOf<TransformEdit>()
        val flagUpdates = mutableListOf<FlagUpdate>()
        val clickActionUpdates = mutableListOf<Pair<Long, Int>>()
        val sculptUpdates = mutableListOf<Pair<Long, SculptInfo?>>()
        val uploadedMaterials: MutableList<Pair<String, ByteArray>> = Collections.synchronizedList(mutableListOf())
        val uploadedAssetIdByName: MutableMap<String, UUID> = Collections.synchronizedMap(LinkedHashMap())
        val queuedMaterialApplies = mutableListOf<Triple<UUID, Int, UUID>>()
        val committedLegacyMaterials = mutableListOf<LegacyMaterialCommit>()
        val committedLegacyMaterialBatches = mutableListOf<List<LegacyMaterialPutEntry>>()
        val flushedPbrBatchSizes = mutableListOf<Int>()
        val materialOrderingLog = mutableListOf<String>()
        var commitLegacyMaterialsResult = true
        var onCommitLegacyBatch: (suspend (List<LegacyMaterialPutEntry>) -> Boolean)? = null
        var onFlushMaterialUpdates: (suspend (Int) -> Boolean)? = null
        private var pendingQueuedPbrCount = 0
        val uploadCount: Int get() = uploadCounter.get()
        var autoEmitObjectUpdate: Boolean = true
        var autoApplyLinkToScene: Boolean = true
        var rezTargetOverride: Vec3? = null
        var onRezPrim: (() -> Unit)? = null
        var onInspectObject: ((Long) -> Unit)? = null
        var onCopyInventoryToTask: ((Long, InventoryItem) -> Unit)? = null
        var onLinkObjects: ((List<Long>) -> Unit)? = null
        var flushCount = 0
        var flushResult = true
        private val soundQuoteCounter = AtomicInteger(0)
        private val soundUploadCounter = AtomicInteger(0)
        val soundQuoteCount: Int get() = soundQuoteCounter.get()
        val soundUploadCount: Int get() = soundUploadCounter.get()
        var onBeforeRez: ((Int) -> Unit)? = null
        var onQuoteAsset: (suspend (String) -> Unit)? = null
        var onUploadAsset: (suspend (String) -> Unit)? = null

        private suspend fun quote(name: String, price: Int, assetType: String, assetTypeCode: Int): AssetUploadQuote {
            onQuoteAsset?.invoke(name)
            return AssetUploadQuote(
                assetType = assetType,
                inventoryType = assetType,
                assetTypeCode = assetTypeCode,
                invTypeCode = assetTypeCode,
                folderId = fixedFolderId ?: UUID.randomUUID(),
                name = name,
                description = "Imported",
                nextOwnerMask = 581632,
                uploaderUrl = "https://example.invalid/upload",
                uploadPrice = price,
            )
        }

        override suspend fun requestTextureUploadQuote(name: String, description: String) = quote(name, 10, "texture", 0)
        override suspend fun requestMaterialUploadQuote(name: String, description: String) = quote(name, 0, "material", 57)
        override suspend fun requestSoundUploadQuote(name: String, description: String): AssetUploadQuote {
            soundQuoteCounter.incrementAndGet()
            return quote(name, 10, "sound", 1)
        }
        override suspend fun requestAnimationUploadQuote(name: String, description: String) = quote(name, 10, "animation", 20)
        override suspend fun requestNotecardUploadQuote(name: String, description: String) = quote(name, 0, "notecard", 7)
        override suspend fun requestScriptUploadQuote(name: String, description: String) = quote(name, 0, "lsltext", 10)

        private suspend fun uploaded(name: String): UploadedAssetResult {
            onUploadAsset?.invoke(name)
            uploadCounter.incrementAndGet()
            val assetId = uploadedAssetIdOverrides[name]
                ?: deterministicAssetIdForName?.invoke(name)
                ?: UUID.randomUUID()
            val res = UploadedAssetResult(
                assetId = assetId,
                inventoryItemId = deterministicAssetIdForName?.invoke("item:$name") ?: UUID.randomUUID(),
                folderId = fixedFolderId ?: UUID.randomUUID(),
            )
            uploadedAssetIdByName[name] = res.assetId
            return res
        }

        override suspend fun uploadTexture(name: String, imageBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "texture:$name"
            uploadLog += "uploadTex:$name"
            return uploaded(name)
        }

        override suspend fun uploadMaterialAsset(name: String, gltfMaterialBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "material:$name"
            uploadLog += "uploadMat:$name"
            val copy = gltfMaterialBytes.copyOf()
            uploadedMaterialPayloads += name to copy
            uploadedMaterials += name to copy
            return uploaded(name)
        }

        override suspend fun uploadSoundAsset(name: String, soundBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            soundUploadCounter.incrementAndGet()
            uploadOrder += "sound:$name"
            uploadLog += "uploadSound:$name"
            return uploaded(name)
        }

        override suspend fun uploadAnimationAsset(name: String, animBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "animation:$name"
            uploadLog += "uploadAnim:$name"
            return uploaded(name)
        }

        override suspend fun uploadNotecardAsset(name: String, notecardBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "notecard:$name"
            uploadLog += "uploadNotecard:$name"
            return uploaded(name)
        }

        override suspend fun uploadScriptAsset(name: String, scriptBytes: ByteArray, description: String, quote: AssetUploadQuote?): UploadedAssetResult {
            uploadOrder += "script:$name"
            uploadLog += "uploadScript:$name"
            return uploaded(name)
        }

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? {
            onBeforeRez?.invoke(rezCount)
            sentAddFlags += addFlags
            rezFlags += addFlags
            val id = nextLocalId++
            val target = rezTargetOverride ?: agentPosition.value ?: Vec3(128f, 128f, 30f)
            if (autoEmitObjectUpdate) {
                emitSimObject(
                    localId = id,
                    position = target,
                    updateFlags = addFlags,
                    params = PrimParams(pathCurve = preset.pathCurve, profileCurve = preset.profileCurve),
                )
                scene.updateObjectLocal(id) {
                    it.copy(
                        ownerId = selfId,
                        updateFlags = it.updateFlags or addFlags,
                        params = it.params.copy(pathCurve = preset.pathCurve, profileCurve = preset.profileCurve),
                    )
                }
            }
            onRezPrim?.invoke()
            rezCount++
            if (rezCount >= disconnectAfterRezzes) {
                state.value = ConnectionState.DISCONNECTED
            }
            return target
        }

        override fun inspectObject(localId: Long) {
            inspectedLocalIds += localId
            onInspectObject?.invoke(localId)
        }

        override fun deselectObject(localId: Long) {
            deselectedLocalIds += localId
        }

        fun emitSimObject(
            localId: Long,
            fullId: UUID = UUID.randomUUID(),
            parent: Long = 0L,
            state: Int = 0,
            updateFlags: Long = SimObject.FLAGS_CREATE_SELECTED,
            position: Vec3 = Vec3(128f, 128f, 30f),
            params: PrimParams = PrimParams(),
        ) {
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = localId,
                            fullId = fullId,
                            parent = parent,
                            state = state,
                            updateFlags = updateFlags,
                            position = position,
                            params = params,
                        ),
                    ),
                ),
            )
        }

        fun emitOwnerProperty(fullId: UUID, ownerId: UUID) {
            objectProperties.value = objectProperties.value + (
                fullId to ObjectPropertiesInfo(
                    objectId = fullId,
                    ownerId = ownerId,
                )
                )
        }

        override fun updateObjectShape(localId: Long, params: PrimParams) {
            mutatedLocalIds += localId
        }

        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {
            mutatedLocalIds += localId
            recordedTransforms[localId] = position to rotationXyz
            transformEdits += TransformEdit(localId, position, rotationXyz, scale)
            sentTransforms += localId to position
        }

        override fun renameObject(localId: Long, name: String, description: String) {
            mutatedLocalIds += localId
        }

        override fun updateObjectFlags(localId: Long, usePhysics: Boolean, isTemporary: Boolean, isPhantom: Boolean, castShadows: Boolean) {
            flagUpdates += FlagUpdate(localId, usePhysics, isTemporary, isPhantom, castShadows)
            val entry = "flags:$localId:phys=$usePhysics:temp=$isTemporary:phantom=$isPhantom:shadows=$castShadows"
            eventLog += entry
            materialOrderingLog += entry
        }
        override fun updateObjectClickAction(localId: Long, clickAction: Int) {
            clickActionUpdates += localId to clickAction
        }
        override fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) {
            sculptUpdates += localId to sculpt
            appliedSculpts += localId to sculpt
        }
        override fun updateObjectLight(localId: Long, params: LightParams?) {}
        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) {}
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) {}
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) {}
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {
            updatedTextureEntries += localId to textureEntry
            materialOrderingLog += "texture:$localId"
        }
        override suspend fun commitLegacyFaceMaterials(
            localId: Long,
            faceIndices: Collection<Int>,
            material: LegacyMaterial?,
        ): Boolean {
            committedLegacyMaterials += LegacyMaterialCommit(localId, faceIndices.toList(), material)
            return commitLegacyMaterialsResult
        }
        override suspend fun commitLegacyFaceMaterialsBatch(
            entries: List<LegacyMaterialPutEntry>,
        ): Boolean {
            committedLegacyMaterialBatches += entries.toList()
            materialOrderingLog += "legacyBatch:${entries.size}"
            val grouped = LinkedHashMap<Pair<Long, LegacyMaterial?>, MutableList<Int>>()
            for (entry in entries) {
                grouped.getOrPut(entry.localId to entry.material) { ArrayList() } += entry.face
            }
            for ((key, faces) in grouped) {
                committedLegacyMaterials += LegacyMaterialCommit(key.first, faces, key.second)
            }
            return onCommitLegacyBatch?.invoke(entries) ?: commitLegacyMaterialsResult
        }
        override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean {
            queuedMaterialApplies += Triple(objectId, side, assetId)
            pendingQueuedPbrCount++
            return true
        }
        override suspend fun flushMaterialUpdates(): Boolean {
            flushCount++
            val batchSize = pendingQueuedPbrCount
            pendingQueuedPbrCount = 0
            flushedPbrBatchSizes += batchSize
            materialOrderingLog += "pbrFlush:$batchSize"
            return onFlushMaterialUpdates?.invoke(batchSize) ?: flushResult
        }
        override fun copyInventoryToTask(localId: Long, item: InventoryItem) {
            onCopyInventoryToTask?.invoke(localId, item)
            copiedTaskItems += localId to item
            eventLog += "copyContent:$localId:${item.name}"
        }
        override fun linkObjects(localIds: List<Long>) {
            linkedLocalIds = localIds
            val entry = "link:${localIds.joinToString(",")}"
            eventLog += entry
            materialOrderingLog += entry
            if (autoApplyLinkToScene && localIds.size >= 2) {
                val rootId = localIds.first()
                for (childId in localIds.drop(1)) {
                    scene.updateObjectLocal(childId) { it.copy(parentId = rootId) }
                }
            }
            onLinkObjects?.invoke(localIds)
        }
    }
}
