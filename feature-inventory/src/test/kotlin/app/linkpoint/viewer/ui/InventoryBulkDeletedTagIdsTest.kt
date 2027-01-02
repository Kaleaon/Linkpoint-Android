package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class InventoryBulkDeletedTagIdsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val failedAncestorId = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val failedChildFolderId = UUID.fromString("00000000-0000-4000-8000-000000000011")
    private val succeededSiblingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000020")
    private val succeededSiblingSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000021")

    private val failedDirectItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000010"),
        parentId = failedAncestorId,
        name = "Protected Jacket",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "",
        assetId = null,
    )
    private val failedNestedItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000011"),
        parentId = failedChildFolderId,
        name = "Protected Hat",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "",
        assetId = null,
    )
    private val succeededRootItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000020"),
        parentId = rootId,
        name = "Old Notecard",
        assetType = 7,
        invType = 7,
        description = "",
        assetId = null,
    )
    private val succeededSubtreeItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000021"),
        parentId = succeededSiblingSubfolderId,
        name = "Archived Texture",
        assetType = 0,
        invType = 0,
        description = "",
        assetId = null,
    )

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            failedAncestorId to InventoryFolder(failedAncestorId, rootId, "Failed Parent", -1, 1),
            failedChildFolderId to InventoryFolder(failedChildFolderId, failedAncestorId, "Failed Child", -1, 1),
            succeededSiblingFolderId to InventoryFolder(succeededSiblingFolderId, rootId, "Succeeded Sibling", -1, 1),
            succeededSiblingSubfolderId to InventoryFolder(
                succeededSiblingSubfolderId,
                succeededSiblingFolderId,
                "Succeeded Subfolder",
                -1,
                1,
            ),
        ),
        items = linkedMapOf(
            rootId to listOf(succeededRootItem),
            failedAncestorId to listOf(failedDirectItem),
            failedChildFolderId to listOf(failedNestedItem),
            succeededSiblingSubfolderId to listOf(succeededSubtreeItem),
        ),
        loaded = setOf(
            rootId,
            failedAncestorId,
            failedChildFolderId,
            succeededSiblingFolderId,
            succeededSiblingSubfolderId,
        ),
    )

    @Test
    fun failedAncestorFolderPreservesTagsOnPrunedSelectedDescendantsWhilePruningSucceededSiblings() {
        val state = sampleState()
        // Both failedAncestorId and its descendants (failedChildFolderId, failedDirectItem, failedNestedItem)
        // were selected. runBulkInventoryTargetsAsync pruned the descendants before execution, so when
        // failedAncestorId fails, the descendants are absent from both failedIds and succeededIds.
        val removedIds = collectBulkDeletedTagIds(
            preDeleteState = state,
            itemIds = listOf(failedDirectItem.id, failedNestedItem.id, succeededRootItem.id),
            folderIds = listOf(failedAncestorId, failedChildFolderId, succeededSiblingFolderId),
            succeededIds = setOf(succeededRootItem.id, succeededSiblingFolderId),
        )

        assertEquals(
            setOf(
                succeededRootItem.id,
                succeededSiblingFolderId,
                succeededSiblingSubfolderId,
                succeededSubtreeItem.id,
            ),
            removedIds,
        )
    }

    @Test
    fun succeededAncestorFolderPrunesFullSubtreeIncludingPrunedSelectedDescendants() {
        val state = sampleState()
        // Selected descendants were pruned before execution and are therefore absent from succeededIds,
        // but the succeeded ancestor folder's subtree collection still includes every descendant.
        val removedIds = collectBulkDeletedTagIds(
            preDeleteState = state,
            itemIds = listOf(failedDirectItem.id),
            folderIds = listOf(failedAncestorId, failedChildFolderId),
            succeededIds = setOf(failedAncestorId),
        )

        assertEquals(
            setOf(
                failedAncestorId,
                failedChildFolderId,
                failedDirectItem.id,
                failedNestedItem.id,
            ),
            removedIds,
        )
    }

    @Test
    fun fullFailurePrunesZeroTags() {
        val state = sampleState()
        val removedIds = collectBulkDeletedTagIds(
            preDeleteState = state,
            itemIds = listOf(failedDirectItem.id, failedNestedItem.id, succeededRootItem.id),
            folderIds = listOf(failedAncestorId, failedChildFolderId, succeededSiblingFolderId),
            succeededIds = emptySet(),
        )

        assertTrue(removedIds.isEmpty())
    }

    @Test
    fun emptySelectionPrunesZeroTags() {
        val state = sampleState()
        val removedIds = collectBulkDeletedTagIds(
            preDeleteState = state,
            itemIds = emptyList(),
            folderIds = emptyList(),
            succeededIds = setOf(succeededRootItem.id, succeededSiblingFolderId),
        )

        assertTrue(removedIds.isEmpty())
    }
}
