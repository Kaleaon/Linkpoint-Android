package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-land")
class NonWorldSplitPrimarySubViewBarRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost(): ViewerHost = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Suppress("UNCHECKED_CAST")
    private fun seedConnectedInventory(host: ViewerHost) {
        host.networkMonitor.setOnlineStatus(true)
        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val rootId = UUID.fromString("00000000-0000-0000-0000-000000000100")
        val objectsId = UUID.fromString("00000000-0000-0000-0000-000000000101")
        val itemId = UUID.fromString("00000000-0000-0000-0000-000000000201")
        val inventoryState = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            ),
            items = linkedMapOf(
                objectsId to listOf(
                    InventoryItem(
                        id = itemId,
                        parentId = objectsId,
                        name = "Test Crate",
                        assetType = 6,
                        invType = 6,
                        description = "",
                        assetId = null,
                        ownerMask = InventoryItem.PERM_COPY,
                    ),
                ),
            ),
            loaded = setOf(rootId, objectsId),
        )
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (invField.get(host.session) as MutableStateFlow<InventoryState>).value = inventoryState
    }

    private fun DpRect.centerX(): Float = (left.value + right.value) / 2f

    private fun assertContainedHorizontally(
        label: String,
        inner: DpRect,
        outer: DpRect,
        toleranceDp: Float = 1.5f,
    ) {
        assertTrue(
            "$label ($inner) must not extend past outer left (${outer.left})",
            inner.left.value >= outer.left.value - toleranceDp,
        )
        assertTrue(
            "$label ($inner) must not extend past outer right (${outer.right})",
            inner.right.value <= outer.right.value + toleranceDp,
        )
    }

    private fun assertHorizontallyDisjoint(
        labelA: String,
        boundsA: DpRect,
        labelB: String,
        boundsB: DpRect,
        toleranceDp: Float = 1.5f,
    ) {
        val disjoint = boundsA.right.value <= boundsB.left.value + toleranceDp ||
            boundsB.right.value <= boundsA.left.value + toleranceDp
        assertTrue(
            "$labelA ($boundsA) must not horizontally overlap $labelB ($boundsB)",
            disjoint,
        )
    }

    @Composable
    private fun TabletRootMainActiveContentHarness(
        host: ViewerHost,
        pack: LayoutPack,
        railWidthDp: Dp,
        viewportWidthDp: Int,
        viewportHeightDp: Int,
        destination: NavDestination,
        sidePaneVisible: Boolean,
        layoutDirection: LayoutDirection,
    ) {
        val windowClass = classifyWindowLayout(
            widthDp = viewportWidthDp.toFloat(),
            heightDp = viewportHeightDp.toFloat(),
            posture = WindowPostureState.FLAT,
        )
        val navLayout = remember { NavigationLayoutProjection() }
        val snack = remember { SnackbarHostState() }
        val splitSelectionState = remember { NonWorldSplitSelectionState() }
        val hasOpenModalState = remember { mutableStateOf(false) }
        val shellActiveMoreState = remember { mutableStateOf<String?>(null) }
        val currentNavLayoutState = remember(navLayout) { mutableStateOf(navLayout) }
        val currentDestinationBadgesState = remember { mutableStateOf(emptyMap<NavDestination, Int>()) }
        val currentHandleSelectDestinationState = remember { mutableStateOf<(NavDestination) -> Unit>({}) }
        val camHudBridge = remember { DesktopCameraHudOverlayBridge() }
        val dockedToolBridge = remember { DesktopDockedToolOverlayBridge() }

        CompositionLocalProvider(
            LocalWindowPosture provides WindowPostureState.FLAT,
            LocalWindowLayoutClass provides windowClass,
            LocalLayoutDirection provides layoutDirection,
            LocalShellCompactHeightPolicy provides ShellCompactHeightPolicy(
                isCompactHeight = false,
                useStartRail = true,
                hideBottomBar = true,
                collapseHeaderToSingleLine = false,
                mergeHeaderIntoRail = false,
            ),
        ) {
            val linkpointWindowClass = currentLinkpointWindowClass()
            var postRailSplitState by remember(linkpointWindowClass, viewportWidthDp, railWidthDp) {
                mutableStateOf(
                    resolveRootPostRailSplitState(
                        windowClass = linkpointWindowClass,
                        containerWidthDp = (viewportWidthDp - railWidthDp.value).coerceAtLeast(0f),
                        desktopFloatersEnabled = false,
                    ),
                )
            }
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .width(railWidthDp)
                            .fillMaxHeight()
                            .testTag("test_tablet_start_rail"),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        RootMainActiveContent(
                            host = host,
                            currentDestination = destination,
                            isZen = false,
                            toggleZen = {},
                            snack = snack,
                            desktopFloatersEnabled = false,
                            pocketModeEnabled = false,
                            worldVisited = false,
                            keepWorldInBackground = false,
                            appInForeground = true,
                            backgroundWorldTeardownActive = false,
                            splitCockpitEnabled = false,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            splitCockpitFocusNonce = 0,
                            returnDestination = null,
                            desktopMoreModalOpen = false,
                            desktopFloaterFocusRequestNonce = 0,
                            hud2dEditLayoutMode = false,
                            camHudBridge = camHudBridge,
                            dockedToolBridge = dockedToolBridge,
                            persistentSidePaneMode = PersistentSidePaneMode.BOTH,
                            explicitSidePaneModeDestination = null,
                            sidePaneVisible = sidePaneVisible,
                            splitSelectionState = splitSelectionState,
                            activePostRailSplitState = postRailSplitState,
                            hasOpenModalState = hasOpenModalState,
                            shellActiveMoreState = shellActiveMoreState,
                            currentNavLayoutState = currentNavLayoutState,
                            currentDestinationBadgesState = currentDestinationBadgesState,
                            currentHandleSelectDestinationState = currentHandleSelectDestinationState,
                            worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                            onUpdatePostRailSplitState = { postRailSplitState = it },
                            onUpdateSplitCockpitAvailable = {},
                            onUpdateDesktopFloatersModeActive = {},
                            onDesktopFloaterFocusChanged = {},
                            onDesktopModalOverlayOpenChanged = {},
                            onDismissDesktopMoreModal = {},
                            onReturnFocusToViewport = {},
                            onSelectSplitPaneTab = {},
                            onOpenDockedPane = {},
                            onSetSplitCockpitEnabled = {},
                            onSetDestination = {},
                            onSetReturnDestination = {},
                            onSetPersistentSidePaneMode = {},
                            onSetExplicitSidePaneModeDestination = {},
                            onToggleSidePaneVisible = {},
                            onApplyProgrammaticNavigation = { _, _ -> },
                            onOpenSettingsDestination = { _, _ -> },
                        )
                    }
                }
            }
        }
    }

    private fun verifyPressOpenSplitAt(viewportWidthDp: Int, viewportHeightDp: Int) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthDp}dp-h${viewportHeightDp}dp-land")
        val host = testHost()
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        var direction by mutableStateOf(LayoutDirection.Ltr)
        composeRule.setContent {
            TabletRootMainActiveContentHarness(
                host = host,
                pack = LayoutPacks.PRESS,
                railWidthDp = 150.dp,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                destination = NavDestination.CHAT,
                sidePaneVisible = true,
                layoutDirection = direction,
            )
        }

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread { direction = dir }
            composeRule.waitForIdle()

            val splitHostBounds = composeRule.onNodeWithTag("non_world_split_host")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val subViewBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertContainedHorizontally(
                label = "Press ${viewportWidthDp}x$viewportHeightDp ($dir) SubViewBarHost",
                inner = subViewBounds,
                outer = primaryBounds,
            )
            assertHorizontallyDisjoint(
                labelA = "Press ${viewportWidthDp}x$viewportHeightDp ($dir) SubViewBarHost",
                boundsA = subViewBounds,
                labelB = "non_world_split_secondary_pane",
                boundsB = secondaryBounds,
            )
            assertTrue(
                "Press ${viewportWidthDp}x$viewportHeightDp ($dir) 520dp bar (${subViewBounds.width}) " +
                    "must center within 1dp of primary pane center (${primaryBounds.centerX()} vs ${subViewBounds.centerX()})",
                abs(subViewBounds.centerX() - primaryBounds.centerX()) <= 1.0f,
            )
            assertEquals(
                "Secondary pane must align flush with top of split host",
                splitHostBounds.top.value,
                secondaryBounds.top.value,
                1.0f,
            )
        }
    }

    @Test
    fun press1280x800_openSidePane_centers520dpSubViewBarInsidePrimaryPane_ltrAndRtl() {
        verifyPressOpenSplitAt(viewportWidthDp = 1280, viewportHeightDp = 800)
    }

    @Test
    fun press1024x768_openSidePane_centers520dpSubViewBarInsidePrimaryPane_ltrAndRtl() {
        verifyPressOpenSplitAt(viewportWidthDp = 1024, viewportHeightDp = 768)
    }

    @Test
    fun press1280x800_collapsedSidePane_centers520dpSubViewBarAndClears48dpToggleRail_ltrAndRtl() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val host = testHost()
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        var direction by mutableStateOf(LayoutDirection.Ltr)
        composeRule.setContent {
            TabletRootMainActiveContentHarness(
                host = host,
                pack = LayoutPacks.PRESS,
                railWidthDp = 150.dp,
                viewportWidthDp = 1280,
                viewportHeightDp = 800,
                destination = NavDestination.CHAT,
                sidePaneVisible = false,
                layoutDirection = direction,
            )
        }

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread { direction = dir }
            composeRule.waitForIdle()

            val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val toggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val subViewBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertContainedHorizontally(
                label = "Press collapsed ($dir) SubViewBarHost",
                inner = subViewBounds,
                outer = primaryBounds,
            )
            assertHorizontallyDisjoint(
                labelA = "Press collapsed ($dir) SubViewBarHost",
                boundsA = subViewBounds,
                labelB = "non_world_side_pane_toggle",
                boundsB = toggleBounds,
            )
            assertTrue(
                "Press collapsed ($dir) 520dp bar must center within 1dp of expanded primary pane " +
                    "(${primaryBounds.centerX()} vs ${subViewBounds.centerX()})",
                abs(subViewBounds.centerX() - primaryBounds.centerX()) <= 1.0f,
            )
            assertEquals("Collapsed toggle rail width must be 48dp", 48f, toggleBounds.width.value, 1.5f)
        }
    }

    @Test
    fun polished1280x800_openAndCollapsed_subViewBarAlignsToPrimaryPaneWithoutOverlap_ltrAndRtl() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val host = testHost()
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        var direction by mutableStateOf(LayoutDirection.Ltr)
        var sidePaneVisible by mutableStateOf(true)
        composeRule.setContent {
            TabletRootMainActiveContentHarness(
                host = host,
                pack = LayoutPacks.POLISHED,
                railWidthDp = 107.dp,
                viewportWidthDp = 1280,
                viewportHeightDp = 800,
                destination = NavDestination.CHAT,
                sidePaneVisible = sidePaneVisible,
                layoutDirection = direction,
            )
        }

        for (visible in listOf(true, false)) {
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread {
                    sidePaneVisible = visible
                    direction = dir
                }
                composeRule.waitForIdle()

                val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val subViewBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()

                assertContainedHorizontally(
                    label = "Polished visible=$visible ($dir) SubViewBarHost",
                    inner = subViewBounds,
                    outer = primaryBounds,
                )
                assertEquals(
                    "Polished visible=$visible ($dir) SubViewBarHost should fill primary pane width",
                    primaryBounds.width.value,
                    subViewBounds.width.value,
                    2.0f,
                )
                if (visible) {
                    val secondaryBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertHorizontallyDisjoint(
                        labelA = "Polished open ($dir) SubViewBarHost",
                        boundsA = subViewBounds,
                        labelB = "non_world_split_secondary_pane",
                        boundsB = secondaryBounds,
                    )
                } else {
                    val toggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertHorizontallyDisjoint(
                        labelA = "Polished collapsed ($dir) SubViewBarHost",
                        boundsA = subViewBounds,
                        labelB = "non_world_side_pane_toggle",
                        boundsB = toggleBounds,
                    )
                }
            }
        }
    }

    @Test
    fun dualPaneInventory1280x800_separatesPrimarySubViewBarFromSecondaryInlineTabs_ltrAndRtl() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val host = testHost()
        seedConnectedInventory(host)
        host.subViews.reset()
        host.inventoryNavigation.selectTab("all", recordHistory = false)
        host.inventoryPaneCoordinator.setDualPaneEnabled(true)

        var direction by mutableStateOf(LayoutDirection.Ltr)
        composeRule.setContent {
            TabletRootMainActiveContentHarness(
                host = host,
                pack = LayoutPacks.POLISHED,
                railWidthDp = 107.dp,
                viewportWidthDp = 1280,
                viewportHeightDp = 800,
                destination = NavDestination.INVENTORY,
                sidePaneVisible = true,
                layoutDirection = direction,
            )
        }

        try {
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread { direction = dir }
                composeRule.waitForIdle()

                val splitHostBounds = composeRule.onNodeWithTag("non_world_split_host")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val primaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val secondaryHostBounds = composeRule.onNodeWithTag("inventory_dual_pane_secondary_host")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()

                // Primary pane hosts exactly one SubViewBarHost and suppresses duplicate inline inventory tabs.
                val _ = composeRule.onAllNodes(
                    hasTestTag("themed_segmented_subview_bar") and
                        hasAnyAncestor(hasTestTag("non_world_split_primary_pane")),
                ).assertCountEquals(1)
                val primaryBarBounds = composeRule.onNode(
                    hasTestTag("themed_segmented_subview_bar") and
                        hasAnyAncestor(hasTestTag("non_world_split_primary_pane")),
                ).assertIsDisplayed().getUnclippedBoundsInRoot()

                assertContainedHorizontally(
                    label = "Dual-pane inventory ($dir) primary SubViewBarHost",
                    inner = primaryBarBounds,
                    outer = primaryBounds,
                )
                assertHorizontallyDisjoint(
                    labelA = "Dual-pane inventory ($dir) primary SubViewBarHost",
                    boundsA = primaryBarBounds,
                    labelB = "inventory_dual_pane_secondary_host",
                    boundsB = secondaryHostBounds,
                )
                assertEquals(
                    "Dual-pane secondary inventory host must align flush with top of split host",
                    splitHostBounds.top.value,
                    secondaryHostBounds.top.value,
                    1.0f,
                )

                // Primary inventory suppresses duplicate inline tabs because the shell SubViewBarHost is hosted in primaryTopChrome.
                val _ = composeRule.onAllNodes(
                    hasTestTag("inventory_inline_tabs") and
                        hasAnyAncestor(hasTestTag("non_world_split_primary_pane")),
                ).assertCountEquals(0)

                // Secondary dual-pane inventory keeps its own inline tab strip inside the secondary pane.
                val secondaryInlineTabsBounds = composeRule.onNode(
                    hasTestTag("inventory_inline_tabs") and
                        hasAnyAncestor(hasTestTag("inventory_dual_pane_secondary_host")),
                ).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertContainedHorizontally(
                    label = "Dual-pane inventory ($dir) secondary inline tabs",
                    inner = secondaryInlineTabsBounds,
                    outer = secondaryHostBounds,
                )
            }
        } finally {
            host.inventoryPaneCoordinator.setDualPaneEnabled(false)
        }
    }

    @Test
    fun nonWorldSplitHost_providesPrimaryPaneWidthToPrimaryTopChrome() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val host = testHost()
        var sidePaneVisible by mutableStateOf(true)
        var observedAvailableWidthDp: Dp? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 1129.dp.toPx() }
            val heightPx = with(density) { 800.dp.toPx() }
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    NonWorldSplitHost(
                        host = host,
                        destination = NavDestination.CHAT,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        primaryTopChrome = {
                            observedAvailableWidthDp = LocalCompactNavBarAvailableWidth.current
                            SubViewBarHost(
                                host = host,
                                screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                            )
                        },
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val openPrimaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        assertNotNull("Expected LocalCompactNavBarAvailableWidth to be provided", observedAvailableWidthDp)
        assertEquals(
            "Open split primaryTopChrome must receive primary pane width",
            openPrimaryBounds.width.value,
            observedAvailableWidthDp!!.value,
            1.5f,
        )

        composeRule.runOnUiThread { sidePaneVisible = false }
        composeRule.waitForIdle()

        val collapsedPrimaryBounds = composeRule.onNodeWithTag("non_world_split_primary_pane").getUnclippedBoundsInRoot()
        assertEquals(
            "Collapsed split primaryTopChrome must update to expanded primary pane width",
            collapsedPrimaryBounds.width.value,
            observedAvailableWidthDp!!.value,
            1.5f,
        )
    }
}
