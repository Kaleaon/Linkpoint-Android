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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.enterGuestHandoffMode
import app.linkpoint.viewer.exitGuestHandoffModeVerified
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MetroShellCompactChromeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreAnimatorDurationScale() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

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
        isCompactHeight: Boolean = false,
        isUltraCompactWidth: Boolean = false,
        renderedNavChromeMode: RenderedNavChromeMode? = null,
        onSelect: (NavDestination) -> Unit = {},
        onOpenBalance: () -> Unit = {},
        onOpenMyProfile: () -> Unit = {},
        onOpenAppearance: () -> Unit = {},
        onLogout: () -> Unit = {},
        subscreenHeader: ShellSubscreenHeader? = null,
        viewportWidthDp: Dp? = null,
        splitMode: SplitCockpitMode = SplitCockpitMode.NONE,
        navLayout: NavigationLayoutProjection = NavigationLayoutProjection.DEFAULT,
        parcelStatus: ParcelStatusSnapshot? = null,
        onOpenParcelStatus: (() -> Unit)? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Welcome Island · 128,128",
        balance = balance,
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        isUltraCompactWidth = isUltraCompactWidth,
        viewportWidthDp = viewportWidthDp,
        splitMode = splitMode,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = onOpenMyProfile,
        onOpenAppearance = onOpenAppearance,
        onLogout = onLogout,
        selectedDestination = selected,
        onSelectDestination = onSelect,
        navLayout = navLayout,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        renderedNavChromeMode = renderedNavChromeMode,
        subscreenHeader = subscreenHeader,
        parcelStatus = parcelStatus,
        onOpenParcelStatus = onOpenParcelStatus,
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
        // Wide Metro rail header folds global actions into the rail overflow menu;
        // the balance entry keeps its topbar_balance_pill menu-item tag there.
        val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").assertExists().performClick()
        composeRule.waitForIdle()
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
            "topbar_notifications_button",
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

            // Consolidated Account Hub slot and visible header action buttons remain present
            // with >= 48.dp touch targets, while the bottom app bar omits the duplicate
            // balance string (balance now lives inside the Account Hub sheet).
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertExists()
            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()
            val statusText = metroAppBarStatusText()
            assertFalse(
                "${destination.testTagKey}: expected bottom app bar status to omit balance when Account Hub header is visible, got '$statusText'",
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

    @Test
    fun resolveMetroCompactAppBarWidthBudget_allocatesAndFoldsDeterministicallyAcrossWidthsDensitiesAndPills() {
        val metroPack = LayoutPacks.byKey("metro")
        val compactTokens = LookResolver.densityTokensFor(metroPack)
        val standardTokens = LookResolver.densityTokensFor(metroPack.copy(densityProfile = DensityProfile.STANDARD))
        val comfortableTokens = LookResolver.densityTokensFor(metroPack.copy(densityProfile = DensityProfile.COMFORTABLE))

        // Baseline 360dp COMPACT with 0 safety pills keeps all inline actions unchanged.
        val baseline = resolveMetroCompactAppBarWidthBudget(
            availableWidthDp = 360.dp,
            startPadding = compactTokens.sectionSpacing,
            endPadding = compactTokens.microSpacing,
            itemSpacing = compactTokens.listSpacing,
            hasHost = true,
            pocketModeEnabled = false,
            privacyShieldActive = false,
        )
        assertTrue(baseline.slotVisibility.showSoundButton)
        assertTrue(baseline.slotVisibility.showNotificationsButton)
        assertTrue(baseline.slotVisibility.showAccountHubButton)
        assertFalse(baseline.foldedSound)
        assertFalse(baseline.foldedNotifications)
        assertFalse(baseline.foldedAccountHub)
        assertFalse(baseline.preferBalanceOnlyStatus)
        assertTrue(baseline.remainingStatusWidthDp >= METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH)

        // 360dp with both safety pills folds Sound in COMPACT and folds Sound + Notifications in STANDARD/COMFORTABLE.
        val compactTwoPills = resolveMetroCompactAppBarWidthBudget(
            availableWidthDp = 360.dp,
            startPadding = compactTokens.sectionSpacing,
            endPadding = compactTokens.microSpacing,
            itemSpacing = compactTokens.listSpacing,
            hasHost = true,
            pocketModeEnabled = true,
            privacyShieldActive = true,
        )
        assertTrue(compactTwoPills.slotVisibility.showPocketModePill)
        assertTrue(compactTwoPills.slotVisibility.showPrivacyShieldPill)
        assertTrue(compactTwoPills.slotVisibility.showAccountHubButton)
        assertTrue(compactTwoPills.slotVisibility.showNotificationsButton)
        assertFalse(compactTwoPills.slotVisibility.showSoundButton)
        assertTrue(compactTwoPills.foldedSound)
        assertTrue(compactTwoPills.remainingStatusWidthDp >= METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH)

        for (tokens in listOf(standardTokens, comfortableTokens)) {
            val twoPills = resolveMetroCompactAppBarWidthBudget(
                availableWidthDp = 360.dp,
                startPadding = tokens.sectionSpacing,
                endPadding = tokens.microSpacing,
                itemSpacing = tokens.listSpacing,
                hasHost = true,
                pocketModeEnabled = true,
                privacyShieldActive = true,
            )
            assertTrue(twoPills.slotVisibility.showPocketModePill)
            assertTrue(twoPills.slotVisibility.showPrivacyShieldPill)
            assertTrue(twoPills.slotVisibility.showAccountHubButton)
            assertFalse(twoPills.slotVisibility.showNotificationsButton)
            assertFalse(twoPills.slotVisibility.showSoundButton)
            assertTrue(twoPills.foldedNotifications)
            assertTrue(twoPills.foldedSound)
            assertTrue(twoPills.remainingStatusWidthDp >= METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH)
        }

        // Narrow 240dp book pane with both safety pills prioritizes balance-only status and folds excess slots.
        val book240TwoPills = resolveMetroCompactAppBarWidthBudget(
            availableWidthDp = 240.dp,
            startPadding = compactTokens.sectionSpacing,
            endPadding = compactTokens.microSpacing,
            itemSpacing = compactTokens.listSpacing,
            hasHost = true,
            pocketModeEnabled = true,
            privacyShieldActive = true,
        )
        assertTrue(book240TwoPills.slotVisibility.showPocketModePill)
        assertFalse(book240TwoPills.slotVisibility.showPrivacyShieldPill)
        assertTrue(book240TwoPills.foldedPrivacyShield)
        assertTrue(book240TwoPills.foldedAccountHub)
        assertTrue(book240TwoPills.foldedNotifications)
        assertTrue(book240TwoPills.foldedSound)
        assertTrue(book240TwoPills.preferBalanceOnlyStatus)
        assertTrue(book240TwoPills.remainingStatusWidthDp >= METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH)

        assertEquals(
            "L$1,250",
            formatMetroCompactAppBarStatusText(
                destinationLabel = "world",
                balance = "L$1,250",
                compactWorldMode = true,
                balanceFoldedIntoHeaderOverflow = false,
                preferBalanceOnly = true,
            ),
        )
    }

    @Test
    fun compactPhoneWorldView_preservesStatusWidthAndMoreBoundsAcrossDensitiesAndSafetyPills() {
        val host = testHost()
        host.networkMonitor.setOnlineStatus(true)
        val baseMetroPack = LayoutPacks.byKey("metro")
        var activeDensityProfile by mutableStateOf(DensityProfile.COMPACT)

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = baseMetroPack.copy(densityProfile = activeDensityProfile),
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

            val pillStates = listOf(
                false to false,
                true to false,
                true to true,
            )
            for (profile in listOf(DensityProfile.COMPACT, DensityProfile.STANDARD, DensityProfile.COMFORTABLE)) {
                composeRule.runOnUiThread { activeDensityProfile = profile }
                for ((pocketOn, privacyOn) in pillStates) {
                    composeRule.runOnUiThread {
                        host.setPocketModeEnabled(pocketOn)
                        host.setPrivacyShieldManualEnabled(privacyOn)
                    }
                    composeRule.waitForIdle()

                    val label = "${profile.name} (pocket=$pocketOn, privacy=$privacyOn)"
                    val topPivotBounds = composeRule.onNodeWithTag("shell_metro_pivot").getUnclippedBoundsInRoot()
                    val appBarBounds = composeRule.onNodeWithTag("shell_metro_appbar").getUnclippedBoundsInRoot()
                    val statusBounds = composeRule.onNodeWithTag("metro_appbar_status_text").getUnclippedBoundsInRoot()
                    val moreBounds = composeRule.onNodeWithTag("metro_appbar_more_button").getUnclippedBoundsInRoot()

                    assertTrue(
                        "$label: total chrome height ${topPivotBounds.height + appBarBounds.height} must stay <= 96.5.dp",
                        topPivotBounds.height + appBarBounds.height <= 96.5.dp,
                    )
                    assertTrue(
                        "$label: status width ${statusBounds.width} must stay >= $METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH",
                        statusBounds.width >= METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH - 0.5.dp,
                    )
                    val statusText = metroAppBarStatusText()
                    assertTrue(
                        "$label: status text must display L$1,250, got '$statusText'",
                        statusText.contains("L$1,250"),
                    )
                    val _ = composeRule.onNodeWithTag("metro_appbar_more_button").assertIsDisplayed()
                    assertTrue("$label: more width ${moreBounds.width} >= 48.dp", moreBounds.width >= 47.5.dp)
                    assertTrue("$label: more height ${moreBounds.height} >= 48.dp", moreBounds.height >= 47.5.dp)
                    assertTrue(
                        "$label: more right ${moreBounds.right} must stay inside 360.dp bounds",
                        moreBounds.right <= 360.5.dp,
                    )
                    assertTrue(
                        "$label: status right ${statusBounds.right} must not overlap more left ${moreBounds.left}",
                        statusBounds.right <= moreBounds.left + 0.5.dp,
                    )
                }
            }
        } finally {
            host.setPocketModeEnabled(false)
            host.setPrivacyShieldManualEnabled(false)
        }
    }

    @Test
    fun compactPhoneWorldView_foldedActionsRouteToSheetsDrawerAndRollUpUnreadNotificationBadge() {
        val host = testHost()
        val comfortableMetroPack = LayoutPacks.byKey("metro").copy(densityProfile = DensityProfile.COMFORTABLE)
        host.closeNotificationDrawer()
        host.setPocketModeEnabled(true)
        host.setPrivacyShieldManualEnabled(true)
        val _ = host.session.recordMissedVoiceCall(
            IncomingVoiceCall(
                callId = "metro-fold-call-1",
                sessionId = UUID.randomUUID(),
                callerId = UUID.randomUUID(),
                callerName = "Ada Lovelace",
            ),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = comfortableMetroPack,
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
            composeRule.waitForIdle()

            // In COMFORTABLE density with both safety pills, Sound and Notifications fold into metro_appbar_more_button.
            composeRule.onNodeWithTag("topbar_sound_button").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_notifications_button").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()

            // Folded unread notification count rolls up into metro_appbar_more_button badge and stateDescription.
            val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertExists()
            val moreStateDesc = composeRule.onNodeWithTag("metro_appbar_more_button")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription)
                .orEmpty()
            assertTrue(
                "Expected metro_appbar_more_button stateDescription to include unread count, got '$moreStateDesc'",
                moreStateDesc.contains("1"),
            )

            // Tapping folded Notifications opens the Notification Center drawer.
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_notifications_badge", useUnmergedTree = true).assertExists()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_notifications").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertTrue("Folded Notifications action must open notification drawer", host.notificationDrawerOpen.value)
            host.closeNotificationDrawer()

            // Tapping folded Sound opens the shared UnifiedSoundSheetDialog.
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_sound").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("topbar_sound_sheet").assertIsDisplayed()
        } finally {
            host.closeNotificationDrawer()
            host.setPocketModeEnabled(false)
            host.setPrivacyShieldManualEnabled(false)
            host.session.markAllNotificationsRead()
            host.session.clearReadNotifications()
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableBookPostureWorldView_clampsLeadingPaneAndFoldsActionsWithoutClippingMoreButton() {
        val host = testHost()
        val metroPack = LayoutPacks.byKey("metro")
        var activePaneWidthDp by mutableStateOf(240.dp)
        var logoutClicks = 0

        try {
            composeRule.setContent {
                val density = LocalDensity.current.density
                val hingeLeftPx = (activePaneWidthDp.value * density).toInt()
                val hingeRightPx = ((activePaneWidthDp.value + 16f) * density).toInt()
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = hingeLeftPx,
                        top = 0,
                        right = hingeRightPx,
                        bottom = (800f * density).toInt(),
                    ),
                )
                CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = metroPack,
                    ) {
                        Box(Modifier.size(width = 600.dp, height = 800.dp)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.TOP_PIVOT,
                                state = makeState(
                                    isWide = false,
                                    selected = NavDestination.WORLD,
                                    viewportWidthDp = 600.dp,
                                    splitMode = SplitCockpitMode.BOOK,
                                    onLogout = { logoutClicks++ },
                                ),
                            ) {
                                Text("Book posture world viewport")
                            }
                        }
                    }
                }
            }

            val paneWidths = listOf(240.dp, 280.dp, 310.dp)
            val pillStates = listOf(false to false, true to false, true to true)
            for (paneWidth in paneWidths) {
                composeRule.runOnUiThread { activePaneWidthDp = paneWidth }
                for ((pocketOn, privacyOn) in pillStates) {
                    composeRule.runOnUiThread {
                        host.setPocketModeEnabled(pocketOn)
                        host.setPrivacyShieldManualEnabled(privacyOn)
                    }
                    composeRule.waitForIdle()

                    val label = "Book pane $paneWidth (pocket=$pocketOn, privacy=$privacyOn)"
                    val appBarBounds = composeRule.onNodeWithTag("shell_metro_appbar").getUnclippedBoundsInRoot()
                    val statusBounds = composeRule.onNodeWithTag("metro_appbar_status_text").getUnclippedBoundsInRoot()
                    val moreBounds = composeRule.onNodeWithTag("metro_appbar_more_button").getUnclippedBoundsInRoot()

                    assertTrue(
                        "$label: app bar width ${appBarBounds.width} must clamp to pane $paneWidth",
                        appBarBounds.width <= paneWidth + 0.5.dp,
                    )
                    val _ = composeRule.onNodeWithTag("metro_appbar_more_button").assertIsDisplayed()
                    assertTrue("$label: more width ${moreBounds.width} >= 48.dp", moreBounds.width >= 47.5.dp)
                    assertTrue("$label: more height ${moreBounds.height} >= 48.dp", moreBounds.height >= 47.5.dp)
                    assertTrue(
                        "$label: more right ${moreBounds.right} must stay inside appBar right ${appBarBounds.right}",
                        moreBounds.right <= appBarBounds.right + 0.5.dp,
                    )
                    assertTrue(
                        "$label: status width ${statusBounds.width} must stay >= $METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH",
                        statusBounds.width >= METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH - 0.5.dp,
                    )
                    assertEquals(
                        "$label: narrow book pane should prioritize L$ balance text",
                        "L$1,250",
                        metroAppBarStatusText(),
                    )
                }
            }

            // At 240dp with both safety pills active, Privacy Shield and Account Hub fold into metro_appbar_more_button
            // and retain their existing callbacks (including ConfirmDestructiveDialog for logout).
            composeRule.runOnUiThread {
                activePaneWidthDp = 240.dp
                host.setPocketModeEnabled(true)
                host.setPrivacyShieldManualEnabled(true)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("topbar_privacy_shield_pill").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_account_hub_button").assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_privacy_shield").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertFalse(
                "Tapping folded Privacy Shield action must disable manual Privacy Shield",
                host.privacyShieldState.value.isActive,
            )

            // Re-enable Privacy Shield so Account Hub stays folded at 240dp, then verify Account Hub + logout confirmation.
            composeRule.runOnUiThread { host.setPrivacyShieldManualEnabled(true) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_account_hub").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("account_hub_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("topbar_logout_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals("Logout must require ConfirmDestructiveDialog confirmation", 0, logoutClicks)
            val _ = composeRule.onNodeWithTag("topbar_logout_confirm").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals(1, logoutClicks)
        } finally {
            host.setPocketModeEnabled(false)
            host.setPrivacyShieldManualEnabled(false)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dp_defaultPivotUsesFullDestinationLabelsInAppBarStatusAndOverflow() {
        val compactPivotLayout = NavigationLayoutProjection(
            pivotItems = NavDestination.COMPACT_PIVOT_ITEMS,
        )
        var selected by mutableStateOf(NavDestination.INVENTORY)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = false,
                            selected = selected,
                            onSelect = { selected = it },
                            navLayout = compactPivotLayout,
                        ),
                    ) {
                        Text("Metro 360dp default pivot content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Default COMPACT_PIVOT_ITEMS includes INVENTORY, FRIENDS, and CHAT; app bar status must
        // render full localized destination labels rather than abbreviated compactShortLabelRes ("items").
        assertEquals("inventory", metroAppBarStatusText())

        composeRule.runOnUiThread { selected = NavDestination.FRIENDS }
        composeRule.waitForIdle()
        assertEquals("people", metroAppBarStatusText())

        composeRule.runOnUiThread { selected = NavDestination.CHAT }
        composeRule.waitForIdle()
        assertEquals("chat", metroAppBarStatusText())

        // Selecting an overflow destination (MAP) renders its full label in status and TalkBack stateDescription.
        composeRule.runOnUiThread { selected = NavDestination.MAP }
        composeRule.waitForIdle()
        assertEquals("map", metroAppBarStatusText())
        val mapOverflowStateDesc = composeRule.onNodeWithTag("metro_appbar_more_button")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.StateDescription)
        assertEquals("Map", mapOverflowStateDesc)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dp_overflowDestinationsUseFullLabelsInMenuStatusAndTalkBackStateDescription() {
        val customPivot = listOf(
            NavDestination.WORLD,
            NavDestination.MAP,
            NavDestination.GROUPS,
            NavDestination.OUTFITS,
        )
        val customOverflow = listOf(
            NavDestination.INVENTORY,
            NavDestination.FRIENDS,
            NavDestination.CHAT,
            NavDestination.MORE,
        )
        val customLayout = NavigationLayoutProjection(
            pivotItems = customPivot,
            overflowItems = customOverflow,
        )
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
                            navLayout = customLayout,
                        ),
                    ) {
                        Text("Metro 360dp custom overflow content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Open the overflow menu and verify INVENTORY, FRIENDS, and CHAT render full lowercase names
        // rather than abbreviated compactShortLabelRes strings such as "items".
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()

        val expectedOverflowMenuLabels = mapOf(
            NavDestination.INVENTORY to "inventory",
            NavDestination.FRIENDS to "people",
            NavDestination.CHAT to "chat",
        )
        for ((dest, expectedLabel) in expectedOverflowMenuLabels) {
            val menuText = composeRule.onNodeWithTag("metro_appbar_dest_${dest.testTagKey}")
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .joinToString(separator = "") { it.text }
            assertEquals(
                "Expected metro_appbar_dest_${dest.testTagKey} to render full label '$expectedLabel'",
                expectedLabel,
                menuText,
            )
        }

        // Dismiss the menu before verifying active overflow destination status text and TalkBack stateDescription.
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()

        val expectedActiveOverflowLabels = listOf(
            Triple(NavDestination.INVENTORY, "inventory", "Inventory"),
            Triple(NavDestination.FRIENDS, "people", "People"),
            Triple(NavDestination.CHAT, "chat", "Chat"),
        )
        for ((dest, expectedStatusLabel, expectedStateDescription) in expectedActiveOverflowLabels) {
            composeRule.runOnUiThread { selected = dest }
            composeRule.waitForIdle()

            assertEquals(
                "Expected metro_appbar_status_text for ${dest.name} to use full label",
                expectedStatusLabel,
                metroAppBarStatusText(),
            )
            val stateDesc = composeRule.onNodeWithTag("metro_appbar_more_button")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription)
            assertEquals(
                "Expected metro_appbar_more_button TalkBack stateDescription for ${dest.name} to use full label",
                expectedStateDescription,
                stateDesc,
            )
        }
    }

    private fun sampleParcelStatus(
        parcelName: String? = "Ahern Welcome Plaza",
        regionName: String? = "Ahern",
        hideLocation: Boolean = false,
    ): ParcelStatusSnapshot = ParcelStatusSnapshot(
        regionName = regionName,
        parcelName = parcelName,
        maturityKind = RegionRatingKind.MODERATE,
        maturityBadge = "M",
        maturityLabel = "Moderate",
        coordinates = Triple(128, 128, 24),
        activeRestrictions = listOf(ParcelRestrictionFlag.NO_FLY, ParcelRestrictionFlag.NO_BUILD),
        hideLocation = hideLocation,
        isConnected = true,
    )

    private fun nodeText(tag: String): String = composeRule
        .onNodeWithTag(tag)
        .fetchSemanticsNode()
        .config[SemanticsProperties.Text]
        .joinToString(separator = "") { it.text }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhoneWorldOverflow_exposesParcelStatusWithMaskingAudioOptOutAndNullOmission() {
        val host = testHost()
        val capturedAudio = mutableListOf<UiInteractionSound>()
        var parcelStatus by mutableStateOf<ParcelStatusSnapshot?>(sampleParcelStatus())
        var onOpenParcelStatus by mutableStateOf<(() -> Unit)?>(null)
        var openClicks = 0
        onOpenParcelStatus = { openClicks++ }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { capturedAudio += it }) {
                        Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.TOP_PIVOT,
                                state = makeState(
                                    isWide = false,
                                    selected = NavDestination.WORLD,
                                    parcelStatus = parcelStatus,
                                    onOpenParcelStatus = onOpenParcelStatus,
                                ),
                            ) {
                                Text("World viewport")
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Opens overflow, displays parcel name, invokes callback with zero BUTTON_TAP.
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_parcel_status").assertIsDisplayed()
            assertEquals("Ahern Welcome Plaza", nodeText("metro_appbar_action_parcel_status"))
            capturedAudio.clear()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_parcel_status").performClick()
            composeRule.waitForIdle()
            assertEquals(1, openClicks)
            assertEquals(emptyList<UiInteractionSound>(), capturedAudio)

            // Falls back to region name when parcelName is blank.
            composeRule.runOnUiThread {
                parcelStatus = sampleParcelStatus(parcelName = "  ", regionName = "Ahern")
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            assertEquals("Ahern", nodeText("metro_appbar_action_parcel_status"))
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()

            // Masks label with shell_root_location_hidden when hideLocation is true.
            composeRule.runOnUiThread {
                parcelStatus = sampleParcelStatus(hideLocation = true)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            assertEquals("Location Hidden", nodeText("metro_appbar_action_parcel_status"))
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()

            // Masks label when Guest Handoff Mode is active even if snapshot.hideLocation is false.
            composeRule.runOnUiThread {
                parcelStatus = sampleParcelStatus(hideLocation = false)
                val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            assertEquals("Location Hidden", nodeText("metro_appbar_action_parcel_status"))
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            composeRule.runOnUiThread { host.exitGuestHandoffModeVerified() }
            composeRule.waitForIdle()

            // Omits overflow item when parcelStatus or onOpenParcelStatus is null.
            composeRule.runOnUiThread { parcelStatus = null }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("metro_appbar_action_parcel_status").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()

            composeRule.runOnUiThread {
                parcelStatus = sampleParcelStatus()
                onOpenParcelStatus = null
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("metro_appbar_action_parcel_status").assertDoesNotExist()
        } finally {
            host.exitGuestHandoffModeVerified()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun ultraCompactWorldOverflow_exposesParcelStatusAndMasksWhenHidden() {
        var parcelStatus by mutableStateOf(sampleParcelStatus())
        var openClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 320.dp, height = 533.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = false,
                            selected = NavDestination.WORLD,
                            isUltraCompactWidth = true,
                            renderedNavChromeMode = RenderedNavChromeMode.COMPACT_BAR,
                            viewportWidthDp = 320.dp,
                            parcelStatus = parcelStatus,
                            onOpenParcelStatus = { openClicks++ },
                        ),
                    ) {
                        Text("Ultra-compact World viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("metro_appbar_action_parcel_status").assertIsDisplayed()
        assertEquals("Ahern Welcome Plaza", nodeText("metro_appbar_action_parcel_status"))
        val _ = composeRule.onNodeWithTag("metro_appbar_action_parcel_status").performClick()
        composeRule.waitForIdle()
        assertEquals(1, openClicks)

        composeRule.runOnUiThread {
            parcelStatus = sampleParcelStatus(hideLocation = true)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()
        assertEquals("Location Hidden", nodeText("metro_appbar_action_parcel_status"))
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun metroStartRailLandscapeOverflow_exposesParcelStatusWithPrivacyMaskingAndNullOmission() {
        val host = testHost()
        val capturedAudio = mutableListOf<UiInteractionSound>()
        var parcelStatus by mutableStateOf<ParcelStatusSnapshot?>(sampleParcelStatus())
        var onOpenParcelStatus by mutableStateOf<(() -> Unit)?>(null)
        var openClicks = 0
        onOpenParcelStatus = { openClicks++ }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { capturedAudio += it }) {
                        Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.TOP_PIVOT,
                                state = makeState(
                                    isWide = true,
                                    isCompactHeight = true,
                                    selected = NavDestination.WORLD,
                                    renderedNavChromeMode = RenderedNavChromeMode.START_RAIL,
                                    viewportWidthDp = 640.dp,
                                    parcelStatus = parcelStatus,
                                    onOpenParcelStatus = onOpenParcelStatus,
                                ),
                            ) {
                                Text("Landscape start-rail viewport")
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Merged start-rail overflow exposes parcel status with zero BUTTON_TAP.
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("topbar_parcel_status_menu_item").assertIsDisplayed()
            assertEquals("Ahern Welcome Plaza", nodeText("topbar_parcel_status_menu_item"))
            capturedAudio.clear()
            val _ = composeRule.onNodeWithTag("topbar_parcel_status_menu_item").performClick()
            composeRule.waitForIdle()
            assertEquals(1, openClicks)
            assertEquals(emptyList<UiInteractionSound>(), capturedAudio)

            // Masks label when hideLocation is true.
            composeRule.runOnUiThread {
                parcelStatus = sampleParcelStatus(hideLocation = true)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
            composeRule.waitForIdle()
            assertEquals("Location Hidden", nodeText("topbar_parcel_status_menu_item"))
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
            composeRule.waitForIdle()

            // Masks label when Guest Handoff Mode is active.
            composeRule.runOnUiThread {
                parcelStatus = sampleParcelStatus(hideLocation = false)
                val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
            composeRule.waitForIdle()
            assertEquals("Location Hidden", nodeText("topbar_parcel_status_menu_item"))
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
            composeRule.waitForIdle()
            composeRule.runOnUiThread { host.exitGuestHandoffModeVerified() }
            composeRule.waitForIdle()

            // Omits item when parcelStatus is null.
            composeRule.runOnUiThread { parcelStatus = null }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("topbar_parcel_status_menu_item").assertDoesNotExist()
        } finally {
            host.exitGuestHandoffModeVerified()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactMetroNonWorldEyebrow_staysSingleLineWhilePreservingParcelStatusTap() {
        var ultraCompact by mutableStateOf(false)
        var openClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = false,
                            selected = NavDestination.CHAT,
                            isUltraCompactWidth = ultraCompact,
                            renderedNavChromeMode = if (ultraCompact) {
                                RenderedNavChromeMode.COMPACT_BAR
                            } else {
                                RenderedNavChromeMode.PIVOT_ONLY
                            },
                            viewportWidthDp = 360.dp,
                            parcelStatus = sampleParcelStatus(),
                            onOpenParcelStatus = { openClicks++ },
                        ),
                    ) {
                        Text("Chat body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Standard compact phone non-World eyebrow omits inline second-line parcel subtitle.
        val _ = composeRule.onNodeWithTag("top_bar_location_cluster").assertIsDisplayed()
        composeRule.onNodeWithTag("top_bar_parcel_name", useUnmergedTree = true).assertDoesNotExist()
        val clusterBounds = composeRule.onNodeWithTag("top_bar_location_cluster").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected single-line compact eyebrow height <= 48.5.dp, got ${clusterBounds.height}",
            clusterBounds.height <= 48.5.dp,
        )
        val _ = composeRule.onNodeWithTag("top_bar_location_cluster").performClick()
        composeRule.waitForIdle()
        assertEquals(1, openClicks)

        // Ultra-compact non-World eyebrow also stays single-line and tappable.
        composeRule.runOnUiThread { ultraCompact = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("top_bar_location_cluster").assertIsDisplayed()
        composeRule.onNodeWithTag("top_bar_parcel_name", useUnmergedTree = true).assertDoesNotExist()
        val ultraClusterBounds = composeRule.onNodeWithTag("top_bar_location_cluster").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected single-line ultra-compact eyebrow height <= 48.5.dp, got ${ultraClusterBounds.height}",
            ultraClusterBounds.height <= 48.5.dp,
        )
        val _ = composeRule.onNodeWithTag("top_bar_location_cluster").performClick()
        composeRule.waitForIdle()
        assertEquals(2, openClicks)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dp_radarProjectsToFriendsInPivotStripAndClearsOverflowStateDescription() {
        val pivotWithFriends = NavigationLayoutProjection(
            pivotItems = NavDestination.COMPACT_PIVOT_ITEMS,
        )
        val pivotWithoutFriends = NavigationLayoutProjection(
            pivotItems = listOf(NavDestination.WORLD, NavDestination.CHAT, NavDestination.MAP),
        )
        var selected by mutableStateOf(NavDestination.WORLD)
        var navLayout by mutableStateOf(pivotWithFriends)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = false,
                            selected = selected,
                            onSelect = { selected = it },
                            navLayout = navLayout,
                        ),
                    ) {
                        Text("Metro 360dp radar pivot projection content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Selecting RADAR when FRIENDS is visible highlights FRIENDS, clears overflow stateDescription,
        // and keeps RADAR in the compact app bar status text.
        composeRule.runOnUiThread { selected = NavDestination.RADAR }
        composeRule.waitForIdle()
        assertEquals("radar", metroAppBarStatusText())
        assertEquals(
            true,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        assertEquals(
            false,
            composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )
        val radarProjectedOverflowDesc = composeRule.onNodeWithTag("metro_appbar_more_button")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.StateDescription)
        assertNull(radarProjectedOverflowDesc)

        // When FRIENDS is hidden from pivotItems, RADAR falls back to overflow announcement
        // and leaves all pivot tabs unselected.
        composeRule.runOnUiThread { navLayout = pivotWithoutFriends }
        composeRule.waitForIdle()
        assertEquals("radar", metroAppBarStatusText())
        for (dest in pivotWithoutFriends.pivotItems) {
            assertEquals(
                false,
                composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
                    .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
            )
        }
        val radarHiddenFriendsOverflowDesc = composeRule.onNodeWithTag("metro_appbar_more_button")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.StateDescription)
        assertEquals("Radar", radarHiddenFriendsOverflowDesc)
    }
}
