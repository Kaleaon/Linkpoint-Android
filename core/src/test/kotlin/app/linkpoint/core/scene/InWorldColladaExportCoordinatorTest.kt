package app.linkpoint.core.scene

import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream

class InWorldColladaExportCoordinatorTest {
    private val creatorId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherResidentId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val permittedTexId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val restrictedTexId = UUID.fromString("44444444-4444-4444-4444-444444444444")

    private class FakeColladaExportSession(
        override val selfId: UUID?,
        override val scene: SceneStore,
        override val gridPlatform: GridPlatform = GridPlatform.SECOND_LIFE,
        override val gridName: String = "Second Life",
        properties: Map<UUID, ObjectInspectInfo> = emptyMap(),
        inventoryState: InventoryState = InventoryState(),
        private val rawTextures: Map<UUID, ByteArray> = emptyMap(),
        private val onFetchTexture: (suspend (UUID) -> ByteArray?)? = null,
    ) : OxpExportSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val objectProperties = MutableStateFlow(properties)
        override val taskInventories = MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>(emptyMap())
        override val taskInventoryStates = MutableStateFlow<Map<UUID, TaskInventoryLoadState>>(emptyMap())
        override val inventory = MutableStateFlow(inventoryState)
        val fetchedTextureIds = mutableListOf<UUID>()

        override fun requestObjectProperties(localId: Long, fullId: UUID?, force: Boolean) = Unit
        override fun requestTaskInventory(localId: Long) = Unit

        override suspend fun fetchRawTextureBytes(textureId: UUID): ByteArray? {
            fetchedTextureIds += textureId
            if (onFetchTexture != null) {
                return onFetchTexture.invoke(textureId)
            }
            return rawTextures[textureId]
        }

        override suspend fun fetchRawAssetBytes(assetId: UUID, assetType: Int): ByteArray? = null
        override suspend fun fetchTaskAssetBytes(
            taskId: UUID,
            itemId: UUID,
            assetType: Int,
            ownerId: UUID?,
            assetId: UUID?,
        ): ByteArray? = null
    }

    private fun sampleJ2kTextureBytes(): ByteArray {
        val w = 4
        val h = 4
        val rgb = ByteArray(w * h * 3) { i -> ((i * 19) and 0xFF).toByte() }
        return J2kEncoder.encode(width = w, height = h, components = 3, pixels = rgb).bytes
    }

    private fun readZipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                out[entry.name] = zis.readBytes()
                zis.closeEntry()
            }
        }
        return out
    }

    @Test
    fun `single dae without textures exports valid COLLADA 1_4_1 and excludes restricted prims`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        val restrictedChildFullId = UUID.randomUUID()

        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 100L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 30f),
                        scale = Vec3(2f, 2f, 1f),
                    ),
                ),
            ),
        )
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 101L,
                        fullId = restrictedChildFullId,
                        position = Vec3(1f, 0f, 0f),
                        scale = Vec3(0.5f, 0.5f, 0.5f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(101L) { it.copy(parentId = 100L) }

        val session = FakeColladaExportSession(
            selfId = creatorId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Gazebo Base",
                    creatorId = creatorId,
                    ownerId = creatorId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
                restrictedChildFullId to ObjectInspectInfo(
                    objectId = restrictedChildFullId,
                    name = "Blocked Lantern",
                    creatorId = otherResidentId,
                    ownerId = creatorId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
        )

        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 100L, includeContents = false)
        assertEquals(1, audit.permittedPrims.size)
        assertEquals(1, audit.blockedPrims.size)

        val out = ByteArrayOutputStream()
        val outcome = InWorldColladaExportCoordinator(session).exportLinkset(
            audit = audit,
            request = InWorldColladaExportRequest(
                outputFormat = InWorldColladaOutputFormat.SINGLE_DAE,
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
                centerAtRoot = true,
                includePermittedTextures = false,
            ),
            output = out,
        )

        assertTrue("Expected Completed, got $outcome", outcome is InWorldColladaExportOutcome.Completed)
        val completed = outcome as InWorldColladaExportOutcome.Completed
        assertEquals(1, completed.summary.primCount)
        assertEquals(1, completed.excludedPrimsCount)
        assertFalse(completed.summary.isZipArchive)

        val daeBytes = out.toByteArray()
        val daeXml = daeBytes.toString(Charsets.UTF_8)
        assertTrue(daeXml.contains("Gazebo Base"))
        assertFalse(daeXml.contains("Blocked Lantern"))
        assertTrue(session.fetchedTextureIds.isEmpty())

        val validation = PrimToColladaExporter.validateCollada(daeBytes, assetName = "Gazebo_Base")
        assertTrue(validation.parsedPrimitiveCount > 0)
        assertTrue(validation.totalTriangles > 0)
    }

    @Test
    fun `single dae with permitted textures packages PNG textures into zip and skips restricted textures`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 200L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 30f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(200L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(permittedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = mapOf(1 to FaceAppearance(restrictedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)),
                ),
            )
        }

        val folderId = UUID.randomUUID()
        val session = FakeColladaExportSession(
            selfId = creatorId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Textured Crate",
                    creatorId = creatorId,
                    ownerId = creatorId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
            inventoryState = InventoryState(
                items = mapOf(
                    folderId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderId,
                            name = "Crate Wood",
                            assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            invType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            description = "",
                            assetId = permittedTexId,
                            creatorId = creatorId,
                            ownerId = creatorId,
                            ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                        ),
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderId,
                            name = "Third Party Trim",
                            assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            invType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            description = "",
                            assetId = restrictedTexId,
                            creatorId = otherResidentId,
                            ownerId = creatorId,
                            ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                        ),
                    ),
                ),
            ),
            rawTextures = mapOf(
                permittedTexId to sampleJ2kTextureBytes(),
                restrictedTexId to sampleJ2kTextureBytes(),
            ),
        )

        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 200L, includeContents = false)
        val out = ByteArrayOutputStream()
        val outcome = InWorldColladaExportCoordinator(session).exportLinkset(
            audit = audit,
            request = InWorldColladaExportRequest(
                outputFormat = InWorldColladaOutputFormat.SINGLE_DAE,
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
                centerAtRoot = true,
                includePermittedTextures = true,
            ),
            output = out,
        )

        assertTrue("Expected Completed, got $outcome", outcome is InWorldColladaExportOutcome.Completed)
        val completed = outcome as InWorldColladaExportOutcome.Completed
        assertEquals(1, completed.summary.textureCount)
        assertEquals(1, completed.excludedTexturesCount)
        assertTrue(completed.summary.isZipArchive)
        assertEquals(listOf(permittedTexId), session.fetchedTextureIds)

        val entries = readZipEntries(out.toByteArray())
        assertTrue("Expected Textured_Crate.dae in ${entries.keys}", "Textured_Crate.dae" in entries)
        val texPath = "textures/$permittedTexId.png"
        assertTrue("Expected $texPath in ${entries.keys}", texPath in entries)
        assertFalse("Restricted texture must not be bundled", "textures/$restrictedTexId.png" in entries)

        val pngBytes = entries.getValue(texPath)
        val decodedPng = MinimalRgbaPngCodec.decodePng(pngBytes, maxDimension = 16)
        assertNotNull("Bundled texture must be valid PNG", decodedPng)
        assertEquals(4, decodedPng?.width)
        assertEquals(4, decodedPng?.height)

        val daeXml = entries.getValue("Textured_Crate.dae").toString(Charsets.UTF_8)
        assertTrue(daeXml.contains(texPath))
        assertFalse(daeXml.contains(restrictedTexId.toString()))
    }

    @Test
    fun `lod zip package contains all 4 LODs plus convex hull physics dae`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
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
        val session = FakeColladaExportSession(
            selfId = creatorId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Stone Pillar",
                    creatorId = creatorId,
                    ownerId = creatorId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
        )

        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 300L, includeContents = false)
        val out = ByteArrayOutputStream()
        val outcome = InWorldColladaExportCoordinator(session).exportLinkset(
            audit = audit,
            request = InWorldColladaExportRequest(
                outputFormat = InWorldColladaOutputFormat.LOD_ZIP_PACKAGE,
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
                centerAtRoot = true,
                includePermittedTextures = false,
            ),
            output = out,
        )

        assertTrue("Expected Completed, got $outcome", outcome is InWorldColladaExportOutcome.Completed)
        val completed = outcome as InWorldColladaExportOutcome.Completed
        assertEquals(5, completed.summary.fileCount)
        assertTrue(completed.summary.isZipArchive)

        val entries = readZipEntries(out.toByteArray())
        val expectedNames = setOf(
            "high_lod.dae",
            "medium_lod.dae",
            "low_lod.dae",
            "lowest_lod.dae",
            "physics_convex.dae",
        )
        assertEquals(expectedNames, entries.keys)
        for ((name, bytes) in entries) {
            val validation = PrimToColladaExporter.validateCollada(bytes, assetName = name)
            assertTrue("Expected valid triangles in $name", validation.totalTriangles > 0)
        }
    }

    @Test
    fun `opensim PERM_EXPORT permits third-party created prim and texture`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 400L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 30f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(400L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(permittedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = emptyMap(),
                ),
            )
        }
        val session = FakeColladaExportSession(
            selfId = creatorId,
            scene = scene,
            gridPlatform = GridPlatform.OPENSIM,
            gridName = "OSGrid",
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "OpenSim Arch",
                    creatorId = otherResidentId,
                    ownerId = creatorId,
                    baseMask = ObjectPermissionsLogic.PERM_EXPORT,
                    ownerMask = ObjectPermissionsLogic.PERM_EXPORT,
                ),
            ),
            rawTextures = mapOf(permittedTexId to sampleJ2kTextureBytes()),
        )

        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 400L, includeContents = false)
        assertTrue(audit.canExportAnything)

        val out = ByteArrayOutputStream()
        val outcome = InWorldColladaExportCoordinator(session).exportLinkset(
            audit = audit,
            request = InWorldColladaExportRequest(
                outputFormat = InWorldColladaOutputFormat.SINGLE_DAE,
                includePermittedTextures = true,
            ),
            output = out,
        )
        assertTrue("Expected Completed, got $outcome", outcome is InWorldColladaExportOutcome.Completed)
        val entries = readZipEntries(out.toByteArray())
        assertTrue("textures/$permittedTexId.png" in entries)
    }

    @Test
    fun `blocked linkset with zero permitted prims returns Blocked`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 500L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 30f),
                    ),
                ),
            ),
        )
        val session = FakeColladaExportSession(
            selfId = creatorId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "No Export Prim",
                    creatorId = otherResidentId,
                    ownerId = creatorId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
        )

        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 500L, includeContents = false)
        val out = ByteArrayOutputStream()
        val outcome = InWorldColladaExportCoordinator(session).exportLinkset(
            audit = audit,
            request = InWorldColladaExportRequest(),
            output = out,
        )
        assertTrue(outcome is InWorldColladaExportOutcome.Blocked)
        assertEquals(0, out.size())
    }

    @Test
    fun `cancelling active export stops texture downloads cleanly`() = runTest {
        val scene = SceneStore()
        val rootFullId = UUID.randomUUID()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 600L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 30f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(600L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(permittedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = emptyMap(),
                ),
            )
        }
        val folderId = UUID.randomUUID()
        val fetchStarted = CompletableDeferred<Unit>()
        val blockForever = CompletableDeferred<ByteArray?>()
        val session = FakeColladaExportSession(
            selfId = creatorId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Cancellable Prim",
                    creatorId = creatorId,
                    ownerId = creatorId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
            inventoryState = InventoryState(
                items = mapOf(
                    folderId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderId,
                            name = "Slow Texture",
                            assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            invType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            description = "",
                            assetId = permittedTexId,
                            creatorId = creatorId,
                            ownerId = creatorId,
                            ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                        ),
                    ),
                ),
            ),
            onFetchTexture = {
                val _ = fetchStarted.complete(Unit)
                blockForever.await()
            },
        )

        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 600L, includeContents = false)
        val out = ByteArrayOutputStream()
        var recordedOutcome: InWorldColladaExportOutcome? = null
        val job = launch {
            recordedOutcome = InWorldColladaExportCoordinator(session).exportLinkset(
                audit = audit,
                request = InWorldColladaExportRequest(includePermittedTextures = true),
                output = out,
            )
        }
        fetchStarted.await()
        job.cancel()
        job.join()

        assertTrue(
            "Expected Cancelled outcome or cancelled job, got $recordedOutcome",
            recordedOutcome is InWorldColladaExportOutcome.Cancelled || job.isCancelled,
        )
        assertEquals(0, out.size())
    }
}
