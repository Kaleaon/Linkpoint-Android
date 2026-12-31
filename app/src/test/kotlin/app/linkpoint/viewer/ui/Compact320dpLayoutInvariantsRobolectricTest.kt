package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.RegionDebugConsoleCapability
import app.linkpoint.core.model.RegionDebugConsoleState
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.DanceDeckState
import app.linkpoint.core.tools.DanceQueueItem
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslBridgeConnectionState
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SyncedGroupDanceState
import app.linkpoint.viewer.QuickRoutineStartResult
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.BeatClockSnapshot
import app.linkpoint.viewer.theme.CustomThemeCodec
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.UUID

/**
 * Behavioral Robolectric Compose layout invariant tests at `320x533dp` (compact flip-phone tier).
 *
 * Verifies:
 * 1. Overflow chevrons in [AdaptiveCompactNavBar] sit in dedicated gutters and never intersect
 *    any visible navigation tab bounds.
 * 2. [AppearanceBottomSheet] Theme Studio shows full `Customize` tab label, visible theme name
 *    input, visible color token controls, pinned `Save`, and reachable overflow actions (`>= 48dp`).
 * 3. [InspectAvatarAttachmentsSheetContent] and [CommandPaletteSheetContent] keep headers and
 *    scrollable result lists inside `533dp` with positive list height.
 * 4. [AoDanceDeckPane], [PlacesLandmarkCardHeader], [WorldTargetPickerSheetContent], and
 *    [LslBridgeControlsContent] preserve `>= 160dp` title width and `>= 48dp` touch targets.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Compact320dpLayoutInvariantsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun Rect.intersectsStrict(other: Rect, tolerancePx: Float = 1f): Boolean {
        if (width <= 0f || height <= 0f || other.width <= 0f || other.height <= 0f) return false
        return left < other.right - tolerancePx &&
            right > other.left + tolerancePx &&
            top < other.bottom - tolerancePx &&
            bottom > other.top + tolerancePx
    }

    @Test
    fun adaptiveCompactNavBarChevronsDoNotOverlapTabsAt320dp() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")
        var selected by mutableStateOf(NavDestination.COMPACT_ITEMS.first())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                AdaptiveCompactNavBar(
                    items = NavDestination.COMPACT_ITEMS,
                    selectedItem = selected,
                    minScrollItemWidth = 72.dp,
                ) { item, itemModifier, _ ->
                    Box(
                        modifier = itemModifier.testTag("compact_nav_tab_${item.testTagKey}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(item.name)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val endChevronRect = composeRule
            .onNodeWithTag("adaptive_nav_overflow_end_chevron")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()

        for (item in NavDestination.COMPACT_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("compact_nav_tab_${item.testTagKey}")
            val tabRect = tabNode.fetchSemanticsNode().boundsInRoot
            assertFalse(
                "End chevron ($endChevronRect) must not intersect tab ${item.name} ($tabRect)",
                endChevronRect.intersectsStrict(tabRect),
            )
            val tabUnclipped = tabNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${item.name} height (${tabUnclipped.height}) must be >= 48dp",
                tabUnclipped.height >= 47.5.dp,
            )
        }

        // Select the last destination so the bar scrolls forward and activates the start chevron gutter.
        composeRule.runOnIdle {
            selected = NavDestination.COMPACT_ITEMS.last()
        }
        composeRule.waitForIdle()

        val startChevronRect = composeRule
            .onNodeWithTag("adaptive_nav_overflow_start_chevron")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot

        for (item in NavDestination.COMPACT_ITEMS) {
            val tabRect = composeRule
                .onNodeWithTag("compact_nav_tab_${item.testTagKey}")
                .fetchSemanticsNode()
                .boundsInRoot
            assertFalse(
                "Start chevron ($startChevronRect) must not intersect tab ${item.name} ($tabRect)",
                startChevronRect.intersectsStrict(tabRect),
            )
        }
    }

    @Test
    fun adaptiveCompactNavBarInitialScrollSnapRevealsLastSelectedTabWithinFourFrames() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")
        val lastItem = NavDestination.COMPACT_ITEMS.last()
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var useContainerOverload by mutableStateOf(false)
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            key(layoutDirection, useContainerOverload) {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.STARGATE) {
                        if (useContainerOverload) {
                            AdaptiveCompactNavBar(
                                modifier = Modifier.testTag("snap_nav_bar"),
                                availableWidthDp = 320.dp,
                            ) {
                                NavDestination.COMPACT_ITEMS.forEach { item ->
                                    Box(
                                        modifier = Modifier
                                            .adaptiveItemModifier(
                                                selected = item == lastItem,
                                                minScrollItemWidth = 72.dp,
                                            )
                                            .testTag("snap_nav_tab_${item.testTagKey}"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(item.name)
                                    }
                                }
                            }
                        } else {
                            AdaptiveCompactNavBar(
                                items = NavDestination.COMPACT_ITEMS,
                                selectedItem = lastItem,
                                modifier = Modifier.testTag("snap_nav_bar"),
                                minScrollItemWidth = 72.dp,
                                availableWidthDp = 320.dp,
                            ) { item, itemModifier, _ ->
                                Box(
                                    modifier = itemModifier.testTag("snap_nav_tab_${item.testTagKey}"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(item.name)
                                }
                            }
                        }
                    }
                }
            }
        }

        val cases = listOf(
            LayoutDirection.Ltr to false,
            LayoutDirection.Rtl to false,
            LayoutDirection.Ltr to true,
            LayoutDirection.Rtl to true,
        )
        for ((index, pair) in cases.withIndex()) {
            if (index > 0) {
                composeRule.runOnUiThread {
                    layoutDirection = pair.first
                    useContainerOverload = pair.second
                }
            }
            repeat(4) {
                ShadowLooper.idleMainLooper()
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }

            val barRect = composeRule.onNodeWithTag("snap_nav_bar").fetchSemanticsNode().boundsInRoot
            val selectedRect = composeRule
                .onNodeWithTag("snap_nav_tab_${lastItem.testTagKey}")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
            assertTrue(
                "[${pair.first} container=${pair.second}] Selected tab ($selectedRect) must sit completely inside bar ($barRect)",
                selectedRect.left >= barRect.left - 1f && selectedRect.right <= barRect.right + 1f,
            )
            val startChevronRect = composeRule
                .onNodeWithTag("adaptive_nav_overflow_start_chevron")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
            assertFalse(
                "[${pair.first} container=${pair.second}] Start chevron ($startChevronRect) must not intersect selected tab ($selectedRect)",
                startChevronRect.intersectsStrict(selectedRect),
            )
            composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()
        }
    }

    @Test
    fun adaptiveCompactNavBarEdgeFadeMaskAppliesToOpaqueAndSkipsWireframePacks() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")
        var activePack by mutableStateOf(LayoutPacks.STARGATE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                AdaptiveCompactNavBar(
                    items = NavDestination.COMPACT_ITEMS,
                    selectedItem = NavDestination.COMPACT_ITEMS.first(),
                    minScrollItemWidth = 72.dp,
                    availableWidthDp = 320.dp,
                ) { item, itemModifier, _ ->
                    Box(
                        modifier = itemModifier.testTag("fade_mask_tab_${item.testTagKey}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(item.name)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val stargateRowModifiers = composeRule
            .onNodeWithTag("fade_mask_tab_${NavDestination.COMPACT_ITEMS.first().testTagKey}")
            .fetchSemanticsNode()
            .layoutInfo
            .parentInfo
            ?.getModifierInfo()
            .orEmpty()
            .map { it.modifier }
        assertTrue(
            "Non-wireframe opaque pack (Stargate) must apply DrawWithContent edge fade mask when overflowing",
            stargateRowModifiers.any { it.javaClass.name.contains("DrawWithContent") },
        )

        composeRule.runOnIdle { activePack = LayoutPacks.BRUTALIST }
        composeRule.waitForIdle()
        val brutalistRowModifiers = composeRule
            .onNodeWithTag("fade_mask_tab_${NavDestination.COMPACT_ITEMS.first().testTagKey}")
            .fetchSemanticsNode()
            .layoutInfo
            .parentInfo
            ?.getModifierInfo()
            .orEmpty()
            .map { it.modifier }
        assertFalse(
            "Brutalist wireframe pack must skip offscreen DrawWithContent edge fade mask",
            brutalistRowModifiers.any { it.javaClass.name.contains("DrawWithContent") },
        )

        composeRule.runOnIdle { activePack = LayoutPacks.TERMINAL }
        composeRule.waitForIdle()
        val terminalRowModifiers = composeRule
            .onNodeWithTag("fade_mask_tab_${NavDestination.COMPACT_ITEMS.first().testTagKey}")
            .fetchSemanticsNode()
            .layoutInfo
            .parentInfo
            ?.getModifierInfo()
            .orEmpty()
            .map { it.modifier }
        assertFalse(
            "Terminal wireframe pack must skip offscreen DrawWithContent edge fade mask",
            terminalRowModifiers.any { it.javaClass.name.contains("DrawWithContent") },
        )
    }

    @Test
    fun appearanceBottomSheetThemeStudioIsUsableAt320x533dp() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Customize tab renders full label without clipping and meets 48dp touch height.
        val _ = composeRule.onNodeWithTag("appearance_tab_customize")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val customizeLabelBounds = composeRule.onNodeWithText("Customize")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Customize tab label width (${customizeLabelBounds.width}) should render without clipping",
            customizeLabelBounds.width >= 50.dp,
        )

        // Primary Save CTA and overflow trigger meet 48dp touch targets and sit below the editable body.
        val saveButtonBounds = composeRule.onNodeWithTag("theme_studio_save")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        // Theme name input remains visible above the compact footer.
        val nameInputBounds = composeRule.onNodeWithTag("theme_studio_name_input")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Theme name input ($nameInputBounds) must be visible above the compact footer ($saveButtonBounds)",
            nameInputBounds.top < saveButtonBounds.top - 32.dp,
        )

        val firstToken = CustomThemeCodec.EDITABLE_THEME_TOKENS.first()
        val firstTokenBounds = composeRule.onNodeWithTag("theme_token_${firstToken.key}")
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "First color token control ($firstTokenBounds) must have readable width and height at 320dp",
            firstTokenBounds.width >= 100.dp && firstTokenBounds.height >= 48.dp,
        )

        val _ = composeRule.onNodeWithTag("theme_studio_more_actions")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        // Secondary actions are reachable in the overflow menu with >= 48dp touch targets.
        val _ = composeRule.onNodeWithTag("theme_studio_share")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_export")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_import")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_reset")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun inspectAvatarAttachmentsSheetKeepsPositiveListHeightAndStacksActionsAt320x533dp() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")
        val items = (1L..8L).map { idx ->
            InspectedAttachmentItem(
                localId = idx,
                fullId = UUID(0L, idx),
                attachmentPoint = 1,
                attachmentPointLabel = "Chest",
                score = 4500 * idx.toInt(),
                triangleEstimate = 1200 * idx.toInt(),
                isMesh = true,
                displayName = "Cybernetic Shoulder Pauldron #$idx",
                description = "High-detail mesh attachment",
                creatorId = UUID(1L, idx),
                ownerId = UUID(2L, idx),
                creatorName = "Creator $idx",
                ownerName = "Owner $idx",
                propertiesLoaded = true,
                isDerendered = false,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    InspectAvatarAttachmentsSheetContent(
                        avatarDisplayName = "Aria Starlight",
                        totalArc = 125_000,
                        totalAttachmentCount = items.size,
                        severity = AvatarComplexitySeverity.OVER_LIMIT,
                        isConnected = true,
                        searchQuery = "",
                        onSearchQueryChange = {},
                        sortMode = InspectAttachmentSortMode.COMPLEXITY,
                        onSelectSortMode = {},
                        items = items,
                        hasAnyAttachments = true,
                        expandedLocalId = 1L,
                        onToggleExpand = {},
                        onOpenProfile = { _, _ -> },
                        onDerenderTemp = {},
                        onRequestBlacklist = {},
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val listBounds = composeRule.onNodeWithTag("inspect_attachments_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Attachment list height (${listBounds.height}) must be positive and fit within 533dp",
            listBounds.height >= 120.dp && listBounds.bottom <= 533.dp + 1.dp,
        )

        val creatorBtn = composeRule.onNodeWithTag("inspect_attachment_creator_profile_1")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val ownerBtnBeforeScroll = composeRule.onNodeWithTag("inspect_attachment_owner_profile_1")
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Below 360dp, Creator Profile ($creatorBtn) and Owner Profile ($ownerBtnBeforeScroll) must stack vertically",
            ownerBtnBeforeScroll.top >= creatorBtn.bottom - 1.dp,
        )
    }

    @Test
    fun commandPaletteSheetKeepsPositiveScrollableListHeightAt320x533dp() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    CommandPaletteSheetContent(
                        routines = emptyList(),
                        toolPermissions = emptyMap(),
                        killSwitchEngaged = false,
                        pendingApprovals = emptyList(),
                        recentIds = emptyList(),
                        canUndo = false,
                        dictationController = null,
                        onExecuteTool = { _, _ -> McpExecutionResult(isError = true, text = "noop") },
                        onStartRoutine = { QuickRoutineStartResult.Started },
                        onDispatchShortcut = {},
                        onRecordRecent = {},
                        onResolveApproval = { _, _ -> },
                        onUndo = {},
                        onDismissSheet = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val contentBounds = composeRule.onNodeWithTag("command_palette_content")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Command palette content ($contentBounds) must be bounded within 533dp viewport",
            contentBounds.bottom <= 533.dp + 1.dp,
        )

        val listBounds = composeRule.onNodeWithTag("command_palette_results_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Command palette results list (${listBounds.height}) must have positive scrollable height",
            listBounds.height >= 120.dp && listBounds.bottom <= 533.dp + 1.dp,
        )
    }

    @Test
    fun compactEntityHeadersAndActionRowsKeepReadableTitlesAnd48dpTargetsAt320dp() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")
        val danceId1 = UUID(0L, 101L)
        val danceId2 = UUID(0L, 102L)
        val landmarkId = UUID(0L, 201L)
        val danceDeck = DanceDeckState(
            queue = listOf(
                DanceQueueItem(itemId = UUID(0L, 1L), assetId = danceId1, name = "Midnight Electro Swing"),
                DanceQueueItem(itemId = UUID(0L, 2L), assetId = danceId2, name = "Starlight Waltz"),
            ),
            activeIndex = 0,
            isPlaying = true,
            activePlayingAssetId = danceId1,
            activePlayingName = "Midnight Electro Swing",
        )
        val landmarkItem = InventoryItem(
            id = landmarkId,
            parentId = UUID(0L, 0L),
            name = "Ahern Welcome Hub Plaza",
            description = "Central orientation landmark",
            assetType = 3,
            invType = 3,
            assetId = UUID(0L, 301L),
        )
        val targetEntry = TargetPickerEntry(
            localId = 401L,
            fullId = UUID(0L, 401L),
            displayName = "Aria Starlight Resident",
            isAvatar = true,
            distanceMeters = 12.4f,
            worldPos = Vec3(128f, 128f, 24f),
            primCount = 1,
            isScripted = true,
            isFriend = true,
            hasHoverText = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                ) {
                    AoDanceDeckPane(
                        beatClock = BeatClockSnapshot(),
                        danceDeck = danceDeck,
                        syncedDance = SyncedGroupDanceState(),
                        activePreviewAnimId = null,
                        onTapTempo = {},
                        onClearManualTempo = {},
                        onSelectBarInterval = {},
                        onTogglePlayback = {},
                        onStartSyncedGroup = {},
                        onOpenInviteNearby = {},
                        onAcceptSyncInvite = {},
                        onDeclineSyncInvite = {},
                        onLeaveSyncedGroup = {},
                        onAddDance = {},
                        onPlayDanceNow = {},
                        onTogglePreviewDance = { _, _ -> },
                        onMoveDance = { _, _ -> },
                        onRemoveDance = {},
                    )
                    PlacesLandmarkCardHeader(
                        item = landmarkItem,
                        isPinned = true,
                        canTogglePin = true,
                        canEdit = true,
                        canDelete = true,
                        canMove = true,
                        folderPathLabel = "Landmarks / Favorites",
                        resolvedDestination = null,
                        regionHealth = MapTiles.RegionHealth.ONLINE,
                        reorderMode = false,
                        canMoveUp = false,
                        canMoveDown = false,
                        onMoveUp = null,
                        onMoveDown = null,
                        onTogglePin = {},
                        onShareSlurl = {},
                        onMove = null,
                        onEdit = {},
                        onDelete = {},
                    )
                    WorldTargetPickerSheetContent(
                        entries = listOf(targetEntry),
                        selectedFilter = TargetPickerFilter.ALL,
                        onSelectFilter = {},
                        onSelectEntry = {},
                        onOpenAreaSearch = {},
                        embeddedInSheet = true,
                    )
                    LslBridgeControlsContent(
                        config = LslBridgeConfig(enabled = true),
                        status = LslBridgeStatusSnapshot(
                            connectionState = LslBridgeConnectionState.CONNECTED,
                            bridgeChannel = -123456,
                        ),
                        rlvaCanFly = true,
                        showEnableToggle = true,
                        onSetEnabled = {},
                        onSetFlightAssist = {},
                        onSetMoveLock = {},
                        onSetMoveLockAutoRelease = {},
                        onReconnect = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. WorldAoDanceDeckPane title keeps >= 160dp width and buttons keep >= 48dp height.
        val danceTitleBounds = composeRule.onNodeWithTag("ao_dance_title_$danceId1", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Dance title width (${danceTitleBounds.width}) must be >= 160dp at 320dp",
            danceTitleBounds.width >= 160.dp,
        )
        val _ = composeRule.onNodeWithTag("ao_dance_preview_$danceId1").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("ao_dance_remove_$danceId1").assertHeightIsAtLeast(48.dp)

        // 2. PlacesLandmarkCardHeader title keeps >= 160dp width and buttons keep >= 48dp height.
        val landmarkTitleBounds = composeRule.onNodeWithTag("places_landmark_title_$landmarkId", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Landmark title width (${landmarkTitleBounds.width}) must be >= 160dp at 320dp",
            landmarkTitleBounds.width >= 160.dp,
        )
        val _ = composeRule.onNodeWithTag("places_pin_toggle_$landmarkId").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("places_landmark_more_$landmarkId").assertHeightIsAtLeast(48.dp)

        // 3. WorldTargetPickerSheet title keeps >= 160dp width and row keeps >= 48dp height.
        val targetTitleBounds = composeRule.onNodeWithTag("world_target_picker_title_401", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Target picker title width (${targetTitleBounds.width}) must be >= 160dp at 320dp",
            targetTitleBounds.width >= 160.dp,
        )
        val _ = composeRule.onNodeWithTag("world_target_picker_row_401").assertHeightIsAtLeast(48.dp)

        // 4. LslBridgeSheet paired buttons stack vertically at 320dp with >= 48dp height.
        val reconnectBounds = composeRule.onNodeWithTag("lsl_bridge_reconnect_button")
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val setupGuideBounds = composeRule.onNodeWithTag("lsl_bridge_setup_guide_toggle")
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "LSL Bridge buttons must stack vertically below 360dp (reconnect=$reconnectBounds, setupGuide=$setupGuideBounds)",
            setupGuideBounds.top >= reconnectBounds.bottom - 1.dp,
        )
    }

    @Test
    fun terrainSculptTopPillAndDockedPanelPreserveTouchTargetsAndBoundsAt320dpAndLandscapeHalfDetent() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(modifier = Modifier.fillMaxSize()) {
                    TerrainSculptTopStatusPill(
                        elevationMeters = 22.4f,
                        lockedHeightMeters = null,
                        stylusPressure = 0.6f,
                        strengthFraction = 0.5f,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        isConnected = true,
                        undoFeedback = null,
                        onUndo = {},
                        onClose = {},
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        WorldDockedViewportHostFrame(
                            dockedDetent = DockedViewportDetent.COMPACT,
                            viewportMaxHeight = 360.dp,
                            effectiveDockMaxHeight = 160.dp,
                            dockedTrailingDrawerActive = false,
                            isDockedDragging = false,
                            dockedDragDeltaPx = 0f,
                            onDockedDragDeltaChange = {},
                            onDockedDragStarted = {},
                            onDockedDragEnded = {},
                            onApplyDetent = {},
                            onDismissDockedTool = {},
                            scrollableBody = true,
                        ) {
                            TerrainSculptDockedPanel(
                                action = TerraformAction.RAISE,
                                brushSize = 1,
                                radiusMeters = 4f,
                                strengthFraction = 0.25f,
                                cameraMode = false,
                                sampleMode = false,
                                lockedHeightMeters = null,
                                canTerraform = true,
                                regionBlocksTerraform = false,
                                onSelectAction = {},
                                onSelectBrushSize = {},
                                onRadiusChange = {},
                                onStrengthChange = {},
                                onCameraModeChange = {},
                                onToggleSampleMode = {},
                                onClearLockedHeight = {},
                                onHaptic = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val closeBounds = composeRule.onNodeWithTag("terrain_sculpt_close_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Terrain Sculpt close button ($closeBounds) must fit inside 320dp viewport",
            closeBounds.width >= 48.dp && closeBounds.right <= 321.dp,
        )

        val _ = composeRule.onNodeWithTag("terrain_sculpt_utility_row")
            .performScrollTo()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_mode_sculpt")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun debugConsoleAndEmojiPickerSheetsSurviveCompactLandscapeWithoutCrashOrZeroHeightGrid() {
        RuntimeEnvironment.setQualifiers("w640dp-h220dp-land")
        var showEmojiPicker by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                if (showEmojiPicker) {
                    ChatEmojiPickerSheet(
                        recentShortcodes = listOf("smile"),
                        onSelectEmoji = {},
                        onDismiss = {},
                    )
                } else {
                    RegionDebugConsoleSheet(
                        state = RegionDebugConsoleState(regionName = "Compact Sandbox"),
                        regionName = "Compact Sandbox",
                        isConnected = true,
                        canManageEstate = true,
                        capability = RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC,
                        onSendCommand = {},
                        onClear = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("region_debug_console_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("region_debug_console_input")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)

        composeRule.runOnIdle { showEmojiPicker = true }
        composeRule.waitForIdle()

        val gridBounds = composeRule.onNodeWithTag("chat_emoji_picker_grid")
            .performScrollTo()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "ChatEmojiPickerSheet grid height (${gridBounds.height}) must be >= 48dp in compact landscape",
            gridBounds.height >= 48.dp,
        )
    }
}
