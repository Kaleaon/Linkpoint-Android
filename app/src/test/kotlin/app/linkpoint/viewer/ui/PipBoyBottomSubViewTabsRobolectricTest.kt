package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipBoyBottomSubViewTabsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost(): ViewerHost = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Suppress("UNCHECKED_CAST")
    private fun seedOnlineConnectedHost(host: ViewerHost) {
        host.networkMonitor.setOnlineStatus(true)
        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(host.session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedSampleInventory(host: ViewerHost) {
        val rootId = UUID.fromString("00000000-0000-0000-0000-000000000100")
        val outfitsId = UUID.fromString("00000000-0000-0000-0000-000000000101")
        val itemId = UUID.fromString("00000000-0000-0000-0000-000000000201")
        val inventoryState = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                outfitsId to InventoryFolder(outfitsId, rootId, "Gear Locker", -1, 1),
            ),
            items = linkedMapOf(
                outfitsId to listOf(
                    InventoryItem(
                        id = itemId,
                        parentId = outfitsId,
                        name = "Vault Jumpsuit",
                        assetType = InventoryActionLogic.ASSET_CLOTHING,
                        invType = 18,
                        description = "",
                        assetId = null,
                        ownerMask = InventoryItem.PERM_COPY,
                    ),
                ),
            ),
            loaded = setOf(rootId, outfitsId),
        )
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (field.get(host.session) as MutableStateFlow<InventoryState>).value = inventoryState
    }

    @Composable
    private fun PipBoyCompactShellWithSubViewHost(
        host: ViewerHost,
        destination: NavDestination,
        screenKey: String?,
        title: String = "Chat",
        fontScale: Float = 1.0f,
        imeVisible: Boolean = false,
        isWide: Boolean = false,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp? = null,
        bodyContent: @Composable () -> Unit,
    ) {
        LaunchedEffect(host) {
            host.networkMonitor.setOnlineStatus(true)
        }
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
        ) {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
            ) {
                val state = ShellChromeState(
                    title = title,
                    subtitle = "Ahern Region",
                    balance = "L$ 1,250",
                    isWide = isWide,
                    isCompactHeight = isCompactHeight,
                    viewportWidthDp = viewportWidthDp,
                    snack = remember { SnackbarHostState() },
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = destination,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                )
                PipBoyConsoleShell(state = state) {
                    val navChrome = LocalLinkpointLayout.current.navChrome
                    val useStartRail = LocalShellCompactHeightPolicy.current.useStartRail
                    val inSplitPane = LocalInSplitCockpitPane.current
                    val suppressTop = shouldSuppressTopSubViewBar(
                        navChrome = navChrome,
                        screenKey = screenKey,
                        useStartRail = useStartRail,
                        inSplitPane = inSplitPane,
                    )
                    val dockBottom = shouldDockBottomSubViewBar(
                        navChrome = navChrome,
                        screenKey = screenKey,
                        useStartRail = useStartRail,
                        inSplitPane = inSplitPane,
                    )
                    Column(Modifier.fillMaxSize()) {
                        if (!suppressTop) {
                            SubViewBarHost(host = host, screenKey = screenKey)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("shell_test_content_area"),
                        ) {
                            bodyContent()
                        }
                        if (dockBottom && !imeVisible) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("shell_pipboy_bottom_subview_bar"),
                            ) {
                                SubViewBarHost(host = host, screenKey = screenKey)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun allLiveShellScreensFollowCompactAndWidePipBoyPlacementRules() {
        val liveScreens = ScreenSubViewRegistry.LIVE_SHELL_SCREENS
        assertTrue("Expected live shell screens to be non-empty", liveScreens.isNotEmpty())
        liveScreens.forEach { screenKey ->
            assertTrue(
                "Compact Pip-Boy without start rail must suppress top sub-view bar for $screenKey",
                shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, screenKey, useStartRail = false),
            )
            if (screenKey == ScreenSubViewRegistry.SCREEN_INVENTORY) {
                assertFalse(
                    "Pip-Boy Inventory must not duplicate shell bottom sub-view bar",
                    shouldDockBottomSubViewBar(NavChrome.PIP_BOY, screenKey, useStartRail = false),
                )
                assertTrue(
                    "Start-rail Pip-Boy Inventory must suppress top bar because Inventory owns PipBoyInventoryThumbTabs",
                    shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, screenKey, useStartRail = true),
                )
                assertTrue(
                    "Split-pane Pip-Boy Inventory must suppress top bar because Inventory owns PipBoyInventoryThumbTabs",
                    shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, screenKey, useStartRail = false, inSplitPane = true),
                )
            } else {
                assertTrue(
                    "Compact Pip-Boy without start rail must dock bottom sub-view bar for $screenKey",
                    shouldDockBottomSubViewBar(NavChrome.PIP_BOY, screenKey, useStartRail = false),
                )
                assertFalse(
                    "Start-rail Pip-Boy must keep pane-local top sub-view bar for $screenKey",
                    shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, screenKey, useStartRail = true),
                )
                assertFalse(
                    "Start-rail Pip-Boy must never dock bottom sub-view bar for $screenKey",
                    shouldDockBottomSubViewBar(NavChrome.PIP_BOY, screenKey, useStartRail = true),
                )
                assertFalse(
                    "Split-pane Pip-Boy must keep pane-local top sub-view bar for $screenKey",
                    shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, screenKey, useStartRail = false, inSplitPane = true),
                )
                assertFalse(
                    "Split-pane Pip-Boy must never dock bottom sub-view bar for $screenKey",
                    shouldDockBottomSubViewBar(NavChrome.PIP_BOY, screenKey, useStartRail = false, inSplitPane = true),
                )
            }
        }

        assertTrue(shouldDockInventoryThumbTabsAtBottom(useStartRail = false, inSplitPane = false))
        assertFalse(shouldDockInventoryThumbTabsAtBottom(useStartRail = true, inSplitPane = false))
        assertFalse(shouldDockInventoryThumbTabsAtBottom(useStartRail = false, inSplitPane = true))

        // Non-Pip-Boy NavChrome packs keep their existing top placement.
        val nonPipBoyChromes = NavChrome.entries.filter { it != NavChrome.PIP_BOY }
        nonPipBoyChromes.forEach { chrome ->
            assertFalse(shouldSuppressTopSubViewBar(chrome, ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = false))
            assertFalse(shouldDockBottomSubViewBar(chrome, ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = false))
            assertFalse(shouldDockPeopleHubParentTabsAtBottom(chrome, useStartRail = false))
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPortraitPipBoyChatDocksCrtSubViewTabsAboveBottomDockAndKeepsTopChromeCompact() {
        val host = testHost()
        seedOnlineConnectedHost(host)
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            PipBoyCompactShellWithSubViewHost(
                host = host,
                destination = NavDestination.CHAT,
                screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                fontScale = 1.0f,
            ) {
                Text("Chat body")
            }
        }
        composeRule.waitForIdle()

        val telemetryBounds = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("shell_test_content_area").getUnclippedBoundsInRoot()
        val subViewBounds = composeRule.onNodeWithTag("shell_pipboy_bottom_subview_bar").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").getUnclippedBoundsInRoot()

        // Top chrome height stays compact (~89dp at 1.0x) with no sub-view bar stacked at top.
        assertTrue(
            "Expected compact 1.0x top chrome <= 95.dp, was ${contentBounds.top} (telemetry=$telemetryBounds, subView=$subViewBounds, dock=$dockBounds)",
            contentBounds.top <= 95.dp,
        )
        assertTrue(
            "Telemetry bar bottom (${telemetryBounds.bottom}) must sit directly above content (${contentBounds.top})",
            contentBounds.top <= telemetryBounds.bottom + 4.dp,
        )
        // Sub-view bar docks directly below content and directly above shell_pipboy_bottom_dock.
        assertTrue(
            "Bottom sub-view bar top (${subViewBounds.top}) must sit below content (${contentBounds.bottom})",
            subViewBounds.top >= contentBounds.bottom - 1.dp,
        )
        assertTrue(
            "Bottom sub-view bar bottom (${subViewBounds.bottom}) must sit above primary dock (${dockBounds.top})",
            subViewBounds.bottom <= dockBounds.top + 1.dp,
        )

        // Active tab renders clean TalkBack label `LOCAL` with >= 48dp touch target and cleared `>` prompt node;
        // inactive tabs have no prompt node.
        val _ = composeRule.onNodeWithTag("chat_tab_local")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("LOCAL")
        val _ = composeRule.onNodeWithTag("chat_tab_local_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("chat_tab_messages_pipboy_prompt", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_tab_messages")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("MESSAGES")
        val _ = composeRule.onNodeWithTag("chat_tab_groups")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Switching to Messages moves the cleared `>` active prompt node and keeps merged semantics clean.
        val _ = composeRule.onNodeWithTag("chat_tab_messages").performClick()
        composeRule.waitForIdle()
        assertEquals("im", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_CHAT))
        val _ = composeRule.onNodeWithTag("chat_tab_messages")
            .assertIsSelected()
            .assertTextEquals("MESSAGES")
        val _ = composeRule.onNodeWithTag("chat_tab_messages_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("chat_tab_local_pipboy_prompt", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPortraitPipBoyChatAt150FontScaleKeepsTopChromeCompactAndTabs48dp() {
        val host = testHost()
        seedOnlineConnectedHost(host)
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            PipBoyCompactShellWithSubViewHost(
                host = host,
                destination = NavDestination.CHAT,
                screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                fontScale = 1.5f,
            ) {
                Text("Chat body 1.5x")
            }
        }
        composeRule.waitForIdle()

        val contentBounds = composeRule.onNodeWithTag("shell_test_content_area").getUnclippedBoundsInRoot()
        val subViewBounds = composeRule.onNodeWithTag("shell_pipboy_bottom_subview_bar").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").getUnclippedBoundsInRoot()

        // Top chrome height at 1.5x font scale stays ~147dp (no 68dp sub-view bar stacked at top).
        assertTrue(
            "Expected compact 1.5x top chrome <= 155.dp, was ${contentBounds.top}",
            contentBounds.top <= 155.dp,
        )
        assertTrue(
            "Bottom sub-view bar (${subViewBounds.bottom}) must stay above dock (${dockBounds.top})",
            subViewBounds.bottom <= dockBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("chat_tab_local")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("LOCAL")
        val _ = composeRule.onNodeWithTag("chat_tab_local_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPortraitPipBoyHidesBottomSubViewBarWhenImeIsVisible() {
        val host = testHost()
        host.subViews.reset()

        composeRule.setContent {
            PipBoyCompactShellWithSubViewHost(
                host = host,
                destination = NavDestination.CHAT,
                screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                imeVisible = true,
            ) {
                Text("Composer active")
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_pipboy_bottom_subview_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_tab_local").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPortraitPipBoyPeopleHubDocksParentTabsAtBottomAndStylesChildFilterStrip() {
        val host = testHost()
        seedOnlineConnectedHost(host)
        host.subViews.reset()

        composeRule.setContent {
            PipBoyCompactShellWithSubViewHost(
                host = host,
                destination = NavDestination.FRIENDS,
                title = "People",
                screenKey = resolveSubViewKey(
                    destination = NavDestination.FRIENDS,
                    activeMoreSubscreen = null,
                    activeWorldToolName = null,
                ),
            ) {
                PeopleHubScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val filterStripBounds = composeRule
            .onNodeWithTag("people_subscreen_filter_strip_people")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val bottomParentBounds = composeRule
            .onNodeWithTag("people_hub_pipboy_bottom_tabs")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val dockBounds = composeRule
            .onNodeWithTag("shell_pipboy_bottom_dock")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        // Parent hub tabs sit at bottom thumb zone below child filter strip and above primary dock.
        assertTrue(
            "PeopleHub parent tabs top (${bottomParentBounds.top}) must be below child filter strip (${filterStripBounds.bottom})",
            bottomParentBounds.top >= filterStripBounds.bottom,
        )
        assertTrue(
            "PeopleHub parent tabs bottom (${bottomParentBounds.bottom}) must sit above primary dock (${dockBounds.top})",
            bottomParentBounds.bottom <= dockBounds.top + 1.dp,
        )
        // Exactly one parent tab bar (no duplicate shell bar).
        composeRule.onAllNodesWithTag("themed_segmented_subview_bar").assertCountEquals(1)
        val _ = composeRule.onNodeWithTag("people_hub_tab_friends")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("FRIENDS")
        val _ = composeRule.onNodeWithTag("people_hub_tab_friends_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("people_tab_all")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("ALL", substring = true)
        val _ = composeRule.onNodeWithTag("people_tab_all_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun splitCockpitPipBoyPaneRendersPaneLocalCrtSubViewTabs() {
        val host = testHost()
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
            ) {
                AdaptiveSplitCockpitPane(
                    host = host,
                    selected = SplitCockpitPane.CHAT,
                    onSelect = {},
                    onCollapse = {},
                    onExpandFullScreen = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_tab_local")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("LOCAL")
        val _ = composeRule.onNodeWithTag("chat_tab_local_pipboy_prompt", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpPipBoyChatDocksSubViewTabsAtTopWhenRailIsActive() {
        val host = testHost()
        seedOnlineConnectedHost(host)
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            PipBoyCompactShellWithSubViewHost(
                host = host,
                destination = NavDestination.CHAT,
                screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                isWide = false,
                isCompactHeight = true,
                viewportWidthDp = 640.dp,
            ) {
                Text("Landscape chat body")
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_pipboy_bottom_dock").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_pipboy_bottom_subview_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("people_hub_pipboy_bottom_tabs").assertDoesNotExist()

        val subViewBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("shell_test_content_area").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected top-docked sub-view bar (${subViewBounds.bottom}) above content (${contentBounds.top})",
            subViewBounds.bottom <= contentBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("chat_tab_local")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpPipBoyPeopleHubDocksParentTabsAtTopWhenRailIsActive() {
        val host = testHost()
        seedOnlineConnectedHost(host)
        host.subViews.reset()

        composeRule.setContent {
            PipBoyCompactShellWithSubViewHost(
                host = host,
                destination = NavDestination.FRIENDS,
                title = "People",
                screenKey = resolveSubViewKey(
                    destination = NavDestination.FRIENDS,
                    activeMoreSubscreen = null,
                    activeWorldToolName = null,
                ),
                isWide = false,
                isCompactHeight = true,
                viewportWidthDp = 640.dp,
            ) {
                PeopleHubScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_pipboy_bottom_subview_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("people_hub_pipboy_bottom_tabs").assertDoesNotExist()

        val parentTabsBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        val filterStripBounds = composeRule.onNodeWithTag("people_subscreen_filter_strip_people").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PeopleHub parent tabs (${parentTabsBounds.bottom}) above child filter strip (${filterStripBounds.top})",
            parentTabsBounds.bottom <= filterStripBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("people_hub_tab_friends")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpPipBoyInventoryDocksThumbTabsAtTopWithNoDuplicateBar() {
        val host = testHost()
        seedOnlineConnectedHost(host)
        seedSampleInventory(host)
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            PipBoyCompactShellWithSubViewHost(
                host = host,
                destination = NavDestination.INVENTORY,
                title = "Inventory",
                screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY,
                isWide = false,
                isCompactHeight = true,
                viewportWidthDp = 640.dp,
            ) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_pipboy_bottom_subview_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()

        val tabsBounds = composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs").assertIsDisplayed().getUnclippedBoundsInRoot()
        val commandBarBounds = composeRule.onNodeWithTag("inventory_pipboy_command_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Inventory tabs (${tabsBounds.bottom}) docked above command bar (${commandBarBounds.top})",
            tabsBounds.bottom <= commandBarBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("inventory_tab_all")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun wideLandscape800dpPipBoyChatPeopleAndInventoryDockSubViewTabsAtTop() {
        RuntimeEnvironment.setQualifiers("w800dp-h360dp-land")
        val host = testHost()
        seedOnlineConnectedHost(host)
        seedSampleInventory(host)
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        val activeDestination = androidx.compose.runtime.mutableStateOf(NavDestination.CHAT)
        composeRule.setContent {
            val dest = activeDestination.value
            val screenKey = when (dest) {
                NavDestination.CHAT -> ScreenSubViewRegistry.SCREEN_CHAT

                NavDestination.FRIENDS -> resolveSubViewKey(
                    destination = NavDestination.FRIENDS,
                    activeMoreSubscreen = null,
                    activeWorldToolName = null,
                )

                NavDestination.INVENTORY -> ScreenSubViewRegistry.SCREEN_INVENTORY

                else -> null
            }
            PipBoyCompactShellWithSubViewHost(
                host = host,
                destination = dest,
                title = dest.name,
                screenKey = screenKey,
                isWide = true,
                isCompactHeight = true,
                viewportWidthDp = 800.dp,
            ) {
                when (dest) {
                    NavDestination.CHAT -> Text("Wide landscape chat body")
                    NavDestination.FRIENDS -> PeopleHubScreen(host = host)
                    NavDestination.INVENTORY -> InventoryScreen(host = host)
                    else -> Unit
                }
            }
        }
        composeRule.waitForIdle()

        // Chat at 800x360dp
        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_pipboy_bottom_dock").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_pipboy_bottom_subview_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("people_hub_pipboy_bottom_tabs").assertDoesNotExist()
        val chatSubViewBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        val chatContentBounds = composeRule.onNodeWithTag("shell_test_content_area").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 800x360dp Chat sub-view bar (${chatSubViewBounds.bottom}) above content (${chatContentBounds.top})",
            chatSubViewBounds.bottom <= chatContentBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("chat_tab_local")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)

        // People at 800x360dp
        activeDestination.value = NavDestination.FRIENDS
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_pipboy_bottom_subview_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("people_hub_pipboy_bottom_tabs").assertDoesNotExist()
        val peopleParentBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        val peopleFilterBounds = composeRule.onNodeWithTag("people_subscreen_filter_strip_people").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 800x360dp PeopleHub parent tabs (${peopleParentBounds.bottom}) above child filter strip (${peopleFilterBounds.top})",
            peopleParentBounds.bottom <= peopleFilterBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("people_hub_tab_friends")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)

        // Inventory at 800x360dp
        activeDestination.value = NavDestination.INVENTORY
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_pipboy_bottom_subview_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("people_hub_pipboy_bottom_tabs").assertDoesNotExist()
        composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()
        val tabsBounds = composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs").assertIsDisplayed().getUnclippedBoundsInRoot()
        val commandBarBounds = composeRule.onNodeWithTag("inventory_pipboy_command_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 800x360dp Inventory tabs (${tabsBounds.bottom}) above command bar (${commandBarBounds.top})",
            tabsBounds.bottom <= commandBarBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("inventory_tab_all")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun bookPostureSplitCockpitPipBoyPeopleAndInventoryDockSubViewTabsAtTop() {
        val host = testHost()
        seedOnlineConnectedHost(host)
        seedSampleInventory(host)
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        val bookPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 768.dp,
        )
        assertFalse("Book posture below 840dp has useStartRail = false", bookPolicy.useStartRail)

        val selectedPane = androidx.compose.runtime.mutableStateOf(SplitCockpitPane.PEOPLE)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
            ) {
                CompositionLocalProvider(LocalShellCompactHeightPolicy provides bookPolicy) {
                    AdaptiveSplitCockpitPane(
                        host = host,
                        selected = selectedPane.value,
                        onSelect = { selectedPane.value = it },
                        onCollapse = {},
                        onExpandFullScreen = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // People inside Book-posture split cockpit docks parent tabs at top, never bottom.
        composeRule.onNodeWithTag("people_hub_pipboy_bottom_tabs").assertDoesNotExist()
        val parentBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        val filterBounds = composeRule.onNodeWithTag("people_subscreen_filter_strip_people").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected split-cockpit PeopleHub parent tabs (${parentBounds.bottom}) above child filter strip (${filterBounds.top})",
            parentBounds.bottom <= filterBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("people_hub_tab_friends")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Switch docked split pane to Inventory: tabs dock at top above command bar with no duplicate bar.
        selectedPane.value = SplitCockpitPane.INVENTORY
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()
        val invTabsBounds = composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs").assertIsDisplayed().getUnclippedBoundsInRoot()
        val invCmdBounds = composeRule.onNodeWithTag("inventory_pipboy_command_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected split-cockpit Inventory tabs (${invTabsBounds.bottom}) above command bar (${invCmdBounds.top})",
            invTabsBounds.bottom <= invCmdBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("inventory_tab_all")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }
}
