package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.MerchantReplyTemplateController
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.MerchantReplyTemplate
import app.linkpoint.viewer.data.MerchantReplyTemplateStore
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.core.net.Messages as CoreMessages

@RunWith(RobolectricTestRunner::class)
class ImMerchantContextAndTemplatesRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun merchantContextBarHidesWhenNoPurchasesAndShowsPurchasesWithRedeliverWhenMatched() {
        val peerId = UUID.randomUUID()
        val listingFolderId = UUID.randomUUID()
        val versionFolderId = UUID.randomUUID()
        val listing = MarketplaceListingRow(
            folderId = listingFolderId,
            folderName = "Holo Jacket",
            listingId = 554433,
            versionFolderId = versionFolderId,
            versionFolderCount = 1,
            stockFolderId = null,
            localStockCount = null,
            slmStockCount = null,
            status = MarketplaceListingStatus.ACTIVE,
            editUrl = null,
        )
        val notices = (1..6).map { i ->
            PaymentNotice(
                id = i.toLong(),
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = peerId,
                targetName = "Aria Resident",
                isResident = true,
                amount = 100 * i,
                description = if (i == 6) "Holo Jacket" else "Item #$i",
                timestampMs = System.currentTimeMillis() - ((7 - i) * 60_000L),
            )
        }
        val matchedPurchases = MerchantImContextLogic.matchBuyerPurchases(
            ledgerEntries = notices,
            peerId = peerId,
            peerName = "Aria Resident",
            listingRows = listOf(listing),
        )

        var purchasesState by mutableStateOf<List<MerchantBuyerPurchase>>(emptyList())
        val redelivered = mutableListOf<MerchantBuyerPurchase>()

        composeRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ImMerchantContextBar(
                        peerId = peerId,
                        purchases = purchasesState,
                        isConnected = true,
                        onRedeliver = { redelivered += it },
                    )
                }
            }
        }

        // Hidden when peer has no incoming purchases
        assertTrue(composeRule.onAllNodesWithTag("im_merchant_context_bar").fetchSemanticsNodes().isEmpty())

        // Populate 6 purchases: shows 5 by default + Show all button
        purchasesState = matchedPurchases
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_merchant_context_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_merchant_context_toggle").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("im_merchant_purchase_row_6").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("im_merchant_purchase_row_1").fetchSemanticsNodes().isEmpty())

        // Tapping Redeliver invokes callback for the matched listing purchase
        val _ = composeRule.onNodeWithTag("im_merchant_redeliver_6")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, redelivered.size)
        assertEquals(versionFolderId, redelivered.single().redeliveryFolderId)

        // Unmatched purchase rows render the fallback Send item action and invoke callback with null folder
        assertTrue(composeRule.onAllNodesWithTag("im_merchant_redeliver_5").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("im_merchant_send_item_5")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(2, redelivered.size)
        assertEquals(5L, redelivered.last().notice.id)
        assertNull(redelivered.last().redeliveryFolderId)

        // Expand to show all 6 purchases
        val _ = composeRule.onNodeWithTag("im_merchant_context_show_all")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("im_merchant_purchase_row_1").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_merchant_send_item_1")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Collapse bar
        val _ = composeRule.onNodeWithTag("im_merchant_context_toggle").performScrollTo().performClick()
        assertTrue(composeRule.onAllNodesWithTag("im_merchant_purchases_list").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun merchantContextBarDisablesFallbackSendItemActionWhenDisconnected() {
        val peerId = UUID.randomUUID()
        val unmatchedNotice = PaymentNotice(
            id = 42L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = peerId,
            targetName = "Aria Resident",
            isResident = true,
            amount = 250,
            description = "In-world Vendor Booth",
            timestampMs = System.currentTimeMillis() - 60_000L,
        )
        val purchases = MerchantImContextLogic.matchBuyerPurchases(
            ledgerEntries = listOf(unmatchedNotice),
            peerId = peerId,
            peerName = "Aria Resident",
            listingRows = emptyList(),
        )
        var connectedState by mutableStateOf(false)
        val redelivered = mutableListOf<MerchantBuyerPurchase>()

        composeRule.setContent {
            MaterialTheme {
                ImMerchantContextBar(
                    peerId = peerId,
                    purchases = purchases,
                    isConnected = connectedState,
                    onRedeliver = { redelivered += it },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("im_merchant_send_item_42")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
            .performClick()
        assertTrue(redelivered.isEmpty())

        connectedState = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_merchant_send_item_42")
            .assertIsEnabled()
            .performClick()
        assertEquals(1, redelivered.size)
        assertEquals(42L, redelivered.single().notice.id)
        assertNull(redelivered.single().redeliveryFolderId)
    }

    @Test
    fun inventorySharePickerOpensAtInitialFolderWithQuickAccessAndPreservesConfirmationGuards() {
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val marketplaceId = UUID.randomUUID()
        val listingId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val otherListingId = UUID.randomUUID()

        val root = InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1)
        val mp = InventoryFolder(marketplaceId, rootId, "Marketplace Listings", typeDefault = 53, version = 1)
        val listing = InventoryFolder(listingId, marketplaceId, "Holo Jacket", typeDefault = -1, version = 1)
        val version = InventoryFolder(versionId, listingId, "v1.2", typeDefault = -1, version = 1)
        val otherListing = InventoryFolder(otherListingId, marketplaceId, "Neon Boots", typeDefault = -1, version = 1)

        val noCopyItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = versionId,
            name = "Holo Jacket (No-Copy)",
            assetId = UUID.randomUUID(),
            assetType = 6,
            invType = 6,
            description = "",
            ownerMask = InventoryItem.PERM_TRANSFER,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                marketplaceId to mp,
                listingId to listing,
                versionId to version,
                otherListingId to otherListing,
            ),
            items = mapOf(versionId to listOf(noCopyItem)),
            loaded = setOf(rootId, marketplaceId, listingId, versionId, otherListingId),
        )

        val sharedItems = mutableListOf<UUID>()
        val sharedFolders = mutableListOf<UUID>()

        composeRule.setContent {
            MaterialTheme {
                InventorySharePickerSheetContent(
                    inv = state,
                    isConnected = true,
                    selfId = selfId,
                    recipientId = peerId,
                    recipientName = "Aria Resident",
                    initialFolderId = versionId,
                    matchedListingFolderIds = listOf(versionId),
                    onFetchFolder = {},
                    onFetchSubtree = {},
                    onShareItem = { itemId, _, _ -> sharedItems += itemId },
                    onShareFolder = { folderId, _, _ -> sharedFolders += folderId },
                    onReportFeedback = { _, _ -> },
                    onDismiss = {},
                )
            }
        }

        // Starts directly inside the matched version folder with the no-copy item visible
        val _ = composeRule.onNodeWithTag("inventory_share_picker_item_${noCopyItem.id}").assertIsDisplayed()
        // Quick Access strip shows both matched folder and other Marketplace listing folder
        val _ = composeRule.onNodeWithTag("inventory_share_picker_quick_access").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_share_picker_quick_access_$versionId")
            .assertHeightIsAtLeast(48.dp)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_share_picker_quick_access_$otherListingId")
            .assertHeightIsAtLeast(48.dp)
            .assertIsDisplayed()

        // No-copy guard is still enforced when tapping Share on the item
        val _ = composeRule.onNodeWithTag("inventory_share_picker_share_item_${noCopyItem.id}").performClick()
        assertTrue(sharedItems.isEmpty())
        val _ = composeRule.onNodeWithTag("inventory_share_picker_nocopy_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_share_picker_confirm_cancel").performClick()

        // Share current folder button opens folder no-copy confirmation dialog before sending
        val _ = composeRule.onNodeWithTag("inventory_share_picker_share_current_folder")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(sharedFolders.isEmpty())
        val _ = composeRule.onNodeWithTag("inventory_share_picker_nocopy_body").assertIsDisplayed()
    }

    @Test
    fun replyTemplatesStripExpandsPlaceholdersIntoDraftWithoutAutoSendingAndPersistsCrud() {
        val store = MerchantReplyTemplateStore(tempFolder.newFolder("robo_templates"))
        val controller = MerchantReplyTemplateController(
            store = store,
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
        )
        controller.bindAccount("agni_merchant_robo")
        controller.onPanelOpened()
        assertTrue(
            controller.upsertTemplate(
                id = "tpl_redeliver",
                label = "Redelivered",
                body = "Hi {buyer}, I redelivered {item} ({amount})!",
            ),
        )

        var draft by mutableStateOf("")
        var sentCount = 0
        var stripExpanded by mutableStateOf(false)
        var managerOpen by mutableStateOf(false)
        var templatesState by mutableStateOf<List<MerchantReplyTemplate>>(controller.templates.value)

        composeRule.setContent {
            MaterialTheme {
                Column {
                    androidx.compose.material3.Button(
                        onClick = { stripExpanded = !stripExpanded },
                        modifier = androidx.compose.ui.Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("chat_composer_reply_templates_toggle"),
                    ) {
                        androidx.compose.material3.Text("Templates")
                    }
                    if (stripExpanded) {
                        ImMerchantReplyTemplateStrip(
                            templates = templatesState,
                            onSelectTemplate = { tpl ->
                                val expanded = MerchantImContextLogic.expandReplyTemplate(
                                    templateBody = tpl.body,
                                    buyerName = "Aria Vance",
                                    latestItem = "Holo Jacket",
                                    latestAmountLinden = 450,
                                )
                                draft = MerchantImContextLogic.insertTemplateIntoDraft(draft, expanded)
                            },
                            onManageTemplates = { managerOpen = true },
                        )
                    }
                    androidx.compose.material3.OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = androidx.compose.ui.Modifier.testTag("chat_composer_input"),
                    )
                    if (managerOpen) {
                        MerchantReplyTemplateManagerSheet(
                            templates = templatesState,
                            onSaveTemplate = { id, label, body ->
                                val _ = controller.upsertTemplate(id, label, body)
                                templatesState = controller.templates.value
                            },
                            onDeleteTemplate = { id ->
                                val _ = controller.deleteTemplate(id)
                                templatesState = controller.templates.value
                            },
                            onMoveTemplate = { id, delta ->
                                val _ = controller.moveTemplate(id, delta)
                                templatesState = controller.templates.value
                            },
                            onDismiss = { managerOpen = false },
                        )
                    }
                }
            }
        }

        // Toggle reply templates strip open
        val _ = composeRule.onNodeWithTag("chat_composer_reply_templates_toggle")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("im_merchant_reply_template_strip").assertIsDisplayed()

        // Tap template chip -> expands placeholders into draft without auto-sending
        val _ = composeRule.onNodeWithTag("im_merchant_template_chip_tpl_redeliver")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("Hi Aria Vance, I redelivered Holo Jacket (L$ 450)!", draft)
        assertEquals(0, sentCount)
        val _ = composeRule.onNodeWithTag("chat_composer_input")
            .assertTextContains("Hi Aria Vance, I redelivered Holo Jacket (L$ 450)!")

        // Open manager sheet and add a new template
        val _ = composeRule.onNodeWithTag("im_merchant_templates_manage_button").performClick()
        composeRule.onNodeWithTag("im_merchant_template_label_input").performTextInput("Thanks")
        composeRule.onNodeWithTag("im_merchant_template_body_input").performTextInput("Thank you {buyer}!")
        val _ = composeRule.onNodeWithTag("im_merchant_template_save_button").performClick()

        // Persisted in store for this account only
        val reloaded = store.load("agni_merchant_robo")
        assertEquals(2, reloaded.size)
        assertEquals("Thanks", reloaded[1].label)
        assertTrue(store.load("osgrid_other_merchant").isEmpty())

        // Each template row exposes a single 48dp overflow trigger instead of 4 inline icon buttons
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_merchant_template_move_up_tpl_redeliver").assertDoesNotExist()
        composeRule.onNodeWithTag("im_merchant_template_edit_tpl_redeliver").assertDoesNotExist()
        val moreBtn = composeRule.onNodeWithTag("im_merchant_template_more_tpl_redeliver")
        val _ = moreBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_merchant_template_move_up_tpl_redeliver")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("im_merchant_template_move_down_tpl_redeliver")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("im_merchant_template_edit_tpl_redeliver")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("im_merchant_template_delete_tpl_redeliver")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h533dp")
    fun merchantReplyTemplateManagerStacksActionsBelowFullWidthTextAt320dp() {
        val templates = listOf(
            MerchantReplyTemplate(
                id = "tpl_redeliver",
                label = "Redelivery Sent Confirmation",
                body = "Hi {buyer}, I just redelivered {item} ({amount}) to your inventory.",
            ),
            MerchantReplyTemplate(
                id = "tpl_thanks",
                label = "Order Follow-up",
                body = "Thanks for visiting the store, {buyer}! Let me know if you need help.",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SWISS,
            ) {
                MerchantReplyTemplateManagerSheet(
                    templates = templates,
                    onSaveTemplate = { _, _, _ -> },
                    onDeleteTemplate = {},
                    onMoveTemplate = { _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val labelNode = composeRule.onNodeWithText("Redelivery Sent Confirmation")
            .performScrollTo()
            .assertIsDisplayed()
        val bodyNode = composeRule.onNodeWithText(
            "Hi {buyer}, I just redelivered {item} ({amount}) to your inventory.",
        )
            .performScrollTo()
            .assertIsDisplayed()

        val labelBounds = labelNode.getUnclippedBoundsInRoot()
        val bodyBounds = bodyNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected template label to have readable width at 320dp under Swiss Grid density, " +
                "got ${labelBounds.width}",
            labelBounds.width >= 180.dp,
        )
        assertTrue(
            "Expected template body preview to have readable width at 320dp under Swiss Grid density, " +
                "got ${bodyBounds.width}",
            bodyBounds.width >= 180.dp,
        )

        val actionTags = listOf(
            "im_merchant_template_move_up_tpl_redeliver",
            "im_merchant_template_move_down_tpl_redeliver",
            "im_merchant_template_edit_tpl_redeliver",
            "im_merchant_template_delete_tpl_redeliver",
        )
        actionTags.forEach { tag ->
            val buttonNode = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val bounds = buttonNode.getUnclippedBoundsInRoot()
            val currentBodyBounds = bodyNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected action button $tag to stack below template body text " +
                    "(button.top=${bounds.top}, body.bottom=${currentBodyBounds.bottom})",
                bounds.top >= currentBodyBounds.bottom,
            )
            assertTrue(
                "Expected action button $tag to stay within 320dp viewport (right=${bounds.right})",
                bounds.right <= 320.dp,
            )
        }

        val _ = composeRule.onNodeWithTag("im_merchant_template_move_up_tpl_redeliver")
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("im_merchant_template_move_down_tpl_redeliver")
            .assertIsEnabled()
        val _ = composeRule.onNodeWithTag("im_merchant_template_move_up_tpl_thanks")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
        val _ = composeRule.onNodeWithTag("im_merchant_template_move_down_tpl_thanks")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> sessionMutableFlow(session: ViewerSession, fieldName: String): MutableStateFlow<T> {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(session) as MutableStateFlow<T>
    }

    @Test
    fun nonBuyerImThreadDoesNotSubscribeToInventoryOrRecomposeOnInventoryEmissionsAndMountsOnIncomingPayment() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val invFlow = sessionMutableFlow<InventoryState>(host.session, "_inventory")
        val marketplaceFlow = sessionMutableFlow<MarketplaceListingsState>(host.session, "_marketplaceListings")
        val previousInv = invFlow.value
        val previousMarketplace = marketplaceFlow.value

        val rootId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val marketplaceId = UUID.randomUUID()
        val listingId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val peerId = UUID.randomUUID()

        val root = InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1)
        val objects = InventoryFolder(objectsId, rootId, "Objects", typeDefault = 6, version = 1)
        val mp = InventoryFolder(marketplaceId, rootId, "Marketplace Listings", typeDefault = 53, version = 1)
        val listing = InventoryFolder(listingId, marketplaceId, "Holo Jacket", typeDefault = -1, version = 1)
        val version = InventoryFolder(versionId, listingId, "v1.2", typeDefault = ViewerSession.FT_MARKETPLACE_VERSION, version = 1)

        val baseInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                objectsId to objects,
                marketplaceId to mp,
                listingId to listing,
                versionId to version,
            ),
            loaded = setOf(rootId, objectsId, marketplaceId, listingId, versionId),
        )

        val navState = ChatNavigationStateStore()
        var showMessages by mutableStateOf(false)
        var parentRecompositions = 0

        try {
            host.lindenLedger.reset()
            invFlow.value = baseInventory
            marketplaceFlow.value = MarketplaceListingsState()

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("")) {
                    Column(Modifier.fillMaxSize()) {
                        if (showMessages) {
                            SideEffect { parentRecompositions++ }
                            Messages(
                                host = host,
                                ims = emptyList(),
                                target = peerId to "Aria Resident",
                                isConnected = true,
                                chatNavigationState = navState,
                                consumeHostTargets = false,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val invSubsBefore = invFlow.subscriptionCount.value
            val mktSubsBefore = marketplaceFlow.subscriptionCount.value

            // Open a 1:1 IM thread for a non-buyer peer (no incoming payments)
            showMessages = true
            composeRule.waitForIdle()

            assertEquals(
                "Non-buyer IM thread must not subscribe to host.session.inventory",
                invSubsBefore,
                invFlow.subscriptionCount.value,
            )
            assertEquals(
                "Non-buyer IM thread must not subscribe to host.session.marketplaceListings",
                mktSubsBefore,
                marketplaceFlow.subscriptionCount.value,
            )
            assertTrue(composeRule.onAllNodesWithTag("im_merchant_context_bar").fetchSemanticsNodes().isEmpty())

            // Emit multiple inventory updates (unrelated + marketplace) and verify zero recompositions
            val recompositionsBeforeInventoryEmissions = parentRecompositions
            repeat(3) { idx ->
                val item = InventoryItem(
                    id = UUID.randomUUID(),
                    parentId = objectsId,
                    name = "Chair #$idx",
                    assetId = UUID.randomUUID(),
                    assetType = 6,
                    invType = 6,
                    description = "",
                )
                invFlow.value = baseInventory.copy(
                    folders = baseInventory.folders + (objectsId to objects.copy(version = idx + 2)),
                    items = mapOf(objectsId to listOf(item)),
                )
                composeRule.waitForIdle()
            }
            assertEquals(
                "Inventory emissions must not recompose non-buyer IM threads",
                recompositionsBeforeInventoryEmissions,
                parentRecompositions,
            )
            assertEquals(invSubsBefore, invFlow.subscriptionCount.value)
            assertEquals(mktSubsBefore, marketplaceFlow.subscriptionCount.value)

            // When a verified incoming L$ payment arrives mid-conversation, the merchant context mounts
            val incomingPayment = PaymentNotice(
                id = 77L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = peerId,
                targetName = "Aria Resident",
                isResident = true,
                amount = 350,
                description = "Holo Jacket",
                timestampMs = System.currentTimeMillis(),
            )
            host.lindenLedger.onSessionNoticesChanged("test-merchant-account", listOf(incomingPayment))
            composeRule.waitForIdle()

            assertEquals(
                "Buyer IM thread should mount merchant inventory subscriber",
                invSubsBefore + 1,
                invFlow.subscriptionCount.value,
            )
            assertEquals(
                "Buyer IM thread should mount marketplace listings subscriber",
                mktSubsBefore + 1,
                marketplaceFlow.subscriptionCount.value,
            )
            val _ = composeRule.onNodeWithTag("im_merchant_context_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("im_merchant_redeliver_77").assertIsDisplayed()

            // Emitting unrelated inventory updates while buyer IM thread is open must not recompose parent IM thread
            val parentRecompositionsWhileBuyerOpen = parentRecompositions
            val unrelatedBuyerItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = objectsId,
                name = "Unrelated Lamp",
                assetId = UUID.randomUUID(),
                assetType = 6,
                invType = 6,
                description = "",
            )
            invFlow.value = baseInventory.copy(
                folders = baseInventory.folders + (objectsId to objects.copy(version = 99)),
                items = mapOf(objectsId to listOf(unrelatedBuyerItem)),
            )
            composeRule.waitForIdle()
            assertEquals(
                "Unrelated inventory updates must not recompose the parent IM thread even for buyer threads",
                parentRecompositionsWhileBuyerOpen,
                parentRecompositions,
            )
            val _ = composeRule.onNodeWithTag("im_merchant_redeliver_77").assertIsDisplayed()

            // System/NULL_UUID threads must never subscribe even if a ledger entry exists
            navState.openImPeer(CoreMessages.NULL_UUID, "Second Life")
            host.lindenLedger.onSessionNoticesChanged(
                "test-merchant-account",
                listOf(incomingPayment.copy(id = 78L, targetId = CoreMessages.NULL_UUID, targetName = "Second Life")),
            )
            composeRule.waitForIdle()
            assertEquals(invSubsBefore, invFlow.subscriptionCount.value)
            assertEquals(mktSubsBefore, marketplaceFlow.subscriptionCount.value)
            assertTrue(composeRule.onAllNodesWithTag("im_merchant_context_bar").fetchSemanticsNodes().isEmpty())
        } finally {
            host.lindenLedger.reset()
            invFlow.value = previousInv
            marketplaceFlow.value = previousMarketplace
        }
    }
}
