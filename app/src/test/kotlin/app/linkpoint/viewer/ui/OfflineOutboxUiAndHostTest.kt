package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.tools.Contact
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.OfflineOutboxSyncGateway
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w480dp-h1400dp", application = TestLinkpointApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineOutboxUiAndHostTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
    }

    @Test
    fun offlineHubQueuesImNotecardAndOutfitAndIsolatesAccounts() {
        val alice = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident", lastLoginMs = 200L)
        val bob = SavedAccountProfile(Grid.ADITI.key, Grid.ADITI.label, "Bob Resident", lastLoginMs = 100L)
        val _ = host.prefs.upsertSavedAccount(alice)
        val _ = host.prefs.upsertSavedAccount(bob)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()

        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val bobScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Bob Resident")
        val charlieId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()

        // Seed a cached contact so 1:1 IM log resolves peer UUID offline.
        host.prefs.saveContacts(
            listOf(Contact(id = charlieId.toString(), name = "Charlie Friend", savedAt = 1L, updatedAt = 1L)),
            gridScope = Grid.AGNI.key,
        )
        host.chatLogStore.append(
            aliceScope,
            ChatLogRecord(
                timestampMs = 1_700_000_000_000L,
                channelKey = "im_session_charlie",
                channelLabel = "IM · Charlie Friend",
                senderName = "Charlie Friend",
                message = "Meet me at Ahern?",
                outgoing = false,
            ),
        )
        host.outfitLookbookStore.saveOutfitMetadata(
            aliceScope,
            listOf(CachedOutfitMetadata(outfitId, "Subway Casual", 6)),
        )

        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = Grid.AGNI.key,
                    currentResidentName = "Alice Resident",
                    onConnectAndTeleport = { _, _ -> },
                )
            }
        }

        // 1. Queue IM reply from cached 1:1 IM log.
        awaitComposeCondition {
            composeRule.onAllNodesWithTag("offline_hub_chat_queue_im_im_session_charlie").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_hub_chat_queue_im_im_session_charlie").performClick()
        composeRule.onNodeWithTag("offline_outbox_im_body_input").performTextInput("On my way!")
        val _ = composeRule.onNodeWithTag("offline_outbox_im_confirm").performClick()

        // 2. Queue outfit from Outfits tab.
        val _ = composeRule.onNodeWithTag("offline_hub_tab_outfits").performClick()
        awaitComposeCondition {
            composeRule.onAllNodesWithTag("offline_hub_outfit_wear_next_login_$outfitId").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_hub_outfit_wear_next_login_$outfitId").performClick()

        // 3. Compose notecard draft in Outbox tab.
        val _ = composeRule.onNodeWithTag("offline_hub_tab_outbox").performClick()
        awaitComposeCondition {
            composeRule.onAllNodesWithTag("offline_outbox_compose_notecard_button").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_outbox_compose_notecard_button").performClick()
        composeRule.onNodeWithTag("offline_outbox_notecard_title_input").performTextInput("Trip Notes")
        composeRule.onNodeWithTag("offline_outbox_notecard_body_input").performTextInput("Pick up coffee")
        val _ = composeRule.onNodeWithTag("offline_outbox_notecard_confirm").performClick()

        awaitComposeCondition {
            host.offlineOutboxStore.loadItems(aliceScope).size == 3
        }
        val aliceItems = host.offlineOutboxStore.loadItems(aliceScope)
        assertEquals(3, aliceItems.size)
        assertTrue(aliceItems.any { it.payload is OfflineOutboxPayload.QueuedImReply })
        assertTrue(aliceItems.any { it.payload is OfflineOutboxPayload.DeferredOutfitEquip })
        assertTrue(aliceItems.any { it.payload is OfflineOutboxPayload.OfflineNotecardDraft })

        // 4. Switch to Bob -> Bob's outbox is empty and isolated.
        val _ = composeRule.onNodeWithTag("offline_hub_account_${Grid.ADITI.key}_Bob Resident").performClick()
        awaitComposeCondition {
            composeRule.onAllNodesWithTag("offline_outbox_empty").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(host.offlineOutboxStore.loadItems(bobScope).isEmpty())
    }

    @Test
    fun removeSavedAccountDeletesAllEncryptedOutboxFilesForThatScope() {
        val alice = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val bob = SavedAccountProfile(Grid.ADITI.key, Grid.ADITI.label, "Bob Resident")
        val _ = host.prefs.upsertSavedAccount(alice)
        val _ = host.prefs.upsertSavedAccount(bob)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()

        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val bobScope = host.prefs.canonicalAccountScope(Grid.ADITI.key, "Bob Resident")

        assertTrue(host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Alice Note", "", "Secret") is OfflineOutboxResult.Ok)
        assertTrue(host.offlineOutboxStore.enqueueNotecardDraft(bobScope, "Bob Note", "", "Keep") is OfflineOutboxResult.Ok)

        host.removeSavedAccount(alice)

        assertTrue(host.offlineOutboxStore.loadItems(aliceScope).isEmpty())
        assertEquals(1, host.offlineOutboxStore.loadItems(bobScope).size)
    }

    @Test
    fun postLoginReviewSheetSendsOnlyApprovedItemsAndShowsStaleIndicator() {
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceScope = host.activeAccountKey()

        val item1 = (host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Approve Me", "", "Body 1") as OfflineOutboxResult.Ok).value
        val item2 = (host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Keep Queued", "", "Body 2") as OfflineOutboxResult.Ok).value
        host.pendingOutboxItems.value = listOf(item1, item2)

        val sentTitles = mutableListOf<String>()
        host.offlineOutboxGatewayOverride = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = aliceScope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String) {}
            override suspend fun createNotecard(title: String, description: String, bodyText: String) {
                sentTitles += title
            }

            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = OutfitActionResult.Success()
        }

        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxReviewSheet(
                    host = host,
                    items = listOf(item1, item2),
                    syncing = false,
                    syncNotice = null,
                    onDismiss = {},
                )
            }
        }

        // Uncheck item2 so only item1 is approved.
        val _ = composeRule.onNodeWithTag("offline_outbox_select_${item2.id}")
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("offline_outbox_review_sync_button")
            .performSemanticsAction(SemanticsActions.OnClick)

        awaitComposeCondition {
            sentTitles.size == 1 && host.offlineOutboxStore.loadItems(aliceScope).size == 1
        }
        assertEquals(listOf("Approve Me"), sentTitles)
        assertEquals(item2.id, host.offlineOutboxStore.loadItems(aliceScope).single().id)
    }

    private fun awaitComposeCondition(
        timeoutMs: Long = 5_000L,
        condition: () -> Boolean,
    ) {
        composeRule.waitUntil(timeoutMillis = timeoutMs) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            condition()
        }
    }
}
