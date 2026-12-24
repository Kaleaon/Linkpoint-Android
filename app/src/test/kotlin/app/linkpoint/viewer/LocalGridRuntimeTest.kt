package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.UUID

class LocalGridRuntimeTest {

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
}
