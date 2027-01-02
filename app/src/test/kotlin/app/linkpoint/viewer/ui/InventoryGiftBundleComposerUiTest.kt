package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GiftBundleDeliveryRequest
import app.linkpoint.core.model.GiftBundleDeliveryResult
import app.linkpoint.core.model.GiftBundleRecipientOutcome
import app.linkpoint.core.model.GiftBundleStagingFolderDisposition
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class InventoryGiftBundleComposerUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")

    private val copyableItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = objectsId,
        name = "Mesh Tea Set",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000001"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = (InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER),
    )

    private val noCopyItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
        parentId = objectsId,
        name = "Collector Key",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000002"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryPermissions.PERM_TRANSFER,
    )

    private val blockedItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000003"),
        parentId = objectsId,
        name = "Personal HUD",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("90000000-0000-4000-8000-000000000003"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryPermissions.PERM_COPY,
    )

    private val friendA = GiftBundleRecipientOption(
        id = UUID.fromString("22222222-3333-4444-5555-666666666601"),
        displayName = "Aria Vance",
        subtitle = "Online",
        isOnline = true,
    )

    private val friendB = GiftBundleRecipientOption(
        id = UUID.fromString("22222222-3333-4444-5555-666666666602"),
        displayName = "Kaelen Frost",
        subtitle = "Online",
        isOnline = true,
    )

    private fun samplePreflight(targets: List<InventoryTarget>): GiftBundlePreflightResult {
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            ),
            items = linkedMapOf(objectsId to listOf(copyableItem, noCopyItem, blockedItem)),
            loaded = setOf(rootId, objectsId),
        )
        return InventoryActionLogic.resolveGiftBundlePreflight(state, targets)
    }

    @Test
    fun excludeBlockedRemovesBlockedRowAndEnforcesNoCopySingleRecipientWithConfirmation() {
        val preflight = samplePreflight(
            listOf(
                InventoryTarget.Item(copyableItem),
                InventoryTarget.Item(noCopyItem),
                InventoryTarget.Item(blockedItem),
            ),
        )
        var submittedRequest: GiftBundleDeliveryRequest? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                var selectedTab by remember { mutableIntStateOf(0) }
                var searchQuery by remember { mutableStateOf("") }
                InventoryGiftBundleComposerContent(
                    preflight = preflight,
                    initialFolderName = "Gift Bundle",
                    initialNotecardTitle = "Gift Note",
                    friendOptions = listOf(friendA, friendB),
                    nearbyOptions = emptyList(),
                    directoryOptions = emptyList(),
                    fallbackUuidOption = null,
                    selectedTab = selectedTab,
                    onSelectTab = { selectedTab = it },
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    onCancel = {},
                    onSendBundle = { submittedRequest = it },
                )
            }
        }

        // Blocked row and Exclude blocked button are shown initially.
        val _ = composeRule.onNodeWithTag("gift_bundle_blocked_badge_${blockedItem.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gift_bundle_exclude_blocked").performClick()
        composeRule.onNodeWithTag("gift_bundle_item_row_${blockedItem.id}").assertDoesNotExist()

        // No-copy badge, single-recipient limit banner, and staging retention note are shown.
        val _ = composeRule.onNodeWithTag("gift_bundle_nocopy_badge_${noCopyItem.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gift_bundle_nocopy_staging_note").performScrollTo().assertIsDisplayed()

        // Select first recipient -> allowed; attempting second recipient is ignored while no-copy is included.
        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_row_${friendA.id}").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_chip_${friendA.id}").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_row_${friendB.id}").performScrollTo().performClick()
        composeRule.onNodeWithTag("gift_bundle_recipient_chip_${friendB.id}").assertDoesNotExist()

        // Clicking Send opens the no-copy confirmation dialog instead of sending immediately.
        val _ = composeRule.onNodeWithTag("gift_bundle_send").assertIsEnabled().performClick()
        assertNull("No-copy bundle must require explicit confirmation before sending", submittedRequest)
        val _ = composeRule.onNodeWithTag("gift_bundle_nocopy_confirm_dialog").assertIsDisplayed()

        // Confirming submits the GiftBundleDeliveryRequest with both shareable items and single recipient.
        val _ = composeRule.onNodeWithTag("gift_bundle_nocopy_confirm").performClick()
        val req = submittedRequest
        assertNotNull(req)
        assertEquals(listOf(copyableItem.id, noCopyItem.id), req!!.itemIds)
        assertEquals(listOf(friendA.id), req.recipients.map { it.agentId })
    }

    @Test
    fun uncheckingNoCopyUnlocksMultiRecipientDeliveryWithNotecardAndKeepLocalCopy() {
        val preflight = samplePreflight(
            listOf(
                InventoryTarget.Item(copyableItem),
                InventoryTarget.Item(noCopyItem),
            ),
        )
        var submittedRequest: GiftBundleDeliveryRequest? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                var selectedTab by remember { mutableIntStateOf(0) }
                var searchQuery by remember { mutableStateOf("") }
                InventoryGiftBundleComposerContent(
                    preflight = preflight,
                    initialFolderName = "Gift Bundle",
                    initialNotecardTitle = "Gift Note",
                    friendOptions = listOf(friendA, friendB),
                    nearbyOptions = emptyList(),
                    directoryOptions = emptyList(),
                    fallbackUuidOption = null,
                    selectedTab = selectedTab,
                    onSelectTab = { selectedTab = it },
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    onCancel = {},
                    onSendBundle = { submittedRequest = it },
                )
            }
        }

        // Uncheck the no-copy item so only copyableItem remains included.
        val _ = composeRule.onNodeWithTag("gift_bundle_item_row_${noCopyItem.id}").performClick()
        composeRule.onNodeWithTag("gift_bundle_nocopy_staging_note").assertDoesNotExist()

        // Edit folder name, enable greeting notecard, and toggle keep local copy.
        composeRule.onNodeWithTag("gift_bundle_folder_name").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("gift_bundle_folder_name").performTextInput("Tea Party Pack")
        val _ = composeRule.onNodeWithTag("gift_bundle_notecard_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("gift_bundle_notecard_title").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("gift_bundle_notecard_title").performTextInput("Enjoy!")
        composeRule.onNodeWithTag("gift_bundle_notecard_body").performScrollTo().performTextInput("Fresh brewed tea.")
        val _ = composeRule.onNodeWithTag("gift_bundle_keep_local_copy").performScrollTo().performClick()

        // Select two recipients and send immediately (no no-copy confirm dialog needed).
        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_row_${friendA.id}").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_row_${friendB.id}").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("gift_bundle_send").assertIsEnabled().performClick()

        val req = submittedRequest
        assertNotNull("Copyable multi-recipient bundle should submit directly", req)
        assertEquals("Tea Party Pack", req!!.folderName)
        assertEquals(listOf(copyableItem.id), req.itemIds)
        assertEquals(listOf(friendA.id, friendB.id), req.recipients.map { it.agentId })
        assertEquals("Enjoy!", req.notecardTitle)
        assertEquals("Fresh brewed tea.", req.notecardBody)
        assertTrue(req.keepLocalCopy)
    }

    @Test
    fun offlineMutationGateShowsNoticeAndDisablesSend() {
        val preflight = samplePreflight(listOf(InventoryTarget.Item(copyableItem)))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                var selectedTab by remember { mutableIntStateOf(0) }
                var searchQuery by remember { mutableStateOf("") }
                InventoryGiftBundleComposerContent(
                    preflight = preflight,
                    initialFolderName = "Gift Bundle",
                    initialNotecardTitle = "Gift Note",
                    friendOptions = listOf(friendA),
                    nearbyOptions = emptyList(),
                    directoryOptions = emptyList(),
                    fallbackUuidOption = null,
                    selectedTab = selectedTab,
                    onSelectTab = { selectedTab = it },
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    mutationGate = InventoryMutationGateState(
                        isConnected = false,
                        isBusy = false,
                    ),
                    onCancel = {},
                    onSendBundle = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_row_${friendA.id}").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("gift_bundle_send").assertIsNotEnabled()
    }

    @Test
    fun formatGiftBundleSuccessSummaryCommunicatesTrashMoveAndNoCopyRetention() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val outcome = GiftBundleRecipientOutcome(
            recipientId = friendA.id,
            recipientName = friendA.displayName,
            succeeded = true,
        )

        val trashSummary = formatGiftBundleSuccessSummary(
            ctx = ctx,
            folderName = "Tea Pack",
            result = GiftBundleDeliveryResult(
                stagingFolderId = UUID.randomUUID(),
                stagingFolderCleanedUp = true,
                stagingFolderDisposition = GiftBundleStagingFolderDisposition.MOVED_TO_TRASH,
                outcomes = listOf(outcome),
            ),
        )
        assertTrue("Expected Trash move message, got: $trashSummary", trashSummary.contains("Trash"))

        val noCopySummary = formatGiftBundleSuccessSummary(
            ctx = ctx,
            folderName = "Rare Key Pack",
            result = GiftBundleDeliveryResult(
                stagingFolderId = UUID.randomUUID(),
                stagingFolderCleanedUp = false,
                stagingFolderDisposition = GiftBundleStagingFolderDisposition.RETAINED_NO_COPY_PROTECTION,
                outcomes = listOf(outcome),
            ),
        )
        assertTrue("Expected no-copy protection message, got: $noCopySummary", noCopySummary.contains("no-copy"))

        val noTrashSummary = formatGiftBundleSuccessSummary(
            ctx = ctx,
            folderName = "No Trash Pack",
            result = GiftBundleDeliveryResult(
                stagingFolderId = UUID.randomUUID(),
                stagingFolderCleanedUp = false,
                stagingFolderDisposition = GiftBundleStagingFolderDisposition.RETAINED_NO_TRASH,
                outcomes = listOf(outcome),
            ),
        )
        assertTrue("Expected no-Trash message, got: $noTrashSummary", noTrashSummary.contains("no Trash"))
    }

    @Test
    fun inlineSuccessResultBannerDisplaysNoCopyRetentionDisposition() {
        val preflight = samplePreflight(listOf(InventoryTarget.Item(noCopyItem)))
        val successResult = GiftBundleDeliveryResult(
            stagingFolderId = UUID.randomUUID(),
            stagingFolderCleanedUp = false,
            stagingFolderDisposition = GiftBundleStagingFolderDisposition.RETAINED_NO_COPY_PROTECTION,
            outcomes = listOf(
                GiftBundleRecipientOutcome(
                    recipientId = friendA.id,
                    recipientName = friendA.displayName,
                    succeeded = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                var selectedTab by remember { mutableIntStateOf(0) }
                var searchQuery by remember { mutableStateOf("") }
                InventoryGiftBundleComposerContent(
                    preflight = preflight,
                    initialFolderName = "Rare Key Gift",
                    initialNotecardTitle = "Gift Note",
                    friendOptions = listOf(friendA),
                    nearbyOptions = emptyList(),
                    directoryOptions = emptyList(),
                    fallbackUuidOption = null,
                    selectedTab = selectedTab,
                    onSelectTab = { selectedTab = it },
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    deliveryResult = successResult,
                    onCancel = {},
                    onSendBundle = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("gift_bundle_delivery_success_result")
            .assertIsDisplayed()
            .assertTextContains("no-copy", substring = true)
    }

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(Friend(id = friendA.id, name = friendA.displayName, online = true, rightsGiven = 0, rightsHas = 0)),
        )
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun createUiState(): InventoryUiState {
        var lastFailed: UUID? = null
        var notecardMode: NotecardEditMode? = null
        var linkManagerReq: LinkManagerLaunchRequest? = null
        return InventoryUiState(
            initialLayoutMode = InventoryLayoutMode.LIST,
            onPersistLayoutMode = {},
            initialRecentsStripCollapsed = false,
            onPersistRecentsStripCollapsed = {},
            getLastFailedRefreshFolderId = { lastFailed },
            setLastFailedRefreshFolderId = { lastFailed = it },
            getNotecardEditorMode = { notecardMode },
            setNotecardEditorMode = { notecardMode = it },
            getLinkManagerRequest = { linkManagerReq },
            setLinkManagerRequest = { linkManagerReq = it },
        )
    }

    private fun sampleInventoryState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
        ),
        items = linkedMapOf(objectsId to listOf(copyableItem, noCopyItem, blockedItem)),
        loaded = setOf(rootId, objectsId),
    )

    @Test
    fun runMutationBackedDeliveryLocksControlsHidesBusyNoticeAndCancelsCleanly() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("gift_bundle_composer_run_mutation_cancel")
        val inv = sampleInventoryState()
        val uiState = createUiState()
        val gate = CompletableDeferred<Unit>()
        var launchedJob: Job? = null
        var dismissCount = 0

        composeRule.setContent {
            val uiScope = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryGiftBundleComposerSheet(
                    targets = listOf(InventoryTarget.Item(copyableItem)),
                    inv = inv,
                    host = host,
                    mutationGate = InventoryMutationGateState(
                        isConnected = true,
                        isBusy = uiState.mutationBusy,
                    ),
                    onDismiss = { dismissCount++ },
                    onDeliverySuccess = { _, _ -> },
                    runMutation = { label, block ->
                        launchInventoryMutation(
                            ctx = app,
                            uiScope = uiScope,
                            uiState = uiState,
                            actionLabel = label,
                            isConnected = { true },
                        ) {
                            gate.await()
                            block()
                        }.also { launchedJob = it }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_row_${friendA.id}").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gift_bundle_send").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        // Active delivery: mutationBusy is true, busy notice is hidden, progress is shown, controls are disabled.
        assertNotNull(launchedJob)
        assertTrue(launchedJob!!.isActive)
        assertTrue(uiState.mutationBusy)
        val _ = composeRule.onNodeWithTag("gift_bundle_delivery_progress").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("gift_bundle_folder_name").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_search").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("gift_bundle_send").assertIsNotEnabled()

        // Cancel stops active delivery job, clears mutationBusy, shows cancelled notice, and does not dismiss.
        val _ = composeRule.onNodeWithTag("gift_bundle_cancel").performClick()
        composeRule.waitForIdle()
        assertTrue(launchedJob!!.isCancelled)
        assertFalse(uiState.mutationBusy)
        assertEquals(0, dismissCount)
        composeRule.onNodeWithTag("gift_bundle_delivery_progress").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("gift_bundle_delivery_cancelled").performScrollTo().assertIsDisplayed()

        // Tapping close after cancellation dismisses the sheet.
        val _ = composeRule.onNodeWithTag("gift_bundle_close").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @Test
    fun skippedRunMutationReturningNullDoesNotStickInAssembling() {
        val host = createHost("gift_bundle_composer_run_mutation_null")
        val inv = sampleInventoryState()
        var mutationCalls = 0
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryGiftBundleComposerSheet(
                    targets = listOf(InventoryTarget.Item(copyableItem)),
                    inv = inv,
                    host = host,
                    mutationGate = InventoryMutationGateState(
                        isConnected = true,
                        isBusy = false,
                    ),
                    onDismiss = { dismissCount++ },
                    onDeliverySuccess = { _, _ -> },
                    runMutation = { _, _ ->
                        mutationCalls++
                        null
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("gift_bundle_recipient_row_${friendA.id}").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gift_bundle_send").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(1, mutationCalls)
        composeRule.onNodeWithTag("gift_bundle_delivery_progress").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("gift_bundle_send").assertIsEnabled()

        val _ = composeRule.onNodeWithTag("gift_bundle_close").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }
}
