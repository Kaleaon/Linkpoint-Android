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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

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
        val texIds = (1..4).map { UUID.fromString("30000000-0000-4000-8000-${String.format("%012d", it)}") }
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
            soundId to OxpBundledAsset(soundId, OxpArchiveCodec.ASSET_TYPE_SOUND, "Chime", "wav", byteArrayOf(5, 6)),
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
        val texIds = (1..8).map { UUID.fromString("50000000-0000-4000-8000-${String.format("%012d", it)}") }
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
        private val fixedFolderId: UUID? = null,
        private val deterministicAssetIdForName: ((String) -> UUID)? = null,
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
        override val scene = SceneStore()

        val copiedTaskItems: MutableList<Pair<Long, InventoryItem>> = Collections.synchronizedList(mutableListOf())
        val updatedTextureEntries: MutableList<Pair<Long, TextureEntry>> = Collections.synchronizedList(mutableListOf())
        var linkedLocalIds: List<Long> = emptyList()
        val uploadCount: Int get() = uploadCounter.get()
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
        override suspend fun requestSoundUploadQuote(name: String, description: String) = quote(name, 10, "sound", 1)
        override suspend fun requestAnimationUploadQuote(name: String, description: String) = quote(name, 10, "animation", 20)
        override suspend fun requestNotecardUploadQuote(name: String, description: String) = quote(name, 0, "notecard", 7)
        override suspend fun requestScriptUploadQuote(name: String, description: String) = quote(name, 0, "lsltext", 10)

        private suspend fun uploaded(name: String): UploadedAssetResult {
            onUploadAsset?.invoke(name)
            uploadCounter.incrementAndGet()
            val assetId = deterministicAssetIdForName?.invoke(name) ?: UUID.randomUUID()
            return UploadedAssetResult(
                assetId = assetId,
                inventoryItemId = deterministicAssetIdForName?.invoke("item:$name") ?: UUID.randomUUID(),
                folderId = fixedFolderId ?: UUID.randomUUID(),
            )
        }

        override suspend fun uploadTexture(name: String, imageBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded(name)
        override suspend fun uploadMaterialAsset(name: String, gltfMaterialBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded(name)
        override suspend fun uploadSoundAsset(name: String, soundBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded(name)
        override suspend fun uploadAnimationAsset(name: String, animBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded(name)
        override suspend fun uploadNotecardAsset(name: String, notecardBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded(name)
        override suspend fun uploadScriptAsset(name: String, scriptBytes: ByteArray, description: String, quote: AssetUploadQuote?) = uploaded(name)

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
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {
            updatedTextureEntries += localId to textureEntry
        }
        override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean = true
        override fun copyInventoryToTask(localId: Long, item: InventoryItem) {
            copiedTaskItems += localId to item
        }
        override fun linkObjects(localIds: List<Long>) {
            linkedLocalIds = localIds
        }
    }
}
