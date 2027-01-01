package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class CallingCardUiComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val cardsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val emptyFolderId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val aliceId = UUID.fromString("11111111-0000-4000-8000-000000000001")
    private val bobId = UUID.fromString("11111111-0000-4000-8000-000000000002")

    private fun testHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        return app.host
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionFriends(session: ViewerSession, friends: List<Friend>) {
        val field = ViewerSession::class.java.getDeclaredField("_friends").apply { isAccessible = true }
        val flow = field.get(session) as MutableStateFlow<List<Friend>>
        flow.value = friends
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        val flow = field.get(session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    @Test
    fun offerSheetRendersCallingCardOfferAndRedactsSenderWhenRlvaHidesNames() {
        val host = testHost()
        val offer = PendingOffer.CallingCard(
            id = UUID.randomUUID(),
            fromName = "Alice Resident",
            text = "",
            fromId = aliceId,
        )
        host.rlvaEnabled.value = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfferSheetContent(
                    host = host,
                    offer = offer,
                    queueSize = 1,
                    isConnected = true,
                    disconnectedMsg = "Reconnecting",
                    reconnectingNotice = null,
                    onDisconnected = {},
                )
            }
        }

        composeRule.onNodeWithText("CALLING CARD OFFER").assertIsDisplayed()
        composeRule.onNodeWithText("Alice Resident offered you a calling card").assertIsDisplayed()
        composeRule.onNodeWithTag("offer_accept_button").assertIsDisplayed()
        composeRule.onNodeWithTag("offer_decline_button").assertIsDisplayed()
        composeRule.onNodeWithTag("offer_block_button").assertIsDisplayed()
    }

    @Test
    fun callingCardActionSheetExposesContactActionsAndOnlineStatus() {
        val host = testHost()
        setSessionState(host.session, ConnectionState.CONNECTED)
        setSessionFriends(
            host.session,
            listOf(Friend(id = aliceId, name = "Alice Resident", rightsGiven = 0, rightsHas = 0, online = true)),
        )

        val cardItem = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000001"),
            parentId = cardsFolderId,
            name = "Alice Resident",
            assetType = InventoryActionLogic.ASSET_CALLING_CARD,
            invType = 2,
            description = "",
            assetId = null,
            creatorId = aliceId,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                cardsFolderId to InventoryFolder(cardsFolderId, rootId, "Calling Cards", 2, 1),
            ),
            items = mapOf(cardsFolderId to listOf(cardItem)),
            loaded = setOf(rootId, cardsFolderId),
        )

        val triggered = mutableListOf<String>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(cardItem),
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                    onCallingCardViewProfile = { id, name -> triggered.add("profile:$id:$name") },
                    onCallingCardSendIm = { id, name -> triggered.add("im:$id:$name") },
                    onCallingCardOfferTeleport = { id, name -> triggered.add("offer_tp:$id:$name") },
                    onCallingCardRequestTeleport = { id, name -> triggered.add("req_tp:$id:$name") },
                )
            }
        }

        composeRule.onNodeWithTag("inventory_sheet_calling_card_status").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_sheet_header_meta").assertTextContains("Online", substring = true)

        composeRule.onNodeWithTag("inventory_sheet_calling_card_profile").performScrollTo().performClick()
        composeRule.onNodeWithTag("inventory_sheet_calling_card_im").performScrollTo().performClick()
        composeRule.onNodeWithTag("inventory_sheet_calling_card_offer_tp").performScrollTo().performClick()
        composeRule.onNodeWithTag("inventory_sheet_calling_card_request_tp").performScrollTo().performClick()

        assertEquals(
            listOf(
                "profile:$aliceId:Alice Resident",
                "im:$aliceId:Alice Resident",
                "offer_tp:$aliceId:Alice Resident",
                "req_tp:$aliceId:Alice Resident",
            ),
            triggered,
        )
    }

    @Test
    fun folderActionSheetExposesConferenceChatWhenFolderHasCallingCards() {
        val host = testHost()
        setSessionState(host.session, ConnectionState.CONNECTED)

        val folder = InventoryFolder(cardsFolderId, rootId, "Club Friends", -1, 1)
        val aliceCard = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cardsFolderId,
            name = "Alice",
            assetType = InventoryActionLogic.ASSET_CALLING_CARD,
            invType = 2,
            description = "",
            assetId = null,
            creatorId = aliceId,
        )
        val bobCard = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cardsFolderId,
            name = "Bob",
            assetType = InventoryActionLogic.ASSET_CALLING_CARD,
            invType = 2,
            description = "",
            assetId = null,
            creatorId = bobId,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                cardsFolderId to folder,
                emptyFolderId to InventoryFolder(emptyFolderId, rootId, "Empty", -1, 1),
            ),
            items = mapOf(cardsFolderId to listOf(aliceCard, bobCard)),
            loaded = setOf(rootId, cardsFolderId, emptyFolderId),
        )

        var conferenceParticipants: List<UUID>? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Folder(folder),
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                    onFolderConferenceChat = { _, ids -> conferenceParticipants = ids },
                )
            }
        }

        composeRule.onNodeWithTag("inventory_sheet_conference_chat").performScrollTo().performClick()
        assertEquals(listOf(aliceId, bobId), conferenceParticipants)
    }

    @Test
    fun itemRowShowsOnlineStatusIndicatorForFriendCallingCard() {
        val cardItem = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000010"),
            parentId = cardsFolderId,
            name = "Alice Resident",
            assetType = InventoryActionLogic.ASSET_CALLING_CARD,
            invType = 2,
            description = "",
            assetId = null,
            creatorId = aliceId,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                cardsFolderId to InventoryFolder(cardsFolderId, rootId, "Calling Cards", 2, 1),
            ),
            items = mapOf(cardsFolderId to listOf(cardItem)),
            loaded = setOf(rootId, cardsFolderId),
        )

        var tapped = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ItemRow(
                    item = cardItem,
                    inv = inv,
                    showLocation = false,
                    callingCardFriendOnline = true,
                    onPrimaryTap = { tapped = true },
                    onOpenActions = {},
                )
            }
        }

        composeRule.onNodeWithTag("inventory_calling_card_status_${cardItem.id}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Alice Resident").assertIsDisplayed().performClick()
        assertTrue(tapped)
    }
}
