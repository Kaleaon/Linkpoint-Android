package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class NonWorldSplitSelectionStateTest {

    @Test
    fun clearAllResetsEveryDestinationSelection() {
        val state = NonWorldSplitSelectionState()
        val peerId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val muteId = UUID.randomUUID()

        state.selectChatThread(ChatDetailSelection.Im(peerId, "Alice Resident"))
        state.selectInventoryItemId(itemId)
        state.selectOutfitFolder(folderId)
        state.selectObject(sampleAreaSearchItem(localId = 42L))
        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerId)
        state.selectTransaction(99L)
        state.selectMuteEntry(MuteEntry(id = muteId, name = "Spam Bot", type = MuteType.OBJECT))

        state.clearAll()

        assertEquals(ChatDetailSelection.Local, state.selectedChatThread)
        assertNull(state.selectedInventoryItemId)
        assertNull(state.selectedOutfitFolderId)
        assertNull(state.selectedObjectLocalId)
        assertNull(state.selectedObjectSnapshot)
        assertEquals("general", state.selectedParcelTabKey)
        assertNull(state.selectedParcelObjectOwnerId)
        assertNull(state.selectedTransactionId)
        assertNull(state.selectedMuteEntry)
    }

    @Test
    fun pruneStaleSelectionsClearsDeletedItemsAndKeepsLiveItems() {
        val state = NonWorldSplitSelectionState()
        val rootId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val muteId = UUID.randomUUID()
        val soundId = UUID.randomUUID()

        val liveItem = InventoryItem(
            id = itemId,
            parentId = rootId,
            name = "Mesh Jacket",
            assetType = 6,
            invType = 6,
            description = "Tailored jacket",
            assetId = UUID.randomUUID(),
        )
        val liveInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = UUID(0L, 0L), name = "My Inventory", typeDefault = 8, version = 0),
                outfitId to InventoryFolder(id = outfitId, parentId = rootId, name = "Casual", typeDefault = 47, version = 0),
            ),
            items = mapOf(rootId to listOf(liveItem)),
        )
        val liveNotice = PaymentNotice(
            id = 77L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Creator Shop",
            isResident = true,
            amount = 250,
            timestampMs = 1_700_000_000_000L,
        )
        val liveMute = MuteEntry(id = muteId, name = "Noisy Prim", type = MuteType.OBJECT)
        val liveBlacklist = AssetBlacklistSnapshot(
            temporaryEntries = listOf(
                AssetBlacklistEntry(
                    id = soundId,
                    name = "Looping Siren",
                    type = AssetBlacklistType.SOUND,
                    regionName = "Sandbox",
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
            permanentEntries = emptyList(),
        )

        state.selectInventoryItem(liveItem)
        state.selectOutfitFolder(outfitId)
        state.selectObject(sampleAreaSearchItem(localId = 123L))
        state.selectTransaction(liveNotice.id)
        state.selectMuteEntry(liveMute)

        // Live items remain selected
        state.pruneStaleInventory(liveInventory)
        state.pruneStaleTransaction(listOf(liveNotice))
        state.pruneStaleMute(listOf(liveMute), liveBlacklist)
        assertEquals(itemId, state.selectedInventoryItemId)
        assertEquals(outfitId, state.selectedOutfitFolderId)
        assertEquals(liveNotice.id, state.selectedTransactionId)
        assertEquals(MuteDetailSelection.Mute(muteId, "Noisy Prim", MuteType.OBJECT), state.selectedMuteEntry)

        // Removed items are pruned cleanly
        state.pruneStaleInventory(InventoryState())
        state.pruneStaleObject(SceneStore())
        state.pruneStaleTransaction(emptyList())
        state.pruneStaleMute(emptyList(), AssetBlacklistSnapshot())
        assertNull(state.selectedInventoryItemId)
        assertNull(state.selectedOutfitFolderId)
        assertNull(state.selectedObjectLocalId)
        assertNull(state.selectedObjectSnapshot)
        assertNull(state.selectedTransactionId)
        assertNull(state.selectedMuteEntry)

        // Sound selection is preserved when present and pruned when removed
        state.selectBlockedSound(soundId = soundId, isPermanent = false)
        state.pruneStaleMute(emptyList(), liveBlacklist)
        assertEquals(MuteDetailSelection.Sound(soundId, isPermanent = false), state.selectedMuteEntry)
        state.pruneStaleMute(emptyList(), AssetBlacklistSnapshot())
        assertNull(state.selectedMuteEntry)
    }

    private fun sampleAreaSearchItem(localId: Long): AreaSearchItem = AreaSearchItem(
        localId = localId,
        fullId = UUID.randomUUID(),
        name = "Test Table",
        hoverText = null,
        ownerName = "Builder Resident",
        isAvatar = false,
        isAttachment = false,
        isScripted = true,
        isLight = false,
        worldPos = Vec3(128f, 128f, 25f),
        distanceMeters = 4.5f,
    )
}
