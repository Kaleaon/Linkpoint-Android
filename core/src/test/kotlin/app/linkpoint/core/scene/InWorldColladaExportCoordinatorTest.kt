package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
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
import app.linkpoint.core.util.XmlSupport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream

class InWorldColladaExportCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val creatorId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherResidentId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val permittedTexId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val restrictedTexId = UUID.fromString("44444444-4444-4444-4444-444444444444")

    @Test
    fun `single dae export writes valid COLLADA 1_4_1 XML for permitted linkset`() = runTest {
        val rootFullId = UUID.randomUUID()
        val childFullId = UUID.randomUUID()
        val scene = buildLinksetScene(rootFullId, childFullId)
        val session = FakeColladaExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            properties = mapOf(
                rootFullId to fullPermInspect(rootFullId, "Modern Gazebo Root", creatorId),
                childFullId to fullPermInspect(childFullId, "Gazebo Pillar", creatorId),
            ),
        )
        val oxpCoordinator = OxpExportCoordinator(session)
        val audit = oxpCoordinator.auditLinkset(targetLocalId = 100L, includeContents = false)
        assertTrue(audit.isFullyPermitted)

        val coordinator = InWorldColladaExportCoordinator(session)
        val out = ByteArrayOutputStream()
        val outcome = coordinator.exportLinkset(
            audit = audit,
            options = InWorldColladaExportOptions(
                outputFormat = InWorldColladaOutputFormat.SINGLE_DAE,
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
                centerLinksetAtRoot = true,
                includePermittedTextures = false,
            ),
            output = out,
        )

        assertTrue("Expected Completed, got $outcome", outcome is InWorldColladaExportOutcome.Completed)
        val completed = outcome as InWorldColladaExportOutcome.Completed
        assertEquals(2, completed.primCount)
        assertEquals(2, completed.geometryCount)
        assertTrue(completed.triangleCount > 0)
        assertEquals(0, completed.textureCount)
        assertEquals(1, completed.fileCount)
        assertFalse(completed.isZipPackage)

        val xml = out.toString(Charsets.UTF_8.name())
        assertTrue(xml.contains("COLLADA"))
        assertTrue(xml.contains("1.4.1"))
        assertTrue(xml.contains("Modern Gazebo Root"))
        assertTrue(xml.contains("Gazebo Pillar"))
    }

    @Test
    fun `mixed permission linkset excludes blocked prims and restricted textures while bundling permitted PNG textures`() = runTest {
        val rootFullId = UUID.randomUUID()
        val blockedChildFullId = UUID.randomUUID()
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 100L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(2f, 2f, 0.5f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(100L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(permittedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = mapOf(
                        1 to FaceAppearance(restrictedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    ),
                ),
            )
        }
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 101L,
                        parent = 100L,
                        fullId = blockedChildFullId,
                        position = Vec3(0f, 0f, 1.5f),
                        scale = Vec3(0.5f, 0.5f, 2f),
                    ),
                ),
            ),
        )

        val folderId = UUID.randomUUID()
        val j2kTextureBytes = createValidJ2kBytes()
        val session = FakeColladaExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            properties = mapOf(
                rootFullId to fullPermInspect(rootFullId, "Permitted Gazebo Base", creatorId),
                blockedChildFullId to fullPermInspect(blockedChildFullId, "Lantern Glass Prim", otherResidentId),
            ),
            inventoryState = InventoryState(
                items = mapOf(
                    folderId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderId,
                            name = "Permitted Wood",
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
                            name = "Restricted Trim",
                            assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            invType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            description = "",
                            assetId = restrictedTexId,
                            creatorId = otherResidentId,
                            ownerId = creatorId,
                            ownerMask = ObjectPermissionsLogic.PERM_COPY,
                        ),
                    ),
                ),
            ),
            rawTextures = mapOf(
                permittedTexId to j2kTextureBytes,
                restrictedTexId to j2kTextureBytes,
            ),
        )

        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 100L, includeContents = false)
        assertEquals(1, audit.permittedPrims.size)
        assertEquals(1, audit.blockedPrims.size)
        assertTrue(audit.permittedAssets.any { it.assetId == permittedTexId })
        assertTrue(audit.blockedAssets.any { it.assetId == restrictedTexId })

        val out = ByteArrayOutputStream()
        val outcome = InWorldColladaExportCoordinator(session).exportLinkset(
            audit = audit,
            options = InWorldColladaExportOptions(
                outputFormat = InWorldColladaOutputFormat.SINGLE_DAE,
                includePermittedTextures = true,
            ),
            output = out,
        )

        assertTrue("Expected Completed, got $outcome", outcome is InWorldColladaExportOutcome.Completed)
        val completed = outcome as InWorldColladaExportOutcome.Completed
        assertEquals(1, completed.primCount)
        assertEquals(1, completed.skippedPrimsCount)
        assertEquals(1, completed.skippedTexturesCount)
        assertEquals(1, completed.textureCount)
        assertTrue(completed.isZipPackage)
        assertFalse("Restricted texture must never be fetched", restrictedTexId in session.fetchedTextureIds)
        assertTrue("Permitted texture should be fetched", permittedTexId in session.fetchedTextureIds)

        val zipEntries = readZipEntries(out.toByteArray())
        assertEquals(2, zipEntries.size)
        val daeEntry = zipEntries.entries.firstOrNull { it.key.endsWith(".dae") }
        assertNotNull("Expected a .dae entry in zip", daeEntry)
        val daeXml = daeEntry!!.value.toString(Charsets.UTF_8)
        assertTrue(daeXml.contains("Permitted Gazebo Base"))
        assertFalse("Blocked prim must never appear in .dae", daeXml.contains("Lantern Glass Prim"))
        assertTrue(daeXml.contains("textures/$permittedTexId.png"))
        assertFalse("Restricted texture must never appear in .dae", daeXml.contains(restrictedTexId.toString()))

        val pngBytes = zipEntries["textures/$permittedTexId.png"]
        assertNotNull("Expected decoded PNG texture in zip", pngBytes)
        val decodedPng = MinimalRgbaPngCodec.decodePng(pngBytes!!, maxDimension = 256)
        assertNotNull("Bundled texture must be a valid PNG", decodedPng)
        assertFalse(zipEntries.containsKey("textures/$restrictedTexId.png"))
    }

    @Test
    fun `four lod plus physics zip package writes all five dae files`() = runTest {
        val rootFullId = UUID.randomUUID()
        val childFullId = UUID.randomUUID()
        val scene = buildLinksetScene(rootFullId, childFullId)
        val session = FakeColladaExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.OPENSIM,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "OpenSim Arch",
                    creatorId = otherResidentId,
                    ownerId = creatorId,
                    baseMask = ObjectPermissionsLogic.PERM_EXPORT or ObjectPermissionsLogic.PERM_COPY,
                    ownerMask = ObjectPermissionsLogic.PERM_EXPORT or ObjectPermissionsLogic.PERM_COPY,
                ),
                childFullId to ObjectInspectInfo(
                    objectId = childFullId,
                    name = "OpenSim Keystone",
                    creatorId = otherResidentId,
                    ownerId = creatorId,
                    baseMask = ObjectPermissionsLogic.PERM_EXPORT or ObjectPermissionsLogic.PERM_COPY,
                    ownerMask = ObjectPermissionsLogic.PERM_EXPORT or ObjectPermissionsLogic.PERM_COPY,
                ),
            ),
        )

        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 100L, includeContents = false)
        assertEquals(2, audit.permittedPrims.size)

        val out = ByteArrayOutputStream()
        val outcome = InWorldColladaExportCoordinator(session).exportLinkset(
            audit = audit,
            options = InWorldColladaExportOptions(
                outputFormat = InWorldColladaOutputFormat.LOD_ZIP_PACKAGE,
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES,
                centerLinksetAtRoot = false,
                includePermittedTextures = false,
            ),
            output = out,
        )

        assertTrue("Expected Completed, got $outcome", outcome is InWorldColladaExportOutcome.Completed)
        val completed = outcome as InWorldColladaExportOutcome.Completed
        assertEquals(5, completed.fileCount)
        assertTrue(completed.isZipPackage)

        val zipEntries = readZipEntries(out.toByteArray())
        assertEquals(
            setOf("high_lod.dae", "medium_lod.dae", "low_lod.dae", "lowest_lod.dae", "physics_convex.dae"),
            zipEntries.keys,
        )
        for ((name, bytes) in zipEntries) {
            val xml = bytes.toString(Charsets.UTF_8)
            assertTrue("$name should be valid COLLADA XML", xml.contains("<COLLADA"))
        }
    }

    @Test
    fun `zero permitted prims returns Blocked without writing bytes`() = runTest {
        val rootFullId = UUID.randomUUID()
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 100L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                    ),
                ),
            ),
        )
        val session = FakeColladaExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            properties = mapOf(
                rootFullId to fullPermInspect(rootFullId, "Locked Build", otherResidentId),
            ),
        )
        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 100L, includeContents = false)
        assertFalse(audit.canExportAnything)

        val out = ByteArrayOutputStream()
        val outcome = InWorldColladaExportCoordinator(session).exportLinkset(
            audit = audit,
            output = out,
        )

        assertTrue("Expected Blocked, got $outcome", outcome is InWorldColladaExportOutcome.Blocked)
        assertEquals(0, out.size())
    }

    @Test
    fun `cancelling active collada export stops texture download and returns Cancelled`() = runTest {
        val rootFullId = UUID.randomUUID()
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 100L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(100L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(permittedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = emptyMap(),
                ),
            )
        }
        val folderId = UUID.randomUUID()
        val fetchStarted = CompletableDeferred<Unit>()
        val blockFetch = CompletableDeferred<Unit>()
        val session = FakeColladaExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            properties = mapOf(
                rootFullId to fullPermInspect(rootFullId, "Slow Gazebo", creatorId),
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
                blockFetch.await()
                createValidJ2kBytes()
            },
        )

        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 100L, includeContents = false)
        var capturedOutcome: InWorldColladaExportOutcome? = null
        val job = launch {
            capturedOutcome = InWorldColladaExportCoordinator(session).exportLinkset(
                audit = audit,
                options = InWorldColladaExportOptions(includePermittedTextures = true),
                output = ByteArrayOutputStream(),
            )
        }
        fetchStarted.await()
        job.cancel()
        job.join()

        assertTrue(
            "Expected Cancelled outcome, got $capturedOutcome",
            capturedOutcome is InWorldColladaExportOutcome.Cancelled,
        )
    }

    private fun buildLinksetScene(rootFullId: UUID, childFullId: UUID): SceneStore {
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 100L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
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
                        localId = 101L,
                        parent = 100L,
                        fullId = childFullId,
                        position = Vec3(0.5f, 0.5f, 1.0f),
                        scale = Vec3(0.4f, 0.4f, 2f),
                    ),
                ),
            ),
        )
        return scene
    }

    private fun fullPermInspect(objectId: UUID, name: String, creator: UUID): ObjectInspectInfo = ObjectInspectInfo(
        objectId = objectId,
        name = name,
        creatorId = creator,
        ownerId = creatorId,
        baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
    )

    private fun createValidJ2kBytes(): ByteArray {
        val width = 4
        val height = 4
        val rgba = ByteArray(width * height * 4) { idx ->
            when (idx % 4) {
                0 -> 0x40.toByte()
                1 -> 0xA0.toByte()
                2 -> 0xC0.toByte()
                else -> 0xFF.toByte()
            }
        }
        return J2kEncoder.encode(width = width, height = height, components = 4, pixels = rgba).bytes
    }

    @Test
    fun `blocked rotated root preserves permitted child world transforms and linkset_root without leaking root name`() = runTest {
        val rootFullId = UUID.randomUUID()
        val childAFullId = UUID.randomUUID()
        val childBFullId = UUID.randomUUID()
        val rot90Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())

        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 100L,
                        fullId = rootFullId,
                        position = Vec3(10f, 20f, 30f),
                        rotation = rot90Z,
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
                        localId = 101L,
                        parent = 100L,
                        fullId = childAFullId,
                        position = Vec3(2f, 0f, 1f),
                        scale = Vec3(0.5f, 0.5f, 0.5f),
                    ),
                ),
            ),
        )
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 102L,
                        parent = 100L,
                        fullId = childBFullId,
                        position = Vec3(0f, 3f, 0f),
                        scale = Vec3(0.5f, 0.5f, 1f),
                    ),
                ),
            ),
        )

        val session = FakeColladaExportSession(
            selfId = creatorId,
            gridPlatform = GridPlatform.SECOND_LIFE,
            scene = scene,
            properties = mapOf(
                rootFullId to fullPermInspect(rootFullId, "Secret Blocked Root", otherResidentId),
                childAFullId to fullPermInspect(childAFullId, "Permitted Child A", creatorId),
                childBFullId to fullPermInspect(childBFullId, "Permitted Child B", creatorId),
            ),
        )
        val audit = OxpExportCoordinator(session).auditLinkset(targetLocalId = 100L, includeContents = false)
        assertEquals(2, audit.permittedPrims.size)
        assertEquals(1, audit.blockedPrims.size)

        // 1. Centered single DAE: centers at blocked root frame, groups both children under linkset_root.
        val centeredOut = ByteArrayOutputStream()
        val centeredOutcome = InWorldColladaExportCoordinator(session).exportLinkset(
            audit = audit,
            options = InWorldColladaExportOptions(
                outputFormat = InWorldColladaOutputFormat.SINGLE_DAE,
                centerLinksetAtRoot = true,
                includePermittedTextures = false,
            ),
            output = centeredOut,
        )
        assertTrue("Expected Completed, got $centeredOutcome", centeredOutcome is InWorldColladaExportOutcome.Completed)
        val centeredCompleted = centeredOutcome as InWorldColladaExportOutcome.Completed
        assertEquals(2, centeredCompleted.primCount)
        assertEquals(1, centeredCompleted.skippedPrimsCount)

        val centeredBytes = centeredOut.toByteArray()
        val centeredXml = centeredBytes.toString(Charsets.UTF_8)
        assertFalse("Blocked root name must never leak into .dae", centeredXml.contains("Secret Blocked Root"))
        assertFalse("Blocked root geometry must never appear in .dae", centeredXml.contains("prim_100"))
        val centeredScene = ColladaDomParser.parseDocument(centeredBytes)
            .getElementsByTagName("visual_scene").item(0) as Element
        val centeredTop = XmlSupport.childElementsByTag(centeredScene, "node")
        assertEquals(1, centeredTop.size)
        assertEquals("linkset_root", centeredTop[0].getAttribute("id"))
        assertEquals("LinksetRoot", centeredTop[0].getAttribute("name"))
        val centeredRootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(centeredTop[0], "matrix")!!.textContent)
        assertEquals(0f, centeredRootMat[3], 1e-4f)
        assertEquals(0f, centeredRootMat[7], 1e-4f)
        assertEquals(0f, centeredRootMat[11], 1e-4f)
        val centeredChildren = XmlSupport.childElementsByTag(centeredTop[0], "node")
        assertEquals(2, centeredChildren.size)
        val centeredChildAMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(centeredChildren[0], "matrix")!!.textContent)
        assertEquals(2f, centeredChildAMat[3], 1e-3f)
        assertEquals(0f, centeredChildAMat[7], 1e-3f)
        assertEquals(1f, centeredChildAMat[11], 1e-3f)

        // 2. Uncentered LOD ZIP: high_lod and physics_convex preserve blocked root world transform.
        val lodOut = ByteArrayOutputStream()
        val lodOutcome = InWorldColladaExportCoordinator(session).exportLinkset(
            audit = audit,
            options = InWorldColladaExportOptions(
                outputFormat = InWorldColladaOutputFormat.LOD_ZIP_PACKAGE,
                centerLinksetAtRoot = false,
                includePermittedTextures = false,
            ),
            output = lodOut,
        )
        assertTrue("Expected Completed, got $lodOutcome", lodOutcome is InWorldColladaExportOutcome.Completed)
        val zipEntries = readZipEntries(lodOut.toByteArray())
        for ((entryName, bytes) in zipEntries) {
            val xml = bytes.toString(Charsets.UTF_8)
            assertFalse("$entryName must not leak blocked root name", xml.contains("Secret Blocked Root"))
            assertFalse("$entryName must not contain blocked root geometry", xml.contains("prim_100"))
        }
        for (entryName in listOf("high_lod.dae", "physics_convex.dae")) {
            val doc = ColladaDomParser.parseDocument(zipEntries.getValue(entryName))
            val sceneEl = doc.getElementsByTagName("visual_scene").item(0) as Element
            val topNodes = XmlSupport.childElementsByTag(sceneEl, "node")
            assertEquals("$entryName top node count", 1, topNodes.size)
            assertEquals("$entryName root id", "linkset_root", topNodes[0].getAttribute("id"))
            val rootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(topNodes[0], "matrix")!!.textContent)
            assertEquals("$entryName root X", 10f, rootMat[3], 1e-3f)
            assertEquals("$entryName root Y", 20f, rootMat[7], 1e-3f)
            assertEquals("$entryName root Z", 30f, rootMat[11], 1e-3f)
            val childNodes = XmlSupport.childElementsByTag(topNodes[0], "node")
            assertEquals("$entryName child count", 2, childNodes.size)
            val childAMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(childNodes[0], "matrix")!!.textContent)
            val worldX = rootMat[0] * childAMat[3] + rootMat[1] * childAMat[7] + rootMat[2] * childAMat[11] + rootMat[3]
            val worldY = rootMat[4] * childAMat[3] + rootMat[5] * childAMat[7] + rootMat[6] * childAMat[11] + rootMat[7]
            val worldZ = rootMat[8] * childAMat[3] + rootMat[9] * childAMat[7] + rootMat[10] * childAMat[11] + rootMat[11]
            assertEquals("$entryName child A world X", 10f, worldX, 1e-3f)
            assertEquals("$entryName child A world Y", 22f, worldY, 1e-3f)
            assertEquals("$entryName child A world Z", 31f, worldZ, 1e-3f)
        }
    }

    private fun readZipEntries(zipBytes: ByteArray): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                result[entry.name] = zis.readBytes()
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return result
    }

    private class FakeColladaExportSession(
        override val selfId: UUID?,
        override val gridPlatform: GridPlatform = GridPlatform.SECOND_LIFE,
        override val gridName: String = "Second Life",
        override val scene: SceneStore,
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
        val fetchedTextureIds = LinkedHashSet<UUID>()

        override fun requestObjectProperties(localId: Long, fullId: UUID?, force: Boolean) = Unit
        override fun requestTaskInventory(localId: Long) = Unit

        override suspend fun fetchRawTextureBytes(textureId: UUID): ByteArray? {
            val _ = fetchedTextureIds.add(textureId)
            onFetchTexture?.let { return it(textureId) }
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
}
