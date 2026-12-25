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
import app.linkpoint.viewer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class NonWorldSplitSelectionStateTest {

    @Test
    fun objectInspectorIdentityRejectsRecycledAndUnknownLocalIds() {
        val original = UUID.randomUUID()
        val replacement = UUID.randomUUID()
        assertTrue(matchesObjectInspectorIdentity(original, original))
        assertEquals(false, matchesObjectInspectorIdentity(original, replacement))
        assertEquals(false, matchesObjectInspectorIdentity(original, null))
        assertEquals(false, matchesObjectInspectorIdentity(null, replacement))
        assertEquals(false, matchesObjectInspectorIdentity(UUID(0L, 0L), UUID(0L, 0L)))
        val selection = NonWorldSplitSelectionState()
        val scene = SceneStore()
        selection.selectObject(sampleAreaSearchItem(localId = 42L).copy(fullId = original))
        scene.putForTest(app.linkpoint.core.scene.SimObject(localId = 42L, fullId = original))
        selection.pruneStaleObject(scene)
        assertNotNull(selection.selectedObjectSnapshot)
        scene.putForTest(app.linkpoint.core.scene.SimObject(localId = 42L, fullId = replacement))
        selection.pruneStaleObject(scene)
        assertNull(selection.selectedObjectSnapshot)
        assertNull(selection.selectedObjectLocalId)
    }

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
        state.requestOpenInventoryItem(itemId)
        state.selectOutfitFolder(folderId)
        state.selectObject(sampleAreaSearchItem(localId = 42L))
        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerId)
        state.selectTransaction(99L)
        state.selectMuteEntry(MuteEntry(id = muteId, name = "Spam Bot", type = MuteType.OBJECT))

        state.clearAll()

        assertEquals(ChatDetailSelection.Local, state.selectedChatThread)
        assertNull(state.selectedInventoryItemId)
        assertNull(state.pendingInventoryOpenRequest)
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

    @Test
    fun inventoryOpenItemRequest_generatesMonotonicNoncesConsumesMatchingAndPrunesStale() {
        val state = NonWorldSplitSelectionState()
        val rootId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val liveItem = InventoryItem(
            id = itemId,
            parentId = rootId,
            name = "Welcome Note",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val liveInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = UUID(0L, 0L), name = "My Inventory", typeDefault = 8, version = 0),
            ),
            items = mapOf(rootId to listOf(liveItem)),
        )

        state.requestOpenInventoryItem(itemId)
        val first = state.pendingInventoryOpenRequest
        assertNotNull(first)
        assertEquals(itemId, first!!.itemId)

        // Requesting the same item again produces a distinct nonce so repeated taps re-trigger.
        state.requestOpenInventoryItem(itemId)
        val second = state.pendingInventoryOpenRequest
        assertNotNull(second)
        assertTrue(second!!.nonce > first.nonce)

        // Consuming an older request does not clear a newer pending request.
        state.consumeInventoryOpenRequest(first)
        assertEquals(second, state.pendingInventoryOpenRequest)

        // Live item stays pending across prune; deleted item is pruned.
        state.pruneStaleInventory(liveInventory)
        assertEquals(second, state.pendingInventoryOpenRequest)
        state.pruneStaleInventory(InventoryState())
        assertNull(state.pendingInventoryOpenRequest)

        // Consuming the matching request clears it.
        state.requestOpenInventoryItem(itemId)
        val third = state.pendingInventoryOpenRequest!!
        state.consumeInventoryOpenRequest(third)
        assertNull(state.pendingInventoryOpenRequest)
    }

    @Test
    fun chatDetailSelectionDraftStorageKey_isolatesThreadsAndIgnoresDisplayNameChanges() {
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        val localKey = ChatDetailSelection.Local.draftStorageKey()
        val imAKey1 = ChatDetailSelection.Im(peerA, "Alice").draftStorageKey()
        val imAKey2 = ChatDetailSelection.Im(peerA, "Alice Resident").draftStorageKey()
        val imBKey = ChatDetailSelection.Im(peerB, "Bob").draftStorageKey()
        val confKey = ChatDetailSelection.Conference(sessionId, "Room").draftStorageKey()
        val groupKey = ChatDetailSelection.Group(groupId, "Builders").draftStorageKey()

        assertEquals(imAKey1, imAKey2)
        assertNotEquals(localKey, imAKey1)
        assertNotEquals(imAKey1, imBKey)
        assertNotEquals(imAKey1, confKey)
        assertNotEquals(confKey, groupKey)
        assertNotEquals(localKey, groupKey)
    }

    @Test
    fun inventoryDetailPrimaryActionLabelRes_mapsViewableTypesAndLeavesWearablesPrimary() {
        assertEquals(
            R.string.notecard_action_teleport,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM),
        )
        assertEquals(
            R.string.social_info_read,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_NOTECARD_READER),
        )
        assertEquals(
            R.string.notecard_action_preview,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW),
        )
        assertEquals(
            R.string.social_info_edit,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR),
        )
        assertEquals(
            R.string.media_action_play,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW),
        )
        assertEquals(
            R.string.notecard_action_preview,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW),
        )
        assertEquals(
            R.string.notecard_action_open,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER),
        )
        assertNull(
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET),
        )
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
