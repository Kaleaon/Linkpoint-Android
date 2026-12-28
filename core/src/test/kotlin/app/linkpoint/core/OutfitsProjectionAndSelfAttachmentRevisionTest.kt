package app.linkpoint.core

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.OverridePayload
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OutfitsProjectionAndSelfAttachmentRevisionTest {

    @Test
    fun `SceneStore selfAttachmentRevision ignores unrelated region objects and tracks self attachments`() {
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000801")
        val otherAvatarId = UUID.fromString("00000000-0000-4000-8000-000000000802")
        val scene = SceneStore(selfIdProvider = { selfId })

        assertEquals(0L, scene.selfAttachmentRevision.value)
        assertEquals(0L, scene.structuralRevision.value)

        // Adding local avatar increments both revisions.
        val selfAvatar = SimObject(
            localId = 10L,
            fullId = selfId,
            pcode = PCode.AVATAR,
        )
        scene.putObject(selfAvatar)
        val revAfterSelf = scene.selfAttachmentRevision.value
        assertEquals(1L, revAfterSelf)

        // Adding, updating, and removing unrelated region objects and other avatars' attachments
        // must increment structuralRevision but NEVER selfAttachmentRevision.
        val otherAvatar = SimObject(localId = 20L, fullId = otherAvatarId, pcode = PCode.AVATAR)
        val otherAttachment = SimObject(
            localId = 21L,
            fullId = UUID.randomUUID(),
            parentId = 20L,
            attachmentPoint = 1, // Chest
            attachItemId = UUID.randomUUID(),
        )
        val worldPrim = SimObject(localId = 30L, fullId = UUID.randomUUID(), position = Vec3(10f, 10f, 25f))

        val structBeforeChurn = scene.structuralRevision.value
        scene.putObject(otherAvatar)
        scene.putObject(otherAttachment)
        scene.putObject(worldPrim)
        scene.updateObjectLocal(30L) { it.copy(scale = Vec3(2f, 2f, 2f)) }
        scene.updateObjectLocal(21L) { it.copy(attachmentPoint = 2) } // Skull
        val _ = scene.removeObjectLocal(30L)
        val _ = scene.removeObjectLocal(21L)

        assertTrue(scene.structuralRevision.value > structBeforeChurn)
        assertEquals(revAfterSelf, scene.selfAttachmentRevision.value)

        // Attaching an object to local avatar increments selfAttachmentRevision.
        val selfAttachRoot = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
            attachItemId = UUID.randomUUID(),
        )
        scene.putObject(selfAttachRoot)
        assertEquals(revAfterSelf + 1L, scene.selfAttachmentRevision.value)

        // Updating a linked child prim of the local attachment increments selfAttachmentRevision.
        val selfAttachChild = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        scene.putObject(selfAttachChild)
        assertEquals(revAfterSelf + 2L, scene.selfAttachmentRevision.value)

        // Changing attachment point on local attachment increments selfAttachmentRevision.
        scene.updateObjectLocal(100L) { it.copy(attachmentPoint = 1) } // Chest
        assertEquals(revAfterSelf + 3L, scene.selfAttachmentRevision.value)

        // Detaching local attachment increments selfAttachmentRevision.
        assertTrue(scene.removeObjectLocal(100L))
        assertEquals(revAfterSelf + 4L, scene.selfAttachmentRevision.value)
    }

    @Test
    fun `ViewerSession outfitsInventorySnapshot stays reference-equal on unrelated folder updates and updates on outfit changes`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(noHttp, scope = scope)
            val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
            val cofId = UUID.fromString("00000000-0000-4000-8000-000000000902")
            val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000903")
            val outfitAId = UUID.fromString("00000000-0000-4000-8000-000000000904")
            val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000905")
            val extraUnrelatedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000906")

            val rootFolder = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
            val cofFolder = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
            val myOutfitsFolder = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
            val outfitAFolder = InventoryFolder(outfitAId, myOutfitsId, "Cyber Streetwear", 47, 1)
            val texturesFolder = InventoryFolder(texturesId, rootId, "Textures", 0, 1)

            val cofLink = InventoryItem(
                id = UUID.fromString("00000000-0000-4000-8000-000000000910"),
                parentId = cofId,
                name = "Cyber Streetwear",
                description = "",
                assetType = 25,
                invType = 8,
                assetId = outfitAId,
            )

            session.updateInventoryState { _, _ ->
                InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to rootFolder,
                        cofId to cofFolder,
                        myOutfitsId to myOutfitsFolder,
                        outfitAId to outfitAFolder,
                        texturesId to texturesFolder,
                    ),
                    items = mapOf(cofId to listOf(cofLink)),
                    loaded = setOf(cofId, myOutfitsId),
                )
            }

            val initialSnapshot = session.outfitsInventorySnapshot.value
            assertEquals(cofId, initialSnapshot.cofId)
            assertEquals(myOutfitsId, initialSnapshot.myOutfitsId)
            assertEquals(outfitAId, initialSnapshot.activeBaseOutfitId)
            assertEquals("Cyber Streetwear", initialSnapshot.activeOutfitTitle)
            assertEquals(listOf(cofLink), initialSnapshot.cofItems)
            assertEquals(listOf(outfitAFolder), initialSnapshot.savedOutfitFolders)
            assertTrue(initialSnapshot.cofLoaded)
            assertTrue(initialSnapshot.myOutfitsLoaded)
            assertTrue(initialSnapshot.loadedOutfitFolderIds.isEmpty())

            // Fetching an unrelated folder (Textures) must keep outfitsInventorySnapshot reference-equal
            // and must NOT force InventoryState lazy itemById initialization.
            val textureItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = texturesId,
                name = "Brick Diffuse",
                description = "",
                assetType = 0,
                invType = 0,
                assetId = UUID.randomUUID(),
            )
            session.updateInventoryState { st, _ ->
                st.copyWithSingleFolderItems(
                    folderId = texturesId,
                    folderItems = listOf(textureItem),
                    loaded = st.loaded + texturesId,
                )
            }
            assertSame(initialSnapshot, session.outfitsInventorySnapshot.value)
            assertFalse(session.inventory.value.isItemByIdInitialized())

            // Adding an unrelated folder to folders map must also keep outfitsInventorySnapshot reference-equal.
            val extraUnrelated = InventoryFolder(extraUnrelatedFolderId, rootId, "Notecards", 7, 1)
            session.updateInventoryState { st, _ ->
                st.copy(folders = st.folders + (extraUnrelatedFolderId to extraUnrelated))
            }
            assertSame(initialSnapshot, session.outfitsInventorySnapshot.value)

            // Loading a saved outfit folder's contents MUST publish a new snapshot.
            val jacketLink = InventoryItem(
                id = UUID.randomUUID(),
                parentId = outfitAId,
                name = "Cyber Trench Coat",
                description = "",
                assetType = 24,
                invType = 18,
                assetId = UUID.randomUUID(),
            )
            session.updateInventoryState { st, _ ->
                st.copyWithSingleFolderItems(
                    folderId = outfitAId,
                    folderItems = listOf(jacketLink),
                    loaded = st.loaded + outfitAId,
                )
            }
            val afterOutfitLoad = session.outfitsInventorySnapshot.value
            assertNotSame(initialSnapshot, afterOutfitLoad)
            assertEquals(setOf(outfitAId), afterOutfitLoad.loadedOutfitFolderIds)
            assertEquals(listOf(jacketLink), afterOutfitLoad.outfitFolderItems[outfitAId])

            // Renaming the active base outfit folder MUST update activeOutfitTitle.
            session.updateInventoryState { st, _ ->
                st.copy(folders = st.folders + (outfitAId to outfitAFolder.copy(name = "Neon Night")))
            }
            val afterRename = session.outfitsInventorySnapshot.value
            assertNotSame(afterOutfitLoad, afterRename)
            assertEquals("Neon Night", afterRename.activeOutfitTitle)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `SceneStore applyMediaTo applyOverride and setLocalFaceOverride bump selfAttachmentRevision only for self and descendants`() {
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000831")
        val otherAvatarId = UUID.fromString("00000000-0000-4000-8000-000000000832")
        val bodyAttachId = UUID.fromString("00000000-0000-4000-8000-000000000833")
        val hudRootId = UUID.fromString("00000000-0000-4000-8000-000000000834")
        val hudChildId = UUID.fromString("00000000-0000-4000-8000-000000000835")
        val worldPrimId = UUID.fromString("00000000-0000-4000-8000-000000000836")
        val otherAttachId = UUID.fromString("00000000-0000-4000-8000-000000000837")
        val scene = SceneStore(selfIdProvider = { selfId })

        scene.putObject(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR))
        scene.putObject(
            SimObject(
                localId = 11L,
                fullId = bodyAttachId,
                parentId = 10L,
                attachmentPoint = 1, // Chest
                attachItemId = UUID.randomUUID(),
            ),
        )
        scene.putObject(
            SimObject(
                localId = 12L,
                fullId = hudRootId,
                parentId = 10L,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                attachItemId = UUID.randomUUID(),
            ),
        )
        scene.putObject(
            SimObject(
                localId = 13L,
                fullId = hudChildId,
                parentId = 12L,
            ),
        )
        scene.putObject(SimObject(localId = 20L, fullId = otherAvatarId, pcode = PCode.AVATAR))
        scene.putObject(
            SimObject(
                localId = 21L,
                fullId = otherAttachId,
                parentId = 20L,
                attachmentPoint = 1,
                attachItemId = UUID.randomUUID(),
            ),
        )
        scene.putObject(SimObject(localId = 30L, fullId = worldPrimId, position = Vec3(5f, 5f, 25f)))

        val mediaEntries = listOf(MediaEntry(homeUrl = "https://example.invalid/hud", currentUrl = "https://example.invalid/hud"))
        val override = MaterialOverride(textures = listOf(UUID.randomUUID()))

        // Pre-arrival override on an unknown localId must cache safely without throwing or bumping selfAttachmentRevision.
        val revBeforeUnknown = scene.selfAttachmentRevision.value
        val structBeforeUnknown = scene.structuralRevision.value
        scene.applyOverride(OverridePayload(localId = 999, faces = listOf(0 to override)))
        scene.setLocalFaceOverride(localId = 998L, faceIndex = 0, override = override)
        assertEquals(revBeforeUnknown, scene.selfAttachmentRevision.value)
        assertEquals(structBeforeUnknown + 2L, scene.structuralRevision.value)
        assertEquals(override, scene.overridesFor(999L)?.get(0))
        assertEquals(override, scene.overridesFor(998L)?.get(0))

        // Unrelated region prim and other avatar's attachment must NOT increment selfAttachmentRevision.
        val revBeforeUnrelated = scene.selfAttachmentRevision.value
        val structBeforeUnrelated = scene.structuralRevision.value
        scene.applyObjectMedia(worldPrimId, mediaEntries, "x-mv:0000000001/$worldPrimId")
        scene.applyObjectMedia(otherAttachId, mediaEntries, "x-mv:0000000001/$otherAttachId")
        scene.applyOverride(OverridePayload(localId = 30, faces = listOf(0 to override)))
        scene.applyOverride(OverridePayload(localId = 21, faces = listOf(0 to override)))
        scene.setLocalFaceOverride(localId = 30L, faceIndex = 0, override = null)
        scene.setLocalFaceOverride(localId = 21L, faceIndex = 0, override = null)
        assertEquals(revBeforeUnrelated, scene.selfAttachmentRevision.value)
        assertEquals(structBeforeUnrelated + 6L, scene.structuralRevision.value)

        // Local avatar, body attachment, HUD root, and HUD child MUST increment selfAttachmentRevision.
        var expectedSelfRev = revBeforeUnrelated
        scene.applyObjectMedia(selfId, mediaEntries, "x-mv:0000000001/$selfId")
        expectedSelfRev++
        assertEquals(expectedSelfRev, scene.selfAttachmentRevision.value)

        scene.applyObjectMedia(hudRootId, mediaEntries, "x-mv:0000000001/$hudRootId")
        expectedSelfRev++
        assertEquals(expectedSelfRev, scene.selfAttachmentRevision.value)

        scene.applyObjectMedia(hudChildId, mediaEntries, "x-mv:0000000001/$hudChildId")
        expectedSelfRev++
        assertEquals(expectedSelfRev, scene.selfAttachmentRevision.value)

        scene.applyOverride(OverridePayload(localId = 10, faces = listOf(0 to override)))
        expectedSelfRev++
        assertEquals(expectedSelfRev, scene.selfAttachmentRevision.value)

        scene.applyOverride(OverridePayload(localId = 11, faces = listOf(0 to override)))
        expectedSelfRev++
        assertEquals(expectedSelfRev, scene.selfAttachmentRevision.value)

        scene.applyOverride(OverridePayload(localId = 13, faces = listOf(0 to override)))
        expectedSelfRev++
        assertEquals(expectedSelfRev, scene.selfAttachmentRevision.value)

        scene.setLocalFaceOverride(localId = 11L, faceIndex = 0, override = override)
        expectedSelfRev++
        assertEquals(expectedSelfRev, scene.selfAttachmentRevision.value)

        scene.setLocalFaceOverride(localId = 12L, faceIndex = 0, override = override)
        expectedSelfRev++
        assertEquals(expectedSelfRev, scene.selfAttachmentRevision.value)

        scene.setLocalFaceOverride(localId = 13L, faceIndex = 0, override = null)
        expectedSelfRev++
        assertEquals(expectedSelfRev, scene.selfAttachmentRevision.value)
    }
}
