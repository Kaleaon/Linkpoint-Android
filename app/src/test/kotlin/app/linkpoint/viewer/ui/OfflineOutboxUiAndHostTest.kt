package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.tools.Contact
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.OfflineOutboxItem
import app.linkpoint.viewer.data.OfflineOutboxItemStatus
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.OfflineOutboxSyncFailureCode
import app.linkpoint.viewer.data.OfflineOutboxSyncGateway
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.saveContacts
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.validateStudioBuildSyncTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.security.KeyStoreException
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineOutboxUiAndHostTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val _ = composeRule.onNodeWithTag("offline_hub_tab_outbox").performScrollTo().performClick()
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
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult = SessionActionResult.Executed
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

    @Test
    fun moreHubShowsPendingOutboxEntryAfterBannerDismissAndOpensReviewSheet() {
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceScope = host.activeAccountKey()

        val item1 = (host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Note 1", "", "Body 1") as OfflineOutboxResult.Ok).value
        val item2 = (host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Note 2", "", "Body 2") as OfflineOutboxResult.Ok).value
        host.pendingOutboxItems.value = listOf(item1, item2)
        host.outboxReviewBannerVisible.value = true
        host.dismissOutboxReviewBanner()
        assertFalse(host.outboxReviewBannerVisible.value)
        assertFalse(host.outboxReviewSheetOpen.value)

        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                MoreScreen(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_item_offline_outbox"))
        val _ = composeRule.onNodeWithTag("more_item_offline_outbox").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_item_offline_outbox_badge", useUnmergedTree = true).assertIsDisplayed()
        val outboxNodeConfig = composeRule.onNodeWithTag("more_item_offline_outbox").fetchSemanticsNode().config
        assertNull(outboxNodeConfig.getOrNull(SemanticsProperties.StateDescription))
        val outboxMergedText = outboxNodeConfig.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertFalse(
            "Expected Offline Outbox merged text not to include bare badge count '2'",
            "2" in outboxMergedText,
        )
        assertTrue(
            "Expected Offline Outbox subtitle to announce queued item count",
            app.resources.getQuantityString(R.plurals.offline_outbox_banner_subtitle, 2, 2) in outboxMergedText,
        )

        val _ = composeRule.onNodeWithTag("more_item_offline_outbox").performClick()
        assertTrue(host.outboxReviewSheetOpen.value)
    }

    @Test
    fun offlineOutboxTabDiscardShowsUndoSnackbarAndRestoresExactItem() {
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val original = (host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Keep Me", "Desc", "Important text") as OfflineOutboxResult.Ok).value
        val account = OfflineHubAccountOption(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Alice Resident",
            canonicalScope = aliceScope,
            legacyAccountKey = aliceScope,
        )

        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxTab(host = host, account = account)
            }
        }

        awaitComposeCondition {
            composeRule.onAllNodesWithTag("offline_outbox_discard_${original.id}").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_outbox_discard_${original.id}").performClick()

        awaitComposeCondition {
            host.offlineOutboxStore.loadItems(aliceScope).isEmpty() &&
                composeRule.onAllNodesWithTag("undo_snackbar_action").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("undo_snackbar_action").performClick()

        awaitComposeCondition {
            host.offlineOutboxStore.loadItems(aliceScope).size == 1
        }
        val restored = host.offlineOutboxStore.loadItems(aliceScope).single()
        assertEquals(original, restored)
    }

    @Test
    fun reviewSheetDiscardRequiresConfirmDestructiveDialogBeforeDeleting() {
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceScope = host.activeAccountKey()

        val item = (host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Protected Draft", "", "Body") as OfflineOutboxResult.Ok).value
        host.pendingOutboxItems.value = listOf(item)

        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxReviewSheet(
                    host = host,
                    items = listOf(item),
                    syncing = false,
                    syncNotice = null,
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_outbox_discard_${item.id}")
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("offline_outbox_discard_confirm_button").assertIsDisplayed()
        assertEquals(1, host.offlineOutboxStore.loadItems(aliceScope).size)

        // Cancel keeps the item intact.
        val _ = composeRule.onNodeWithTag("offline_outbox_discard_cancel_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, host.offlineOutboxStore.loadItems(aliceScope).size)

        // Confirm deletes the item.
        val _ = composeRule.onNodeWithTag("offline_outbox_discard_${item.id}")
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("offline_outbox_discard_confirm_button")
            .performSemanticsAction(SemanticsActions.OnClick)

        awaitComposeCondition {
            host.offlineOutboxStore.loadItems(aliceScope).isEmpty()
        }
    }

    @Test
    fun reviewSheetPreservesDeselectionsAcrossStateRestoration() {
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceScope = host.activeAccountKey()

        val item1 = (host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Send Me", "", "Body 1") as OfflineOutboxResult.Ok).value
        val item2 = (host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Exclude Me", "", "Body 2") as OfflineOutboxResult.Ok).value
        val items = listOf(item1, item2)

        val restorationTester = StateRestorationTester(composeRule)
        val palette = Palettes.byKey(host.palette.value)
        restorationTester.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxReviewSheet(
                    host = host,
                    items = items,
                    syncing = false,
                    syncNotice = null,
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_outbox_select_${item1.id}").assertIsOn()
        val _ = composeRule.onNodeWithTag("offline_outbox_select_${item2.id}").assertIsOn()

        // Deselect item2, then simulate configuration change / state restoration.
        val _ = composeRule.onNodeWithTag("offline_outbox_select_${item2.id}")
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("offline_outbox_select_${item2.id}").assertIsOff()

        restorationTester.emulateSavedInstanceStateRestore()

        val _ = composeRule.onNodeWithTag("offline_outbox_select_${item1.id}").assertIsOn()
        val _ = composeRule.onNodeWithTag("offline_outbox_select_${item2.id}").assertIsOff()
    }

    @Test
    fun offlineOutboxTabDisablesComposeWhenEncryptionUnavailable() {
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val brokenDir = File(app.cacheDir, "outbox_broken_${UUID.randomUUID()}")
        val scopeDir = File(brokenDir, OfflineOutboxStore.sanitizeScope(aliceScope)).apply { mkdirs() }
        File(scopeDir, "outbox.enc").writeBytes(ByteArray(32) { 1 })
        val previousStore = host.offlineOutboxStore
        host.offlineOutboxStore = OfflineOutboxStore(
            rootDir = brokenDir,
            keyProvider = { throw KeyStoreException("Keystore unavailable") },
        )
        try {
            val account = OfflineHubAccountOption(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                residentName = "Alice Resident",
                canonicalScope = aliceScope,
                legacyAccountKey = aliceScope,
            )
            val palette = Palettes.byKey(host.palette.value)
            composeRule.setContent {
                LinkpointTheme(palette = palette) {
                    OfflineOutboxTab(host = host, account = account)
                }
            }

            awaitComposeCondition {
                composeRule.onAllNodesWithTag("offline_outbox_encryption_error").fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("offline_outbox_encryption_error").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_outbox_compose_notecard_button").assertIsNotEnabled()
        } finally {
            host.offlineOutboxStore = previousStore
            val _ = brokenDir.deleteRecursively()
        }
    }

    @Test
    fun syncNoticesUseLocalizedPluralsAndCardsRenderTypedErrorWithoutRawExceptionText() {
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceScope = host.activeAccountKey()

        val okItem = (host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Succeeds", "", "Body 1") as OfflineOutboxResult.Ok).value
        val failItem = (host.offlineOutboxStore.enqueueNotecardDraft(aliceScope, "Fails", "", "Body 2") as OfflineOutboxResult.Ok).value
        host.pendingOutboxItems.value = listOf(okItem, failItem)

        val rawExceptionText = "RAW_INTERNAL_SOCKET_ERROR_XYZ"
        host.offlineOutboxGatewayOverride = object : OfflineOutboxSyncGateway {
            override fun isConnected(): Boolean = true
            override fun currentAccountScope(): String = aliceScope
            override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String): SessionActionResult = SessionActionResult.Executed
            override suspend fun createNotecard(title: String, description: String, bodyText: String) {
                if (title == "Fails") {
                    throw IOException(rawExceptionText)
                }
            }

            override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = OutfitActionResult.Success()
        }

        host.syncApprovedOutboxItems(setOf(okItem.id, failItem.id))
        awaitComposeCondition {
            !host.outboxSyncing.value && host.outboxSyncNotice.value != null
        }

        val notice = host.outboxSyncNotice.value
        assertNotNull(notice)
        assertFalse("Sync notice must not contain '(s)' suffix: $notice", notice!!.contains("(s)"))
        assertEquals("Synced 1 item; 1 failed and remains in outbox.", notice)

        val failedRemaining = host.offlineOutboxStore.loadItems(aliceScope).single()
        assertEquals(OfflineOutboxItemStatus.FAILED, failedRemaining.status)
        assertEquals(OfflineOutboxSyncFailureCode.NETWORK_ERROR, failedRemaining.lastErrorCode)

        val expectedLocalizedError = app.getString(R.string.offline_outbox_sync_error_network)
        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxItemCard(
                    item = failedRemaining,
                    selectable = false,
                    selected = false,
                    enabled = true,
                    onToggleSelected = null,
                    onEdit = {},
                    onDiscard = {},
                    onRetry = null,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_outbox_error_${failedRemaining.id}")
            .assertTextEquals(expectedLocalizedError)
        assertTrue(composeRule.onAllNodesWithText(rawExceptionText, substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun bulkSelectionCheckboxExposesItemTitleAndBlankFallbackContentDescription() {
        val imItem = OfflineOutboxItem(
            id = "im-1",
            accountScope = "agni:alice",
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            status = OfflineOutboxItemStatus.PENDING,
            payload = OfflineOutboxPayload.QueuedImReply(
                peerId = UUID.randomUUID().toString(),
                peerDisplayName = "Charlie Friend",
                messageBody = "See you soon",
            ),
        )
        val notecardItem = OfflineOutboxItem(
            id = "note-1",
            accountScope = "agni:alice",
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            status = OfflineOutboxItemStatus.PENDING,
            payload = OfflineOutboxPayload.OfflineNotecardDraft(
                title = "Trip Notes",
                description = "",
                bodyText = "Bring snacks",
            ),
        )
        val blankOutfitItem = OfflineOutboxItem(
            id = "outfit-blank",
            accountScope = "agni:alice",
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            status = OfflineOutboxItemStatus.PENDING,
            payload = OfflineOutboxPayload.DeferredOutfitEquip(
                folderId = UUID.randomUUID().toString(),
                outfitTitle = "   ",
                replace = true,
            ),
        )

        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                Column {
                    listOf(imItem, notecardItem, blankOutfitItem).forEach { item ->
                        OfflineOutboxItemCard(
                            item = item,
                            selectable = true,
                            selected = true,
                            enabled = true,
                            onToggleSelected = {},
                            onEdit = {},
                            onDiscard = {},
                            onRetry = null,
                        )
                    }
                }
            }
        }

        val imCheckbox = composeRule.onNodeWithTag("offline_outbox_select_im-1").fetchSemanticsNode()
        assertEquals(Role.Checkbox, imCheckbox.config.getOrNull(SemanticsProperties.Role))
        val imTitle = app.getString(R.string.offline_outbox_item_im_title, "Charlie Friend")
        assertEquals(
            listOf(app.getString(R.string.offline_outbox_select_item_cd, imTitle)),
            imCheckbox.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val noteCheckbox = composeRule.onNodeWithTag("offline_outbox_select_note-1").fetchSemanticsNode()
        val noteTitle = app.getString(R.string.offline_outbox_item_notecard_title, "Trip Notes")
        assertEquals(
            listOf(app.getString(R.string.offline_outbox_select_item_cd, noteTitle)),
            noteCheckbox.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val blankCheckbox = composeRule.onNodeWithTag("offline_outbox_select_outfit-blank").fetchSemanticsNode()
        assertEquals(
            listOf(app.getString(R.string.offline_outbox_select_item_fallback_cd)),
            blankCheckbox.config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun imReplyDialogExposesFieldErrorAndAssertiveLiveRegionWithoutDuplicateErrorText() {
        val errorText = "Secure Keystore encryption is unavailable."
        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxImReplyDialog(
                    recipientName = "Charlie Friend",
                    initialBody = "Hello there",
                    isEditing = false,
                    onDismiss = {},
                    onSave = { _, onError -> onError(errorText) },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_outbox_im_confirm").performClick()

        val inputNode = composeRule.onNodeWithTag("offline_outbox_im_body_input").fetchSemanticsNode()
        assertEquals(errorText, inputNode.config.getOrNull(SemanticsProperties.Error))

        val errorNode = composeRule.onNodeWithTag("offline_outbox_im_error").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Assertive, errorNode.config.getOrNull(SemanticsProperties.LiveRegion))
        assertEquals(1, composeRule.onAllNodesWithText(errorText).fetchSemanticsNodes().size)
    }

    @Test
    fun notecardDialogExposesLimitFieldErrorAndAssertiveLiveRegions() {
        val oversizedBody = "a".repeat(NotecardParser.MAX_NOTECARD_BODY_BYTES + 1)
        val expectedLimitError = app.getString(
            R.string.offline_outbox_notecard_too_large,
            NotecardParser.MAX_NOTECARD_BODY_BYTES,
        )
        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxNotecardDialog(
                    initialTitle = "Long Note",
                    initialDescription = "",
                    initialBody = oversizedBody,
                    isEditing = false,
                    onDismiss = {},
                    onSave = { _, _, _, _ -> },
                )
            }
        }

        val bodyInputNode = composeRule.onNodeWithTag("offline_outbox_notecard_body_input").fetchSemanticsNode()
        assertEquals(expectedLimitError, bodyInputNode.config.getOrNull(SemanticsProperties.Error))

        val limitErrorNode = composeRule.onNodeWithTag("offline_outbox_notecard_limit_error").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Assertive, limitErrorNode.config.getOrNull(SemanticsProperties.LiveRegion))
        assertEquals(1, composeRule.onAllNodesWithText(expectedLimitError).fetchSemanticsNodes().size)
    }

    @Test
    fun notecardDialogSaveErrorExposesAssertiveLiveRegion() {
        val saveError = "Outbox limit reached."
        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxNotecardDialog(
                    initialTitle = "Short Note",
                    initialDescription = "",
                    initialBody = "Body text",
                    isEditing = false,
                    onDismiss = {},
                    onSave = { _, _, _, onError -> onError(saveError) },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_outbox_notecard_confirm").performClick()

        val errorNode = composeRule.onNodeWithTag("offline_outbox_notecard_error").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Assertive, errorNode.config.getOrNull(SemanticsProperties.LiveRegion))
        val _ = composeRule.onNodeWithTag("offline_outbox_notecard_error").assertIsDisplayed()
    }

    @Test
    fun outfitEditDialogSaveErrorExposesAssertiveLiveRegion() {
        val saveError = "Could not update outfit mode."
        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxOutfitEditDialog(
                    outfitTitle = "Subway Casual",
                    initialReplace = true,
                    onDismiss = {},
                    onSave = { _, onError -> onError(saveError) },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_outbox_outfit_confirm").performClick()

        val errorNode = composeRule.onNodeWithTag("offline_outbox_outfit_error").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Assertive, errorNode.config.getOrNull(SemanticsProperties.LiveRegion))
        val _ = composeRule.onNodeWithTag("offline_outbox_outfit_error").assertIsDisplayed()
    }

    @Test
    fun offlineOutboxTabDiscardStudioBuildPreservesFileOnUndoAndDeletesOnDismiss() {
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val stagedFile = host.offlineOutboxStore.stageStudioBuild(
            accountScope = aliceScope,
            projectId = "proj-ui-undo",
            enqueueId = "ui-1",
        ) { out ->
            out.write("ui-undo-pfs-bytes".toByteArray())
        }
        val original = (
            host.offlineOutboxStore.enqueueStudioBuildSync(
                accountScope = aliceScope,
                projectId = "proj-ui-undo",
                projectName = "UI Undo Tower",
                pfsFilePath = stagedFile.absolutePath,
            ) as OfflineOutboxResult.Ok
            ).value
        val account = OfflineHubAccountOption(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Alice Resident",
            canonicalScope = aliceScope,
            legacyAccountKey = aliceScope,
        )
        val snackHostState = SnackbarHostState()
        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackHostState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        OfflineOutboxTab(host = host, account = account)
                        LinkpointSnackbarHost(
                            hostState = snackHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        // 1. Discard -> Undo restores entry and keeps staged .pfs file readable.
        awaitComposeCondition {
            composeRule.onAllNodesWithTag("offline_outbox_discard_${original.id}").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_outbox_discard_${original.id}").performClick()
        awaitComposeCondition {
            host.offlineOutboxStore.loadItems(aliceScope).isEmpty() &&
                composeRule.onAllNodesWithTag("undo_snackbar_action").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue("Staged .pfs file must stay on disk while Undo snackbar is visible", stagedFile.isFile)
        val _ = composeRule.onNodeWithTag("undo_snackbar_action").performClick()
        awaitComposeCondition {
            host.offlineOutboxStore.loadItems(aliceScope).size == 1
        }
        assertTrue(stagedFile.isFile)
        assertEquals("ui-undo-pfs-bytes", stagedFile.readText())

        // 2. Discard -> dismiss snackbar without Undo deletes staged .pfs file.
        awaitComposeCondition {
            composeRule.onAllNodesWithTag("offline_outbox_discard_${original.id}").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_outbox_discard_${original.id}").performClick()
        awaitComposeCondition {
            host.offlineOutboxStore.loadItems(aliceScope).isEmpty() &&
                snackHostState.currentSnackbarData != null
        }
        composeRule.runOnIdle {
            snackHostState.currentSnackbarData?.dismiss()
        }
        awaitComposeCondition {
            !stagedFile.exists()
        }
        assertFalse(stagedFile.exists())
    }

    @Test
    fun confirmedDiscardPendingOutboxStudioBuildDeletesStagedPfsFile() {
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceScope = host.activeAccountKey()
        val stagedFile = host.offlineOutboxStore.stageStudioBuild(
            accountScope = aliceScope,
            projectId = "proj-confirm-discard",
            enqueueId = "confirm-1",
        ) { out ->
            out.write("confirm-discard-pfs".toByteArray())
        }
        val item = (
            host.offlineOutboxStore.enqueueStudioBuildSync(
                accountScope = aliceScope,
                projectId = "proj-confirm-discard",
                projectName = "Confirm Discard Build",
                pfsFilePath = stagedFile.absolutePath,
            ) as OfflineOutboxResult.Ok
            ).value

        host.discardPendingOutboxItem(item.id)
        awaitComposeCondition {
            host.offlineOutboxStore.loadItems(aliceScope).isEmpty() && !stagedFile.exists()
        }
        assertFalse(stagedFile.exists())
    }

    @Test
    fun studioBuildEditDialogPreservesSkipConflictsShowsQuotedFeeAndUpdatesTargetRegion() {
        val payload = OfflineOutboxPayload.DeferredStudioBuildSync(
            projectId = "proj-skip-1",
            projectName = "Sky Plaza",
            pfsFilePath = "/tmp/sky_plaza.pfs",
            targetRegionName = "Ahern",
            targetRegionHandle = 99L,
            targetParcelName = "Welcome Area",
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 10,
            conflictResolution = StudioBuildConflictResolution.SKIP_CONFLICTS,
        )
        var savedUpload: Boolean? = null
        var savedFeeCap: Int? = null
        var savedResolution: StudioBuildConflictResolution? = null
        var savedRegion: String? = null
        var savedAllowInPlace: Boolean? = null

        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxStudioBuildEditDialog(
                    payload = payload,
                    quotedUploadFeeLinden = 50,
                    onDismiss = {},
                    onSave = { upload, feeCap, resolution, regionName, allowInPlace, _ ->
                        savedUpload = upload
                        savedFeeCap = feeCap
                        savedResolution = resolution
                        savedRegion = regionName
                        savedAllowInPlace = allowInPlace
                    },
                )
            }
        }

        // Quoted fee hint is shown and fee cap is pre-filled with the quoted amount.
        val _ = composeRule.onNodeWithTag("offline_outbox_build_quoted_fee_hint")
            .assertIsDisplayed()
            .assertTextContains("50", substring = true)
        val _ = composeRule.onNodeWithTag("offline_outbox_build_fee_cap_input")
            .assertTextContains("50", substring = true)

        // All 3 conflict policy chips are rendered with 48dp touch targets and SKIP_CONFLICTS selected.
        for (policy in StudioBuildConflictResolution.entries) {
            val _ = composeRule.onNodeWithTag("offline_outbox_build_conflict_${policy.name.lowercase()}")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        }
        val _ = composeRule.onNodeWithTag("offline_outbox_build_conflict_skip_conflicts").assertIsSelected()

        // Enable in-place updates toggle and update targetRegionName.
        val _ = composeRule.onNodeWithTag("offline_outbox_build_allow_in_place_switch")
            .assertIsDisplayed()
            .performClick()
        val regionInput = composeRule.onNodeWithTag("offline_outbox_build_target_region_input")
        regionInput.performTextClearance()
        regionInput.performTextInput("Morris")
        val _ = composeRule.onNodeWithTag("offline_outbox_build_confirm").performClick()

        assertEquals(true, savedUpload)
        assertEquals(50, savedFeeCap)
        assertEquals(StudioBuildConflictResolution.SKIP_CONFLICTS, savedResolution)
        assertEquals("Morris", savedRegion)
        assertEquals(true, savedAllowInPlace)
    }

    @Test
    fun outboxItemCardRendersQuotedFeeAndParcelMismatchErrors() {
        val feeItem = OfflineOutboxItem(
            id = "build-fee-1",
            accountScope = "agni_builder",
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            status = OfflineOutboxItemStatus.FAILED,
            lastErrorCode = OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED,
            lastQuotedUploadFeeLinden = 80,
            payload = OfflineOutboxPayload.DeferredStudioBuildSync(
                projectId = "p1",
                projectName = "Market Hall",
                pfsFilePath = "/tmp/market.pfs",
                targetRegionName = "Ahern",
            ),
        )
        val parcelItem = OfflineOutboxItem(
            id = "build-parcel-1",
            accountScope = "agni_builder",
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            status = OfflineOutboxItemStatus.FAILED,
            lastErrorCode = OfflineOutboxSyncFailureCode.BUILD_PARCEL_MISMATCH,
            payload = OfflineOutboxPayload.DeferredStudioBuildSync(
                projectId = "p2",
                projectName = "Garden Gazebo",
                pfsFilePath = "/tmp/gazebo.pfs",
                targetRegionName = "Ahern",
                targetParcelName = "North Lawn",
            ),
        )
        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                Column {
                    OfflineOutboxItemCard(
                        item = feeItem,
                        selectable = false,
                        selected = false,
                        enabled = true,
                        onToggleSelected = null,
                        onEdit = {},
                        onDiscard = {},
                        onRetry = null,
                    )
                    OfflineOutboxItemCard(
                        item = parcelItem,
                        selectable = false,
                        selected = false,
                        enabled = true,
                        onToggleSelected = null,
                        onEdit = {},
                        onDiscard = {},
                        onRetry = null,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("offline_outbox_error_build-fee-1")
            .assertIsDisplayed()
            .assertTextContains("80", substring = true)
        val _ = composeRule.onNodeWithTag("offline_outbox_error_build-parcel-1")
            .assertIsDisplayed()
            .assertTextEquals(app.getString(R.string.offline_outbox_sync_error_build_parcel_mismatch))
    }

    @Test
    fun outboxItemCardRendersBuildLinksetWarningsError() {
        val linksetWarningItem = OfflineOutboxItem(
            id = "build-linkset-warn-1",
            accountScope = "agni_builder",
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            status = OfflineOutboxItemStatus.FAILED,
            lastErrorCode = OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS,
            payload = OfflineOutboxPayload.DeferredStudioBuildSync(
                projectId = "p3",
                projectName = "Timber Bridge",
                pfsFilePath = "/tmp/bridge.pfs",
                targetRegionName = "Ahern",
            ),
        )
        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxItemCard(
                    item = linksetWarningItem,
                    selectable = false,
                    selected = false,
                    enabled = true,
                    onToggleSelected = null,
                    onEdit = {},
                    onDiscard = {},
                    onRetry = null,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_outbox_error_build-linkset-warn-1")
            .assertIsDisplayed()
            .assertTextEquals(app.getString(R.string.offline_outbox_sync_error_build_linkset_warnings))
    }

    @Test
    fun outboxItemCardRendersBuildInPlaceApprovalRequiredError() {
        val approvalItem = OfflineOutboxItem(
            id = "build-inplace-approval-1",
            accountScope = "agni_builder",
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            status = OfflineOutboxItemStatus.FAILED,
            lastErrorCode = OfflineOutboxSyncFailureCode.BUILD_IN_PLACE_UPDATE_APPROVAL_REQUIRED,
            payload = OfflineOutboxPayload.DeferredStudioBuildSync(
                projectId = "p4",
                projectName = "Harbor Lighthouse",
                pfsFilePath = "/tmp/lighthouse.pfs",
                targetRegionName = "Ahern",
            ),
        )
        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                OfflineOutboxItemCard(
                    item = approvalItem,
                    selectable = false,
                    selected = false,
                    enabled = true,
                    onToggleSelected = null,
                    onEdit = {},
                    onDiscard = {},
                    onRetry = null,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_outbox_error_build-inplace-approval-1")
            .assertIsDisplayed()
            .assertTextEquals(app.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_in_place_approval_required))
    }

    @Test
    fun outboxItemCardRendersBuildLinksetLimitAndDistanceExceededErrors() {
        val limitItem = OfflineOutboxItem(
            id = "build-linkset-limit-1",
            accountScope = "agni_builder",
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            status = OfflineOutboxItemStatus.FAILED,
            lastErrorCode = OfflineOutboxSyncFailureCode.BUILD_LINKSET_LIMIT_EXCEEDED,
            payload = OfflineOutboxPayload.DeferredStudioBuildSync(
                projectId = "p5",
                projectName = "Mega Tower",
                pfsFilePath = "/tmp/mega.pfs",
                targetRegionName = "Ahern",
            ),
        )
        val distanceItem = OfflineOutboxItem(
            id = "build-linkset-distance-1",
            accountScope = "agni_builder",
            createdAtMs = 1_700_000_000_000L,
            updatedAtMs = 1_700_000_000_000L,
            status = OfflineOutboxItemStatus.FAILED,
            lastErrorCode = OfflineOutboxSyncFailureCode.BUILD_LINKSET_DISTANCE_EXCEEDED,
            payload = OfflineOutboxPayload.DeferredStudioBuildSync(
                projectId = "p6",
                projectName = "Long Bridge",
                pfsFilePath = "/tmp/long.pfs",
                targetRegionName = "Ahern",
            ),
        )
        val palette = Palettes.byKey(host.palette.value)
        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                Column {
                    OfflineOutboxItemCard(
                        item = limitItem,
                        selectable = false,
                        selected = false,
                        enabled = true,
                        onToggleSelected = null,
                        onEdit = {},
                        onDiscard = {},
                        onRetry = null,
                    )
                    OfflineOutboxItemCard(
                        item = distanceItem,
                        selectable = false,
                        selected = false,
                        enabled = true,
                        onToggleSelected = null,
                        onEdit = {},
                        onDiscard = {},
                        onRetry = null,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("offline_outbox_error_build-linkset-limit-1")
            .assertIsDisplayed()
            .assertTextEquals(app.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_linkset_limit_exceeded))
        val _ = composeRule.onNodeWithTag("offline_outbox_error_build-linkset-distance-1")
            .assertIsDisplayed()
            .assertTextEquals(app.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_linkset_distance_exceeded))
    }

    @Test
    fun updatePendingOutboxStudioBuildPersistsAllowInPlaceAndClearsProvenanceOnlyOnRegionChange() {
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val item = (
            host.queueOfflineStudioBuildSync(
                projectId = "proj-inplace-host",
                projectName = "Tower",
                targetRegionName = "Ahern",
                manifestProvenanceToken = "tok-origin-1",
                allowInPlaceUpdates = false,
            ) { out ->
                out.write("tower-pfs".toByteArray())
            } as OfflineOutboxResult.Ok
            ).value

        // Editing allowInPlaceUpdates without changing region preserves manifestProvenanceToken.
        val sameRegion = host.updatePendingOutboxStudioBuild(
            itemId = item.id,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 20,
            conflictResolution = StudioBuildConflictResolution.SKIP_CONFLICTS,
            targetRegionName = "Ahern",
            updateTargetRegion = true,
            allowInPlaceUpdates = true,
        )
        assertTrue(sameRegion is OfflineOutboxResult.Ok)
        val afterSameRegion = host.pendingOutboxItems.value.single { it.id == item.id }
            .payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertTrue(afterSameRegion.allowInPlaceUpdates)
        assertEquals("tok-origin-1", afterSameRegion.manifestProvenanceToken)

        // Changing region clears manifestProvenanceToken while keeping allowInPlaceUpdates.
        val changedRegion = host.updatePendingOutboxStudioBuild(
            itemId = item.id,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 20,
            conflictResolution = StudioBuildConflictResolution.SKIP_CONFLICTS,
            targetRegionName = "Morris",
            updateTargetRegion = true,
            allowInPlaceUpdates = true,
        )
        assertTrue(changedRegion is OfflineOutboxResult.Ok)
        val afterChangedRegion = host.pendingOutboxItems.value.single { it.id == item.id }
            .payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertTrue(afterChangedRegion.allowInPlaceUpdates)
        assertNull(afterChangedRegion.manifestProvenanceToken)
    }

    @Test
    fun validateStudioBuildSyncTargetEnforcesParcelNameAndHostUpdateClearsStaleTarget() {
        val payload = OfflineOutboxPayload.DeferredStudioBuildSync(
            projectId = "proj-parcel",
            projectName = "Dock",
            pfsFilePath = "/tmp/dock.pfs",
            targetRegionName = "Ahern",
            targetRegionHandle = 42L,
            targetParcelName = "South Pier",
        )

        // Matching region + different parcel -> BUILD_PARCEL_MISMATCH
        assertEquals(
            OfflineOutboxSyncFailureCode.BUILD_PARCEL_MISMATCH,
            validateStudioBuildSyncTarget(
                payload = payload,
                currentRegionHandle = 42L,
                currentRegionName = "Ahern",
                currentParcelName = "North Pier",
            ),
        )
        // Matching region + matching parcel (case-insensitive) -> null (eligible)
        assertEquals(
            null,
            validateStudioBuildSyncTarget(
                payload = payload,
                currentRegionHandle = 42L,
                currentRegionName = "Ahern",
                currentParcelName = "south pier",
            ),
        )
        // Region mismatch takes precedence over parcel mismatch.
        assertEquals(
            OfflineOutboxSyncFailureCode.BUILD_REGION_MISMATCH,
            validateStudioBuildSyncTarget(
                payload = payload,
                currentRegionHandle = 99L,
                currentRegionName = "Morris",
                currentParcelName = "North Pier",
            ),
        )

        // ViewerHost.updatePendingOutboxStudioBuild updates region, clears handle & parcel, and refreshes pendingOutboxItems.
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceScope = host.activeAccountKey()
        val item = (
            host.queueOfflineStudioBuildSync(
                projectId = "proj-host-retarget",
                projectName = "Dock",
                targetRegionName = "Ahern",
                targetRegionHandle = 42L,
                targetParcelName = "South Pier",
                conflictResolution = StudioBuildConflictResolution.SKIP_CONFLICTS,
            ) { out ->
                out.write("dock-pfs-bytes".toByteArray())
            } as OfflineOutboxResult.Ok
            ).value
        val updated = host.updatePendingOutboxStudioBuild(
            itemId = item.id,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 30,
            conflictResolution = StudioBuildConflictResolution.SKIP_CONFLICTS,
            targetRegionName = "Morris",
            updateTargetRegion = true,
        )
        assertTrue(updated is OfflineOutboxResult.Ok)
        val refreshed = host.pendingOutboxItems.value.single { it.id == item.id }
        val refreshedPayload = refreshed.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("Morris", refreshedPayload.targetRegionName)
        assertEquals(null, refreshedPayload.targetRegionHandle)
        assertEquals(null, refreshedPayload.targetParcelName)
        assertEquals(StudioBuildConflictResolution.SKIP_CONFLICTS, refreshedPayload.conflictResolution)
        assertEquals(1, host.offlineOutboxStore.loadItems(aliceScope).size)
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
