package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.core.model.InventoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class InventorySearchScopeResolutionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val folderId = UUID.fromString("aaaa0000-0000-4000-8000-000000000010")
    private val inboxId = UUID.fromString("00000000-0000-4000-8000-000000000050")
    private val inboxSubFolderId = UUID.fromString("bbbb0000-0000-4000-8000-000000000051")
    private val creatorId = UUID.fromString("cccc0000-0000-4000-8000-000000000001")
    private val otherCreatorId = UUID.fromString("dddd0000-0000-4000-8000-000000000002")

    private val nameItem = InventoryItem(
        id = UUID.fromString("11110000-0000-4000-8000-000000000001"),
        parentId = folderId,
        name = "Aurora Jacket",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "Plain jacket",
        assetId = UUID.fromString("21110000-0000-4000-8000-000000000001"),
        creatorId = otherCreatorId,
        creationDate = 2000,
    )

    private val descItem = InventoryItem(
        id = UUID.fromString("11110000-0000-4000-8000-000000000002"),
        parentId = folderId,
        name = "Field Guide",
        assetType = InventoryActionLogic.ASSET_NOTECARD,
        invType = 7,
        description = "Notes on Aurora lighting",
        assetId = UUID.fromString("21110000-0000-4000-8000-000000000002"),
        creatorId = otherCreatorId,
        creationDate = 2000,
    )

    private val creatorItem = InventoryItem(
        id = UUID.fromString("11110000-0000-4000-8000-000000000003"),
        parentId = folderId,
        name = "Simple Ring",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "Silver band",
        assetId = UUID.fromString("21110000-0000-4000-8000-000000000003"),
        creatorId = creatorId,
        creationDate = 2000,
    )

    private val uuidItem = InventoryItem(
        id = UUID.fromString("abcd1234-0000-4000-8000-000000000004"),
        parentId = folderId,
        name = "Unmarked Crate",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "Wooden box",
        assetId = UUID.fromString("ef567890-0000-4000-8000-000000000004"),
        creatorId = otherCreatorId,
        creationDate = 2000,
    )

    private val knownNames = mapOf(
        creatorId to "Aurora Workshop",
        otherCreatorId to "Generic Maker",
    )

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            folderId to InventoryFolder(folderId, rootId, "Aurora Folder", -1, 1),
            inboxId to InventoryFolder(inboxId, rootId, "Received Items", 50, 1),
            inboxSubFolderId to InventoryFolder(inboxSubFolderId, inboxId, "Aurora Delivery", -1, 1),
        ),
        items = linkedMapOf(
            folderId to listOf(nameItem, descItem, creatorItem, uuidItem),
        ),
        loaded = setOf(rootId, folderId, inboxId, inboxSubFolderId),
    )

    @Test
    fun resolveVisibleEntriesAllTabFiltersByEachSearchScope() {
        val state = sampleState()

        val allEntries = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "aurora",
            filter = InventoryFilterState(tab = InventoryTab.ALL, searchScope = InventorySearchScope.ALL),
            knownNames = knownNames,
        )
        assertEquals(setOf(nameItem.id, descItem.id, creatorItem.id), allEntries.items.map { it.id }.toSet())
        assertEquals(setOf(folderId, inboxSubFolderId), allEntries.folders.map { it.id }.toSet())

        val nameEntries = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "aurora",
            filter = InventoryFilterState(tab = InventoryTab.ALL, searchScope = InventorySearchScope.NAME),
            knownNames = knownNames,
        )
        assertEquals(listOf(nameItem.id), nameEntries.items.map { it.id })
        assertEquals(setOf(folderId, inboxSubFolderId), nameEntries.folders.map { it.id }.toSet())

        val descEntries = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "aurora",
            filter = InventoryFilterState(tab = InventoryTab.ALL, searchScope = InventorySearchScope.DESCRIPTION),
            knownNames = knownNames,
        )
        assertEquals(listOf(descItem.id), descEntries.items.map { it.id })
        assertTrue(descEntries.folders.isEmpty())

        val creatorEntries = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "aurora",
            filter = InventoryFilterState(tab = InventoryTab.ALL, searchScope = InventorySearchScope.CREATOR),
            knownNames = knownNames,
        )
        assertEquals(listOf(creatorItem.id), creatorEntries.items.map { it.id })
        assertTrue(creatorEntries.folders.isEmpty())

        val uuidEntries = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "ef567890",
            filter = InventoryFilterState(tab = InventoryTab.ALL, searchScope = InventorySearchScope.UUID),
            knownNames = knownNames,
        )
        assertEquals(listOf(uuidItem.id), uuidEntries.items.map { it.id })
    }

    @Test
    fun resolveVisibleEntriesRecentAndInboxTabsRespectSearchScope() {
        val state = sampleState()

        val recentCreatorOnly = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "aurora",
            filter = InventoryFilterState(tab = InventoryTab.RECENT, searchScope = InventorySearchScope.CREATOR),
            knownNames = knownNames,
        )
        assertEquals(listOf(creatorItem.id), recentCreatorOnly.items.map { it.id })

        val inboxDescOnly = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "aurora",
            filter = InventoryFilterState(tab = InventoryTab.INBOX, searchScope = InventorySearchScope.DESCRIPTION),
            knownNames = knownNames,
        )
        assertTrue(inboxDescOnly.folders.isEmpty())
    }
}
