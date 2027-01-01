package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.sim.IarArchiveAsset
import app.linkpoint.core.sim.IarArchiveFolder
import app.linkpoint.core.sim.IarArchiveItem
import app.linkpoint.core.sim.LocalGridIarCodec
import app.linkpoint.core.sim.LocalGridOarCodec
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.OarLimitExceededException
import app.linkpoint.core.sim.OarLimitType
import app.linkpoint.core.sim.OarReadLimits
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.core.sim.StudioJournalEntry
import app.linkpoint.core.sim.StudioProjectStore
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.util.UUID

class LocalGridRuntimeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()


    @After
    fun tearDown() {
        LocalGridRuntime.update(LocalGridStatus.Stopped)
    }

    @Test
    fun generateLocalSecretProducesSixteenCharacterRandomTokens() {
        val first = LocalGridService.generateLocalSecret()
        val second = LocalGridService.generateLocalSecret()
        assertEquals(16, first.length)
        assertEquals(16, second.length)
        assertTrue(first.all { it.isLetterOrDigit() })
        assertNotEquals(first, second)
    }

    @Test
    fun runtimeStoresSecretOnlyWhileHostingAndKeepsDeviceOnlyInviteCodeNull() {
        val secret = LocalGridService.generateLocalSecret()
        LocalGridRuntime.update(
            LocalGridStatus.Hosting(loginUrl = "http://127.0.0.1:19000/login", shareable = false, inviteCode = null),
            secret = secret,
        )
        val hosting = LocalGridRuntime.status.value as LocalGridStatus.Hosting
        assertNull(hosting.inviteCode)
        assertEquals(secret, LocalGridRuntime.activeSecret())

        LocalGridRuntime.update(LocalGridStatus.Stopped)
        assertNull(LocalGridRuntime.activeSecret())

        LocalGridRuntime.update(
            LocalGridStatus.Hosting(loginUrl = "http://192.168.1.10:19000/login", shareable = true, inviteCode = "12345678"),
            secret = "12345678",
        )
        assertEquals("12345678", LocalGridRuntime.activeSecret())

        LocalGridRuntime.update(LocalGridStatus.Failed("bind failed"))
        assertNull(LocalGridRuntime.activeSecret())
    }

    @Test
    fun importOarForwardsCustomLimitsWithAndWithoutActiveServer() {
        val oarOut = ByteArrayOutputStream()
        val _ = LocalGridOarCodec.exportOar(
            regionName = "Limit Test",
            prims = listOf(
                LocalScenePrim(1L, "One", 128f, 128f, 25f, 1f, 1f, 1f),
                LocalScenePrim(2L, "Two", 130f, 128f, 25f, 1f, 1f, 1f),
            ),
            output = oarOut,
        )
        val oarBytes = oarOut.toByteArray()
        val strictLimits = OarReadLimits(
            maxEntries = 10,
            maxEntryBytes = 64 * 1024L,
            maxTotalDecompressedBytes = 256 * 1024L,
            maxPrims = 1,
        )

        // Without active server
        val offlineEx = assertThrows(OarLimitExceededException::class.java) {
            val _ = LocalGridRuntime.importOar(ByteArrayInputStream(oarBytes), limits = strictLimits)
        }
        assertEquals(OarLimitType.MAX_PRIMS, offlineEx.limitType)

        // With active server
        val dir = Files.createTempDirectory("local-grid-runtime-oar").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        try {
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(server.endpoint.loginUrl, shareable = false, inviteCode = null),
                secret = "secret",
                server = server,
            )
            val onlineEx = assertThrows(OarLimitExceededException::class.java) {
                val _ = LocalGridRuntime.importOar(ByteArrayInputStream(oarBytes), limits = strictLimits)
            }
            assertEquals(OarLimitType.MAX_PRIMS, onlineEx.limitType)

            // Verify trimMemory completes safely against an active server without disconnecting hosting state.
            LocalGridRuntime.trimMemory(MemoryTrimTier.NORMAL)
            LocalGridRuntime.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertTrue(LocalGridRuntime.status.value is LocalGridStatus.Hosting)
        } finally {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun pfsImportExportAutosaveAndRecoverPreserveMetadataPbrMaterialsOverridesAndLocalTextures() {
        val dir = Files.createTempDirectory("local-grid-runtime-pfs-v2").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        try {
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(server.endpoint.loginUrl, shareable = false, inviteCode = null),
                secret = "secret",
                server = server,
            )

            val assetStore = StudioLocalAssetStore(
                projectDir = dir.resolve("local-assets"),
                pngCodec = MinimalRgbaPngCodec,
                autoLoad = false,
            )
            val rgba = ByteArray(4 * 4 * 4) { 0x6C.toByte() }
            val (localTexEntry, _) = assetStore.register(
                displayName = "Local PBR Texture",
                width = 4,
                height = 4,
                rgbaBottomUp = rgba,
                hasAlpha = false,
            )
            val expectedPng = assetStore.readPngBytes(localTexEntry.id)!!
            val matId = UUID.fromString("11111111-2222-4333-8444-555555555555")
            val objId = UUID.fromString("22222222-3333-4444-8555-666666666666")
            val inspect = ObjectInspectInfo(objectId = objId, name = "Town Clock", description = "Centerpiece")
            val script = TaskInventoryItem(
                itemId = UUID.fromString("33333333-4444-4555-8666-777777777777"),
                parentId = objId,
                assetId = UUID.fromString("44444444-5555-4666-8777-888888888888"),
                name = "ClockChime.lsl",
                description = "Chimes hourly",
                assetType = 10,
                invType = 10,
            )
            val override = MaterialOverride(
                metallicFactor = 0.7f,
                roughnessFactor = 0.25f,
                textures = listOf(localTexEntry.id),
            )
            val media = listOf(MediaEntry(homeUrl = "https://clock.local", currentUrl = "https://clock.local"))
            val prim = LocalScenePrim(
                localId = 501L,
                name = "Town Clock",
                x = 128f,
                y = 128f,
                z = 25f,
                sx = 2f,
                sy = 2f,
                sz = 4f,
                fullId = objId,
                materialIds = listOf(matId),
                mediaEntries = media,
                inspectInfo = inspect,
                taskInventory = listOf(script),
                faceMaterialOverrides = mapOf(0 to override),
            )
            val pbrMaterial = GltfMaterial(
                metallicFactor = 0.85f,
                roughnessFactor = 0.15f,
                textures = mapOf(TextureSlot.BASE_COLOR to localTexEntry.id),
            )
            val sourceArchive = ByteArrayOutputStream().also { out ->
                val _ = PrimforgeProjectCodec.write(
                    project = PrimforgeProject(
                        manifest = PfsManifest(projectName = "Town Square"),
                        regionName = LocalGridServer.REGION_NAME,
                        prims = listOf(prim),
                        pbrMaterials = mapOf(matId to pbrMaterial),
                        assets = mapOf(
                            localTexEntry.id to PfsBundledAsset(
                                id = localTexEntry.id,
                                extension = "png",
                                bytes = expectedPng,
                                kind = PfsAssetKind.TEXTURE,
                            ),
                        ),
                    ),
                    output = out,
                )
            }.toByteArray()

            // 1. Import into LocalGridRuntime and verify exportPfs retains PBR materials & assets.
            val imported = LocalGridRuntime.importPfs(ByteArrayInputStream(sourceArchive))
            assertEquals(1, imported.project.prims.size)
            assertTrue(matId in imported.project.pbrMaterials)

            val reExportedBytes = ByteArrayOutputStream()
            val exportRes = LocalGridRuntime.exportPfs(reExportedBytes, projectName = "Town Square Re-Export")
            assertEquals(1, exportRes.primCount)
            assertTrue(exportRes.assetCount >= 2)
            val reParsed = PrimforgeProjectCodec.read(ByteArrayInputStream(reExportedBytes.toByteArray()))
            assertEquals(prim, reParsed.project.prims.single())
            assertTrue(matId in reParsed.project.pbrMaterials)
            assertArrayEquals(expectedPng, reParsed.project.assets[localTexEntry.id]?.bytes)

            // 2. Autosave and recoverProject preserve full metadata, PBR materials, and assets.
            val autosaved = LocalGridRuntime.autosaveProject(
                filesDir = dir,
                projectName = "Town Square Autosave",
                textureStore = assetStore,
            )
            assertEquals(1, autosaved.primCount)
            assertTrue(autosaved.assetCount >= 2)

            val recovered = LocalGridRuntime.recoverProject(filesDir = dir)
            assertNotNull(recovered.project)
            assertEquals(prim, recovered.project!!.prims.single())
            assertTrue(matId in recovered.project!!.pbrMaterials)
            assertArrayEquals(expectedPng, recovered.project!!.assets[localTexEntry.id]?.bytes)
        } finally {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun importParsedIarThrowsWhenServerIsNotRunningWhileInspectRemainsOffline() {
        val folderId = UUID.randomUUID()
        val assetId = UUID.randomUUID()
        val iarOut = ByteArrayOutputStream()
        val _ = LocalGridIarCodec.writeIar(
            folders = listOf(
                IarArchiveFolder(id = folderId, parentId = null, name = "Offline Kit", path = "inventory/Offline Kit"),
            ),
            items = listOf(
                IarArchiveItem(
                    id = UUID.randomUUID(),
                    parentFolderId = folderId,
                    name = "Offline Coat",
                    assetType = 5,
                    assetId = assetId,
                ),
            ),
            assets = listOf(
                IarArchiveAsset(
                    assetId = assetId,
                    assetType = 5,
                    path = "assets/${assetId}_clothing.txt",
                    data = "coat-bytes".toByteArray(),
                ),
            ),
            output = iarOut,
        )

        // Offline inspection continues to succeed while the local grid server is stopped.
        val parsed = LocalGridRuntime.inspectIar(ByteArrayInputStream(iarOut.toByteArray()))
        assertEquals(1, parsed.folders.size)
        assertEquals(1, parsed.items.size)

        for (status in listOf(
            LocalGridStatus.Stopped,
            LocalGridStatus.Starting,
            LocalGridStatus.Failed("bind failed"),
        )) {
            LocalGridRuntime.update(status)
            val ex = assertThrows(LocalGridServerNotRunningException::class.java) {
                val _ = LocalGridRuntime.importParsedIar(parsed, selectedFolderIds = setOf(folderId))
            }
            assertTrue(!ex.message.isNullOrBlank())
        }
    }

    @Test
    fun importParsedIarPersistsSelectedFoldersItemsAndAssetsIntoActiveServer() {
        val keepFolderId = UUID.randomUUID()
        val skipFolderId = UUID.randomUUID()
        val keepAssetId = UUID.randomUUID()
        val skipAssetId = UUID.randomUUID()
        val iarOut = ByteArrayOutputStream()
        val _ = LocalGridIarCodec.writeIar(
            folders = listOf(
                IarArchiveFolder(id = keepFolderId, parentId = null, name = "Keep Kit", path = "inventory/Keep Kit"),
                IarArchiveFolder(id = skipFolderId, parentId = null, name = "Skip Kit", path = "inventory/Skip Kit"),
            ),
            items = listOf(
                IarArchiveItem(
                    id = UUID.randomUUID(),
                    parentFolderId = keepFolderId,
                    name = "Kept Jacket",
                    assetType = 5,
                    assetId = keepAssetId,
                ),
                IarArchiveItem(
                    id = UUID.randomUUID(),
                    parentFolderId = skipFolderId,
                    name = "Skipped Boots",
                    assetType = 6,
                    assetId = skipAssetId,
                ),
            ),
            assets = listOf(
                IarArchiveAsset(
                    assetId = keepAssetId,
                    assetType = 5,
                    path = "assets/${keepAssetId}_clothing.txt",
                    data = "jacket-bytes".toByteArray(),
                ),
                IarArchiveAsset(
                    assetId = skipAssetId,
                    assetType = 6,
                    path = "assets/${skipAssetId}_object.xml",
                    data = "boots-bytes".toByteArray(),
                ),
            ),
            output = iarOut,
        )

        val parsed = LocalGridRuntime.inspectIar(ByteArrayInputStream(iarOut.toByteArray()))
        val dir = Files.createTempDirectory("local-grid-runtime-iar").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        try {
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(server.endpoint.loginUrl, shareable = false, inviteCode = null),
                secret = "secret",
                server = server,
            )

            val summary = LocalGridRuntime.importParsedIar(parsed, selectedFolderIds = setOf(keepFolderId))
            assertEquals(1, summary.importedFolderCount)
            assertEquals(1, summary.importedItemCount)
            assertEquals(1, summary.importedAssetCount)

            val libFolders = server.libraryFoldersSnapshot()
            val libItems = server.libraryItemsSnapshot()
            assertTrue(libFolders.any { it.id == keepFolderId })
            assertTrue(libFolders.none { it.id == skipFolderId })
            assertTrue(libItems.any { it.name == "Kept Jacket" })
            assertTrue(libItems.none { it.name == "Skipped Boots" })
            assertNotNull(server.importedAssetBytes(keepAssetId))
            assertNull(server.importedAssetBytes(skipAssetId))
        } finally {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun pfsExportPrunesUnreferencedRetainedAssetsAndOrphanedPbrMaterials() {
        val dir = Files.createTempDirectory("local-grid-runtime-pfs-prune").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        try {
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(server.endpoint.loginUrl, shareable = false, inviteCode = null),
                secret = "secret",
                server = server,
            )

            val liveMatId = UUID.fromString("11111111-aaaa-4333-8444-000000000001")
            val liveTexId = UUID.fromString("11111111-aaaa-4333-8444-000000000002")
            val orphanMatId = UUID.fromString("11111111-aaaa-4333-8444-000000000003")
            val orphanPbrTexId = UUID.fromString("11111111-aaaa-4333-8444-000000000004")
            val orphanMeshId = UUID.fromString("11111111-aaaa-4333-8444-000000000005")

            val liveTexBytes = byteArrayOf(0x10, 0x20, 0x30)
            val prim = LocalScenePrim(
                localId = 701L,
                name = "Live Tower",
                x = 128f,
                y = 128f,
                z = 25f,
                sx = 2f,
                sy = 2f,
                sz = 4f,
                materialIds = listOf(liveMatId),
            )
            val sourceArchive = ByteArrayOutputStream().also { out ->
                val _ = PrimforgeProjectCodec.write(
                    project = PrimforgeProject(
                        manifest = PfsManifest(projectName = "Prune Region"),
                        regionName = LocalGridServer.REGION_NAME,
                        prims = listOf(prim),
                        pbrMaterials = mapOf(
                            liveMatId to GltfMaterial(textures = mapOf(TextureSlot.BASE_COLOR to liveTexId)),
                            orphanMatId to GltfMaterial(textures = mapOf(TextureSlot.BASE_COLOR to orphanPbrTexId)),
                        ),
                        assets = mapOf(
                            liveTexId to PfsBundledAsset(
                                id = liveTexId,
                                extension = "j2k",
                                bytes = liveTexBytes,
                                kind = PfsAssetKind.TEXTURE,
                            ),
                            orphanPbrTexId to PfsBundledAsset(
                                id = orphanPbrTexId,
                                extension = "j2k",
                                bytes = byteArrayOf(0x40, 0x50),
                                kind = PfsAssetKind.TEXTURE,
                            ),
                            orphanMeshId to PfsBundledAsset(
                                id = orphanMeshId,
                                extension = "llmesh",
                                bytes = byteArrayOf(0x60, 0x70),
                                kind = PfsAssetKind.MESH,
                            ),
                        ),
                    ),
                    output = out,
                )
            }.toByteArray()

            val _ = LocalGridRuntime.importPfs(ByteArrayInputStream(sourceArchive))
            val exportedOut = ByteArrayOutputStream()
            val _ = LocalGridRuntime.exportPfs(exportedOut, projectName = "Prune Region Export")
            val reParsed = PrimforgeProjectCodec.read(ByteArrayInputStream(exportedOut.toByteArray())).project

            assertEquals(setOf(liveMatId), reParsed.pbrMaterials.keys)
            assertArrayEquals(liveTexBytes, reParsed.assets[liveTexId]?.bytes)
            assertTrue(orphanMatId !in reParsed.assets)
            assertTrue(orphanPbrTexId !in reParsed.assets)
            assertTrue(orphanMeshId !in reParsed.assets)
        } finally {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun exportOarRetainsPbrExtensionTexturesFromReferencedTextureIds() {
        val matId = UUID.fromString("22222222-aaaa-4333-8444-000000000001")
        val baseTexId = UUID.fromString("22222222-aaaa-4333-8444-000000000002")
        val specTexId = UUID.fromString("22222222-aaaa-4333-8444-000000000003")
        val specColorTexId = UUID.fromString("22222222-aaaa-4333-8444-000000000004")
        val transTexId = UUID.fromString("22222222-aaaa-4333-8444-000000000005")
        val thickTexId = UUID.fromString("22222222-aaaa-4333-8444-000000000006")

        val prim = LocalScenePrim(
            localId = 801L,
            name = "Glass Prism",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 2f,
            materialIds = listOf(matId),
        )
        val pbrMaterial = GltfMaterial(
            textures = mapOf(TextureSlot.BASE_COLOR to baseTexId),
            specularFactor = 0.8f,
            specularTextureId = specTexId,
            specularColorTextureId = specColorTexId,
            transmissionFactor = 0.7f,
            transmissionTextureId = transTexId,
            thicknessFactor = 0.35f,
            thicknessTextureId = thickTexId,
        )
        val assets = mapOf(
            baseTexId to PfsBundledAsset(baseTexId, "j2k", byteArrayOf(1, 1), PfsAssetKind.TEXTURE),
            specTexId to PfsBundledAsset(specTexId, "j2k", byteArrayOf(2, 2), PfsAssetKind.TEXTURE),
            specColorTexId to PfsBundledAsset(specColorTexId, "j2k", byteArrayOf(3, 3), PfsAssetKind.TEXTURE),
            transTexId to PfsBundledAsset(transTexId, "j2k", byteArrayOf(4, 4), PfsAssetKind.TEXTURE),
            thickTexId to PfsBundledAsset(thickTexId, "j2k", byteArrayOf(5, 5), PfsAssetKind.TEXTURE),
        )
        val pfsBytes = ByteArrayOutputStream().also { out ->
            val _ = PrimforgeProjectCodec.write(
                project = PrimforgeProject(
                    manifest = PfsManifest(projectName = "PBR Extension OAR"),
                    regionName = LocalGridServer.REGION_NAME,
                    prims = listOf(prim),
                    pbrMaterials = mapOf(matId to pbrMaterial),
                    assets = assets,
                ),
                output = out,
            )
        }.toByteArray()

        val dir = Files.createTempDirectory("local-grid-runtime-oar-pbr-ext").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        try {
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(server.endpoint.loginUrl, shareable = false, inviteCode = null),
                secret = "secret",
                server = server,
            )
            val _ = LocalGridRuntime.importPfs(ByteArrayInputStream(pfsBytes))
            val oarOut = ByteArrayOutputStream()
            val _ = LocalGridRuntime.exportOar(output = oarOut)
            val parsedOar = LocalGridOarCodec.importOar(ByteArrayInputStream(oarOut.toByteArray()))
            assertTrue(matId in parsedOar.assets)
            assertArrayEquals(byteArrayOf(1, 1), parsedOar.assets[baseTexId]?.data)
            assertArrayEquals(byteArrayOf(2, 2), parsedOar.assets[specTexId]?.data)
            assertArrayEquals(byteArrayOf(3, 3), parsedOar.assets[specColorTexId]?.data)
            assertArrayEquals(byteArrayOf(4, 4), parsedOar.assets[transTexId]?.data)
            assertArrayEquals(byteArrayOf(5, 5), parsedOar.assets[thickTexId]?.data)
        } finally {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun importPfsAcceptsLegacyJsonWithAndWithoutActiveServer() {
        val sculptAssetId = UUID.fromString("33333333-aaaa-4333-8444-000000000001")
        val matId = UUID.fromString("33333333-aaaa-4333-8444-000000000002")
        val legacyJson = """
            {
              "version": 1,
              "name": "Legacy Grid Plan",
              "prims": [
                {
                  "name": "Legacy Arch",
                  "sculpt": {"assetId": "$sculptAssetId", "type": 5},
                  "physicsData": {
                    "physicsShapeType": 2,
                    "density": 850.0,
                    "friction": 0.4,
                    "restitution": 0.25,
                    "gravityMultiplier": 0.9
                  },
                  "materialIds": ["$matId"]
                }
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        // Without active server
        val offlineResult = LocalGridRuntime.importPfs(ByteArrayInputStream(legacyJson))
        assertEquals("Legacy Grid Plan", offlineResult.project.manifest.projectName)
        val offlinePrim = offlineResult.project.prims.single()
        assertEquals("Legacy Arch", offlinePrim.name)
        assertEquals(sculptAssetId, offlinePrim.sculpt?.assetId)
        assertEquals(5, offlinePrim.sculpt?.type)
        assertEquals(2, offlinePrim.physicsData?.physicsShapeType)
        assertEquals(listOf(matId), offlinePrim.materialIds)
        assertEquals(setOf(sculptAssetId, matId), offlineResult.missingAssetIds)

        // With active server
        val dir = Files.createTempDirectory("local-grid-runtime-legacy-pfs").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        try {
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(server.endpoint.loginUrl, shareable = false, inviteCode = null),
                secret = "secret",
                server = server,
            )
            val onlineResult = LocalGridRuntime.importPfs(ByteArrayInputStream(legacyJson))
            assertEquals(1, onlineResult.project.prims.size)
            assertEquals(setOf(sculptAssetId, matId), onlineResult.missingAssetIds)
            assertEquals("Legacy Arch", server.sceneObjectsSnapshot().single().name)
        } finally {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun recoverProjectSavesAtomicSnapshotAndClearsJournalSoRecoveryDataBecomesFalse() {
        val dir = Files.createTempDirectory("local-grid-runtime-recover-clean").toFile()
        try {
            val store = LocalGridRuntime.studioProjectStore(dir)
            val basePrim = LocalScenePrim(101L, "Base Crate", 128f, 128f, 25f, 1f, 1f, 1f)
            val initialProject = PrimforgeProject(
                manifest = PfsManifest(projectName = "Recovery Test"),
                regionName = LocalGridServer.REGION_NAME,
                prims = listOf(basePrim),
            )
            // Save twice so a backup file exists, then delete primary project.pfs and append a journal entry.
            val _ = store.saveAtomic(initialProject, clearJournal = true)
            val _ = store.saveAtomic(initialProject, clearJournal = true)
            assertTrue(store.projectFile.delete())
            store.appendJournalEntry(
                StudioJournalEntry(
                    sequence = 1L,
                    localId = basePrim.localId,
                    editKind = "rename",
                    beforeJson = "",
                    afterJson = "",
                ),
            )

            val beforeStatus = LocalGridRuntime.inspectProjectRecovery(dir)
            assertTrue(beforeStatus.hasRecoveryData)
            assertFalse(beforeStatus.hasProjectFile)
            assertTrue(beforeStatus.hasBackupFile)
            assertEquals(1, beforeStatus.journalEntryCount)

            val recovered = LocalGridRuntime.recoverProject(dir)
            assertNotNull(recovered.project)
            assertTrue(recovered.recoveredFromBackup)
            assertEquals(listOf(basePrim), recovered.project?.prims)

            val afterStatus = LocalGridRuntime.inspectProjectRecovery(dir)
            assertFalse(
                "Expected hasRecoveryData to be false after recoverProject commits snapshot and clears journal",
                afterStatus.hasRecoveryData,
            )
            assertTrue(afterStatus.hasProjectFile)
            assertEquals(0, afterStatus.journalEntryCount)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun recoverProjectClearsJournalWhenRecoveredProjectIsNull() {
        val dir = Files.createTempDirectory("local-grid-runtime-recover-null").toFile()
        try {
            val store = LocalGridRuntime.studioProjectStore(dir)
            store.appendJournalEntry(
                StudioJournalEntry(
                    sequence = 1L,
                    localId = 42L,
                    editKind = "noop",
                    beforeJson = "",
                    afterJson = "",
                ),
            )

            val beforeStatus = LocalGridRuntime.inspectProjectRecovery(dir)
            assertTrue(beforeStatus.hasRecoveryData)
            assertEquals(1, beforeStatus.journalEntryCount)

            val recovered = LocalGridRuntime.recoverProject(dir)
            assertNull(recovered.project)

            val afterStatus = LocalGridRuntime.inspectProjectRecovery(dir)
            assertFalse(
                "Expected hasRecoveryData to be false after clearing journal for null recovered project",
                afterStatus.hasRecoveryData,
            )
            assertEquals(0, afterStatus.journalEntryCount)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun oarImportSurvivesAutosaveExportPfsAndRecoveryWithHttpAssetServing() {
        val dir = Files.createTempDirectory("local-grid-runtime-oar-pfs-roundtrip").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        var recoveredServer: LocalGridServer? = null
        try {
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(server.endpoint.loginUrl, shareable = false, inviteCode = null),
                secret = "secret",
                server = server,
            )

            val meshId = UUID.fromString("44444444-aaaa-4333-8444-000000000001")
            val texId = UUID.fromString("44444444-aaaa-4333-8444-000000000002")
            val sculptId = UUID.fromString("44444444-aaaa-4333-8444-000000000003")
            val matId = UUID.fromString("44444444-aaaa-4333-8444-000000000004")
            val pbrTexId = UUID.fromString("44444444-aaaa-4333-8444-000000000005")

            val meshBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05)
            val texBytes = byteArrayOf(0x11, 0x12, 0x13, 0x14)
            val sculptBytes = byteArrayOf(0x21, 0x22, 0x23, 0x24)
            val pbrTexBytes = byteArrayOf(0x31, 0x32, 0x33, 0x34)
            val pbrMaterial = GltfMaterial(
                metallicFactor = 0.75f,
                roughnessFactor = 0.2f,
                textures = mapOf(TextureSlot.BASE_COLOR to pbrTexId),
            )

            val meshPrim = LocalScenePrim(
                localId = 901L,
                name = "OAR Mesh",
                x = 128f,
                y = 128f,
                z = 25f,
                sx = 2f,
                sy = 2f,
                sz = 2f,
                textures = app.linkpoint.core.scene.TextureEntry(
                    default = app.linkpoint.core.scene.FaceAppearance(
                        textureId = texId,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                    faces = emptyMap(),
                ),
                sculpt = app.linkpoint.core.scene.SculptInfo(meshId, 5),
                materialIds = listOf(matId),
            )
            val sculptPrim = LocalScenePrim(
                localId = 902L,
                name = "OAR Sculpt",
                x = 132f,
                y = 128f,
                z = 25f,
                sx = 1f,
                sy = 1f,
                sz = 1f,
                sculpt = app.linkpoint.core.scene.SculptInfo(sculptId, 1),
            )

            val oarOut = ByteArrayOutputStream()
            val _ = LocalGridOarCodec.exportOar(
                regionName = "OAR Studio",
                prims = listOf(meshPrim, sculptPrim),
                output = oarOut,
                assets = mapOf(
                    meshId to app.linkpoint.core.sim.OarArchiveAsset(meshId, LocalGridOarCodec.ASSET_TYPE_MESH, "mesh.llmesh", "assets/${meshId}_mesh.llmesh", meshBytes),
                    texId to app.linkpoint.core.sim.OarArchiveAsset(texId, LocalGridOarCodec.ASSET_TYPE_TEXTURE, "texture.jp2", "assets/${texId}_texture.jp2", texBytes),
                    sculptId to app.linkpoint.core.sim.OarArchiveAsset(sculptId, LocalGridOarCodec.ASSET_TYPE_TEXTURE, "texture.jp2", "assets/${sculptId}_texture.jp2", sculptBytes),
                    matId to app.linkpoint.core.sim.OarArchiveAsset(matId, LocalGridOarCodec.ASSET_TYPE_MATERIAL, "prmat.dat", "assets/${matId}_prmat.dat", pbrMaterial.encodeAsset()),
                    pbrTexId to app.linkpoint.core.sim.OarArchiveAsset(pbrTexId, LocalGridOarCodec.ASSET_TYPE_TEXTURE, "texture.jp2", "assets/${pbrTexId}_texture.jp2", pbrTexBytes),
                ),
            )

            val importedOar = LocalGridRuntime.importOar(ByteArrayInputStream(oarOut.toByteArray()))
            assertEquals(5, importedOar.loadedAssetCount)
            assertEquals("Runtime must not duplicate OAR assets while hosting", 0, LocalGridRuntime.retainedAssetCount)
            assertEquals("Runtime must not duplicate PBR materials while hosting", 0, LocalGridRuntime.retainedPbrMaterialCount)

            // Export to PFS and verify all OAR assets survived.
            val exportedPfs = ByteArrayOutputStream()
            val _ = LocalGridRuntime.exportPfs(exportedPfs, projectName = "OAR Exported")
            val reParsed = PrimforgeProjectCodec.read(ByteArrayInputStream(exportedPfs.toByteArray())).project
            assertArrayEquals(meshBytes, reParsed.assets[meshId]?.bytes)
            assertArrayEquals(texBytes, reParsed.assets[texId]?.bytes)
            assertArrayEquals(sculptBytes, reParsed.assets[sculptId]?.bytes)
            assertArrayEquals(pbrTexBytes, reParsed.assets[pbrTexId]?.bytes)
            assertEquals(pbrTexId, reParsed.pbrMaterials[matId]?.textures?.get(TextureSlot.BASE_COLOR))

            // Autosave, restart into a fresh server, and recover.
            val _ = LocalGridRuntime.autosaveProject(filesDir = dir, projectName = "OAR Autosaved")
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            server.close()

            val fresh = LocalGridServer(
                storageFile = dir.resolve("residents.properties"),
                advertisedHost = "127.0.0.1",
                httpPort = 0,
                udpPort = 0,
            ).start()
            recoveredServer = fresh
            val recovered = LocalGridRuntime.recoverProject(filesDir = dir, targetServer = fresh)
            assertNotNull(recovered.project)
            assertEquals(0, LocalGridRuntime.retainedAssetCount)
            assertEquals(0, LocalGridRuntime.retainedPbrMaterialCount)

            val http = app.linkpoint.core.net.UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val grid = app.linkpoint.core.login.Grid("local", "Local Region", fresh.endpoint.loginUrl)
            val login = kotlinx.coroutines.runBlocking {
                app.linkpoint.core.login.LoginClient.login(
                    http,
                    app.linkpoint.core.login.LoginRequest(grid, "Ada Resident", "local", deviceId = "oar-recover-http"),
                )
            }
            val seedResp = kotlinx.coroutines.runBlocking {
                http.post(login.seedCapability, "<llsd><array/></llsd>".toByteArray(), "application/llsd+xml")
            }
            assertEquals(200, seedResp.status)
            val caps = app.linkpoint.core.llsd.Llsd.parseXml(seedResp.body) as Map<*, *>
            val viewerAssetUrl = caps["ViewerAsset"] as String

            kotlinx.coroutines.runBlocking {
                val meshResp = http.get("$viewerAssetUrl?mesh_id=$meshId")
                assertEquals(200, meshResp.status)
                assertArrayEquals(meshBytes, meshResp.body)

                val texResp = http.get("$viewerAssetUrl?texture_id=$texId")
                assertEquals(200, texResp.status)
                assertArrayEquals(texBytes, texResp.body)

                val sculptResp = http.get("$viewerAssetUrl?texture_id=$sculptId")
                assertEquals(200, sculptResp.status)
                assertArrayEquals(sculptBytes, sculptResp.body)

                val pbrTexResp = http.get("$viewerAssetUrl?texture_id=$pbrTexId")
                assertEquals(200, pbrTexResp.status)
                assertArrayEquals(pbrTexBytes, pbrTexResp.body)

                val matResp = http.get("$viewerAssetUrl?material_id=$matId")
                assertEquals(200, matResp.status)
                val parsedMat = GltfMaterial.parseAsset(matResp.body)
                assertEquals(0.75f, parsedMat.metallicFactor, 1e-4f)
                assertEquals(pbrTexId, parsedMat.textures[TextureSlot.BASE_COLOR])
            }
        } finally {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            val _ = runCatching { server.close() }
            val _ = runCatching { recoveredServer?.close() }
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun importPfsDoesNotDuplicatePayloadsInRuntimeWhileHostingAndServesHttp200() {
        val dir = Files.createTempDirectory("local-grid-runtime-pfs-no-dup").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        try {
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(server.endpoint.loginUrl, shareable = false, inviteCode = null),
                secret = "secret",
                server = server,
            )

            val meshId = UUID.fromString("55555555-aaaa-4333-8444-000000000001")
            val texId = UUID.fromString("55555555-aaaa-4333-8444-000000000002")
            val matId = UUID.fromString("55555555-aaaa-4333-8444-000000000003")
            val meshBytes = byteArrayOf(0x41, 0x42, 0x43, 0x44)
            val texBytes = byteArrayOf(0x51, 0x52, 0x53, 0x54)
            val mat = GltfMaterial(
                metallicFactor = 0.4f,
                roughnessFactor = 0.6f,
                textures = mapOf(TextureSlot.BASE_COLOR to texId),
            )
            val prim = LocalScenePrim(
                localId = 950L,
                name = "Studio Prop",
                x = 128f,
                y = 128f,
                z = 25f,
                sx = 1f,
                sy = 1f,
                sz = 1f,
                sculpt = app.linkpoint.core.scene.SculptInfo(meshId, 5),
                materialIds = listOf(matId),
            )

            val pfsBytes = ByteArrayOutputStream().also { out ->
                val _ = PrimforgeProjectCodec.write(
                    project = PrimforgeProject(
                        manifest = PfsManifest(projectName = "No Dup"),
                        regionName = LocalGridServer.REGION_NAME,
                        prims = listOf(prim),
                        pbrMaterials = mapOf(matId to mat),
                        assets = mapOf(
                            meshId to PfsBundledAsset(meshId, "llmesh", meshBytes, PfsAssetKind.MESH),
                            texId to PfsBundledAsset(texId, "j2k", texBytes, PfsAssetKind.TEXTURE),
                        ),
                    ),
                    output = out,
                )
            }.toByteArray()

            val _ = LocalGridRuntime.importPfs(ByteArrayInputStream(pfsBytes))
            assertEquals(0, LocalGridRuntime.retainedAssetCount)
            assertEquals(0, LocalGridRuntime.retainedPbrMaterialCount)
            assertArrayEquals(meshBytes, server.importedAssetBytes(meshId))
            assertArrayEquals(texBytes, server.importedAssetBytes(texId))
            assertNotNull(server.importedAssetBytes(matId))

            val http = app.linkpoint.core.net.UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val grid = app.linkpoint.core.login.Grid("local", "Local Region", server.endpoint.loginUrl)
            kotlinx.coroutines.runBlocking {
                val login = app.linkpoint.core.login.LoginClient.login(
                    http,
                    app.linkpoint.core.login.LoginRequest(grid, "Ada Resident", "local", deviceId = "pfs-no-dup"),
                )
                val seedResp = http.post(login.seedCapability, "<llsd><array/></llsd>".toByteArray(), "application/llsd+xml")
                assertEquals(200, seedResp.status)
                val caps = app.linkpoint.core.llsd.Llsd.parseXml(seedResp.body) as Map<*, *>
                val viewerAssetUrl = caps["ViewerAsset"] as String

                val meshResp = http.get("$viewerAssetUrl?mesh_id=$meshId")
                assertEquals(200, meshResp.status)
                assertArrayEquals(meshBytes, meshResp.body)

                val texResp = http.get("$viewerAssetUrl?texture_id=$texId")
                assertEquals(200, texResp.status)
                assertArrayEquals(texBytes, texResp.body)

                val matResp = http.get("$viewerAssetUrl?material_id=$matId")
                assertEquals(200, matResp.status)
                assertEquals(texId, GltfMaterial.parseAsset(matResp.body).textures[TextureSlot.BASE_COLOR])
            }
        } finally {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun offlineImportExportAndAutosaveContinueToWorkWithoutActiveServer() {
        val dir = Files.createTempDirectory("local-grid-runtime-offline-fallback").toFile()
        try {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            val texId = UUID.fromString("66666666-aaaa-4333-8444-000000000001")
            val matId = UUID.fromString("66666666-aaaa-4333-8444-000000000002")
            val texBytes = byteArrayOf(0x71, 0x72, 0x73)
            val mat = GltfMaterial(
                metallicFactor = 0.3f,
                roughnessFactor = 0.7f,
                textures = mapOf(TextureSlot.BASE_COLOR to texId),
            )
            val prim = LocalScenePrim(
                localId = 990L,
                name = "Offline Prim",
                x = 128f,
                y = 128f,
                z = 25f,
                sx = 1f,
                sy = 1f,
                sz = 1f,
                materialIds = listOf(matId),
            )
            val pfsBytes = ByteArrayOutputStream().also { out ->
                val _ = PrimforgeProjectCodec.write(
                    project = PrimforgeProject(
                        manifest = PfsManifest(projectName = "Offline PFS"),
                        regionName = LocalGridServer.REGION_NAME,
                        prims = listOf(prim),
                        pbrMaterials = mapOf(matId to mat),
                        assets = mapOf(texId to PfsBundledAsset(texId, "j2k", texBytes, PfsAssetKind.TEXTURE)),
                    ),
                    output = out,
                )
            }.toByteArray()

            val importedPfs = LocalGridRuntime.importPfs(ByteArrayInputStream(pfsBytes))
            assertEquals(1, importedPfs.project.prims.size)
            assertTrue(LocalGridRuntime.retainedAssetCount >= 1)
            assertEquals(1, LocalGridRuntime.retainedPbrMaterialCount)

            val _ = LocalGridRuntime.autosaveProject(filesDir = dir, prims = importedPfs.project.prims)
            val recovered = LocalGridRuntime.recoverProject(filesDir = dir)
            assertArrayEquals(texBytes, recovered.project?.assets?.get(texId)?.bytes)
            assertTrue(matId in recovered.project!!.pbrMaterials)

            // Offline exportPfs and exportOar continue to succeed cleanly.
            val pfsOut = ByteArrayOutputStream()
            val pfsRes = LocalGridRuntime.exportPfs(pfsOut)
            assertEquals(0, pfsRes.primCount)
            val oarOut = ByteArrayOutputStream()
            val oarRes = LocalGridRuntime.exportOar(oarOut)
            assertEquals(0, oarRes.primCount)
        } finally {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun recoverProjectReplaysStagedMeshBakeSidecarsAndPersistsMeshBytesAndSculpt() {
        val dir = Files.createTempDirectory("local-grid-runtime-recover-mesh-bake").toFile()
        try {
            val store = LocalGridRuntime.studioProjectStore(dir)
            val basePrim = LocalScenePrim(
                localId = 202L,
                name = "Sculpted Pedestal",
                x = 128f,
                y = 128f,
                z = 25f,
                sx = 1f,
                sy = 1f,
                sz = 1f,
            )
            val initialProject = PrimforgeProject(
                manifest = PfsManifest(projectName = "Mesh Bake Recovery"),
                regionName = LocalGridServer.REGION_NAME,
                prims = listOf(basePrim),
            )
            val _ = store.saveAtomic(initialProject, clearJournal = true)

            val meshBytes = byteArrayOf(0x4C, 0x4C, 0x4D, 0x31, 0x11, 0x22, 0x33, 0x44)
            val meshAssetId = UUID.nameUUIDFromBytes(meshBytes)
            val sidecarFileName = store.stageJournalAsset(meshBytes, PfsAssetKind.MESH.defaultExtension)
            assertTrue(File(store.journalAssetsDir, sidecarFileName).isFile)

            val _ = store.appendJournalEntryAssigningSequence(
                StudioJournalEntry(
                    sequence = 0L,
                    localId = basePrim.localId,
                    editKind = StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
                    beforeJson = "",
                    afterJson = "",
                    sessionId = "s1",
                    recordKind = StudioProjectStore.JOURNAL_RECORD_KIND_MESH_BAKE,
                    assetId = meshAssetId.toString(),
                    assetKind = PfsAssetKind.MESH.name,
                    assetExtension = PfsAssetKind.MESH.defaultExtension,
                    sidecarFileName = sidecarFileName,
                    sculptType = StudioProjectStore.DEFAULT_MESH_SCULPT_TYPE,
                ),
            )

            val recovered = LocalGridRuntime.recoverProject(dir)
            val recoveredProject = recovered.project
            assertNotNull(recoveredProject)
            assertEquals(1, recovered.replayedJournalEntries.size)
            val expectedSculpt = SculptInfo(
                assetId = meshAssetId,
                type = StudioProjectStore.DEFAULT_MESH_SCULPT_TYPE,
            )
            assertEquals(expectedSculpt, recoveredProject!!.prims.single().sculpt)
            assertArrayEquals(meshBytes, recoveredProject.assets[meshAssetId]?.bytes)
            assertEquals(PfsAssetKind.MESH, recoveredProject.assets[meshAssetId]?.kind)

            // Verify the atomically saved project.pfs retained both the mesh bytes and prim sculpt reference
            // even after recoverProject cleared the journal and pruned staged sidecars.
            val persistedProject = FileInputStream(store.projectFile).use { input ->
                PrimforgeProjectCodec.read(input).project
            }
            assertEquals(expectedSculpt, persistedProject.prims.single().sculpt)
            assertArrayEquals(meshBytes, persistedProject.assets[meshAssetId]?.bytes)
            assertEquals(PfsAssetKind.MESH, persistedProject.assets[meshAssetId]?.kind)

            val afterStatus = LocalGridRuntime.inspectProjectRecovery(dir)
            assertFalse(afterStatus.hasRecoveryData)
            assertEquals(0, afterStatus.journalEntryCount)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }
}
