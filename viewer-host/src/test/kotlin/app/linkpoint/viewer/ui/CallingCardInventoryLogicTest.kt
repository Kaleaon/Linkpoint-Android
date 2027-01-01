package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class CallingCardInventoryLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val cardsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val trashFolderId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val aliceId = UUID.fromString("11111111-0000-4000-8000-000000000001")
    private val bobId = UUID.fromString("11111111-0000-4000-8000-000000000002")
    private val selfId = UUID.fromString("11111111-0000-4000-8000-000000000099")

    private fun callingCard(
        id: UUID,
        parentId: UUID,
        name: String,
        creatorId: UUID,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = InventoryActionLogic.ASSET_CALLING_CARD,
        invType = 2,
        description = "",
        assetId = null,
        creatorId = creatorId,
    )

    @Test
    fun assetTypeFilterChipsIncludeCallingCard() {
        assertEquals(2, InventoryActionLogic.ASSET_CALLING_CARD)
        assertTrue(
            InventoryActionLogic.ASSET_TYPE_FILTER_CHIPS.any {
                it.assetType == InventoryActionLogic.ASSET_CALLING_CARD
            },
        )
    }

    @Test
    fun callingCardPrimaryTapDecisionOpensProfileWhenValidAndFallsBackInTrashOrNullCreator() {
        val validCard = callingCard(
            id = UUID.fromString("20000000-0000-4000-8000-000000000001"),
            parentId = cardsFolderId,
            name = "Alice Resident",
            creatorId = aliceId,
        )
        val nullCreatorCard = callingCard(
            id = UUID.fromString("20000000-0000-4000-8000-000000000002"),
            parentId = cardsFolderId,
            name = "Orphan Card",
            creatorId = Messages.NULL_UUID,
        )
        val trashedCard = callingCard(
            id = UUID.fromString("20000000-0000-4000-8000-000000000003"),
            parentId = trashFolderId,
            name = "Trashed Bob",
            creatorId = bobId,
        )
        val linkToValidCard = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000004"),
            parentId = cardsFolderId,
            name = "Alice Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 2,
            description = "",
            assetId = validCard.id,
        )

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                cardsFolderId to InventoryFolder(cardsFolderId, rootId, "Calling Cards", 2, 1),
                trashFolderId to InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
            ),
            items = mapOf(
                cardsFolderId to listOf(validCard, nullCreatorCard, linkToValidCard),
                trashFolderId to listOf(trashedCard),
            ),
            loaded = setOf(rootId, cardsFolderId, trashFolderId),
        )

        assertEquals(InventoryPrimaryTapDecision.OPEN_CALLING_CARD_PROFILE, InventoryActionLogic.primaryTapDecision(validCard))
        assertEquals(InventoryPrimaryTapDecision.OPEN_CALLING_CARD_PROFILE, InventoryActionLogic.primaryTapDecision(state, validCard))
        assertEquals(InventoryPrimaryTapDecision.OPEN_CALLING_CARD_PROFILE, InventoryActionLogic.primaryTapDecision(state, linkToValidCard))
        assertEquals(aliceId, InventoryActionLogic.callingCardRecipientId(state, validCard))
        assertEquals(aliceId, InventoryActionLogic.callingCardRecipientId(state, linkToValidCard))

        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(nullCreatorCard))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, nullCreatorCard))
        assertNull(InventoryActionLogic.callingCardRecipientId(state, nullCreatorCard))

        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, trashedCard))
        assertNull(InventoryActionLogic.callingCardRecipientId(state, trashedCard))
    }

    @Test
    fun callingCardConferenceParticipantIdsDeduplicatesExcludesSelfAndExcludesTrash() {
        val aliceCard1 = callingCard(UUID.randomUUID(), cardsFolderId, "Alice", aliceId)
        val aliceCard2 = callingCard(UUID.randomUUID(), cardsFolderId, "Alice Duplicate", aliceId)
        val bobCard = callingCard(UUID.randomUUID(), cardsFolderId, "Bob", bobId)
        val selfCard = callingCard(UUID.randomUUID(), cardsFolderId, "Self", selfId)
        val nullCard = callingCard(UUID.randomUUID(), cardsFolderId, "Empty", Messages.NULL_UUID)
        val trashedCard = callingCard(UUID.randomUUID(), trashFolderId, "Trashed Alice", aliceId)

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                cardsFolderId to InventoryFolder(cardsFolderId, rootId, "Calling Cards", 2, 1),
                trashFolderId to InventoryFolder(trashFolderId, rootId, "Trash", 14, 1),
            ),
            items = mapOf(
                cardsFolderId to listOf(aliceCard1, aliceCard2, bobCard, selfCard, nullCard),
                trashFolderId to listOf(trashedCard),
            ),
            loaded = setOf(rootId, cardsFolderId, trashFolderId),
        )

        assertEquals(
            listOf(aliceId, bobId),
            InventoryActionLogic.callingCardConferenceParticipantIds(state, cardsFolderId, selfId = selfId),
        )
        assertTrue(
            InventoryActionLogic.callingCardConferenceParticipantIds(state, trashFolderId, selfId = selfId).isEmpty(),
        )
    }
}
