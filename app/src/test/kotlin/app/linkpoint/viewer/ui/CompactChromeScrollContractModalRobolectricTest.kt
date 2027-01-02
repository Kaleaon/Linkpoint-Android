package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompactChromeScrollContractModalRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun themedDialogUnpinsIntoUnifiedScrollOnCompactHeight() {
        var adaptiveUnifiedScroll = false

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedDialog(
                        title = "Compact Dialog",
                        subtitle = "Subtitle line for compact height test",
                        onDismissRequest = {},
                        scrollableBody = false,
                        compactBodyHeaderReserve = 160.dp,
                        confirmButton = {
                            ThemedButton(
                                onClick = {},
                                modifier = Modifier.testTag("compact_dialog_confirm"),
                            ) {
                                Text("Confirm")
                            }
                        },
                        dismissButton = {
                            ThemedButton(
                                onClick = {},
                                modifier = Modifier.testTag("compact_dialog_cancel"),
                            ) {
                                Text("Cancel")
                            }
                        },
                    ) {
                        adaptiveUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        repeat(8) { idx ->
                            Text(
                                text = "Row $idx",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                                    .testTag("compact_dialog_row_$idx"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue(
            "Expected ThemedDialog to provide LocalCompactChromeUnifiedScroll = true when body falls below threshold",
            adaptiveUnifiedScroll,
        )
        val _ = composeRule.onNodeWithTag("compact_dialog_row_0").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("compact_dialog_confirm").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun themedDialogHonorsCompactHeightScrollAdaptiveOptOut() {
        var optOutUnifiedScroll = true

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedDialog(
                        title = "Opt-Out Dialog",
                        onDismissRequest = {},
                        scrollableBody = false,
                        compactHeightScrollAdaptive = false,
                        compactBodyHeaderReserve = 160.dp,
                        confirmButton = {
                            ThemedButton(onClick = {}) { Text("Confirm") }
                        },
                    ) {
                        optOutUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        Text("Opt-out body")
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFalse(
            "Expected compactHeightScrollAdaptive = false to keep LocalCompactChromeUnifiedScroll = false",
            optOutUnifiedScroll,
        )
    }

    @Test
    fun themedDialogStaysPinnedOnTallPortraitViewport() {
        var tallUnifiedScroll = true

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedDialog(
                        title = "Tall Dialog",
                        onDismissRequest = {},
                        scrollableBody = false,
                        confirmButton = {
                            ThemedButton(
                                onClick = {},
                                modifier = Modifier.testTag("tall_dialog_confirm"),
                            ) {
                                Text("Confirm")
                            }
                        },
                    ) {
                        tallUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                        Text("Tall viewport body", modifier = Modifier.testTag("tall_dialog_body"))
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFalse(
            "Expected tall portrait viewport to keep ThemedDialog header/footer pinned",
            tallUnifiedScroll,
        )
        val _ = composeRule.onNodeWithTag("tall_dialog_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("tall_dialog_confirm").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun transcriptListRendersSafelyInsideUnifiedVerticalScroll() {
        val sampleMessages = (1..6).map { index ->
            TranscriptMessage(
                id = index.toLong(),
                senderHeader = "Resident $index",
                bodyText = "Transcript message $index",
                timestampMs = 1_000L * index,
                outgoing = index % 2 == 0,
                senderId = UUID.randomUUID(),
                actionSenderName = "Resident $index",
                isObject = false,
                isHistorical = false,
            )
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalCompactChromeUnifiedScroll provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text("Header Chrome")
                        TranscriptList(
                            messages = sampleMessages,
                            emptyMessage = "Empty",
                            clipboardLabel = "Chat",
                            rowTestTagPrefix = "unified_transcript",
                            readOnly = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Transcript message 1", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Transcript message 6", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun postDisconnectChatSheetRendersWithoutCrashAt640x360Landscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val senderId = UUID.randomUUID()
        val liveMessages = (1..5).map { idx ->
            ChatEntry(
                id = idx.toLong(),
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Maya Lin",
                text = "Retained local line $idx",
                timestampMs = 1_000L * idx,
            )
        }
        setSessionFlow(host.session, "_chat", liveMessages)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PostDisconnectChatSheet(
                        host = host,
                        notice = DisconnectNotice(reason = "Disconnected from region."),
                        reconnectLabel = "Reconnect",
                        canReconnect = true,
                        onDismiss = {},
                        onReconnect = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("post_disconnect_chat_sheet").assertIsDisplayed()
        val transcriptNode = composeRule.onNodeWithTag("chat_transcript_list")
        val _ = transcriptNode.assertIsDisplayed()
        val transcriptBounds = transcriptNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PostDisconnectChatSheet transcript area >= 72dp, got ${transcriptBounds.height}",
            transcriptBounds.height >= 72.dp,
        )
        val hasLine1 = composeRule
            .onAllNodesWithText("Retained local line 1", substring = true)
            .fetchSemanticsNodes()
            .isNotEmpty()
        if (hasLine1) {
            val _ = composeRule.onNodeWithText("Retained local line 1", substring = true)
                .performScrollTo()
                .assertIsDisplayed()
        } else {
            val _ = transcriptNode.performScrollToNode(hasText("Retained local line 1", substring = true))
            val _ = composeRule.onNodeWithText("Retained local line 1", substring = true).assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun inventoryAssetPickerSheetExposesReadableScrollableListAtCompactLandscapeAndLargeFont() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val textures = (1..6).map { idx ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = texturesId,
                name = "Brick Texture $idx",
                assetType = InventoryActionLogic.ASSET_TEXTURE,
                invType = 0,
                description = "",
                assetId = UUID.randomUUID(),
            )
        }
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
            ),
            items = mapOf(texturesId to textures),
            loaded = setOf(rootId, texturesId),
        )
        setSessionFlow(host.session, "_inventory", inv)
        host.setRlvaEnabled(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryAssetPickerSheet(
                        host = host,
                        assetType = InventoryActionLogic.ASSET_TEXTURE,
                        title = "Pick Texture",
                        onSelect = { _, _ -> },
                        onDismiss = {},
                        onFetchFolder = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val sheetBounds = composeRule.onNodeWithTag("inventory_asset_picker_sheet").getUnclippedBoundsInRoot()
        assertTrue("Expected asset picker sheet height >= 72dp, got ${sheetBounds.height}", sheetBounds.height >= 72.dp)
        val _ = composeRule.onNodeWithText("Brick Texture 1").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun inventoryShareDialogExposesReadableContentAtCompactLandscapeAndLargeFont() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.randomUUID()
        val folderA = InventoryFolder(UUID.randomUUID(), rootId, "Alpha Folder", -1, 1)
        val friends = (1..5).map { idx ->
            Friend(
                id = UUID.randomUUID(),
                name = "Friend Resident $idx",
                rightsGiven = 0,
                rightsHas = 0,
                online = true,
            )
        }
        setSessionFlow(host.session, "_friends", friends)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ResidentPickerDialog(
                        target = InventoryTarget.Folder(folderA),
                        requiresNoCopyConfirm = false,
                        host = host,
                        onDismiss = {},
                        onConfirmShare = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val shareDialogBounds = composeRule.onNodeWithTag("inventory_resident_picker_dialog").getUnclippedBoundsInRoot()
        assertTrue("Expected share dialog height >= 72dp, got ${shareDialogBounds.height}", shareDialogBounds.height >= 72.dp)
        val _ = composeRule.onNodeWithText("Friend Resident 1").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun inventoryDestinationFolderDialogExposesReadableContentAtCompactLandscapeAndLargeFont() {
        val rootId = UUID.randomUUID()
        val folderA = InventoryFolder(UUID.randomUUID(), rootId, "Alpha Folder", -1, 1)
        val folderB = InventoryFolder(UUID.randomUUID(), rootId, "Beta Folder", -1, 1)
        val folderC = InventoryFolder(UUID.randomUUID(), rootId, "Gamma Folder", -1, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderA.id to folderA,
                folderB.id to folderB,
                folderC.id to folderC,
            ),
            loaded = setOf(rootId),
        )
        val worldInput = WorldInputController()
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryDestinationFolderPickerDialog(
                        title = "Move to Folder",
                        inv = inv,
                        worldInput = worldInput,
                        candidateFolders = listOf(folderA, folderB, folderC),
                        filterTestTag = "move_folder_filter",
                        dialogTestTag = "move_folder_dialog",
                        errorMessage = "Temporary move error",
                        errorTestTag = "move_folder_error",
                        statusNotice = "Folder mutations require connection",
                        onSelectFolder = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val destBounds = composeRule.onNodeWithTag("move_folder_dialog").getUnclippedBoundsInRoot()
        assertTrue("Expected destination picker height >= 72dp, got ${destBounds.height}", destBounds.height >= 72.dp)
        val _ = composeRule.onNodeWithText("Alpha Folder").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun profileExtrasDialogExposesReadableScrollableContentAtCompactLandscapeAndLargeFont() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        val targetId = UUID.randomUUID()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ProfileExtrasDialog(
                        host = host,
                        id = targetId,
                        name = "Alex Resident",
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("profile_tab_about").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("profile_tab_notes").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun shouldScrollFavoriteWearablesControlsWithListTriggersUnderCompactHeightImeOrLargeFont() {
        assertTrue(
            "Expected 240dp compact height to fold FavoriteWearables controls into list",
            shouldScrollFavoriteWearablesControlsWithList(
                availableHeight = 240.dp,
                availableWidth = 640.dp,
                fontScale = 1f,
                imeVisible = false,
                hasStatusBanner = false,
                hasLoadingIndicator = false,
            ),
        )
        assertTrue(
            "Expected IME-open state to fold FavoriteWearables controls into list",
            shouldScrollFavoriteWearablesControlsWithList(
                availableHeight = 600.dp,
                availableWidth = 411.dp,
                fontScale = 1f,
                imeVisible = true,
                hasStatusBanner = false,
                hasLoadingIndicator = false,
            ),
        )
        assertTrue(
            "Expected 360dp landscape at 1.5x font scale to fold FavoriteWearables controls into list",
            shouldScrollFavoriteWearablesControlsWithList(
                availableHeight = 360.dp,
                availableWidth = 640.dp,
                fontScale = 1.5f,
                imeVisible = false,
                hasStatusBanner = true,
                hasLoadingIndicator = false,
            ),
        )
        assertFalse(
            "Expected 760dp tall portrait at 1.0x font scale to keep FavoriteWearables controls pinned",
            shouldScrollFavoriteWearablesControlsWithList(
                availableHeight = 760.dp,
                availableWidth = 411.dp,
                fontScale = 1f,
                imeVisible = false,
                hasStatusBanner = false,
                hasLoadingIndicator = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun favoriteWearablesTabExposesAtLeast72dpListAreaAtCompactLandscapeAndLargeFont() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.randomUUID()
        val firestormId = UUID.randomUUID()
        val favsId = UUID.randomUUID()
        val hairFolderId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val jacketItemId = UUID.randomUUID()
        val jacketLinkId = UUID.randomUUID()
        val jacketItem = InventoryItem(
            id = jacketItemId,
            parentId = clothingId,
            name = "Compact Landscape Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 200,
        )
        val jacketLink = InventoryItem(
            id = jacketLinkId,
            parentId = favsId,
            name = "Compact Landscape Jacket",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = jacketItemId,
            creationDate = 200,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                firestormId to InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                favsId to InventoryFolder(favsId, firestormId, "#Wearable Favorites", -1, 1),
                hairFolderId to InventoryFolder(hairFolderId, favsId, "Hair", -1, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            ),
            items = mapOf(
                clothingId to listOf(jacketItem),
                favsId to listOf(jacketLink),
            ),
            loaded = setOf(rootId, firestormId, favsId, hairFolderId, clothingId),
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", inv)
        host.setRlvaEnabled(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 260.dp)) {
                        FavoriteWearablesTab(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val listBounds = composeRule.onNodeWithTag("outfits_favorites_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected FavoriteWearablesTab LazyColumn to expose at least 72dp visible height, got ${listBounds.height}",
            listBounds.height >= 72.dp,
        )
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun gestureEditorDialogRendersAndScrollsCleanlyAt640x360Landscape() {
        val folderId = UUID.randomUUID()
        val animItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Wave Animation",
            assetType = InventoryActionLogic.ASSET_ANIMATION,
            invType = 19,
            description = "Wave",
            assetId = UUID.randomUUID(),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    GestureEditorDialogContent(
                        mode = GestureEditMode.Create(folderId = folderId),
                        inventoryItems = listOf(animItem),
                        filterDispatcher = UnconfinedTestDispatcher(),
                        onPreview = { _, _ -> },
                        onSave = { _, _, _, _ -> },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("gesture_editor_name_input").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gesture_editor_trigger_input").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun viewportBoundedAspectRatioWithFractionalWidthDoesNotDoubleShrink() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .viewportBoundedAspectRatio(
                                    ratio = 16f / 9f,
                                    compactHeightFraction = SHARED_MEDIA_COMPACT_HEIGHT_FRACTION,
                                    minHeight = SHARED_MEDIA_COMPACT_MIN_HEIGHT,
                                    widthFraction = sharedMediaCanvasWidthFraction(twoColumn = true),
                                )
                                .testTag("bounded_canvas_capped"),
                        )
                    }
                    Box(Modifier.width(360.dp)) {
                        Box(
                            modifier = Modifier
                                .viewportBoundedAspectRatio(
                                    ratio = 16f / 9f,
                                    compactHeightFraction = SHARED_MEDIA_COMPACT_HEIGHT_FRACTION,
                                    minHeight = SHARED_MEDIA_COMPACT_MIN_HEIGHT,
                                    widthFraction = sharedMediaCanvasWidthFraction(twoColumn = true),
                                )
                                .testTag("bounded_canvas_below_cap"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // On 640x360 landscape: maxHeight = max(360 * 0.50, 140) = 180.dp, maxWidth = 180 * 16/9 = 320.dp.
        // With availableWidth = 640.dp and widthFraction = 0.75f: minOf(480.dp, 320.dp) = 320.dp (not 240.dp).
        val cappedBounds = composeRule.onNodeWithTag("bounded_canvas_capped")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected capped viewportBoundedAspectRatio width to reach 320.dp without double shrinking, got ${cappedBounds.width}",
            abs(cappedBounds.width.value - 320f) <= 1.5f,
        )
        assertTrue(
            "Expected capped viewportBoundedAspectRatio height to match 180.dp, got ${cappedBounds.height}",
            abs(cappedBounds.height.value - 180f) <= 1.5f,
        )

        // With availableWidth = 360.dp and widthFraction = 0.75f: minOf(270.dp, 320.dp) = 270.dp.
        val belowCapBounds = composeRule.onNodeWithTag("bounded_canvas_below_cap")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected below-cap viewportBoundedAspectRatio width to honor 0.75f (270.dp), got ${belowCapBounds.width}",
            abs(belowCapBounds.width.value - 270f) <= 1.5f,
        )
    }
}
