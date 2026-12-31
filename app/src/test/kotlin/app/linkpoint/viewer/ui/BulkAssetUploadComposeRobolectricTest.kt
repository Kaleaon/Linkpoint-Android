package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.theme.LayoutPacks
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
class BulkAssetUploadComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleQuote(name: String, uploadPrice: Int = 10): AssetUploadQuote = AssetUploadQuote(
        assetType = "texture",
        inventoryType = "texture",
        assetTypeCode = 0,
        invTypeCode = 0,
        folderId = UUID.randomUUID(),
        name = name,
        description = "",
        nextOwnerMask = AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_COPY or AssetUploadLogic.PERM_TRANSFER,
        uploaderUrl = "https://sim.example.test/upload/1",
        uploadPrice = uploadPrice,
    )

    @Test
    fun bulkQueueRendersMixedItemsInlineRenameSkipRemoveAndInsufficientBalance() {
        val folderId = UUID.randomUUID()
        var queue by mutableStateOf(
            listOf(
                BulkUploadItem(
                    id = 1,
                    sourceUri = "content://test/brick_wall.png",
                    fileName = "brick_wall.png",
                    assetName = "brick_wall",
                    kind = UploadAssetKind.IMAGE,
                    status = BulkUploadItemStatus.QUOTED,
                    payloadBytes = byteArrayOf(1, 2, 3),
                    quote = sampleQuote("brick_wall", uploadPrice = 10),
                ),
                BulkUploadItem(
                    id = 2,
                    sourceUri = "content://test/door_click.wav",
                    fileName = "door_click.wav",
                    assetName = "door_click",
                    kind = UploadAssetKind.SOUND,
                    status = BulkUploadItemStatus.QUOTED,
                    payloadBytes = byteArrayOf(1, 2, 3),
                    quote = sampleQuote("door_click", uploadPrice = 10),
                ),
                BulkUploadItem(
                    id = 3,
                    sourceUri = "content://test/raw_model.psd",
                    fileName = "raw_model.psd",
                    assetName = "raw_model",
                    kind = null,
                    status = BulkUploadItemStatus.SKIPPED,
                    skipReason = "Unsupported format",
                ),
            ),
        )
        var useCurrentFolder by mutableStateOf(true)
        var permModify by mutableStateOf(true)
        var balance by mutableStateOf<Int?>(15)
        var confirmClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BulkUploadActionBar(
                        busy = false,
                        onAddPhotos = {},
                        onAddFiles = {},
                    )
                    BulkUploadQueueSection(
                        items = queue,
                        thumbnails = emptyMap(),
                        busy = false,
                        onRenameItem = { id, newName ->
                            queue = queue.map { if (it.id == id) it.copy(assetName = newName) else it }
                        },
                        onToggleSkipItem = { id ->
                            queue = queue.map { item ->
                                if (item.id != id) {
                                    item
                                } else if (item.status == BulkUploadItemStatus.SKIPPED) {
                                    item.copy(status = BulkUploadItemStatus.READY, skipReason = null)
                                } else {
                                    item.copy(status = BulkUploadItemStatus.SKIPPED, skipReason = "Skipped by user")
                                }
                            }
                        },
                        onRemoveItem = { id -> queue = queue.filterNot { it.id == id } },
                        onClearQueue = { queue = emptyList() },
                    )
                    BulkUploadSharedSettingsCard(
                        initialFolderId = folderId,
                        currentFolderName = "My Uploads",
                        useCurrentFolder = useCurrentFolder,
                        onUseCurrentFolderChange = { useCurrentFolder = it },
                        permModify = permModify,
                        permCopy = true,
                        permTransfer = true,
                        onToggleModify = { permModify = !permModify },
                        onToggleCopy = {},
                        onToggleTransfer = {},
                    )
                    BulkUploadBottomTray(
                        items = queue,
                        batchQuoteState = BatchUploadQuoteState.Quoted(
                            itemQuotes = queue.mapNotNull { item -> item.quote?.let { item.id to it } }.toMap(),
                            totalPriceLinden = queue.filter { it.isUploadableNow }.sumOf { it.quote?.uploadPrice ?: 0 },
                            compatibleCount = queue.count { it.isUploadableNow },
                        ),
                        balanceLinden = balance,
                        hasUploadCap = true,
                        preparing = false,
                        onQuoteOrConfirmUpload = { confirmClicks++ },
                        onRetryFailed = {},
                        onRefreshBalance = { balance = 200 },
                    )
                }
            }
        }

        // Dual picker buttons meet 48dp touch targets
        val _ = composeRule.onNodeWithTag("bulk_add_photos_btn").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("bulk_add_files_btn").assertHeightIsAtLeast(48.dp)

        // Summary reflects 2 compatible + 1 skipped
        val _ = composeRule.onNodeWithTag("bulk_queue_summary").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("2 compatible, 1 skipped", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("bulk_queue_row_subtitle_3").performScrollTo().assertIsDisplayed()

        // Inline rename on item 1
        val _ = composeRule.onNodeWithTag("bulk_item_edit_1").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val renameField = composeRule.onNodeWithTag("bulk_item_name_input_1")
        renameField.performTextClearance()
        renameField.performTextInput("Brick Wall Albedo")
        composeRule.waitForIdle()
        assertEquals("Brick Wall Albedo", queue.first { it.id == 1 }.assetName)

        // Insufficient balance (L$15 < L$20) disables primary CTA and displays banner
        val _ = composeRule.onNodeWithTag("bulk_insufficient_balance_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("bulk_confirm_upload_btn").performScrollTo().assertIsNotEnabled()

        // Refreshing balance to L$200 enables the combined confirm CTA
        val _ = composeRule.onNodeWithTag("bulk_refresh_balance_btn").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val confirmBtn = composeRule.onNodeWithTag("bulk_confirm_upload_btn")
        val _ = confirmBtn.performScrollTo().assertIsEnabled()
        val _ = confirmBtn.performClick()
        assertEquals(1, confirmClicks)
    }

    @Test
    fun bulkAssetUploadFeeModalShowsCombinedSummaryAndInvokesConfirmOnce() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val stateField = app.host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        val balanceField = app.host.session.javaClass.getDeclaredField("_balance").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(app.host.session) as MutableStateFlow<ConnectionState>

        @Suppress("UNCHECKED_CAST")
        val balanceFlow = balanceField.get(app.host.session) as MutableStateFlow<Int?>

        val originalState = stateFlow.value
        val originalBalance = balanceFlow.value
        stateFlow.value = ConnectionState.CONNECTED
        balanceFlow.value = 450

        var confirmCount = 0
        var dismissCount = 0
        try {
            app.host.updateLindenSpendGuardrails(
                LindenSpendGuardrailConfig(
                    dailyCapLinden = 5_000,
                    singlePaymentThresholdLinden = 5_000,
                    mode = SpendGuardrailMode.SOFT_WARNING,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LindenPaymentModal(
                        host = app.host,
                        target = PaymentTarget.BulkAssetUploadFee(
                            itemCount = 3,
                            assetTypeBreakdown = "1 Texture, 1 Sound, 1 Animation",
                            totalFeeLinden = 30,
                            targetFolderName = "My Uploads",
                            onConfirmUpload = { confirmCount++ },
                        ),
                        onDismiss = { dismissCount++ },
                    )
                }
            }

            val _ = composeRule.onNodeWithText("Confirm Bulk Upload Fee").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("3 items").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText("1 Texture, 1 Sound, 1 Animation", substring = true)[1].performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithText("My Uploads", substring = true).performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("payment_confirm_send_button").assertIsEnabled()
            val _ = composeRule.onNodeWithTag("payment_confirm_send_button").performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()

            assertEquals(1, confirmCount)
            assertEquals(1, dismissCount)
        } finally {
            stateFlow.value = originalState
            balanceFlow.value = originalBalance
        }
    }

    @Test
    fun inventoryCreateMenuIncludesBulkUploadAssetsAction() {
        val folderId = UUID.randomUUID()
        var bulkUploadFolderId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryCreateMenuBottomSheet(
                    folderId = folderId,
                    folderName = "Textures",
                    initialPage = InventoryCreateMenuPage.ROOT,
                    onDismiss = {},
                    onNewFolder = {},
                    onNewNotecard = {},
                    onNewScript = {},
                    onCreateWearable = { _, _ -> },
                    onUploadLocalAsset = {},
                    onBulkUploadAssets = { bulkUploadFolderId = it },
                )
            }
        }

        val node = composeRule.onNodeWithTag("inventory_bulk_upload_assets")
        val _ = node.performScrollTo()
        val _ = node.assertIsDisplayed()
        val _ = node.performClick()
        assertEquals(folderId, bulkUploadFolderId)
        assertTrue(bulkUploadFolderId == folderId)
    }

    @Test
    fun assetUploadScreenStaysSingleColumnOnCompactHeightAndSplitsOnTallTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var widthDp by mutableStateOf(915.dp)
        var heightDp by mutableStateOf(412.dp)
        var layoutClass by mutableStateOf(classifyWindowLayout(915f, 412f, WindowPostureState.FLAT))

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.requiredSize(widthDp, heightDp)) {
                        AssetUploadScreen(host = app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Landscape phone (915dp x 412dp): wide enough for 820dp but compact height must keep single column.
        assertTrue(
            "Expected single-column upload studio on 915x412dp landscape phone",
            composeRule.onAllNodesWithTag("upload_studio_single_column_layout", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
        assertTrue(
            "Expected no two-pane upload studio on 915x412dp landscape phone",
            composeRule.onAllNodesWithTag("upload_studio_two_pane_layout", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )

        // Short split-screen (412dp x 360dp): stays single column.
        composeRule.runOnUiThread {
            widthDp = 412.dp
            heightDp = 360.dp
            layoutClass = classifyWindowLayout(412f, 360f, WindowPostureState.FLAT)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Expected single-column upload studio on 412x360dp short split-screen",
            composeRule.onAllNodesWithTag("upload_studio_single_column_layout", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
        assertTrue(
            "Expected no two-pane upload studio on 412x360dp short split-screen",
            composeRule.onAllNodesWithTag("upload_studio_two_pane_layout", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )

        // Tall tablet (915dp x 700dp): splits into side-by-side two-pane layout.
        composeRule.runOnUiThread {
            widthDp = 915.dp
            heightDp = 700.dp
            layoutClass = classifyWindowLayout(915f, 700f, WindowPostureState.FLAT)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Expected two-pane upload studio on 915x700dp tall tablet",
            composeRule.onAllNodesWithTag("upload_studio_two_pane_layout", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
        assertTrue(
            "Expected no single-column upload studio on 915x700dp tall tablet",
            composeRule.onAllNodesWithTag("upload_studio_single_column_layout", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun assetUploadScreenConstrainsBulkModeToReadingWidthAndPreservesSingleAssetSplit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activeLayout by mutableStateOf(LayoutPacks.DEFAULT)
        val layoutClass = classifyWindowLayout(1280f, 800f, WindowPostureState.FLAT)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = activeLayout,
                    ) {
                        Box(Modifier.requiredSize(1280.dp, 800.dp)) {
                            AssetUploadScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Single-asset mode on a 1280dp tablet keeps the wide split container up to 1160dp.
            val singleBounds = composeRule.onNodeWithTag("asset_upload_screen").getUnclippedBoundsInRoot()
            val singleWidth = singleBounds.right - singleBounds.left
            assertTrue(
                "Expected single-asset upload to expand past 720dp on 1280dp tablet, got $singleWidth",
                singleWidth > 720.dp,
            )
            assertTrue(
                "Expected single-asset upload width <= 1160dp, got $singleWidth",
                singleWidth <= 1162.dp,
            )

            // Populating the bulk queue enters single-column bulk mode and clamps to 720dp on Default.
            val controller = BulkUploadControllerStore.peek(host)
            assertTrue("Expected BulkUploadController to be registered", controller != null)
            composeRule.runOnIdle {
                controller!!.queue = listOf(
                    BulkUploadItem(
                        id = 1,
                        sourceUri = "content://test/brick_wall.png",
                        fileName = "brick_wall.png",
                        assetName = "brick_wall",
                        kind = UploadAssetKind.IMAGE,
                        status = BulkUploadItemStatus.READY,
                        payloadBytes = byteArrayOf(1, 2, 3),
                    ),
                )
            }
            composeRule.waitForIdle()

            val defaultBulkBounds = composeRule.onNodeWithTag("asset_upload_screen").getUnclippedBoundsInRoot()
            val defaultBulkWidth = defaultBulkBounds.right - defaultBulkBounds.left
            assertTrue(
                "Expected bulk upload width <= 720dp on Default 1280dp tablet, got $defaultBulkWidth",
                defaultBulkWidth <= 722.dp,
            )

            // Under Press layout pack, bulk upload respects the 520dp reading measure.
            composeRule.runOnIdle {
                activeLayout = LayoutPacks.PRESS
            }
            composeRule.waitForIdle()

            val pressBulkBounds = composeRule.onNodeWithTag("asset_upload_screen").getUnclippedBoundsInRoot()
            val pressBulkWidth = pressBulkBounds.right - pressBulkBounds.left
            assertTrue(
                "Expected bulk upload width <= 520dp on Press 1280dp tablet, got $pressBulkWidth",
                pressBulkWidth <= 522.dp,
            )
        } finally {
            BulkUploadControllerStore.dispose(host)
        }
    }
}
