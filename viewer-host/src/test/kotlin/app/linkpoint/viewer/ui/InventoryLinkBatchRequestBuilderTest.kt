package app.linkpoint.viewer.ui

import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryLinkBatchOutcome
import app.linkpoint.core.model.InventoryLinkBatchRequest
import app.linkpoint.core.model.InventoryLinkBatchResult
import app.linkpoint.core.model.InventoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class InventoryLinkBatchRequestBuilderTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val sourceFolderId = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val destFolderId = UUID.fromString("00000000-0000-4000-8000-000000000020")

    private fun sampleItem(
        id: String,
        name: String,
        description: String,
        assetType: Int,
        invType: Int,
    ): InventoryItem = InventoryItem(
        id = UUID.fromString(id),
        parentId = sourceFolderId,
        name = name,
        description = description,
        assetId = UUID.fromString(id),
        assetType = assetType,
        invType = invType,
    )

    @Test
    fun buildLinkBatchRequestsUsesAssetLinkForEligibleNonLinkItems() {
        val note = sampleItem(
            id = "10000000-0000-4000-8000-000000000940",
            name = "Field Notes",
            description = "Region notes",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
        )
        val jacket = sampleItem(
            id = "10000000-0000-4000-8000-000000000941",
            name = "Leather Jacket",
            description = "Mesh outerwear",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
        )
        val existingLink = sampleItem(
            id = "10000000-0000-4000-8000-000000000942",
            name = "Existing Link",
            description = "Already a link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                sourceFolderId to InventoryFolder(sourceFolderId, rootId, "Source", -1, 1),
                destFolderId to InventoryFolder(destFolderId, rootId, "Dest", -1, 1),
            ),
            items = linkedMapOf(
                sourceFolderId to listOf(note, jacket, existingLink),
            ),
            loaded = setOf(rootId, sourceFolderId, destFolderId),
        )

        val plan = InventoryActionLogic.planCrossPaneBulkTransfer(
            state = state,
            targets = listOf(
                InventoryTarget.Item(note),
                InventoryTarget.Item(jacket),
                InventoryTarget.Item(existingLink),
            ),
            destFolderId = destFolderId,
        )
        val requests = InventoryActionLogic.buildLinkBatchRequests(plan.linkableItems)

        assertEquals(
            listOf(
                InventoryLinkBatchRequest(
                    targetId = note.id,
                    invType = note.invType,
                    name = note.name,
                    description = note.description,
                    assetType = InventoryLinkScanner.ASSET_LINK,
                ),
                InventoryLinkBatchRequest(
                    targetId = jacket.id,
                    invType = jacket.invType,
                    name = jacket.name,
                    description = jacket.description,
                    assetType = InventoryLinkScanner.ASSET_LINK,
                ),
            ),
            requests,
        )
        assertTrue(requests.all { it.assetType == InventoryLinkScanner.ASSET_LINK })
        assertTrue(InventoryActionLogic.buildLinkBatchRequests(emptyList()).isEmpty())

        val adapted = InventoryActionLogic.adaptLinkBatchResult(
            InventoryLinkBatchResult(
                outcomes = requests.map { req ->
                    InventoryLinkBatchOutcome(request = req, linkId = UUID.randomUUID(), error = null)
                },
            ),
        ) { req, cause -> "${req.name}: ${cause?.message.orEmpty()}" }
        assertEquals(2, adapted.bulkResult.succeeded)
        assertEquals(0, adapted.bulkResult.failed)
        assertEquals(listOf("Field Notes", "Leather Jacket"), adapted.succeededNames)
    }
}
