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
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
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
        var outcome: OxpImportOutcome? = null
        val job = launch {
            outcome = coordinator.importArchive(archive, uploadBundledAssets = false)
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
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

        val copiedTaskItems = mutableListOf<Pair<Long, InventoryItem>>()
        val sentAddFlags = mutableListOf<Long>()
        val inspectedLocalIds = mutableListOf<Long>()
        val deselectedLocalIds = mutableListOf<Long>()
        val mutatedLocalIds = mutableListOf<Long>()
        val sentTransforms = mutableListOf<Pair<Long, Vec3?>>()
        val eventLog = mutableListOf<String>()
        var linkedLocalIds: List<Long> = emptyList()
        var uploadCount = 0
        var autoEmitObjectUpdate: Boolean = true
        var rezTargetOverride: Vec3? = null
        var onRezPrim: (() -> Unit)? = null
        var onInspectObject: ((Long) -> Unit)? = null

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

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? {
            sentAddFlags += addFlags
            val id = nextLocalId++
            val target = rezTargetOverride ?: agentPosition.value ?: Vec3(128f, 128f, 30f)
            if (autoEmitObjectUpdate) {
                emitSimObject(
                    localId = id,
                    position = target,
                    updateFlags = addFlags,
                    params = PrimParams(pathCurve = preset.pathCurve, profileCurve = preset.profileCurve),
                )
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
            sentTransforms += localId to position
        }

        override fun renameObject(localId: Long, name: String, description: String) {
            mutatedLocalIds += localId
        }

        override fun updateObjectFlags(localId: Long, usePhysics: Boolean, isTemporary: Boolean, isPhantom: Boolean, castShadows: Boolean) {
            eventLog += "flags:$localId:phys=$usePhysics:temp=$isTemporary:phantom=$isPhantom:shadows=$castShadows"
        }
        override fun updateObjectLight(localId: Long, params: LightParams?) {}
        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) {}
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) {}
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) {}
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {}
        override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean = true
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
