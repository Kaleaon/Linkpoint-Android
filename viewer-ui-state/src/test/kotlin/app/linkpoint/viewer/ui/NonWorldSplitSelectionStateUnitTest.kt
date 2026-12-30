package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class NonWorldSplitSelectionStateUnitTest {

    @Test
    fun chatDetailSelectionListStates_haveDistinctDraftKeysAndReturnEmptyMessages() {
        val localKey = ChatDetailSelection.Local.draftStorageKey()
        val imListKey = ChatDetailSelection.ImList.draftStorageKey()
        val groupListKey = ChatDetailSelection.GroupList.draftStorageKey()

        assertNotEquals(localKey, imListKey)
        assertNotEquals(localKey, groupListKey)
        assertNotEquals(imListKey, groupListKey)

        val chat = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Speaker",
                text = "Hello local",
                timestampMs = 1_000L,
            ),
        )
        assertTrue(
            selectChatDetailMessages(
                selection = ChatDetailSelection.ImList,
                chat = chat,
                conferenceChat = emptyMap(),
                groupChat = emptyMap(),
                selfId = null,
            ).isEmpty(),
        )
        assertTrue(
            selectChatDetailMessages(
                selection = ChatDetailSelection.GroupList,
                chat = chat,
                conferenceChat = emptyMap(),
                groupChat = emptyMap(),
                selfId = null,
            ).isEmpty(),
        )
    }

    @Test
    fun selectedParcelKey_tracksBothTabKeyAndObjectOwnerId() {
        val state = NonWorldSplitSelectionState()
        val ownerA = UUID.randomUUID()
        val ownerB = UUID.randomUUID()

        assertEquals(ParcelDetailSelectionKey("general", null), state.selectedParcelKey)

        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerA)
        val first = state.selectedParcelKey
        assertEquals(ParcelDetailSelectionKey("objects", ownerA), first)

        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerB)
        val second = state.selectedParcelKey
        assertEquals(ParcelDetailSelectionKey("objects", ownerB), second)
        assertNotEquals(first, second)

        state.selectParcelContext(tabKey = "media", objectOwnerId = ownerB)
        val third = state.selectedParcelKey
        assertEquals(ParcelDetailSelectionKey("media", ownerB), third)
        assertNotEquals(second, third)

        state.selectRadarAvatar(ownerA)
        assertEquals(ownerA, state.selectedRadarAvatarId)

        state.clearAll()
        assertEquals(ParcelDetailSelectionKey("general", null), state.selectedParcelKey)
        assertNull(state.selectedRadarAvatarId)
    }

    @Test
    fun outfitsDetailSubView_mapsAllScreenStatesAndLayerManagerFlag() {
        assertEquals(OutfitsDetailSubView.WORN, OutfitsDetailSubView.fromScreenState("outfits", showLayerManager = false))
        assertEquals(OutfitsDetailSubView.SAVED, OutfitsDetailSubView.fromScreenState("saved", showLayerManager = false))
        assertEquals(OutfitsDetailSubView.STARTERS, OutfitsDetailSubView.fromScreenState("starters", showLayerManager = false))
        assertEquals(OutfitsDetailSubView.FAVORITES, OutfitsDetailSubView.fromScreenState("favorites", showLayerManager = false))
        assertEquals(OutfitsDetailSubView.APPEARANCE, OutfitsDetailSubView.fromScreenState("appearance", showLayerManager = false))
        assertEquals(OutfitsDetailSubView.BOM_LAYERS, OutfitsDetailSubView.fromScreenState("outfits", showLayerManager = true))
        assertEquals(OutfitsDetailSubView.BOM_LAYERS, OutfitsDetailSubView.fromScreenState("saved", showLayerManager = true))
        assertEquals(OutfitsDetailSubView.BOM_LAYERS, OutfitsDetailSubView.fromScreenState("starters", showLayerManager = true))
        assertEquals(OutfitsDetailSubView.FAVORITES, OutfitsDetailSubView.fromScreenState("favorites", showLayerManager = true))
        assertEquals(OutfitsDetailSubView.APPEARANCE, OutfitsDetailSubView.fromScreenState("appearance", showLayerManager = true))
    }

    @Test
    fun outfitsDetailSelection_updatesCompositeKeyClearsAcrossSubViewsAndPrunesStaleInventory() {
        val state = NonWorldSplitSelectionState()
        val rootId = UUID.randomUUID()
        val savedFolderId = UUID.randomUUID()
        val starterFolderId = UUID.randomUUID()
        val wearableItemId = UUID.randomUUID()
        val attachItemId = UUID.randomUUID()
        val favLinkId = UUID.randomUUID()
        val favTargetId = UUID.randomUUID()

        assertEquals(OutfitsDetailSelectionKey(OutfitsDetailSubView.WORN, null), state.selectedOutfitsKey)

        // Saved outfit selection keeps backward-compatible selectedOutfitFolderId in sync
        state.selectOutfitFolder(savedFolderId)
        assertEquals(OutfitsDetailSubView.SAVED, state.activeOutfitsSubView)
        assertEquals(savedFolderId, state.selectedOutfitFolderId)
        assertEquals(
            OutfitsDetailSelectionKey(OutfitsDetailSubView.SAVED, OutfitsDetailSelection.SavedOutfit(savedFolderId)),
            state.selectedOutfitsKey,
        )

        // Switching subviews clears incompatible selection and changes composite key
        val savedKey = state.selectedOutfitsKey
        state.selectOutfitsSubView(OutfitsDetailSubView.WORN)
        assertNotEquals(savedKey, state.selectedOutfitsKey)
        assertNull(state.selectedOutfitsDetail)
        assertNull(state.selectedOutfitFolderId)

        // Starter selection sets STARTERS subview without polluting saved folder ID
        state.selectStarterOutfitFolder(starterFolderId)
        assertEquals(OutfitsDetailSubView.STARTERS, state.activeOutfitsSubView)
        assertNull(state.selectedOutfitFolderId)
        assertEquals(OutfitsDetailSelection.StarterOutfit(starterFolderId), state.selectedOutfitsDetail)

        val liveInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                savedFolderId to InventoryFolder(savedFolderId, rootId, "Casual", 47, 1),
                starterFolderId to InventoryFolder(starterFolderId, rootId, "Starter Mesh", 47, 1),
            ),
            items = mapOf(
                rootId to listOf(
                    InventoryItem(wearableItemId, rootId, "Shirt", 5, 18, "", UUID.randomUUID()),
                    InventoryItem(attachItemId, rootId, "Mesh Hair", 6, 6, "", UUID.randomUUID()),
                    InventoryItem(favLinkId, rootId, "Fav Link", 24, 18, "", favTargetId),
                ),
            ),
        )

        // Starter kept while folder exists, pruned when removed
        state.pruneStaleInventory(liveInventory)
        assertEquals(OutfitsDetailSelection.StarterOutfit(starterFolderId), state.selectedOutfitsDetail)
        state.pruneStaleInventory(InventoryState())
        assertNull(state.selectedOutfitsDetail)

        // Worn wearable pruned when removed from inventory
        state.selectWornWearable(wearableItemId, WearableType.SHIRT)
        state.pruneStaleInventory(liveInventory)
        assertEquals(OutfitsDetailSelection.WornWearableItem(wearableItemId, WearableType.SHIRT), state.selectedOutfitsDetail)
        state.pruneStaleInventory(InventoryState())
        assertNull(state.selectedOutfitsDetail)

        // Worn attachment without live localId pruned when item removed; with live localId kept
        state.selectWornAttachment("inv:$attachItemId", itemId = attachItemId, localId = null)
        state.pruneStaleInventory(InventoryState())
        assertNull(state.selectedOutfitsDetail)

        state.selectWornAttachment("scene:99", itemId = attachItemId, localId = 99L)
        state.pruneStaleInventory(InventoryState())
        assertEquals(OutfitsDetailSelection.WornAttachmentItem("scene:99", attachItemId, 99L), state.selectedOutfitsDetail)

        // Favorite wearable pruned when link removed
        state.selectFavoriteWearable(favLinkId, favTargetId)
        state.pruneStaleInventory(liveInventory)
        assertEquals(OutfitsDetailSelection.FavoriteWearable(favLinkId, favTargetId), state.selectedOutfitsDetail)
        state.pruneStaleInventory(InventoryState())
        assertNull(state.selectedOutfitsDetail)

        // Appearance slot keeps WearableType while clearing deleted itemId
        state.selectAppearanceSlot(WearableType.SHAPE, wearableItemId)
        state.pruneStaleInventory(InventoryState())
        assertEquals(OutfitsDetailSelection.AppearanceSlot(WearableType.SHAPE, null), state.selectedOutfitsDetail)

        // BoM channel preserved across inventory prune, reset on clearAll
        state.selectBomChannel(bakedSlot = 8)
        state.pruneStaleInventory(InventoryState())
        assertEquals(OutfitsDetailSelection.BomChannel(8), state.selectedOutfitsDetail)

        state.clearAll()
        assertEquals(OutfitsDetailSubView.WORN, state.activeOutfitsSubView)
        assertNull(state.selectedOutfitsDetail)
        assertNull(state.selectedOutfitFolderId)
    }
}
