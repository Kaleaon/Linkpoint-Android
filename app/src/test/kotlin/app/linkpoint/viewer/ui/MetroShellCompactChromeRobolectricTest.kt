package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class MetroShellCompactChromeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun metroAppBarStatusText(): String = composeRule
        .onNodeWithTag("metro_appbar_status_text")
        .fetchSemanticsNode()
        .config[SemanticsProperties.Text]
        .joinToString(separator = "") { it.text }

    @Test
    fun formatMetroCompactAppBarStatusText_gatesBalanceOnCompactWorldOrHeaderOverflow() {
        assertEquals(
            "chat",
            formatMetroCompactAppBarStatusText(
                destinationLabel = "chat",
                balance = "L$1,250",
                compactWorldMode = false,
                balanceFoldedIntoHeaderOverflow = false,
            ),
        )
        assertEquals(
            "world  ·  L$1,250",
            formatMetroCompactAppBarStatusText(
                destinationLabel = "world",
                balance = "L$1,250",
                compactWorldMode = true,
                balanceFoldedIntoHeaderOverflow = false,
            ),
        )
        assertEquals(
            "chat  ·  L$1,250",
            formatMetroCompactAppBarStatusText(
                destinationLabel = "chat",
                balance = "L$1,250",
                compactWorldMode = false,
                balanceFoldedIntoHeaderOverflow = true,
            ),
        )
        assertEquals(
            "world  ·  L$1,250",
            formatMetroCompactAppBarStatusText(
                destinationLabel = "world",
                balance = "L$1,250",
                compactWorldMode = true,
                balanceFoldedIntoHeaderOverflow = true,
            ),
        )
        assertEquals(
            "world",
            formatMetroCompactAppBarStatusText(
                destinationLabel = "world",
                balance = "   ",
                compactWorldMode = true,
                balanceFoldedIntoHeaderOverflow = true,
            ),
        )
    }

    @Composable
    private fun makeState(
        isWide: Boolean,
        selected: NavDestination,
        balance: String = "L$1,250",
        isUltraCompactWidth: Boolean = false,
        renderedNavChromeMode: RenderedNavChromeMode? = null,
        onSelect: (NavDestination) -> Unit = {},
        onOpenBalance: () -> Unit = {},
        onOpenMyProfile: () -> Unit = {},
        onOpenAppearance: () -> Unit = {},
        onLogout: () -> Unit = {},
        subscreenHeader: ShellSubscreenHeader? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Welcome Island · 128,128",
        balance = balance,
        isWide = isWide,
        isUltraCompactWidth = isUltraCompactWidth,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = onOpenMyProfile,
        onOpenAppearance = onOpenAppearance,
        onLogout = onLogout,
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        renderedNavChromeMode = renderedNavChromeMode,
        subscreenHeader = subscreenHeader,
    )

    @Test
    fun compactPhoneWorldView_collapsesHeaderAndKeepsTotalChromeAtOrUnder96Dp() {
        testHost().networkMonitor.setOnlineStatus(true)
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = false,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("World viewport")
                    }
                }
            }
        }

        // ShellHeaderRow is omitted on compact phone World view, so the bottom app bar keeps showing balance
        // and embeds shared HeaderActionIcons (Sound, Notifications, Account Hub) beside the overflow menu.
        composeRule.onNodeWithTag("shell_header_title_slot").assertDoesNotExist()
        val worldStatusText = metroAppBarStatusText()
        assertTrue(
            "Expected compact World bottom app bar status to include balance, got '$worldStatusText'",
            worldStatusText.contains("L$1,250"),
        )

        // Total chrome height (top pivot + bottom app bar) before system bars <= 96.dp
        val topPivotBounds = composeRule.onNodeWithTag("shell_metro_pivot").getUnclippedBoundsInRoot()
        val bottomAppBarBounds = composeRule.onNodeWithTag("shell_metro_appbar").getUnclippedBoundsInRoot()
        val totalChromeHeight = topPivotBounds.height + bottomAppBarBounds.height
        assertTrue(
            "Expected top pivot height <= 48.5.dp, got ${topPivotBounds.height}",
            topPivotBounds.height <= 48.5.dp,
        )
        assertTrue(
            "Expected bottom app bar height <= 48.5.dp, got ${bottomAppBarBounds.height}",
            bottomAppBarBounds.height <= 48.5.dp,
        )
        assertTrue(
            "Expected total Metro phone World chrome <= 96.dp, got $totalChromeHeight " +
                "(top=${topPivotBounds.height}, bottom=${bottomAppBarBounds.height})",
            totalChromeHeight <= 96.5.dp,
        )

        val appBarActionTags = listOf(
            "topbar_sound_button",
            "topbar_notifications_button",
            "topbar_account_hub_button",
            "metro_appbar_more_button",
        )
        for (tag in appBarActionTags) {
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed()
            val actionBounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("Action $tag width ${actionBounds.width} >= 48.dp", actionBounds.width >= 47.5.dp)
            assertTrue("Action $tag height ${actionBounds.height} >= 48.dp", actionBounds.height >= 47.5.dp)
            assertTrue(
                "Action $tag vertical bounds [${actionBounds.top}, ${actionBounds.bottom}] must stay inside app bar [${bottomAppBarBounds.top}, ${bottomAppBarBounds.bottom}]",
                actionBounds.top >= bottomAppBarBounds.top - 0.5.dp &&
                    actionBounds.bottom <= bottomAppBarBounds.bottom + 0.5.dp,
            )
        }

        // All default compact pivot tabs remain visible and >= 48.dp touch height
        for (dest in NavigationLayoutProjection.DEFAULT.pivotItems) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("Tab ${dest.testTagKey} width ${tabBounds.width} >= 48.dp", tabBounds.width >= 47.5.dp)
            assertTrue("Tab ${dest.testTagKey} height ${tabBounds.height} >= 48.dp", tabBounds.height >= 47.5.dp)
        }

        // Switching to Chat restores ShellHeaderRow and omits duplicate balance from the bottom app bar
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)
        val _ = composeRule.onNodeWithTag("shell_header_title_slot").assertExists()
        val chatStatusText = metroAppBarStatusText()
        assertFalse(
            "Expected Chat bottom app bar status to omit duplicate balance when header pill is visible, got '$chatStatusText'",
            chatStatusText.contains("L$1,250"),
        )
    }

    @Test
    fun compactPhoneWorldView_routesHeaderActionsThroughAccountHubWithLogoutConfirmation() {
        var balanceClicks = 0
        var profileClicks = 0
        var appearanceClicks = 0
        var logoutClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = false,
                            selected = NavDestination.WORLD,
                            onOpenBalance = { balanceClicks++ },
                            onOpenMyProfile = { profileClicks++ },
                            onOpenAppearance = { appearanceClicks++ },
                            onLogout = { logoutClicks++ },
                        ),
                    ) {
                        Text("World viewport")
                    }
                }
            }
        }

        // Ellipsis overflow menu only lists secondary destinations (no duplicate header actions or direct logout).
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()
        for (dest in NavigationLayoutProjection.DEFAULT.overflowItems) {
            val _ = composeRule.onNodeWithTag("metro_appbar_dest_${dest.testTagKey}").assertExists()
        }
        for (legacyTag in listOf(
            "metro_appbar_action_balance",
            "metro_appbar_action_profile",
            "metro_appbar_action_appearance",
            "metro_appbar_action_logout",
        )) {
            composeRule.onNodeWithTag(legacyTag).assertDoesNotExist()
        }
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()

        // Balance, profile, and appearance route through the shared Account Hub sheet.
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("account_hub_balance_button").assertExists().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_my_profile_button").assertExists().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("account_hub_appearance_button").assertExists().performClick()
        composeRule.waitForIdle()

        // Log Out requires ConfirmDestructiveDialog confirmation before invoking state.onLogout.
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_logout_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("Tapping topbar_logout_button must not invoke onLogout before confirmation", 0, logoutClicks)
        val _ = composeRule.onNodeWithTag("topbar_logout_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(1, balanceClicks)
        assertEquals(1, profileClicks)
        assertEquals(1, appearanceClicks)
        assertEquals(1, logoutClicks)
    }

    @Test
    fun compactPhoneWorldView_rendersCompactSafetyPillsInAppBarWithoutGrowingBarHeight() {
        val host = testHost()
        host.setPocketModeEnabled(true)
        host.setPrivacyShieldManualEnabled(true)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.TOP_PIVOT,
                            state = makeState(
                                isWide = false,
                                selected = NavDestination.WORLD,
                            ),
                        ) {
                            Text("World viewport")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val bottomAppBarBounds = composeRule.onNodeWithTag("shell_metro_appbar").getUnclippedBoundsInRoot()
            assertTrue(
                "Expected bottom app bar height <= 48.5.dp with active safety pills, got ${bottomAppBarBounds.height}",
                bottomAppBarBounds.height <= 48.5.dp,
            )

            for (pillTag in listOf("topbar_pocket_mode_pill", "topbar_privacy_shield_pill")) {
                val _ = composeRule.onNodeWithTag(pillTag).assertIsDisplayed()
                val pillBounds = composeRule.onNodeWithTag(pillTag).getUnclippedBoundsInRoot()
                assertTrue("$pillTag width ${pillBounds.width} >= 48.dp", pillBounds.width >= 47.5.dp)
                assertTrue("$pillTag height ${pillBounds.height} >= 48.dp", pillBounds.height >= 47.5.dp)
                assertTrue(
                    "$pillTag must render in compact icon-only form (width <= 60.dp), got ${pillBounds.width}",
                    pillBounds.width <= 60.dp,
                )
            }
        } finally {
            host.setPocketModeEnabled(false)
            host.setPrivacyShieldManualEnabled(false)
        }
    }

    @Test
    fun compactPhoneAppBar_truncatesLongStatusAndPreservesMoreButtonBoundsAt15xAnd20xFontScale() {
        var activeFontScale by mutableFloatStateOf(1.5f)
        val longBalance = "L$999,999,999 · Very Long Second Life Region Name With Extra Telemetry Details"

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.TOP_PIVOT,
                            state = makeState(
                                isWide = false,
                                selected = NavDestination.WORLD,
                                balance = longBalance,
                            ),
                        ) {
                            Text("World viewport")
                        }
                    }
                }
            }
        }

        val actionTags = listOf(
            "topbar_sound_button",
            "topbar_notifications_button",
            "topbar_account_hub_button",
            "metro_appbar_more_button",
        )
        for (scale in listOf(1.5f, 2.0f)) {
            composeRule.runOnUiThread { activeFontScale = scale }
            composeRule.waitForIdle()

            val statusBounds = composeRule.onNodeWithTag("metro_appbar_status_text").getUnclippedBoundsInRoot()
            var leftmostAction = 360.dp
            for (tag in actionTags) {
                val actionBounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                if (actionBounds.left < leftmostAction) {
                    leftmostAction = actionBounds.left
                }
                assertTrue(
                    "At ${scale}x fontScale, $tag width ${actionBounds.width} >= 48.dp",
                    actionBounds.width >= 47.5.dp,
                )
                assertTrue(
                    "At ${scale}x fontScale, $tag height ${actionBounds.height} >= 48.dp",
                    actionBounds.height >= 47.5.dp,
                )
                assertTrue(
                    "At ${scale}x fontScale, $tag right ${actionBounds.right} must stay inside 360.dp viewport",
                    actionBounds.right <= 360.5.dp,
                )
            }
            assertTrue(
                "At ${scale}x fontScale, status text right ${statusBounds.right} must not overlap trailing actions left $leftmostAction",
                statusBounds.right <= leftmostAction + 0.5.dp,
            )
        }
    }

    @Test
    fun metroSubViewBar_rendersCompactSecondaryTierWith48DpTouchTargets() {
        var selectedSubView by mutableStateOf("local")
        val subViews = listOf(
            SubViewEntry(id = "local", label = "Local Chat", shortLabel = "LOCAL"),
            SubViewEntry(id = "im", label = "Instant Messages", shortLabel = "IM"),
            SubViewEntry(id = "groups", label = "Groups", shortLabel = "GRP"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = false,
                            selected = NavDestination.CHAT,
                        ),
                    ) {
                        Column {
                            ThemedSegmentedSubViewBar(
                                entries = subViews,
                                selectedId = selectedSubView,
                                onSelect = { selectedSubView = it },
                            )
                            Text("Chat sub-view body")
                        }
                    }
                }
            }
        }

        val subViewBarBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact Metro sub-view bar height ${subViewBarBounds.height} should stay compact (<= 56.dp)",
            subViewBarBounds.height <= 56.dp,
        )

        for (entry in subViews) {
            val tabBounds = composeRule.onNodeWithTag("subview_tab_${entry.id}").getUnclippedBoundsInRoot()
            assertTrue("Sub-view ${entry.id} height ${tabBounds.height} >= 48.dp", tabBounds.height >= 47.5.dp)
        }

        val _ = composeRule.onNodeWithTag("subview_tab_im").performClick()
        composeRule.waitForIdle()
        assertEquals("im", selectedSubView)
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun wideMetroSubViewBar_usesStandardPivotStylingTallerThanCompactTier() {
        var selectedStandard by mutableStateOf("local")
        var selectedCompact by mutableStateOf("local")
        val subViews = listOf(
            SubViewEntry(id = "local", label = "Local Chat", shortLabel = "LOCAL"),
            SubViewEntry(id = "im", label = "Instant Messages", shortLabel = "IM"),
            SubViewEntry(id = "groups", label = "Groups", shortLabel = "GRP"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 840.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = true,
                            selected = NavDestination.CHAT,
                        ),
                    ) {
                        Column {
                            Box(Modifier.testTag("wide_standard_subview_bar")) {
                                ThemedSegmentedSubViewBar(
                                    entries = subViews,
                                    selectedId = selectedStandard,
                                    onSelect = { selectedStandard = it },
                                    compact = false,
                                    rowTestTag = "wide_standard_subview_row",
                                    testTagProvider = { entry -> "wide_standard_tab_${entry.id}" },
                                )
                            }
                            Box(Modifier.testTag("wide_compact_subview_bar")) {
                                ThemedSegmentedSubViewBar(
                                    entries = subViews,
                                    selectedId = selectedCompact,
                                    onSelect = { selectedCompact = it },
                                    compact = true,
                                    rowTestTag = "wide_compact_subview_row",
                                    testTagProvider = { entry -> "wide_compact_tab_${entry.id}" },
                                )
                            }
                            Text("Wide chat sub-view body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val standardBounds = composeRule.onNodeWithTag("wide_standard_subview_bar").getUnclippedBoundsInRoot()
        val compactBounds = composeRule.onNodeWithTag("wide_compact_subview_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Wide Metro standard sub-view bar height (${standardBounds.height}) should exceed compact height (${compactBounds.height})",
            standardBounds.height > compactBounds.height,
        )
        val standardLayouts = mutableListOf<TextLayoutResult>()
        val compactLayouts = mutableListOf<TextLayoutResult>()
        val standardLayoutAction = composeRule.onNodeWithTag("wide_standard_tab_local")
            .fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        val compactLayoutAction = composeRule.onNodeWithTag("wide_compact_tab_local")
            .fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Expected TextLayoutResult on wide standard tab", standardLayoutAction?.invoke(standardLayouts) == true && standardLayouts.isNotEmpty())
        assertTrue("Expected TextLayoutResult on wide compact tab", compactLayoutAction?.invoke(compactLayouts) == true && compactLayouts.isNotEmpty())
        assertTrue(
            "Wide Metro standard tab fontSize (${standardLayouts.first().layoutInput.style.fontSize}) should exceed compact fontSize (${compactLayouts.first().layoutInput.style.fontSize})",
            standardLayouts.first().layoutInput.style.fontSize.value > compactLayouts.first().layoutInput.style.fontSize.value,
        )
        assertEquals(FontWeight.Normal, standardLayouts.first().layoutInput.style.fontWeight)
        assertEquals(FontWeight.SemiBold, compactLayouts.first().layoutInput.style.fontWeight)
        for (entry in subViews) {
            val standardTabBounds = composeRule.onNodeWithTag("wide_standard_tab_${entry.id}").getUnclippedBoundsInRoot()
            assertTrue("Wide sub-view ${entry.id} height ${standardTabBounds.height} >= 48.dp", standardTabBounds.height >= 47.5.dp)
        }

        val _ = composeRule.onNodeWithTag("wide_standard_tab_im").performClick()
        composeRule.waitForIdle()
        assertEquals("im", selectedStandard)
    }

    @Test
    fun wideScreenMetroWorldView_preservesRailHeaderAndHidesCompactAppBar() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 840.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = true,
                            selected = NavDestination.WORLD,
                        ),
                    ) {
                        Text("Wide world viewport")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_metro_rail").assertExists()
        val _ = composeRule.onNodeWithTag("topbar_balance_pill").assertExists()
        composeRule.onNodeWithTag("shell_metro_appbar").assertDoesNotExist()
    }

    @Test
    fun resolveMetroCompactHeaderMinHeight_compactsPhonesAndPreservesWideContract() {
        assertEquals(
            METRO_COMPACT_HEADER_MIN_HEIGHT,
            resolveMetroCompactHeaderMinHeight(isWide = false, toolbarHeight = 64.dp),
        )
        assertEquals(
            64.dp,
            resolveMetroCompactHeaderMinHeight(isWide = true, toolbarHeight = 64.dp),
        )
    }

    @Test
    fun compactPhoneNonWorldDestinations_keepMetroChromeCompactWith48DpTouchTargets() {
        testHost().networkMonitor.setOnlineStatus(true)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = false,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Non-world content for ${selected.testTagKey}")
                    }
                }
            }
        }

        val destinations = listOf(
            NavDestination.CHAT,
            NavDestination.INVENTORY,
            NavDestination.MORE,
        )
        val headerActionTags = listOf(
            "topbar_sound_button",
            "topbar_more_actions_button",
            "topbar_account_hub_button",
        )

        for (destination in destinations) {
            composeRule.runOnUiThread { selected = destination }
            composeRule.waitForIdle()

            val topPivotBounds = composeRule.onNodeWithTag("shell_metro_pivot").getUnclippedBoundsInRoot()
            val bottomAppBarBounds = composeRule.onNodeWithTag("shell_metro_appbar").getUnclippedBoundsInRoot()

            assertTrue(
                "Expected ${destination.testTagKey} shell_metro_pivot height <= 96.5.dp, got ${topPivotBounds.height}",
                topPivotBounds.height <= 96.5.dp,
            )
            assertTrue(
                "Expected ${destination.testTagKey} shell_metro_appbar height <= 48.5.dp, got ${bottomAppBarBounds.height}",
                bottomAppBarBounds.height <= 48.5.dp,
            )

            // Every pivot tab retains >= 48.dp touch target
            for (tabDest in NavigationLayoutProjection.DEFAULT.pivotItems) {
                val _ = composeRule.onAllNodesWithTag("nav_tab_${tabDest.testTagKey}").assertCountEquals(1)
                val tabBounds = composeRule.onNodeWithTag("nav_tab_${tabDest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "${destination.testTagKey}: tab ${tabDest.testTagKey} width ${tabBounds.width} >= 48.dp",
                    tabBounds.width >= 47.5.dp,
                )
                assertTrue(
                    "${destination.testTagKey}: tab ${tabDest.testTagKey} height ${tabBounds.height} >= 48.dp",
                    tabBounds.height >= 47.5.dp,
                )
            }

            // Header balance pill and visible header action buttons remain present with >= 48.dp touch targets,
            // while the bottom app bar omits the duplicate balance string
            val _ = composeRule.onNodeWithTag("topbar_balance_pill").assertExists()
            val statusText = metroAppBarStatusText()
            assertFalse(
                "${destination.testTagKey}: expected bottom app bar status to omit balance when topbar_balance_pill is visible, got '$statusText'",
                statusText.contains("L$1,250"),
            )
            var checkedHeaderActions = 0
            for (tag in headerActionTags) {
                val nodes = composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes()
                if (nodes.isNotEmpty()) {
                    checkedHeaderActions++
                    val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                    assertTrue(
                        "${destination.testTagKey}: header action $tag width ${bounds.width} >= 48.dp",
                        bounds.width >= 47.5.dp,
                    )
                    assertTrue(
                        "${destination.testTagKey}: header action $tag height ${bounds.height} >= 48.dp",
                        bounds.height >= 47.5.dp,
                    )
                }
            }
            assertTrue(
                "${destination.testTagKey}: expected at least 2 rendered header action buttons, got $checkedHeaderActions",
                checkedHeaderActions >= 2,
            )
        }
    }

    @Test
    fun compactPhoneHostedSubscreen_usesPivotTypographyWithinCompactBudgetAndPreservesTopLevelEyebrow() {
        val metroPack = LayoutPacks.byKey("metro")
        var activeSubscreenHeader by mutableStateOf<ShellSubscreenHeader?>(null)
        var expectedLabelMediumSize = TextUnit.Unspecified
        var expectedHeadlineSmallSize = TextUnit.Unspecified
        var expectedPrimary = Color.Unspecified
        var expectedOnBackground = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                expectedLabelMediumSize = MaterialTheme.typography.labelMedium.fontSize
                expectedHeadlineSmallSize = MaterialTheme.typography.headlineSmall.fontSize
                expectedPrimary = MaterialTheme.colorScheme.primary
                expectedOnBackground = MaterialTheme.colorScheme.onBackground
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = false,
                            selected = NavDestination.MORE,
                            subscreenHeader = activeSubscreenHeader,
                        ),
                    ) {
                        Text("Metro compact content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Top-level Metro view preserves the 12sp bold accent eyebrow
        val eyebrowLayouts = mutableListOf<TextLayoutResult>()
        val eyebrowAction = composeRule
            .onNodeWithText("LINKPOINT · WELCOME ISLAND", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
            ?.action
        assertTrue(
            "Expected TextLayoutResult on top-level Metro eyebrow",
            eyebrowAction?.invoke(eyebrowLayouts) == true && eyebrowLayouts.isNotEmpty(),
        )
        val eyebrowStyle = eyebrowLayouts.first().layoutInput.style
        assertEquals(expectedLabelMediumSize, eyebrowStyle.fontSize)
        assertEquals(FontWeight.Bold, eyebrowStyle.fontWeight)
        assertEquals(1.4.sp, eyebrowStyle.letterSpacing)
        if (eyebrowStyle.color != Color.Unspecified) {
            assertEquals(expectedPrimary, eyebrowStyle.color)
        }

        // Hosted subscreen switches to 24sp Light lowercase pivot typography while staying <= 96.5.dp
        val longTitle = "Display Names & Account Preferences"
        composeRule.runOnUiThread {
            activeSubscreenHeader = ShellSubscreenHeader(
                title = longTitle,
                onBack = {},
                returnToTabLabel = "World",
                onReturnToTab = {},
            )
        }
        composeRule.waitForIdle()

        val topPivotBounds = composeRule.onNodeWithTag("shell_metro_pivot").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected hosted subscreen shell_metro_pivot height <= 96.5.dp, got ${topPivotBounds.height}",
            topPivotBounds.height <= 96.5.dp,
        )
        val returnChipBounds = composeRule.onNodeWithTag("more_return_tab_chip").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected return chip right ${returnChipBounds.right} to remain inside 360.dp viewport",
            returnChipBounds.right <= 360.5.dp,
        )

        val subscreenLayouts = mutableListOf<TextLayoutResult>()
        val subscreenAction = composeRule
            .onNodeWithText(longTitle.lowercase(), useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
            ?.action
        assertTrue(
            "Expected TextLayoutResult on hosted Metro subscreen title",
            subscreenAction?.invoke(subscreenLayouts) == true && subscreenLayouts.isNotEmpty(),
        )
        val subscreenLayout = subscreenLayouts.first()
        assertEquals(1, subscreenLayout.lineCount)
        assertEquals(expectedHeadlineSmallSize, subscreenLayout.layoutInput.style.fontSize)
        assertEquals(FontWeight.Light, subscreenLayout.layoutInput.style.fontWeight)
        assertEquals(metroPack.headerLetterSpacing.sp, subscreenLayout.layoutInput.style.letterSpacing)
        if (subscreenLayout.layoutInput.style.color != Color.Unspecified) {
            assertEquals(expectedOnBackground, subscreenLayout.layoutInput.style.color)
        }
    }

    @Test
    fun compactMetroPivotStrip_rendersOverflowGutterAcrossMetroPalettesAndLargeFontScales() {
        val metroPalettes = listOf("metro", "metro_zune", "metro_magenta", "metro_cyan")
        var activePaletteKey by mutableStateOf(metroPalettes.first())
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey(activePaletteKey),
                    layout = LayoutPacks.byKey("metro"),
                ) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.TOP_PIVOT,
                            state = makeState(
                                isWide = false,
                                selected = NavDestination.WORLD,
                            ),
                        ) {
                            Text("World viewport")
                        }
                    }
                }
            }
        }

        for (paletteKey in metroPalettes) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnUiThread {
                    activePaletteKey = paletteKey
                    activeFontScale = scale
                }
                composeRule.waitForIdle()

                val pivotBounds = composeRule.onNodeWithTag("shell_metro_pivot").getUnclippedBoundsInRoot()
                val gutterBounds = composeRule.onNodeWithTag("adaptive_nav_overflow_end").getUnclippedBoundsInRoot()
                val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end_chevron").assertExists()

                assertTrue(
                    "$paletteKey @ ${scale}x: overflow gutter width ${gutterBounds.width} should be > 0.dp",
                    gutterBounds.width > 0.dp,
                )
                assertTrue(
                    "$paletteKey @ ${scale}x: overflow gutter right ${gutterBounds.right} must stay inside pivot right ${pivotBounds.right}",
                    gutterBounds.right <= pivotBounds.right + 0.5.dp,
                )
                assertTrue(
                    "$paletteKey @ ${scale}x: overflow gutter top ${gutterBounds.top} and bottom ${gutterBounds.bottom} must stay within pivot [${pivotBounds.top}, ${pivotBounds.bottom}]",
                    gutterBounds.top >= pivotBounds.top - 0.5.dp && gutterBounds.bottom <= pivotBounds.bottom + 0.5.dp,
                )
            }
        }
    }

    @Test
    fun ultraCompactMetroAppBar_rendersOverflowGutterAcrossMetroPalettesAndLargeFontScales() {
        val metroPalettes = listOf("metro", "metro_zune", "metro_magenta", "metro_cyan")
        var activePaletteKey by mutableStateOf(metroPalettes.first())
        var activeFontScale by mutableFloatStateOf(1.5f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey(activePaletteKey),
                    layout = LayoutPacks.byKey("metro"),
                ) {
                    Box(Modifier.size(width = 320.dp, height = 640.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.TOP_PIVOT,
                            state = makeState(
                                isWide = false,
                                selected = NavDestination.WORLD,
                                isUltraCompactWidth = true,
                                renderedNavChromeMode = RenderedNavChromeMode.COMPACT_BAR,
                            ),
                        ) {
                            Text("Ultra-compact world viewport")
                        }
                    }
                }
            }
        }

        for (paletteKey in metroPalettes) {
            for (scale in listOf(1.5f, 2.0f)) {
                composeRule.runOnUiThread {
                    activePaletteKey = paletteKey
                    activeFontScale = scale
                }
                composeRule.waitForIdle()

                val appBarBounds = composeRule.onNodeWithTag("shell_metro_appbar").getUnclippedBoundsInRoot()
                val gutterBounds = composeRule.onNodeWithTag("adaptive_nav_overflow_end").getUnclippedBoundsInRoot()
                val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end_chevron").assertExists()

                assertTrue(
                    "$paletteKey @ ${scale}x: compact bar overflow gutter width ${gutterBounds.width} should be > 0.dp",
                    gutterBounds.width > 0.dp,
                )
                assertTrue(
                    "$paletteKey @ ${scale}x: compact bar overflow gutter right ${gutterBounds.right} must stay inside appBar right ${appBarBounds.right}",
                    gutterBounds.right <= appBarBounds.right + 0.5.dp,
                )
                assertTrue(
                    "$paletteKey @ ${scale}x: compact bar overflow gutter vertical bounds [${gutterBounds.top}, ${gutterBounds.bottom}] must stay within appBar [${appBarBounds.top}, ${appBarBounds.bottom}]",
                    gutterBounds.top >= appBarBounds.top - 0.5.dp && gutterBounds.bottom <= appBarBounds.bottom + 0.5.dp,
                )
            }
        }
    }
}
