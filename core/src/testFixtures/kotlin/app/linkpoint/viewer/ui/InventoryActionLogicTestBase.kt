package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import java.util.UUID

abstract class InventoryActionLogicTestBase {

    protected val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")

    protected val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000002")

    protected val notecardsId = UUID.fromString("00000000-0000-4000-8000-000000000003")

    protected val landmarksId = UUID.fromString("00000000-0000-4000-8000-000000000004")

    protected val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")

    protected val customFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")

    protected val nestedCustomId = UUID.fromString("00000000-0000-4000-8000-0000000000bb")

    protected val trashedSubfolderId = UUID.fromString("00000000-0000-4000-8000-0000000000cc")

    protected val landmarkItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = landmarksId,
        name = "clubhub Arrival",
        assetType = 3,
        invType = 3,
        description = "Live music venue",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000001"),
    )

    protected val notecardItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
        parentId = nestedCustomId,
        name = "Builder Notes",
        assetType = 7,
        invType = 7,
        description = "UTF-8 instructions for skybox",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000002"),
    )

    protected val trashedItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000003"),
        parentId = trashedSubfolderId,
        name = "Discarded Texture",
        assetType = 0,
        invType = 0,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000003"),
    )

    protected fun sampleState(): InventoryState {
        val folders = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(texturesId, rootId, "Textures", 0, 1),
            InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
            InventoryFolder(landmarksId, rootId, "Landmarks", 3, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
            InventoryFolder(customFolderId, rootId, "Builds", -1, 1),
            InventoryFolder(nestedCustomId, customFolderId, "Skyboxes", -1, 1),
            InventoryFolder(trashedSubfolderId, trashId, "Old Builds", -1, 1),
        ).associateBy { it.id }

        val items = mapOf(
            landmarksId to listOf(landmarkItem),
            nestedCustomId to listOf(notecardItem),
            trashedSubfolderId to listOf(trashedItem),
        )
        return InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = setOf(rootId, landmarksId, nestedCustomId, trashedSubfolderId),
        )
    }
}
