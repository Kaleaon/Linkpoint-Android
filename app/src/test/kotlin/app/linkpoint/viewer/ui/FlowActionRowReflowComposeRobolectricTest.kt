package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying WCAG 2.2 SC 1.4.10 (Reflow) and SC 1.4.4
 * (Resize Text) at `320.dp` width and `2.0f` font scale for migrated
 * [app.linkpoint.viewer.ui.components.ThemedFlowActionRow] action and chip bars:
 * - [BodyShapeStudioContent] (`BodyShapeHistoryBar` and `BodyShapeActionRow`)
 * - [LandmarkCard]
 * - [ParcelBoundsSelectorSection]
 * - [NotificationAlertsAndTonesPanel] (`NotificationToneChannelRow`)
 * - [NotificationCenterDrawer] (`NotificationKind.OFFER` actions)
 * - [AssetBlacklistScreen] (scope filter chips)
 * - [WardrobeLayerPickerSheet] (`WardrobeCandidateRow` stacked actions)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlowActionRowReflowComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun configureViewportQualifiers() {
        RuntimeEnvironment.setQualifiers("w320dp-h900dp")
    }

    @Test
    fun bodyShapeHistoryAndActionBarsReflowWithoutClippingAt320DpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 110.toByte() }
        val selfId = host.session.selfId ?: UUID.randomUUID()
        host.appearanceDraft.reset(
            selfId = selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId,
                visualParams = baseline,
                revision = 1L,
            ),
        )
        val wearable = LLWearable.createDefault(WearableType.SHAPE, "Reflow Shape")
            .withSliderNormalized(heightSpec, 110f / 255f)
        host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, wearable)
        val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.75f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("reflow_viewport"),
                    ) {
                        BodyShapeStudioContent(
                            host = host,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("reflow_viewport").getUnclippedBoundsInRoot()
        val listNode = composeRule.onNodeWithTag("shape_studio_list")

        val _ = listNode.performScrollToNode(hasTestTag("shape_history_bar"))
        for (tag in listOf("shape_undo", "shape_redo", "shape_compare", "shape_sync_grid", "shape_revert")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
        val overflowNode = composeRule.onNodeWithTag("shape_header_overflow_button")
        val _ = overflowNode.assertIsDisplayed()
        val overflowBounds = overflowNode.getUnclippedBoundsInRoot()
        assertTrue(
            "shape_header_overflow_button must fit within viewport width",
            overflowBounds.right <= viewportBounds.right + 1.dp,
        )
    }

    @Test
    fun landmarkCardActionRowReflowsWithoutClippingAt320DpAnd2xFontScale() {
        val destination = SlurlDestination(
            region = "Caledon Oxbridge",
            x = 128,
            y = 128,
            z = 25,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("reflow_viewport"),
                    ) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            LandmarkCard(
                                destination = destination,
                                onTeleport = {},
                                onViewOnMap = {},
                                onSave = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("reflow_viewport").getUnclippedBoundsInRoot()
        for (tag in listOf("landmark_card_teleport", "landmark_card_view_map", "landmark_card_save")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun parcelBoundsZoomBarReflowsWithoutClippingAt320DpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val ownerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val parcel = ParcelInfo(
            localId = 14,
            name = "Harbor Lot",
            description = "Waterfront parcel",
            areaSqm = 1024,
            ownerId = ownerId,
            maxPrims = 351,
            totalPrims = 12,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.ALLOW_FLY,
        )
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(app.host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
        val parcelField = ViewerSession::class.java.getDeclaredField("_parcel")
        parcelField.isAccessible = true
        (parcelField.get(app.host.session) as MutableStateFlow<ParcelInfo?>).value = parcel

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("reflow_viewport"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            ParcelBoundsSelectorSection(
                                host = app.host,
                                parcel = parcel,
                                onFeedback = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("reflow_viewport").getUnclippedBoundsInRoot()
        for (tag in listOf("parcel_grid_zoom_out", "parcel_grid_zoom_in")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            assertTouchBoundsWithinViewport(tag, node, viewportBounds)
        }
        val zoomLabel = composeRule.onNodeWithTag("parcel_grid_zoom_label")
        val _ = zoomLabel.performScrollTo().assertIsDisplayed()
        assertTextNotClipped("parcel_grid_zoom_label", zoomLabel)

        val resetNode = composeRule.onNodeWithTag("parcel_grid_reset")
        val _ = resetNode.performScrollTo().assertIsDisplayed()
        assertButtonFitsAndNotClipped("parcel_grid_reset", resetNode, viewportBounds)
    }

    @Test
    fun notificationToneChannelActionRowReflowsWithoutClippingAt320DpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("flow_action_row_sound_reflow_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("reflow_viewport"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            NotificationAlertsAndTonesPanel(host = host)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("reflow_viewport").getUnclippedBoundsInRoot()
        for (tag in listOf(
            "sound_notif_private_im_choose_tone",
            "sound_notif_private_im_preview",
            "sound_notif_private_im_os_settings",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun notificationOfferActionsReflowWithoutClippingAt320DpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val offerId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val senderId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val offer = PendingOffer.InventoryOffer(
            id = offerId,
            fromName = "Caledon Merchant",
            text = "Complimentary Welcome Box",
            fromId = senderId,
        )
        val record = NotificationRecord(
            id = "offer-reflow-1",
            category = NotificationCategory.ACTIONABLE,
            kind = NotificationKind.OFFER,
            title = "Inventory Offer",
            body = "Caledon Merchant offered Complimentary Welcome Box",
            timestampMs = 1_700_000_000_000L,
            senderId = senderId.toString(),
            referenceId = offerId.toString(),
        )
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
        val offersField = ViewerSession::class.java.getDeclaredField("_offers")
        offersField.isAccessible = true
        (offersField.get(host.session) as MutableStateFlow<List<PendingOffer>>).value = listOf(offer)
        val notifField = ViewerSession::class.java.getDeclaredField("_notifications")
        notifField.isAccessible = true
        (notifField.get(host.session) as MutableStateFlow<List<NotificationRecord>>).value = listOf(record)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("reflow_viewport"),
                    ) {
                        NotificationCenterDrawer(
                            host = host,
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("reflow_viewport").getUnclippedBoundsInRoot()
        for (tag in listOf(
            "notif_offer_accept_offer-reflow-1",
            "notif_offer_decline_offer-reflow-1",
            "notif_offer_block_offer-reflow-1",
        )) {
            // Offer actions sit below the fold in the scrollable drawer at 320dp/2x;
            // scroll to each action first, like the sibling tone-row test above.
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    @Test
    fun assetBlacklistScopeChipsReflowWithoutClippingAt320DpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("flow_action_row_blacklist_reflow_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("reflow_viewport"),
                    ) {
                        AssetBlacklistScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("reflow_viewport").getUnclippedBoundsInRoot()
        for (tag in listOf(
            "blacklist_scope_all",
            "blacklist_scope_temporary",
            "blacklist_scope_permanent",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun wardrobeLayerPickerStackedActionsReflowWithoutClippingAt320DpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("flow_action_row_wardrobe_reflow_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))

        val rootId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val clothingId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val unwornShirt = InventoryItem(
            id = UUID.fromString("66666666-6666-4666-8666-666666666666"),
            parentId = clothingId,
            name = "Velvet Tunic",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.fromString("77777777-7777-4777-8777-777777777777"),
            flags = WearableType.SHIRT.code,
        )
        val wornJacket = InventoryItem(
            id = UUID.fromString("88888888-8888-4888-8888-888888888888"),
            parentId = clothingId,
            name = "Canvas Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.fromString("99999999-9999-4999-8999-999999999999"),
            flags = WearableType.JACKET.code,
        )
        val invField = ViewerSession::class.java.getDeclaredField("_inventory")
        invField.isAccessible = true
        (invField.get(host.session) as MutableStateFlow<InventoryState>).value = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            ),
            items = mapOf(clothingId to listOf(unwornShirt, wornJacket)),
            loaded = setOf(rootId, clothingId),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WardrobeLayerPickerSheet(
                        host = host,
                        initialSlot = null,
                        initialCategory = LayerManagerCategory.ALL,
                        wornWearableIds = setOf(wornJacket.id),
                        attachedIds = emptySet(),
                        onWearItem = { _, _ -> },
                        onDismiss = {},
                        filterDispatcher = Dispatchers.Unconfined,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = DpRect(left = 0.dp, top = 0.dp, right = 320.dp, bottom = 900.dp)
        for (tag in listOf(
            "bom_pick_replace_${unwornShirt.id}",
            "bom_pick_add_${unwornShirt.id}",
            "bom_pick_replace_${wornJacket.id}",
            "bom_pick_add_${wornJacket.id}",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    @Test
    fun groupNoticeCardAttachmentActionsReflowWithoutClippingAt320DpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val noticeId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        val notice = GroupNotice(
            id = noticeId,
            groupId = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222"),
            groupName = "Caledon Builders Guild",
            senderName = "Archivist",
            subject = "Weekly Build Night",
            body = "Bring your mesh prototypes to the plaza.",
            timestampMs = 1_700_000_000_000L,
            hasAttachment = true,
            attachmentAssetType = 7,
            attachmentName = "Build Night Schedule",
            attachmentState = NoticeAttachmentState.AVAILABLE,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val scope = rememberCoroutineScope()
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("reflow_viewport"),
                    ) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            GroupNoticeCard(
                                notice = notice,
                                host = app.host,
                                exportScope = scope,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("reflow_viewport").getUnclippedBoundsInRoot()
        for (tag in listOf(
            "notice_accept_attachment_$noticeId",
            "notice_decline_attachment_$noticeId",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    @Test
    fun inventoryBulkPermissionsFooterReflowsWithoutClippingAt320DpAnd2xFontScale() {
        val folderId = UUID.fromString("cccccccc-3333-4333-8333-333333333333")
        val items = listOf(
            InventoryItem(
                id = UUID.fromString("dddddddd-4444-4444-8444-444444444444"),
                parentId = folderId,
                name = "Brass Lantern",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = UUID.fromString("eeeeeeee-5555-4555-8555-555555555555"),
            ),
            InventoryItem(
                id = UUID.fromString("ffffffff-6666-4666-8666-666666666666"),
                parentId = folderId,
                name = "Copper Sconce",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = UUID.fromString("12121212-7777-4777-8777-777777777777"),
            ),
        )
        val resolution = BulkPermissionsResolution(
            selectedFolderCount = 1,
            eligibleFolderIds = listOf(folderId),
            editableItems = items,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryBulkPermissionsSheet(
                        resolution = resolution,
                        loadingSubtrees = false,
                        subtreeLoadError = null,
                        applying = false,
                        applyProgress = null,
                        onApply = {},
                        onCancelApply = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = DpRect(left = 0.dp, top = 0.dp, right = 320.dp, bottom = 900.dp)
        for (tag in listOf(
            "inventory_bulk_permissions_cancel",
            "inventory_bulk_permissions_apply",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    @Test
    fun notecardReaderFooterReflowsWithoutClippingAt320DpAnd2xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NotecardReaderBottomSheet(
                        notecardKey = "reflow-notecard-1",
                        title = "Harbor Rules",
                        loading = false,
                        error = null,
                        body = "Welcome to Caledon Harbor. Keep moorings clear.",
                        embeddedItems = emptyList(),
                        canEdit = true,
                        onDismiss = {},
                        onRetryLoad = {},
                        onEdit = {},
                        onTeleportSlurl = {},
                        onCopyItem = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = DpRect(left = 0.dp, top = 0.dp, right = 320.dp, bottom = 900.dp)
        for (tag in listOf(
            "inventory_notecard_close_button",
            "inventory_notecard_edit_button",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    @Test
    fun reportAbuseDialogFooterReflowsWithoutClippingAt320DpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val target = ViewerHost.AbuseReportTarget(
            abuserName = "Griefer Resident",
            objectName = "Loud Particle Emitter",
            regionName = "Caledon Oxbridge",
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ReportAbuseDialog(
                        host = app.host,
                        target = target,
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = DpRect(left = 0.dp, top = 0.dp, right = 320.dp, bottom = 900.dp)
        for (tag in listOf(
            "report_abuse_cancel_btn",
            "report_abuse_submit_btn",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    @Test
    fun meshUploadFolderSelectorChipsReflowWithoutClippingAt320DpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val folderId = UUID.fromString("13131313-8888-4888-8888-888888888888")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("reflow_viewport"),
                    ) {
                        AssetUploadScreen(
                            host = app.host,
                            initialFolderId = folderId,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("reflow_viewport").getUnclippedBoundsInRoot()
        for (tag in listOf("upload_folder_current", "upload_folder_default")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    @Test
    fun worldMapLandmarksPanelChipsAndActionsReflowWithoutClippingAt320DpAnd2xFontScale() {
        val landmarkId = UUID.fromString("14141414-9999-4999-8999-999999999999")
        val landmark = ResolvedLandmark(
            itemId = landmarkId,
            assetId = UUID.fromString("15151515-aaaa-4aaa-8aaa-aaaaaaaaaaaa"),
            name = "Caledon Oxbridge Plaza",
            description = "Central welcome plaza",
            isFavorite = true,
            regionHandle = 1_000_000_000L,
            regionName = "Caledon Oxbridge",
            gridX = 1000,
            gridY = 1000,
            status = ResolvedLandmark.Status.RESOLVED,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("reflow_viewport"),
                    ) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            WorldMapLandmarksPanel(
                                landmarks = listOf(landmark),
                                onLocateLandmark = {},
                                onTeleportLandmark = {},
                                onRefreshLandmarks = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("reflow_viewport").getUnclippedBoundsInRoot()
        for (tag in listOf(
            "world_map_landmarks_filter_all",
            "world_map_landmarks_filter_favorites",
            "world_map_landmark_locate_$landmarkId",
            "world_map_landmark_tp_$landmarkId",
        )) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()
            assertButtonFitsAndNotClipped(tag, node, viewportBounds)
        }
    }

    private fun assertTouchBoundsWithinViewport(
        label: String,
        node: SemanticsNodeInteraction,
        viewport: DpRect,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("Expected $label width > 0.dp, was ${bounds.width}", bounds.width > 0.dp)
        assertTrue("Expected $label height >= 48.dp, was ${bounds.height}", bounds.height >= 48.dp)
        assertTrue(
            "Expected $label left (${bounds.left}) >= viewport left (${viewport.left})",
            bounds.left >= viewport.left - 0.5.dp,
        )
        assertTrue(
            "Expected $label right (${bounds.right}) <= viewport right (${viewport.right})",
            bounds.right <= viewport.right + 0.5.dp,
        )
    }

    private fun assertButtonFitsAndNotClipped(
        label: String,
        node: SemanticsNodeInteraction,
        viewport: DpRect,
    ) {
        assertTouchBoundsWithinViewport(label, node, viewport)
        assertTextNotClipped(label, node)
    }

    private fun assertTextNotClipped(
        label: String,
        node: SemanticsNodeInteraction,
    ) {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected TextLayoutResult on $label", results.isNotEmpty())
        val layout = results.first()
        val lastLine = layout.lineCount - 1
        assertFalse(
            "Expected $label not to ellipsize or clip " +
                "(lines=${layout.lineCount}, size=${layout.size}, " +
                "lineRight=${layout.getLineRight(lastLine)}, " +
                "didOverflowHeight=${layout.didOverflowHeight}, " +
                "ellipsized=${layout.isLineEllipsized(lastLine)})",
            layout.isLineEllipsized(lastLine) ||
                layout.didOverflowHeight ||
                layout.getLineRight(lastLine) > layout.size.width.toFloat() + 0.5f,
        )
    }
}
