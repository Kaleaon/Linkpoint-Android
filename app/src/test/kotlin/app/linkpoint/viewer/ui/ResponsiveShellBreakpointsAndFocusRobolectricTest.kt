package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalAbsoluteTonalElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.layout.LpViewportClass
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PackFontRegistry
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.test.runTest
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class ResponsiveShellBreakpointsAndFocusRobolectricTest {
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

    @Composable
    private fun makeState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp? = null,
        isUltraCompactWidth: Boolean = false,
        subtitle: String = "Welcome Island · 128,128",
        onOpenBalance: () -> Unit = {},
        onOpenMyProfile: () -> Unit = {},
        onOpenAppearance: () -> Unit = {},
        onLogout: () -> Unit = {},
        destinationBadges: Map<NavDestination, Int> = emptyMap(),
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = subtitle,
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        isUltraCompactWidth = isUltraCompactWidth,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = onOpenMyProfile,
        onOpenAppearance = onOpenAppearance,
        onLogout = onLogout,
        selectedDestination = selected,
        onSelectDestination = onSelect,
        destinationBadges = destinationBadges,
        // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
        // geometry suites exercise the full 12-destination rail, so pin it explicitly.
        navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    @Test
    fun convertedRailShells_switchBetweenCompactBottomBarAt360dpAndWideRailAt840dp() {
        val cases = listOf(
            Triple(NavChrome.LCARS_SPLIT_FRAME, "shell_lcars_bar", "shell_lcars_rail"),
            Triple(NavChrome.LEFT_RAIL, "shell_rule_rail_bar", "shell_rule_rail_rail"),
            Triple(NavChrome.SWISS_GRID, "shell_swiss_bar", "shell_swiss_rail"),
            Triple(NavChrome.CYBERPUNK, "shell_cyberpunk_bar", "shell_cyberpunk_rail"),
        )

        var activeChrome by mutableStateOf(cases.first().first)
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Shell body")
                    }
                }
            }
        }

        for ((chrome, compactBarTag, wideRailTag) in cases) {
            composeRule.runOnUiThread {
                activeChrome = chrome
                isWide = false
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            // Compact (360dp): side rail hidden, themed 6-item bottom bar shown
            composeRule.onNodeWithTag(wideRailTag).assertDoesNotExist()
            val _ = composeRule.onNodeWithTag(compactBarTag).assertExists()

            for (dest in NavDestination.COMPACT_ITEMS) {
                val nodes = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}")
                val _ = nodes.assertCountEquals(1)
                val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "$chrome compact tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                    bounds.width >= 47.5.dp,
                )
                assertTrue(
                    "$chrome compact tab ${dest.testTagKey} height ${bounds.height} must be >= 48.dp",
                    bounds.height >= 47.5.dp,
                )
            }

            // Activating a compact tab updates selection
            val _ = composeRule
                .onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            assertEquals("$chrome compact tab activation should select MAP", NavDestination.MAP, selected)

            // Wide (840dp): 12-item side rail shown, compact bottom bar hidden
            composeRule.runOnUiThread {
                isWide = true
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag(wideRailTag).assertExists()
            composeRule.onNodeWithTag(compactBarTag).assertDoesNotExist()

            for (dest in NavDestination.ALL_ITEMS) {
                val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            }
        }
    }

    @Test
    fun metroPivotShell_usesWideVerticalPivotRailAndOmitsBottomAppBarAt840dp() {
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.TOP_PIVOT }
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Metro body")
                    }
                }
            }
        }

        // Compact (360dp): bottom app bar present, vertical wide rail absent, default pivot items rendered
        val _ = composeRule.onNodeWithTag("shell_metro_appbar").assertExists()
        composeRule.onNodeWithTag("shell_metro_rail").assertDoesNotExist()
        for (dest in NavigationLayoutProjection.DEFAULT.pivotItems) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
        }

        // Wide (840dp): vertical 12-item pivot rail shown, compact app bar omitted
        composeRule.runOnUiThread { isWide = true }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_metro_rail").assertExists()
        composeRule.onNodeWithTag("shell_metro_appbar").assertDoesNotExist()
        for (dest in NavDestination.ALL_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
        }

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)
    }

    @Test
    fun win95ClassicShell_compactTaskbarUsesStartAsSingleMoreTrigger() {
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WIN95_CLASSIC }
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Win95 body")
                    }
                }
            }
        }

        // Compact (360dp): Start button + 5 primary tabs (6 controls total); no duplicate nav_tab_more
        val _ = composeRule.onNodeWithTag("win95_start_button").assertExists()
        composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").assertDoesNotExist()

        val startBounds = composeRule.onNodeWithTag("win95_start_button").getUnclippedBoundsInRoot()
        assertTrue("win95_start_button width ${startBounds.width} >= 48.dp", startBounds.width >= 47.5.dp)
        assertTrue("win95_start_button height ${startBounds.height} >= 48.dp", startBounds.height >= 47.5.dp)

        val expectedPrimary = NavDestination.COMPACT_ITEMS.filter { it != NavDestination.MORE }
        assertEquals(5, expectedPrimary.size)
        for (dest in expectedPrimary) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("Win95 tab ${dest.testTagKey} width ${bounds.width} >= 48.dp", bounds.width >= 47.5.dp)
            assertTrue("Win95 tab ${dest.testTagKey} height ${bounds.height} >= 48.dp", bounds.height >= 47.5.dp)
        }

        // Start button triggers NavDestination.MORE and accepts focus
        val _ = composeRule.onNodeWithTag("win95_start_button").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsFocused()

        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selected)

        // Wide (840dp): bottom Start taskbar stays visible with Start button + 12 primary tabs; no left rail
        composeRule.runOnUiThread {
            isWide = true
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_win95_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_win95_taskbar").assertExists()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertExists()
        composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").assertDoesNotExist()
        val expectedWideTabs = NavDestination.ALL_ITEMS.filterNot { it == NavDestination.MORE }
        assertEquals(12, expectedWideTabs.size)
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.RADAR,
                NavDestination.GROUPS,
                NavDestination.MAP,
                NavDestination.WORLD,
                NavDestination.INVENTORY,
                NavDestination.OUTFITS,
                NavDestination.OBJECTS,
                NavDestination.PARCEL,
                NavDestination.TRANSACTIONS,
                NavDestination.MUTE_LIST,
            ),
            expectedWideTabs,
        )
        for (dest in expectedWideTabs) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
        }
    }

    @Test
    fun win95ClassicShell_interactiveMenuBarOpensDropdownsAndInvokesBoundActions() {
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)
        var balanceOpened = 0
        var profileOpened = 0
        var appearanceOpened = 0
        var logoutClicked = 0

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.WIN95_CLASSIC }
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                            onOpenBalance = { balanceOpened++ },
                            onOpenMyProfile = { profileOpened++ },
                            onOpenAppearance = { appearanceOpened++ },
                            onLogout = { logoutClicked++ },
                        ),
                    ) {
                        Text("Win95 menu body")
                    }
                }
            }
        }

        // Verify all 4 triggers meet >= 48dp touch target on compact screen.
        for (key in listOf("file", "view", "world", "help")) {
            val bounds = composeRule.onNodeWithTag("win95_menu_$key").getUnclippedBoundsInRoot()
            assertTrue("win95_menu_$key width ${bounds.width} >= 48.dp", bounds.width >= 47.5.dp)
            assertTrue("win95_menu_$key height ${bounds.height} >= 48.dp", bounds.height >= 47.5.dp)
        }

        // File menu: Balance, My Profile, Log Out
        val _ = composeRule.onNodeWithTag("win95_menu_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_menu_file_dropdown").assertExists()
        val _ = composeRule.onNodeWithTag("win95_menu_item_balance").performClick()
        composeRule.waitForIdle()
        assertEquals(1, balanceOpened)

        val _ = composeRule.onNodeWithTag("win95_menu_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_menu_item_profile").performClick()
        composeRule.waitForIdle()
        assertEquals(1, profileOpened)

        val _ = composeRule.onNodeWithTag("win95_menu_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_menu_item_logout").performClick()
        composeRule.waitForIdle()
        assertEquals(1, logoutClicked)

        // Switch to wide screen and verify View, World, and Help menus
        composeRule.runOnUiThread { isWide = true }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("win95_menu_view").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_menu_item_appearance").performClick()
        composeRule.waitForIdle()
        assertEquals(1, appearanceOpened)

        val _ = composeRule.onNodeWithTag("win95_menu_view").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_menu_item_inventory").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.INVENTORY, selected)

        val _ = composeRule.onNodeWithTag("win95_menu_view").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_menu_item_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)

        for ((itemTag, dest) in listOf(
            "win95_menu_item_world" to NavDestination.WORLD,
            "win95_menu_item_map" to NavDestination.MAP,
            "win95_menu_item_radar" to NavDestination.RADAR,
            "win95_menu_item_friends" to NavDestination.FRIENDS,
        )) {
            val _ = composeRule.onNodeWithTag("win95_menu_world").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(itemTag).performClick()
            composeRule.waitForIdle()
            assertEquals(dest, selected)
        }

        val _ = composeRule.onNodeWithTag("win95_menu_help").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_menu_item_more").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selected)
    }

    @Test
    fun all21NavChromeShells_haveUniqueTabTagsAndFocusablePrimaryTabsAt360dpAnd840dp() {
        assertEquals("Expected 21 NavChrome shells", 21, NavChrome.entries.size)

        var activeChrome by mutableStateOf(NavChrome.entries.first())
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Body")
                    }
                }
            }
        }

        for (chrome in NavChrome.entries) {
            for (wide in listOf(false, true)) {
                composeRule.runOnUiThread {
                    activeChrome = chrome
                    isWide = wide
                    selected = NavDestination.CHAT
                }
                composeRule.waitForIdle()

                // No duplicate nav_tab_* test tags anywhere in the shell
                for (dest in NavDestination.entries) {
                    val count = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").fetchSemanticsNodes().size
                    assertTrue(
                        "$chrome (isWide=$wide) has duplicate nav_tab_${dest.testTagKey} (count=$count)",
                        count <= 1,
                    )
                }

                // Wide layout always exposes all 12 ALL_ITEMS destinations (Win95 uses win95_start_button and Frutiger Aero uses aero_start_orb_button for MORE)
                if (wide && chrome == NavChrome.WIN95_CLASSIC) {
                    for (dest in NavDestination.ALL_ITEMS.filterNot { it == NavDestination.MORE }) {
                        val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
                    }
                    val _ = composeRule.onNodeWithTag("win95_start_button").assertExists()
                } else if (wide && chrome == NavChrome.FRUTIGER_AERO) {
                    for (dest in NavDestination.ALL_ITEMS.filterNot { it == NavDestination.MORE }) {
                        val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
                    }
                    val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertExists()
                    composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").assertDoesNotExist()
                } else if (wide) {
                    for (dest in NavDestination.ALL_ITEMS) {
                        val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
                    }
                } else if (chrome == NavChrome.TOP_PIVOT) {
                    // Metro compact pivot exposes default pivot items + app bar overflow menu
                    for (dest in NavigationLayoutProjection.DEFAULT.pivotItems) {
                        val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
                    }
                    val _ = composeRule.onNodeWithTag("metro_appbar_more_button").assertExists()
                } else {
                    // Compact layout exposes at least the 5 core primary destinations
                    for (dest in NavDestination.COMPACT_ITEMS.filter { it != NavDestination.MORE }) {
                        val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
                    }
                }

                // Primary tab accepts keyboard focus and activation
                val chatTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}")
                val _ = chatTab.performSemanticsAction(SemanticsActions.RequestFocus)
                composeRule.waitForIdle()
                val _ = chatTab.assertIsFocused()

                val targetDest = if (!wide && chrome == NavChrome.TOP_PIVOT) NavDestination.RADAR else NavDestination.MAP
                val targetTab = composeRule.onNodeWithTag("nav_tab_${targetDest.testTagKey}")
                val _ = targetTab.performSemanticsAction(SemanticsActions.OnClick)
                composeRule.waitForIdle()
                assertEquals(
                    "$chrome (isWide=$wide) activating ${targetDest.name} tab should select $targetDest",
                    targetDest,
                    selected,
                )
            }
        }
    }

    @Test
    fun all21NavChromeShells_receiveResolvedLayoutAndLookTokensFromTheme() {
        var activeChrome by mutableStateOf(NavChrome.entries.first())
        var observedState: ShellChromeState? = null
        val observedLooks = mutableMapOf<NavChrome, ResolvedLook>()

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                val state =
                    makeState(
                        isWide = false,
                        selected = NavDestination.CHAT,
                        onSelect = {},
                    )
                observedState = state
                observedLooks[activeChrome] = state.look
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = state,
                    ) {
                        Text("Tokens body")
                    }
                }
            }
        }

        for (chrome in NavChrome.entries) {
            composeRule.runOnUiThread {
                activeChrome = chrome
            }
            composeRule.waitForIdle()

            val expectedLayout = LayoutPacks.ALL.first { it.navChrome == chrome }
            val state = requireNotNull(observedState) { "Expected ShellChromeState for $chrome" }
            assertEquals("$chrome must receive active LayoutPack", expectedLayout, state.layout)
            assertTrue("$chrome spacingUnit must be positive", state.layout.spacingUnit > 0.dp)
            assertTrue("$chrome listSpacing must be non-negative", state.look.listSpacing >= 0.dp)
        }

        // Verify pack-distinct indicator shapes are preserved in ResolvedLook.
        assertEquals(
            "LCARS_SPLIT_FRAME must use asymmetric swept pill indicator",
            RoundedCornerShape(topStart = 0.dp, topEnd = 999.dp, bottomEnd = 999.dp, bottomStart = 0.dp),
            observedLooks[NavChrome.LCARS_SPLIT_FRAME]?.navIndicatorShape,
        )
        assertEquals(
            "M3_EXPRESSIVE must use symmetric pill indicator",
            RoundedCornerShape(999.dp),
            observedLooks[NavChrome.M3_EXPRESSIVE]?.navIndicatorShape,
        )
        assertEquals(
            "BRUTALIST must use sharp RectangleShape indicator",
            RectangleShape,
            observedLooks[NavChrome.BRUTALIST]?.navIndicatorShape,
        )
        assertEquals(
            "CYBERPUNK must use two-corner asymmetric CutCornerShape(0.dp, 4.dp, 0.dp, 4.dp) indicator",
            CutCornerShape(topStart = 0.dp, topEnd = 4.dp, bottomEnd = 0.dp, bottomStart = 4.dp),
            observedLooks[NavChrome.CYBERPUNK]?.navIndicatorShape,
        )
        assertEquals(
            "STARGATE_COMMAND must use CutCornerShape(4.dp) indicator",
            CutCornerShape(4.dp),
            observedLooks[NavChrome.STARGATE_COMMAND]?.navIndicatorShape,
        )
    }

    @Test
    fun metroPivotShell_compactRendersFiveCanonicalPivotSectionsAndReachesSecondaryDestinations() {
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
                        Text("Metro body")
                    }
                }
            }
        }

        // Exactly the default projected pivot items are rendered in the top pivot strip
        for (dest in NavigationLayoutProjection.DEFAULT.pivotItems) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
        }
        val secondaryDestinations = NavDestination.ALL_ITEMS.filterNot { it in NavigationLayoutProjection.DEFAULT.pivotItems }
        for (dest in secondaryDestinations) {
            composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").assertDoesNotExist()
        }

        // App bar overflow button meets >= 48.dp touch target and opens remaining destinations
        val overflowBtn = composeRule.onNodeWithTag("metro_appbar_more_button")
        val overflowBounds = overflowBtn.getUnclippedBoundsInRoot()
        assertTrue("metro_appbar_more_button width ${overflowBounds.width} >= 48.dp", overflowBounds.width >= 47.5.dp)
        assertTrue("metro_appbar_more_button height ${overflowBounds.height} >= 48.dp", overflowBounds.height >= 47.5.dp)

        val _ = overflowBtn.performClick()
        composeRule.waitForIdle()
        for (dest in secondaryDestinations) {
            val _ = composeRule.onNodeWithTag("metro_appbar_dest_${dest.testTagKey}").assertExists()
        }

        val _ = composeRule.onNodeWithTag("metro_appbar_dest_${NavDestination.OUTFITS.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.OUTFITS, selected)
    }

    @Test
    fun all21NavChromeShells_propagatePackGeometryAndRespectWideRailWidthBounds() {
        var activeChrome by mutableStateOf(NavChrome.LCARS_SPLIT_FRAME)
        var observedState: ShellChromeState? = null

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                val state =
                    makeState(
                        isWide = true,
                        selected = NavDestination.CHAT,
                        onSelect = {},
                    )
                observedState = state
                Box(Modifier.size(width = 840.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = state,
                    ) {
                        Text("Pack geometry body")
                    }
                }
            }
        }

        // LCARS wide rail must honor its 76dp standards contract from LpLayoutModel.
        val lcarsRailBounds = composeRule.onNodeWithTag("shell_lcars_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "LCARS wide rail width ${lcarsRailBounds.width} should match 76.dp contract",
            lcarsRailBounds.width >= 74.dp && lcarsRailBounds.width <= 78.dp,
        )

        val railTags =
            mapOf(
                NavChrome.BOTTOM_DOCK to "shell_polished_rail",
                NavChrome.BOTTOM_TERMINAL to "shell_terminal_rail",
                NavChrome.LCARS_SPLIT_FRAME to "shell_lcars_rail",
                NavChrome.TOP_PIVOT to "shell_metro_rail",
                NavChrome.LEFT_RAIL to "shell_rule_rail_rail",
                NavChrome.BOTTOM_EDITORIAL to "shell_press_rail",
                NavChrome.ORBITAL_HUD to "shell_orbital_rail",
                NavChrome.COMPACT_DOCK to "shell_compact_rail",
                NavChrome.SWISS_GRID to "shell_swiss_rail",
                NavChrome.BRUTALIST to "shell_brutalist_rail",
                NavChrome.SKEUOMORPH to "shell_skeuomorph_rail",
                NavChrome.CYBERPUNK to "shell_cyberpunk_rail",
                NavChrome.PIP_BOY to "shell_pipboy_rail",
                NavChrome.STARGATE_COMMAND to "shell_stargate_rail",
                NavChrome.LIQUID_GLASS to "shell_liquid_glass_rail",
                NavChrome.M3_EXPRESSIVE to "shell_m3_expressive_rail",
                NavChrome.WINAMP_CLASSIC to "shell_winamp_rail",
                NavChrome.FRUTIGER_AERO to "shell_frutiger_aero_rail",
                NavChrome.PSP_XMB to "shell_psp_xmb_rail",
                NavChrome.MAC_AQUA to "shell_mac_aqua_rail",
            )
        assertEquals("Expected rail tags for 20 wide-rail NavChrome shells", 20, railTags.size)

        for (chrome in NavChrome.entries) {
            composeRule.runOnUiThread {
                activeChrome = chrome
            }
            composeRule.waitForIdle()

            val expectedLayout = LayoutPacks.ALL.first { it.navChrome == chrome }
            val state = requireNotNull(observedState) { "Expected ShellChromeState for $chrome" }
            assertEquals(
                "$chrome must resolve LpPackGeometry from LpLayoutModel",
                LpLayoutModel.geometryFor(expectedLayout.key),
                state.packGeometry,
            )

            // Every wide shell exposes the Chat tab with >= 48dp touch target.
            val chatBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "$chrome wide Chat tab height ${chatBounds.height} must be >= 48.dp",
                chatBounds.height >= 47.5.dp,
            )

            if (chrome == NavChrome.WIN95_CLASSIC) {
                composeRule.onNodeWithTag("shell_win95_rail").assertDoesNotExist()
                val taskbarBounds = composeRule.onNodeWithTag("shell_win95_taskbar").getUnclippedBoundsInRoot()
                assertTrue(
                    "WIN95_CLASSIC wide taskbar height ${taskbarBounds.height} must be >= 48.dp",
                    taskbarBounds.height >= 47.5.dp,
                )
                val startBounds = composeRule.onNodeWithTag("win95_start_button").getUnclippedBoundsInRoot()
                assertTrue(
                    "WIN95_CLASSIC wide Start button width ${startBounds.width} must be >= 48.dp",
                    startBounds.width >= 47.5.dp,
                )
                assertTrue(
                    "WIN95_CLASSIC wide Start button height ${startBounds.height} must be >= 48.dp",
                    startBounds.height >= 47.5.dp,
                )
            } else {
                // Wide rails stay within [68dp, 148dp] (or [148dp, 220dp] for Metro's TOP_PIVOT, Press's BOTTOM_EDITORIAL, and Terminal's BOTTOM_TERMINAL text-only rails).
                val railTag = requireNotNull(railTags[chrome]) { "Missing rail tag for $chrome" }
                val railBounds = composeRule.onNodeWithTag(railTag).getUnclippedBoundsInRoot()
                val isTextOnlyRail =
                    chrome == NavChrome.TOP_PIVOT ||
                        chrome == NavChrome.BOTTOM_EDITORIAL ||
                        chrome == NavChrome.BOTTOM_TERMINAL
                val minRailWidth = if (isTextOnlyRail) {
                    SHELL_TEXT_RAIL_MIN_WIDTH
                } else {
                    SHELL_PACK_RAIL_MIN_WIDTH
                }
                val maxRailWidth = if (isTextOnlyRail) {
                    SHELL_TEXT_RAIL_MAX_WIDTH
                } else {
                    SHELL_ADAPTIVE_RAIL_MAX_WIDTH
                }
                assertTrue(
                    "$chrome rail ($railTag) width ${railBounds.width} must be >= $minRailWidth",
                    railBounds.width >= minRailWidth - 0.5.dp,
                )
                assertTrue(
                    "$chrome rail ($railTag) width ${railBounds.width} must be <= $maxRailWidth",
                    railBounds.width <= maxRailWidth + 0.5.dp,
                )
            }
        }
    }

    @Test
    fun surfaceTreatedShells_renderCompactAndWideWithGlassEnabledAndDisabledFallback() {
        val cases = listOf(
            Triple(NavChrome.ORBITAL_HUD, "shell_orbital_dock", "shell_orbital_rail"),
            Triple(NavChrome.BOTTOM_DOCK, "shell_polished_dock", "shell_polished_rail"),
            Triple(NavChrome.PSP_XMB, "shell_psp_xmb_crossbar", "shell_psp_xmb_rail"),
            Triple(NavChrome.MAC_AQUA, "shell_mac_aqua_dock", "shell_mac_aqua_rail"),
            Triple(NavChrome.SKEUOMORPH, "shell_skeuomorph_dock", "shell_skeuomorph_rail"),
        )

        var activeChrome by mutableStateOf(cases.first().first)
        var isWide by mutableStateOf(false)
        var glassEnabled by mutableStateOf(true)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                isWide = isWide,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Text("Surface-treated body")
                        }
                    }
                }
            }
        }

        for ((chrome, compactTag, wideTag) in cases) {
            for (effectsEnabled in listOf(true, false)) {
                composeRule.runOnUiThread {
                    activeChrome = chrome
                    glassEnabled = effectsEnabled
                    isWide = false
                    selected = NavDestination.CHAT
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag(compactTag).assertExists()
                composeRule.onNodeWithTag(wideTag).assertDoesNotExist()
                if (chrome == NavChrome.ORBITAL_HUD) {
                    val dockBounds = composeRule.onNodeWithTag(compactTag).getUnclippedBoundsInRoot()
                    assertTrue(
                        "Orbital compact dock left ${dockBounds.left} must be >= 0.dp (glass=$effectsEnabled)",
                        dockBounds.left >= -0.5.dp,
                    )
                    assertTrue(
                        "Orbital compact dock right ${dockBounds.right} must fit within 360.dp (glass=$effectsEnabled)",
                        dockBounds.right <= 360.5.dp,
                    )
                    for (dest in NavDestination.COMPACT_ITEMS) {
                        val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
                        val _ = tabNode.assertExists()
                        val tabBounds = tabNode.getUnclippedBoundsInRoot()
                        assertTrue(
                            "Orbital compact tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp (glass=$effectsEnabled)",
                            tabBounds.height >= 47.5.dp,
                        )
                        assertTrue(
                            "Orbital compact tab ${dest.testTagKey} width ${tabBounds.width} must be >= 48.dp (glass=$effectsEnabled)",
                            tabBounds.width >= 47.5.dp,
                        )
                        assertTrue(
                            "Orbital compact tab ${dest.testTagKey} top ${tabBounds.top} must not clip above dock ${dockBounds.top} (glass=$effectsEnabled)",
                            tabBounds.top >= dockBounds.top - 0.5.dp,
                        )
                        assertTrue(
                            "Orbital compact tab ${dest.testTagKey} bottom ${tabBounds.bottom} must not clip below dock ${dockBounds.bottom} (glass=$effectsEnabled)",
                            tabBounds.bottom <= dockBounds.bottom + 0.5.dp,
                        )
                        assertTrue(
                            "Orbital compact tab ${dest.testTagKey} left ${tabBounds.left} must not clip left of dock ${dockBounds.left} (glass=$effectsEnabled)",
                            tabBounds.left >= dockBounds.left - 0.5.dp,
                        )
                        assertTrue(
                            "Orbital compact tab ${dest.testTagKey} right ${tabBounds.right} must not clip right of dock ${dockBounds.right} (glass=$effectsEnabled)",
                            tabBounds.right <= dockBounds.right + 0.5.dp,
                        )
                    }
                }
                val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").performClick()
                composeRule.waitForIdle()
                assertEquals("$chrome compact tab click (glass=$effectsEnabled)", NavDestination.FRIENDS, selected)

                composeRule.runOnUiThread {
                    isWide = true
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag(wideTag).assertExists()
                val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").performClick()
                composeRule.waitForIdle()
                assertEquals("$chrome wide tab click (glass=$effectsEnabled)", NavDestination.WORLD, selected)
            }
        }
    }

    @Test
    fun frutigerAeroShell_rendersStartOrbInCompact360dpAndWideRailWithoutDuplicateMoreTab() {
        var isWide by mutableStateOf(false)
        var glassEnabled by mutableStateOf(true)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.FRUTIGER_AERO) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.FRUTIGER_AERO,
                            state = makeState(
                                isWide = isWide,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Text("Frutiger Aero body")
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            // Compact (360dp): Start orb + 5 primary tabs; no duplicate nav_tab_more
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                isWide = false
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_frutiger_aero_dock").assertExists()
            val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertExists()
            composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").assertDoesNotExist()

            val orbBounds = composeRule.onNodeWithTag("aero_start_orb_button").getUnclippedBoundsInRoot()
            assertTrue("Compact Aero orb width ${orbBounds.width} >= 48.dp (glass=$effectsEnabled)", orbBounds.width >= 47.5.dp)
            assertTrue("Compact Aero orb height ${orbBounds.height} >= 48.dp (glass=$effectsEnabled)", orbBounds.height >= 47.5.dp)

            val expectedPrimary = NavDestination.COMPACT_ITEMS.filter { it != NavDestination.MORE }
            assertEquals(5, expectedPrimary.size)
            for (dest in expectedPrimary) {
                val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
                val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue("Aero tab ${dest.testTagKey} width ${bounds.width} >= 48.dp (glass=$effectsEnabled)", bounds.width >= 47.5.dp)
                assertTrue("Aero tab ${dest.testTagKey} height ${bounds.height} >= 48.dp (glass=$effectsEnabled)", bounds.height >= 47.5.dp)
            }

            // Orb accepts keyboard focus, routes to NavDestination.MORE, and reflects active selected state
            val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertIsNotSelected()
            val _ = composeRule.onNodeWithTag("aero_start_orb_button").performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertIsFocused()

            val _ = composeRule.onNodeWithTag("aero_start_orb_button").performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.MORE, selected)
            val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertIsSelected()

            // Wide (840dp): Start orb pinned at top of rail + 11 remaining destinations; no duplicate nav_tab_more
            composeRule.runOnUiThread {
                isWide = true
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_frutiger_aero_rail").assertExists()
            val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertExists()
            composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").assertDoesNotExist()

            val railOrbBounds = composeRule.onNodeWithTag("aero_start_orb_button").getUnclippedBoundsInRoot()
            assertTrue("Wide Aero orb width ${railOrbBounds.width} >= 48.dp (glass=$effectsEnabled)", railOrbBounds.width >= 47.5.dp)
            assertTrue("Wide Aero orb height ${railOrbBounds.height} >= 48.dp (glass=$effectsEnabled)", railOrbBounds.height >= 47.5.dp)

            for (dest in NavDestination.ALL_ITEMS.filter { it != NavDestination.MORE }) {
                val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            }

            val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertIsNotSelected()
            val _ = composeRule.onNodeWithTag("aero_start_orb_button").performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.MORE, selected)
            val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertIsSelected()
        }
    }

    @Test
    fun ruleAndRailShell_uses104dpRailLeadingTopBarRuleAndSingleOwnerBottomBarRule() {
        var isWide by mutableStateOf(true)
        var viewportWidth by mutableStateOf(840.dp)
        var selected by mutableStateOf(NavDestination.CHAT)
        val ruleRailLayout = LayoutPacks.ALL.first { it.key == "rule_rail" }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = ruleRailLayout) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                            viewportWidthDp = viewportWidth,
                        ),
                    ) {
                        Text("Rule and Rail body")
                    }
                }
            }
        }

        composeRule.waitForIdle()

        // 840dp wide rail matches calibrated 104.dp base width below the 1024.dp threshold.
        val railBounds = composeRule.onNodeWithTag("shell_rule_rail_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "Art Deco rule_rail width ${railBounds.width} at 840dp should match 104.dp contract",
            railBounds.width >= 103.dp && railBounds.width <= 105.dp,
        )

        // Wide tablets (>= 1024.dp) on non-world destinations expand to 132.dp.
        for (wideWidth in listOf(1024.dp, 1280.dp)) {
            composeRule.runOnUiThread {
                viewportWidth = wideWidth
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val expandedRailBounds = composeRule.onNodeWithTag("shell_rule_rail_rail").getUnclippedBoundsInRoot()
            assertTrue(
                "Art Deco rule_rail width ${expandedRailBounds.width} at $wideWidth non-world should expand to 132.dp",
                expandedRailBounds.width >= 131.dp && expandedRailBounds.width <= 133.dp,
            )
        }

        // 3D World mode retains the slim 104.dp rail even on 1280.dp viewports.
        composeRule.runOnUiThread {
            viewportWidth = 1280.dp
            selected = NavDestination.WORLD
        }
        composeRule.waitForIdle()
        val worldRailBounds = composeRule.onNodeWithTag("shell_rule_rail_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "Art Deco rule_rail width ${worldRailBounds.width} at 1280dp in WORLD mode should stay 104.dp",
            worldRailBounds.width >= 103.dp && worldRailBounds.width <= 105.dp,
        )

        // Restore 840dp non-world state for divider and wordmark checks.
        composeRule.runOnUiThread {
            viewportWidth = 840.dp
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        // TopBar DOUBLE_EDITORIAL rule is placed at the leading edge above ShellHeaderRow,
        // and the canonical 1.dp bottom hairline renders strictly below ShellHeaderRow.
        val topDividerBounds = composeRule.onNodeWithTag("shell_rule_rail_top_divider").getUnclippedBoundsInRoot()
        val headerRowBounds = composeRule.onNodeWithTag("shell_rule_rail_header_row").getUnclippedBoundsInRoot()
        val bottomHeaderDividerBounds =
            composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").getUnclippedBoundsInRoot()
        assertTrue(
            "TopBar DOUBLE_EDITORIAL divider (${topDividerBounds.top}..${topDividerBounds.bottom}) " +
                "must render above ShellHeaderRow (${headerRowBounds.top}..${headerRowBounds.bottom})",
            topDividerBounds.top < headerRowBounds.top &&
                topDividerBounds.bottom <= headerRowBounds.top + 0.5.dp,
        )
        assertTrue(
            "TopBar bottom hairline (${bottomHeaderDividerBounds.top}..${bottomHeaderDividerBounds.bottom}) " +
                "must render strictly below ShellHeaderRow (${headerRowBounds.top}..${headerRowBounds.bottom})",
            bottomHeaderDividerBounds.top >= headerRowBounds.bottom - 0.5.dp,
        )

        // Wide start rail renders stacked LINK / POINT monogram with logo content description.
        val expectedLogoDescription = ApplicationProvider
            .getApplicationContext<TestLinkpointApp>()
            .getString(R.string.shell_logo_content_description)
        composeRule
            .onNodeWithTag("shell_rule_rail_wordmark")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(expectedLogoDescription)
        val linkLineBounds = composeRule
            .onNode(
                hasText("LINK") and hasAnyAncestor(hasTestTag("shell_rule_rail_wordmark")),
                useUnmergedTree = true,
            ).getUnclippedBoundsInRoot()
        val pointLineBounds = composeRule
            .onNode(
                hasText("POINT") and hasAnyAncestor(hasTestTag("shell_rule_rail_wordmark")),
                useUnmergedTree = true,
            ).getUnclippedBoundsInRoot()
        assertTrue(
            "Stacked wordmark must place LINK (${linkLineBounds.bottom}) above POINT (${pointLineBounds.top})",
            linkLineBounds.bottom <= pointLineBounds.top + 0.5.dp,
        )

        // Compact bottom bar renders its single-owner DOUBLE_EDITORIAL top divider cleanly at the top edge
        // with clear vertical separation above the active tab's top stripe.
        composeRule.runOnUiThread {
            isWide = false
            viewportWidth = 390.dp
        }
        composeRule.waitForIdle()

        val bottomBarBounds = composeRule.onNodeWithTag("shell_rule_rail_bar").getUnclippedBoundsInRoot()
        val bottomDividerBounds = composeRule.onNodeWithTag("shell_rule_rail_bottom_divider").getUnclippedBoundsInRoot()
        assertTrue(
            "BottomBar DOUBLE_EDITORIAL divider (${bottomDividerBounds.top}) must sit at top of bottom bar (${bottomBarBounds.top})",
            bottomDividerBounds.top >= bottomBarBounds.top - 0.5.dp &&
                bottomDividerBounds.top <= bottomBarBounds.top + 1.dp,
        )
        val activeTabBounds = composeRule.onNodeWithTag("nav_tab_chat").getUnclippedBoundsInRoot()
        val activeTabSeparation = activeTabBounds.top - bottomDividerBounds.bottom
        assertTrue(
            "Active compact bottom tab top (${activeTabBounds.top}) must sit at least 3.5.dp below " +
                "DOUBLE_EDITORIAL divider bottom (${bottomDividerBounds.bottom}), got $activeTabSeparation",
            activeTabSeparation >= 3.5.dp,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ruleAndRailShell_rendersGoldHeaderCenteredSubtitleWordmarkAndPrimaryContainerActiveTabs() {
        runTest {
            testHost().errorRecoveryManager.setOnlineStatus(true)
        }
        val decoPalette = Palettes.byKey("deco")
        val ruleRailLayout = LayoutPacks.RULE_RAIL
        val decoCs = buildLinkpointColorScheme(decoPalette, ruleRailLayout)
        var isWide by mutableStateOf(true)
        var viewportWidth by mutableStateOf(1024.dp)
        var viewportHeight by mutableStateOf(768.dp)
        var isCompactHeight by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = decoPalette, layout = ruleRailLayout) {
                Box(Modifier.requiredSize(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                        ),
                    ) {
                        Text("Art Deco gold chrome body")
                    }
                }
            }
        }

        fun textLayoutFor(matcher: SemanticsMatcher): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            val node = composeRule.onNode(matcher, useUnmergedTree = true).fetchSemanticsNode()
            val resolved = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true
            assertTrue("Expected TextLayoutResult for $matcher", resolved && layouts.isNotEmpty())
            return layouts.first()
        }

        fun captureTagBitmap(tag: String): Bitmap {
            composeRule.waitForIdle()
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val fullBitmap = createBitmap(
                width = rootView.width.coerceAtLeast(1),
                height = rootView.height.coerceAtLeast(1),
                config = Bitmap.Config.ARGB_8888,
            )
            composeRule.runOnIdle {
                rootView.draw(Canvas(fullBitmap))
            }
            val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
            val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
            val right = bounds.right.roundToInt().coerceIn(left + 1, fullBitmap.width)
            val bottom = bounds.bottom.roundToInt().coerceIn(top + 1, fullBitmap.height)
            return Bitmap.createBitmap(fullBitmap, left, top, right - left, bottom - top)
        }

        composeRule.waitForIdle()

        // Wide viewport: top masthead title uses WCAG-verified primary gold, SemiBold, and 0.35.em tracking.
        val wideTitleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        assertEquals("Art Deco shell title must be uppercase", "LOCAL CHAT", wideTitleLayout.layoutInput.text.text)
        assertEquals("Art Deco shell title must be centered on root screens", TextAlign.Center, wideTitleLayout.layoutInput.style.textAlign)
        assertEquals("Art Deco shell title color must be primary gold", decoCs.primary, wideTitleLayout.layoutInput.style.color)
        assertEquals("Art Deco shell title weight must be SemiBold", FontWeight.SemiBold, wideTitleLayout.layoutInput.style.fontWeight)
        assertEquals("Art Deco shell title tracking must be 0.35.em", 0.35.em, wideTitleLayout.layoutInput.style.letterSpacing)

        // Centered 0.16.em subtitle sits below header row and above bottom hairline divider.
        val wideSubtitleLayout = textLayoutFor(hasTestTag("shell_rule_rail_subtitle"))
        assertEquals("Art Deco subtitle tracking must be 0.16.em", 0.16.em, wideSubtitleLayout.layoutInput.style.letterSpacing)
        assertEquals("Art Deco subtitle must be centered", TextAlign.Center, wideSubtitleLayout.layoutInput.style.textAlign)
        assertEquals(
            "Art Deco subtitle color must be WCAG-verified onSurfaceVariant",
            ColorContrast.ensureMinContrast(decoCs.onSurfaceVariant, decoCs.surface, ColorContrast.WCAG_AA_TEXT),
            wideSubtitleLayout.layoutInput.style.color,
        )
        val wideHeaderRowBounds = composeRule.onNodeWithTag("shell_rule_rail_header_row").getUnclippedBoundsInRoot()
        val wideSubtitleBounds = composeRule.onNodeWithTag("shell_rule_rail_subtitle").getUnclippedBoundsInRoot()
        val wideBottomDividerBounds = composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").getUnclippedBoundsInRoot()
        assertTrue(
            "Art Deco subtitle (${wideSubtitleBounds.top}) must render below header row (${wideHeaderRowBounds.bottom})",
            wideSubtitleBounds.top >= wideHeaderRowBounds.bottom - 0.5.dp,
        )
        assertTrue(
            "Art Deco bottom header divider (${wideBottomDividerBounds.top}) must render below subtitle (${wideSubtitleBounds.bottom})",
            wideBottomDividerBounds.top >= wideSubtitleBounds.bottom - 0.5.dp,
        )

        // Stacked rail wordmark uses primary gold.
        val linkWordmarkLayout = textLayoutFor(
            hasText("LINK") and hasAnyAncestor(hasTestTag("shell_rule_rail_wordmark")),
        )
        val pointWordmarkLayout = textLayoutFor(
            hasText("POINT") and hasAnyAncestor(hasTestTag("shell_rule_rail_wordmark")),
        )
        assertEquals("Art Deco wordmark LINK must be primary gold", decoCs.primary, linkWordmarkLayout.layoutInput.style.color)
        assertEquals("Art Deco wordmark POINT must be primary gold", decoCs.primary, pointWordmarkLayout.layoutInput.style.color)

        // Active rail tab uses primaryContainer background and onPrimaryContainer label color.
        val activeRailLabelLayout = textLayoutFor(hasTestTag("nav_tab_label_chat"))
        val inactiveRailLabelLayout = textLayoutFor(hasTestTag("nav_tab_label_people"))
        assertEquals(
            "Active Art Deco rail tab label must use onPrimaryContainer",
            decoCs.onPrimaryContainer,
            activeRailLabelLayout.layoutInput.style.color,
        )
        assertEquals(
            "Inactive Art Deco rail tab label must use onSurfaceVariant",
            decoCs.onSurfaceVariant,
            inactiveRailLabelLayout.layoutInput.style.color,
        )
        val activeRailBitmap = captureTagBitmap("nav_tab_chat")
        val railSamplePixel = activeRailBitmap.getPixel(activeRailBitmap.width - 2, 2)
        assertEquals(
            "Active Art Deco rail tab container must render primaryContainer",
            decoCs.primaryContainer.toArgb(),
            railSamplePixel,
        )

        // Compact 360dp viewport: title ellipsizes cleanly without clipping, subtitle stays centered,
        // and active compact bottom-bar tab uses primaryContainer + onPrimaryContainer.
        composeRule.runOnUiThread {
            isWide = false
            viewportWidth = 360.dp
            viewportHeight = 720.dp
        }
        composeRule.waitForIdle()

        val compactTitleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        assertEquals("Art Deco compact shell title must be uppercase", "LOCAL CHAT", compactTitleLayout.layoutInput.text.text)
        assertEquals("Art Deco compact shell title must be centered on root screens", TextAlign.Center, compactTitleLayout.layoutInput.style.textAlign)
        assertEquals(decoCs.primary, compactTitleLayout.layoutInput.style.color)
        assertEquals("Art Deco compact shell title tracking must be 0.25.em", 0.25.em, compactTitleLayout.layoutInput.style.letterSpacing)
        val compactHeaderRowBounds = composeRule.onNodeWithTag("shell_rule_rail_header_row").getUnclippedBoundsInRoot()
        val compactSubtitleBounds = composeRule.onNodeWithTag("shell_rule_rail_subtitle").getUnclippedBoundsInRoot()
        val compactBottomDividerBounds = composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").getUnclippedBoundsInRoot()
        assertTrue(
            "360dp compact Art Deco header row must fit within 360dp width",
            compactHeaderRowBounds.right <= 360.5.dp,
        )
        assertTrue(
            "360dp compact Art Deco subtitle must sit between header row and bottom hairline",
            compactSubtitleBounds.top >= compactHeaderRowBounds.bottom - 0.5.dp &&
                compactBottomDividerBounds.top >= compactSubtitleBounds.bottom - 0.5.dp,
        )
        val activeCompactLabelLayout = textLayoutFor(
            hasText("CHAT") and hasAnyAncestor(hasTestTag("nav_tab_chat")),
        )
        assertEquals(
            "Active Art Deco compact bottom tab label must use onPrimaryContainer",
            decoCs.onPrimaryContainer,
            activeCompactLabelLayout.layoutInput.style.color,
        )
        val activeCompactTabBitmap = captureTagBitmap("nav_tab_chat")
        val compactSamplePixel = activeCompactTabBitmap.getPixel(activeCompactTabBitmap.width - 2, activeCompactTabBitmap.height - 2)
        assertEquals(
            "Active Art Deco compact bottom tab container must render primaryContainer",
            decoCs.primaryContainer.toArgb(),
            compactSamplePixel,
        )

        // Compact-height single-line mode suppresses the centered subtitle row cleanly.
        composeRule.runOnUiThread {
            viewportWidth = 640.dp
            viewportHeight = 360.dp
            isCompactHeight = true
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("shell_rule_rail_subtitle").assertCountEquals(0)
        composeRule.onNodeWithTag("shell_rule_rail_header_row").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").assertIsDisplayed()
        val compactHeightTitleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        assertEquals(
            "Art Deco compact-height shell title must be uppercase",
            "LOCAL CHAT",
            compactHeightTitleLayout.layoutInput.text.text,
        )
        assertEquals(
            "Art Deco compact-height shell title must be centered on root screens",
            TextAlign.Center,
            compactHeightTitleLayout.layoutInput.style.textAlign,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ruleAndRailShell_keepsVerticalCellsWideLabelsAndNoOverflowAt840x800And1024x768() {
        var viewportWidth by mutableStateOf(840.dp)
        var viewportHeight by mutableStateOf(800.dp)
        var selected by mutableStateOf(NavDestination.WORLD)
        val ruleRailLayout = LayoutPacks.ALL.first { it.key == "rule_rail" }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = ruleRailLayout) {
                Box(Modifier.requiredSize(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            isWide = true,
                            selected = selected,
                            onSelect = { selected = it },
                            viewportWidthDp = viewportWidth,
                        ),
                    ) {
                        Text("Rule and Rail geometry body")
                    }
                }
            }
        }

        val viewports = listOf(840.dp to 800.dp, 1024.dp to 768.dp)
        for ((width, height) in viewports) {
            composeRule.runOnUiThread {
                viewportWidth = width
                viewportHeight = height
            }
            composeRule.waitForIdle()

            val railBounds = composeRule.onNodeWithTag("shell_rule_rail_rail").getUnclippedBoundsInRoot()
            assertTrue(
                "Art Deco rail width ${railBounds.width} at ${width}x$height must match 104.dp contract",
                railBounds.width >= 103.dp && railBounds.width <= 105.dp,
            )

            composeRule.onAllNodesWithTag("adaptive_rail_overflow_top").assertCountEquals(0)
            composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").assertCountEquals(0)

            val scrollableNodes = composeRule
                .onAllNodes(
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                        hasAnyAncestor(hasTestTag("shell_rule_rail_rail")),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes()
            assertTrue(
                "Expected scrollable column inside shell_rule_rail_rail at ${width}x$height",
                scrollableNodes.isNotEmpty(),
            )
            val scrollRange = scrollableNodes.first().config[SemanticsProperties.VerticalScrollAxisRange]
            assertEquals(
                "Art Deco rail at ${width}x$height must stay within fit budget with zero scroll overflow",
                0f,
                scrollRange.maxValue(),
                0.5f,
            )

            for (dest in NavDestination.ALL_ITEMS) {
                val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "Art Deco rail tab ${dest.testTagKey} height (${tabBounds.height}) at ${width}x$height must be >= 48.dp",
                    tabBounds.height >= 47.5.dp,
                )
                assertTrue(
                    "Art Deco rail tab ${dest.testTagKey} bottom (${tabBounds.bottom}) must fit within rail bottom (${railBounds.bottom}) at ${width}x$height",
                    tabBounds.bottom <= railBounds.bottom + 0.5.dp,
                )

                val iconNode = composeRule.onNodeWithTag("nav_tab_icon_${dest.testTagKey}", useUnmergedTree = true)
                val labelNode = composeRule.onNodeWithTag("nav_tab_label_${dest.testTagKey}", useUnmergedTree = true)
                val iconBounds = iconNode.getUnclippedBoundsInRoot()
                val labelBounds = labelNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "Art Deco rail tab ${dest.testTagKey} at ${width}x$height must stack icon above label " +
                        "(icon bottom=${iconBounds.bottom}, label top=${labelBounds.top})",
                    iconBounds.bottom <= labelBounds.top + 0.5.dp,
                )
                val iconCenterX = (iconBounds.left.value + iconBounds.right.value) / 2f
                val labelCenterX = (labelBounds.left.value + labelBounds.right.value) / 2f
                assertTrue(
                    "Art Deco rail tab ${dest.testTagKey} at ${width}x$height icon ($iconCenterX dp) and " +
                        "label ($labelCenterX dp) must remain horizontally centered within 2.dp",
                    abs(iconCenterX - labelCenterX) <= 2f,
                )

                val textLayouts = mutableListOf<TextLayoutResult>()
                val labelSemantics = labelNode.fetchSemanticsNode()
                val resolvedLayout = labelSemantics.config[SemanticsActions.GetTextLayoutResult].action?.invoke(textLayouts) == true
                assertTrue(
                    "Art Deco rail tab ${dest.testTagKey} at ${width}x$height must expose a TextLayoutResult",
                    resolvedLayout && textLayouts.isNotEmpty(),
                )
                val textLayout = textLayouts.first()
                val maxTextWidthDp = with(composeRule.density) { textLayout.layoutInput.constraints.maxWidth.toDp() }
                assertTrue(
                    "Art Deco rail tab ${dest.testTagKey} label maxWidth ($maxTextWidthDp) at ${width}x$height must be >= 80.dp",
                    maxTextWidthDp >= 80.dp,
                )
                assertEquals(
                    "Compressed Art Deco rail tab ${dest.testTagKey} label at ${width}x$height must render on a single line",
                    1,
                    textLayout.lineCount,
                )
                assertFalse(
                    "Compressed Art Deco rail tab ${dest.testTagKey} label at ${width}x$height must not clip or ellipsize " +
                        "(didOverflowWidth=${textLayout.didOverflowWidth}, didOverflowHeight=${textLayout.didOverflowHeight}, " +
                        "size=${textLayout.size}, constraints=${textLayout.layoutInput.constraints}, " +
                        "mpW=${textLayout.multiParagraph.width}, mpH=${textLayout.multiParagraph.height}, " +
                        "letterSpacing=${textLayout.layoutInput.style.letterSpacing})",
                    textLayout.hasVisualOverflow,
                )
            }
        }
    }

    @Test
    fun ruleAndRailShell_compactHeightOmitsTopOverlayAndBudgetsMergedRailWordmark() {
        runTest {
            testHost().errorRecoveryManager.setOnlineStatus(true)
        }
        var viewportWidth by mutableStateOf(640.dp)
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.WORLD)
        val ruleRailLayout = LayoutPacks.ALL.first { it.key == "rule_rail" }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = ruleRailLayout) {
                Box(Modifier.size(width = viewportWidth, height = 360.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                            isCompactHeight = true,
                            viewportWidthDp = viewportWidth,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("rule_rail_compact_content"))
                    }
                }
            }
        }

        composeRule.waitForIdle()

        // At 640x360dp, the 6.dp stepped top divider is suppressed so it never overlaps the collapsed header,
        // while the 1.dp bottom header hairline remains present within the 48.dp vertical chrome ceiling.
        composeRule.onAllNodesWithTag("shell_rule_rail_top_divider").assertCountEquals(0)
        composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").assertIsDisplayed()
        val compactContentBounds = composeRule.onNodeWithTag("rule_rail_compact_content").getUnclippedBoundsInRoot()
        assertTrue(
            "640x360dp compact top chrome (${compactContentBounds.top}) must stay <= 48.dp",
            compactContentBounds.top <= 48.5.dp,
        )
        composeRule.onNodeWithTag("shell_rule_rail_wordmark").assertIsDisplayed()

        // At 800x360dp, the header merges into the start rail above the stacked wordmark,
        // dynamic baseHeaderHeight budgets the merged header section, and rail tabs stay >= 48.dp tall.
        composeRule.runOnUiThread {
            viewportWidth = 800.dp
            isWide = true
        }
        composeRule.waitForIdle()

        val expectedLogoDescription = ApplicationProvider
            .getApplicationContext<TestLinkpointApp>()
            .getString(R.string.shell_logo_content_description)
        composeRule
            .onNodeWithTag("shell_rule_rail_wordmark")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(expectedLogoDescription)
        composeRule
            .onNode(
                hasText("LINK") and hasAnyAncestor(hasTestTag("shell_rule_rail_wordmark")),
                useUnmergedTree = true,
            ).assertIsDisplayed()
        composeRule
            .onNode(
                hasText("POINT") and hasAnyAncestor(hasTestTag("shell_rule_rail_wordmark")),
                useUnmergedTree = true,
            ).assertIsDisplayed()

        val mergedHeaderBounds = composeRule.onNodeWithTag("shell_compact_rail_header").getUnclippedBoundsInRoot()
        val wordmarkBounds = composeRule.onNodeWithTag("shell_rule_rail_wordmark").getUnclippedBoundsInRoot()
        assertTrue(
            "Merged rail header (${mergedHeaderBounds.bottom}) must sit above stacked wordmark (${wordmarkBounds.top})",
            mergedHeaderBounds.bottom <= wordmarkBounds.top + 0.5.dp,
        )
        assertTrue(
            "Merged rail header height budget must exceed unmerged header height budget",
            resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail = true) >
                resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail = false),
        )
        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Merged rail tab ${dest.testTagKey} height ${tabBounds.height} must stay >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
        }
    }

    @Test
    fun polishedGlassShell_compactDockHasPanelGapFloatingMarginsAndPillTouchTargets() {
        val viewportWidth = 360.dp
        val viewportHeight = 640.dp
        var glassEnabled by mutableStateOf(true)
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = false,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Text("Polished body")
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                selected = NavDestination.WORLD
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            assertEquals(
                "Polished dock start margin must match 12.dp panelGap (glass=$effectsEnabled)",
                12f,
                dockBounds.left.value,
                1.0f,
            )
            assertEquals(
                "Polished dock end margin must match 12.dp panelGap (glass=$effectsEnabled)",
                12f,
                (viewportWidth - dockBounds.right).value,
                1.0f,
            )
            assertEquals(
                "Polished dock bottom margin must match 12.dp panelGap (glass=$effectsEnabled)",
                12f,
                (viewportHeight - dockBounds.bottom).value,
                1.0f,
            )

            for (dest in NavDestination.COMPACT_ITEMS) {
                val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "Tab ${dest.testTagKey} width ${tabBounds.width} must be >= 48.dp (glass=$effectsEnabled)",
                    tabBounds.width >= 47.5.dp,
                )
                assertTrue(
                    "Tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp (glass=$effectsEnabled)",
                    tabBounds.height >= 47.5.dp,
                )
            }
        }
    }

    @Test
    fun orbitalHudCanopyAndFrostedChrome_renderAccessibleSubtitleAndGlassOffFallback() {
        val targetPalettes = listOf("metro_magenta", "bauhaus").map { key ->
            Palettes.ALL.first { it.key == key }
        }
        var activePalette by mutableStateOf(targetPalettes.first())
        var glassEnabled by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = activePalette, layout = LayoutPacks.ORBITAL) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = 411.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.ORBITAL_HUD,
                            state = makeState(
                                isWide = false,
                                selected = NavDestination.WORLD,
                                onSelect = {},
                            ),
                        ) {
                            ThemedToolPanel(
                                title = "Orbital Panel",
                                subtitle = "Glass Fallback",
                            ) {
                                ThemedHudSurface {
                                    Text("HUD Telemetry")
                                }
                            }
                        }
                    }
                }
            }
        }

        for (palette in targetPalettes) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val subtitleColor = resolveOrbitalCanopySubtitleColor(scheme)
            val contrast = ColorContrast.contrastRatio(subtitleColor, scheme.surfaceContainerHigh)
            assertTrue(
                "${palette.key} Orbital canopy subtitle contrast ${"%.2f".format(contrast)}:1 < 4.5:1",
                contrast >= ColorContrast.WCAG_AA_TEXT - 0.01,
            )

            for (effectsEnabled in listOf(false, true)) {
                composeRule.runOnUiThread {
                    activePalette = palette
                    glassEnabled = effectsEnabled
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("shell_orbital_dock").assertExists()
                val _ = composeRule.onNodeWithText("WELCOME ISLAND · 128,128").assertExists()
                val _ = composeRule.onNodeWithText("ORBITAL PANEL").assertExists()
                val _ = composeRule.onNodeWithText("HUD Telemetry").assertExists()
            }
        }
    }

    @Test
    fun frostedChromeSurfaces_restoreNonZeroTonalElevationWhenGlassEffectsDisabled() {
        var glassEnabled by mutableStateOf(true)
        var topBarTonalElevation = (-1).dp
        var bottomBarTonalElevation = (-1).dp
        var hudTonalElevation = (-1).dp
        var panelTonalElevation = (-1).dp

        val metroMagenta = Palettes.ALL.first { it.key == "metro_magenta" }

        composeRule.setContent {
            LinkpointTheme(palette = metroMagenta, layout = LayoutPacks.ORBITAL) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    val cs = MaterialTheme.colorScheme
                    Box(Modifier.size(width = 400.dp, height = 800.dp)) {
                        ShellTopBarFrame(
                            host = testHost(),
                            applyStatusBarsPadding = false,
                            applySurfaceTreatment = true,
                            containerColor = cs.surfaceContainerHigh,
                            shape = RoundedCornerShape(20.dp),
                            tonalElevation = 6.dp,
                            shadowElevation = 6.dp,
                        ) {
                            topBarTonalElevation = LocalAbsoluteTonalElevation.current
                            Text("Orbital Canopy")
                        }
                        ShellBottomBarContainer(
                            minHeight = 56.dp,
                            color = cs.surfaceContainerHigh,
                            applySystemBarPadding = false,
                            applySurfaceTreatment = true,
                            tonalElevation = 6.dp,
                            shadowElevation = 6.dp,
                        ) {
                            bottomBarTonalElevation = LocalAbsoluteTonalElevation.current
                            Text("Orbital Dock")
                        }
                        ThemedHudSurface {
                            hudTonalElevation = LocalAbsoluteTonalElevation.current
                            Text("Orbital HUD Card")
                        }
                        ThemedToolPanel(title = "Orbital Panel") {
                            panelTonalElevation = LocalAbsoluteTonalElevation.current
                            Text("Panel Body")
                        }
                    }
                }
            }
        }

        // Glass ON: DecoratedChromeSurface zeroes tonalElevation while shader backdrop owns the fill.
        assertEquals(0.dp, topBarTonalElevation)
        assertEquals(0.dp, bottomBarTonalElevation)

        // Glass OFF: DecoratedChromeSurface restores opaque elevated Surface tonalElevation,
        // and ThemedHudSurface / ThemedToolPanel remain elevated.
        composeRule.runOnUiThread {
            glassEnabled = false
        }
        composeRule.waitForIdle()

        assertEquals(6.dp, topBarTonalElevation)
        assertEquals(6.dp, bottomBarTonalElevation)
        assertTrue("Expected ThemedHudSurface tonalElevation > 0.dp when glass is off, got $hudTonalElevation", hudTonalElevation > 0.dp)
        assertTrue("Expected ThemedToolPanel tonalElevation > 0.dp when glass is off, got $panelTonalElevation", panelTonalElevation > 0.dp)
    }

    @Test
    fun terminalCompactShell_rendersCommandBarTabsTouchTargetsUppercaseFramingAndSingleTopRule() {
        var selected by mutableStateOf(NavDestination.CHAT)
        var observedLayout: LayoutPack? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.TERMINAL) {
                observedLayout = LocalLinkpointLayout.current
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_TERMINAL,
                        state = makeState(
                            isWide = false,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Terminal body")
                    }
                }
            }
        }

        // Compact mode mounts shell_terminal_bar and hides the wide rail.
        val barNode = composeRule.onNodeWithTag("shell_terminal_bar")
        val _ = barNode.assertExists()
        composeRule.onNodeWithTag("shell_terminal_rail").assertDoesNotExist()

        // Uppercase header framing and Terminal layout pack flag are preserved.
        assertTrue(
            "Terminal layout must keep uppercaseHeaders enabled",
            observedLayout?.uppercaseHeaders == true,
        )
        val _ = composeRule.onNodeWithText("[ LOCAL CHAT ]").assertExists()
        val _ = composeRule.onNodeWithText("WELCOME ISLAND · 128,128", substring = true).assertExists()

        // All compact tabs render once, keep uppercase labels, and meet >= 48dp touch targets.
        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabTag = "nav_tab_${dest.testTagKey}"
            val _ = composeRule.onAllNodesWithTag(tabTag).assertCountEquals(1)
            val tabNode = composeRule.onNodeWithTag(tabTag)
            val bounds = tabNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Terminal compact tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "Terminal compact tab ${dest.testTagKey} height ${bounds.height} must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
            val labelText = tabNode.fetchSemanticsNode().config
                .getOrElse(SemanticsProperties.Text) { emptyList() }
                .joinToString(separator = " ") { it.text }
            assertTrue(
                "Terminal compact tab ${dest.testTagKey} should expose a non-blank label",
                labelText.isNotBlank(),
            )
            assertEquals(
                "Terminal compact tab ${dest.testTagKey} label '$labelText' must be uppercase",
                labelText.uppercase(),
                labelText,
            )
        }

        // Tapping compact tabs updates selection.
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.FRIENDS, selected)

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)

        // Single 1dp top divider aligned to the top of shell_terminal_bar without a duplicate outer box border.
        val _ = composeRule.onAllNodesWithTag("shell_terminal_bar_top_divider").assertCountEquals(1)
        val barBounds = barNode.getUnclippedBoundsInRoot()
        val dividerBounds = composeRule.onNodeWithTag("shell_terminal_bar_top_divider").getUnclippedBoundsInRoot()
        assertTrue(
            "shell_terminal_bar_top_divider height ${dividerBounds.height} must be ~1.dp",
            dividerBounds.height >= 0.5.dp && dividerBounds.height <= 1.5.dp,
        )
        assertTrue(
            "shell_terminal_bar_top_divider top (${dividerBounds.top}) must align with shell_terminal_bar top (${barBounds.top})",
            abs(dividerBounds.top.value - barBounds.top.value) <= 1f,
        )

        val barSemanticsNode = barNode.fetchSemanticsNode()
        val barAndContainerModifiers = buildList {
            addAll(barSemanticsNode.layoutInfo.getModifierInfo())
            barSemanticsNode.parent?.layoutInfo?.getModifierInfo()?.let(::addAll)
        }
        val hasOuterBoxBorder = barAndContainerModifiers.any { info ->
            info.modifier.javaClass.name.contains("BorderModifier")
        }
        assertFalse(
            "shell_terminal_bar must not draw a duplicate outer box border around its top divider",
            hasOuterBoxBorder,
        )
    }

    private fun verifyTerminalCompactBarNoVisualOverflow(
        expectedTalkBackDescriptions: Map<NavDestination, String>,
    ) {
        val terminalLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_TERMINAL }
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = terminalLayout) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_TERMINAL,
                    state = makeState(
                        isWide = false,
                        selected = selected,
                        onSelect = { selected = it },
                    ),
                ) {
                    Text("Terminal body")
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_terminal_bar").assertExists()
        composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()

        for (activeDest in NavDestination.COMPACT_ITEMS) {
            composeRule.runOnUiThread { selected = activeDest }
            composeRule.waitForIdle()

            for (dest in NavDestination.COMPACT_ITEMS) {
                val tabTag = "nav_tab_${dest.testTagKey}"
                val tabNode = composeRule.onNodeWithTag(tabTag)
                val bounds = tabNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "Terminal compact tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp (active=${activeDest.testTagKey})",
                    bounds.width >= 47.5.dp,
                )
                assertTrue(
                    "Terminal compact tab ${dest.testTagKey} height ${bounds.height} must be >= 48.dp (active=${activeDest.testTagKey})",
                    bounds.height >= 47.5.dp,
                )

                val textNode = composeRule.onNode(
                    matcher = hasAnyAncestor(hasTestTag("shell_terminal_bar")) and
                        hasAnyAncestor(hasTestTag(tabTag)) and
                        SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                    useUnmergedTree = true,
                )
                val _ = textNode.assertExists()
                val textLayouts = mutableListOf<TextLayoutResult>()
                val getLayoutAction = textNode.fetchSemanticsNode().config
                    .getOrNull(SemanticsActions.GetTextLayoutResult)?.action
                assertTrue(
                    "Expected GetTextLayoutResult on $tabTag",
                    getLayoutAction?.invoke(textLayouts) == true,
                )
                assertTrue("Expected non-empty TextLayoutResult on $tabTag", textLayouts.isNotEmpty())
                val layoutResult = textLayouts.first()
                val textLabel = layoutResult.layoutInput.text.text
                assertFalse(
                    "Terminal tab ${dest.testTagKey} ('$textLabel') must not be ellipsized when active=${activeDest.testTagKey} " +
                        "(size=${layoutResult.size}, lineRight=${layoutResult.getLineRight(0)}, constraints=${layoutResult.layoutInput.constraints}, bounds=$bounds)",
                    layoutResult.isLineEllipsized(0),
                )
                assertFalse(
                    "Terminal tab ${dest.testTagKey} ('$textLabel') must not overflow height when active=${activeDest.testTagKey}",
                    layoutResult.didOverflowHeight,
                )
                assertEquals(
                    "Terminal tab ${dest.testTagKey} ('$textLabel') must render on a single line",
                    1,
                    layoutResult.lineCount,
                )
                assertEquals(
                    "Terminal tab ${dest.testTagKey} ('$textLabel') must render all characters without truncation when active=${activeDest.testTagKey}",
                    textLabel.length,
                    layoutResult.getLineEnd(0, visibleEnd = true),
                )
                assertTrue(
                    "Terminal tab ${dest.testTagKey} ('$textLabel') lineRight (${layoutResult.getLineRight(0)}) must fit within width ${layoutResult.size.width} (maxWidth=${layoutResult.layoutInput.constraints.maxWidth}) when active=${activeDest.testTagKey}",
                    layoutResult.getLineRight(0) <= layoutResult.size.width.toFloat() + 0.5f &&
                        layoutResult.getLineRight(0) <= layoutResult.layoutInput.constraints.maxWidth.toFloat() + 0.5f,
                )
                assertTrue(
                    "Terminal tab ${dest.testTagKey} fontSize ${layoutResult.layoutInput.style.fontSize} must stay >= 12.sp",
                    layoutResult.layoutInput.style.fontSize >= 12.sp,
                )
                assertTrue(
                    "Terminal tab ${dest.testTagKey} letterSpacing ${layoutResult.layoutInput.style.letterSpacing} must stay <= 0.2.sp",
                    layoutResult.layoutInput.style.letterSpacing <= 0.2.sp,
                )

                val expectedDescription = expectedTalkBackDescriptions[dest]
                val actualDescriptions = tabNode.fetchSemanticsNode().config
                    .getOrNull(SemanticsProperties.ContentDescription)
                if (expectedDescription != null) {
                    assertEquals(
                        "Expected TalkBack full destination name for ${dest.testTagKey}",
                        listOf(expectedDescription),
                        actualDescriptions,
                    )
                }
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun terminalCompactBar_at360dpEnglish_hasZeroVisualOverflowAndPreservesTalkBack() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyTerminalCompactBarNoVisualOverflow(
            expectedTalkBackDescriptions = mapOf(
                NavDestination.INVENTORY to context.getString(R.string.tab_inventory),
            ),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun terminalCompactBar_at400dpEnglish_keepsShortLabelsWithZeroVisualOverflow() {
        RuntimeEnvironment.setQualifiers("w400dp-h800dp")
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyTerminalCompactBarNoVisualOverflow(
            expectedTalkBackDescriptions = mapOf(
                NavDestination.INVENTORY to context.getString(R.string.tab_inventory),
            ),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w412dp-h915dp-port", fontScale = 1.0f)
    fun terminalCompactBar_at412dpEnglish_keepsShortLabelsWithZeroVisualOverflow() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyTerminalCompactBarNoVisualOverflow(
            expectedTalkBackDescriptions = mapOf(
                NavDestination.INVENTORY to context.getString(R.string.tab_inventory),
            ),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun terminalCompactBar_at360dpGerman_hasZeroVisualOverflowAndFullTalkBack() {
        RuntimeEnvironment.setQualifiers("de-w360dp-h800dp")
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyTerminalCompactBarNoVisualOverflow(
            expectedTalkBackDescriptions = mapOf(
                NavDestination.FRIENDS to context.getString(FeatureSocialR.string.tab_people),
                NavDestination.INVENTORY to context.getString(R.string.tab_inventory),
            ),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun terminalCompactBar_at360dpSpanish_hasZeroVisualOverflowAndFullTalkBack() {
        RuntimeEnvironment.setQualifiers("es-w360dp-h800dp")
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyTerminalCompactBarNoVisualOverflow(
            expectedTalkBackDescriptions = mapOf(
                NavDestination.FRIENDS to context.getString(FeatureSocialR.string.tab_people),
                NavDestination.INVENTORY to context.getString(R.string.tab_inventory),
            ),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun terminalCompactBar_at360dpFrench_hasZeroVisualOverflowAndFullTalkBack() {
        RuntimeEnvironment.setQualifiers("fr-w360dp-h800dp")
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyTerminalCompactBarNoVisualOverflow(
            expectedTalkBackDescriptions = mapOf(
                NavDestination.CHAT to context.getString(R.string.tab_chat),
                NavDestination.FRIENDS to context.getString(FeatureSocialR.string.tab_people),
                NavDestination.INVENTORY to context.getString(R.string.tab_inventory),
            ),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun terminalCompactBar_at360dpPortuguese_hasZeroVisualOverflowAndFullTalkBack() {
        RuntimeEnvironment.setQualifiers("pt-rBR-w360dp-h800dp")
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyTerminalCompactBarNoVisualOverflow(
            expectedTalkBackDescriptions = mapOf(
                NavDestination.CHAT to context.getString(R.string.tab_chat),
                NavDestination.FRIENDS to context.getString(FeatureSocialR.string.tab_people),
                NavDestination.INVENTORY to context.getString(R.string.tab_inventory),
            ),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w412dp-h915dp-port")
    fun terminalCompactBar_atHighFontScale_fallsBackToScrollableModeWithFullLabels() {
        RuntimeEnvironment.setFontScale(1.5f)
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val terminalLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_TERMINAL }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = terminalLayout) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_TERMINAL,
                    state = makeState(
                        isWide = false,
                        selected = NavDestination.CHAT,
                        onSelect = {},
                    ),
                ) {
                    Text("Terminal body")
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_terminal_bar").assertExists()
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()
        val inventoryTag = "nav_tab_${NavDestination.INVENTORY.testTagKey}"
        val inventoryNode = composeRule.onNodeWithTag(inventoryTag).fetchSemanticsNode()
        assertEquals(
            listOf(context.getString(R.string.tab_inventory).uppercase()),
            inventoryNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        val inventoryTextNode = composeRule.onNode(
            matcher = hasAnyAncestor(hasTestTag("shell_terminal_bar")) and
                hasAnyAncestor(hasTestTag(inventoryTag)) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true,
        )
        val textLayouts = mutableListOf<TextLayoutResult>()
        val getLayoutAction = inventoryTextNode.fetchSemanticsNode().config
            .getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue(getLayoutAction?.invoke(textLayouts) == true)
        assertEquals(
            androidx.compose.ui.text.style.TextOverflow.Clip,
            textLayouts.first().layoutInput.overflow,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w412dp-h915dp-port")
    fun terminalCompactBar_at412dp125xFontScale_triggersOverflowScrollFallbackEvenBelowGlobalThreshold() {
        RuntimeEnvironment.setFontScale(1.25f)
        assertFalse(
            "Global shouldScrollCompactNavBar must stay false at 412dp 1.25x so overflow measurement drives scroll fallback",
            shouldScrollCompactNavBar(windowWidthDp = 412.dp, fontScale = 1.25f),
        )
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val terminalLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_TERMINAL }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = terminalLayout) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_TERMINAL,
                    state = makeState(
                        isWide = false,
                        selected = NavDestination.CHAT,
                        onSelect = {},
                    ),
                ) {
                    Text("Terminal body")
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_terminal_bar").assertExists()
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()
        val inventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(context.getString(R.string.tab_inventory).uppercase()),
            inventoryNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
    }

    @Test
    fun orbitalHudShell_floatsCompactChromeOverFullBleedWorldAndKeepsNonWorldScaffoldInsets() {
        runTest {
            testHost().errorRecoveryManager.setOnlineStatus(true)
        }
        val orbitalLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }
        var isWide by mutableStateOf(true)
        var selected by mutableStateOf(NavDestination.WORLD)
        var glassEnabled by mutableStateOf(true)
        var viewportWidth by mutableStateOf(844.dp)
        var viewportHeight by mutableStateOf(390.dp)
        var observedInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.ORBITAL_HUD,
                            state = makeState(
                                isWide = isWide,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            observedInsets = LocalShellOverlayInsets.current
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .testTag("orbital_body_surface"),
                            )
                        }
                    }
                }
            }
        }

        // 1. Wide landscape 844x390dp on WORLD: full-bleed viewport + <= 16% chrome area + floating insets.
        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                isWide = true
                selected = NavDestination.WORLD
                viewportWidth = 844.dp
                viewportHeight = 390.dp
            }
            composeRule.waitForIdle()

            val bodyBounds = composeRule.onNodeWithTag("orbital_body_surface").getUnclippedBoundsInRoot()
            assertTrue("WORLD body width ${bodyBounds.width} should fill 844dp", bodyBounds.width >= 843.5.dp)
            assertTrue("WORLD body height ${bodyBounds.height} should fill 390dp", bodyBounds.height >= 389.5.dp)

            val railBounds = composeRule.onNodeWithTag("shell_orbital_rail").getUnclippedBoundsInRoot()
            assertTrue(
                "Orbital wide rail width ${railBounds.width} should match 68dp contract",
                railBounds.width >= 67.5.dp && railBounds.width <= 68.5.dp,
            )

            val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            assertTrue(
                "Orbital wide canopy width ${canopyBounds.width} must be <= 360dp",
                canopyBounds.width <= ORBITAL_WIDE_CANOPY_MAX_WIDTH + 0.5.dp,
            )
            assertTrue(
                "Orbital wide canopy height ${canopyBounds.height} must be <= 48.5dp",
                canopyBounds.height <= 48.5.dp,
            )

            val railArea = railBounds.width.value * railBounds.height.value
            val canopyArea = canopyBounds.width.value * canopyBounds.height.value
            val chromeRatio = (railArea + canopyArea) / (844f * 390f)
            assertTrue(
                "Orbital 844x390 landscape chrome footprint (${chromeRatio * 100f}%) must be <= 16% (glass=$effectsEnabled)",
                chromeRatio <= 0.16f,
            )

            val startInset = observedInsets.calculateStartPadding(LayoutDirection.Ltr)
            val topInset = observedInsets.calculateTopPadding()
            val bottomInset = observedInsets.calculateBottomPadding()
            assertTrue("Expected wide start inset >= 68dp, got $startInset", startInset >= 67.5.dp)
            assertTrue("Expected wide top inset >= 48dp, got $topInset", topInset >= 48.dp)
            assertEquals("Expected zero bottom inset on wide landscape", 0.dp, bottomInset)

            val chatTabBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("Wide rail tab height ${chatTabBounds.height} must be >= 48dp", chatTabBounds.height >= 47.5.dp)
        }

        // 2. Compact portrait 390x720dp (fits inside test h768dp window) on WORLD: full-bleed viewport + floating canopy & dock + top/bottom insets.
        composeRule.runOnUiThread {
            glassEnabled = true
            isWide = false
            selected = NavDestination.WORLD
            viewportWidth = 390.dp
            viewportHeight = 720.dp
        }
        composeRule.waitForIdle()

        val portraitBodyBounds = composeRule.onNodeWithTag("orbital_body_surface").getUnclippedBoundsInRoot()
        assertTrue("Portrait WORLD body width ${portraitBodyBounds.width} should fill 390dp", portraitBodyBounds.width >= 389.5.dp)
        assertTrue("Portrait WORLD body height ${portraitBodyBounds.height} should fill 720dp", portraitBodyBounds.height >= 719.5.dp)
        val _ = composeRule.onNodeWithTag("shell_orbital_canopy").assertExists()
        val _ = composeRule.onNodeWithTag("shell_orbital_dock").assertExists()
        composeRule.onNodeWithTag("shell_orbital_rail").assertDoesNotExist()
        assertEquals(0.dp, observedInsets.calculateStartPadding(LayoutDirection.Ltr))
        assertTrue("Expected portrait top inset >= 48dp", observedInsets.calculateTopPadding() >= 48.dp)
        assertTrue("Expected portrait bottom inset >= 48dp", observedInsets.calculateBottomPadding() >= 48.dp)

        // 3. Non-world screen (CHAT): keeps ShellScaffoldFrame insets and zero floating overlay insets.
        composeRule.runOnUiThread {
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        val chatBodyBounds = composeRule.onNodeWithTag("orbital_body_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Non-world CHAT body height ${chatBodyBounds.height} must be inset inside ShellScaffoldFrame",
            chatBodyBounds.height < 720.dp - 96.dp,
        )
        assertEquals(0.dp, observedInsets.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, observedInsets.calculateTopPadding())
        assertEquals(0.dp, observedInsets.calculateBottomPadding())
    }

    @Test
    fun stargateCommandShell_rendersChevronLockBarsAndTouchTargetsAcrossCompactAndWide() {
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.STARGATE_COMMAND }
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Stargate command body")
                    }
                }
            }
        }

        fun assertLockBarWidthsAndTouchHeights(modeLabel: String, activeDest: NavDestination, inactiveDest: NavDestination) {
            val activeBarBounds =
                composeRule
                    .onNodeWithTag("stargate_chevron_lock_${activeDest.testTagKey}", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
            assertTrue(
                "$modeLabel active ${activeDest.testTagKey} chevron lock bar width ${activeBarBounds.width} should be 18.dp",
                activeBarBounds.width >= 17.5.dp && activeBarBounds.width <= 18.5.dp,
            )
            assertTrue(
                "$modeLabel active ${activeDest.testTagKey} chevron lock bar height ${activeBarBounds.height} should be 2.5.dp",
                activeBarBounds.height >= 2.dp && activeBarBounds.height <= 3.dp,
            )

            val inactiveBarBounds =
                composeRule
                    .onNodeWithTag("stargate_chevron_lock_${inactiveDest.testTagKey}", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
            assertTrue(
                "$modeLabel inactive ${inactiveDest.testTagKey} chevron lock bar width ${inactiveBarBounds.width} should be 8.dp",
                inactiveBarBounds.width >= 7.5.dp && inactiveBarBounds.width <= 8.5.dp,
            )

            for (dest in listOf(activeDest, inactiveDest)) {
                val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "$modeLabel tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp",
                    tabBounds.height >= 47.5.dp,
                )
            }
        }

        // Compact dock mode
        val _ = composeRule.onNodeWithTag("shell_stargate_dock").assertExists()
        composeRule.onNodeWithTag("shell_stargate_rail").assertDoesNotExist()
        assertLockBarWidthsAndTouchHeights("compact", NavDestination.CHAT, NavDestination.FRIENDS)

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.FRIENDS, selected)
        assertLockBarWidthsAndTouchHeights("compact-after-click", NavDestination.FRIENDS, NavDestination.CHAT)

        // Wide rail mode
        composeRule.runOnUiThread {
            isWide = true
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_stargate_rail").assertExists()
        composeRule.onNodeWithTag("shell_stargate_dock").assertDoesNotExist()
        assertLockBarWidthsAndTouchHeights("wide", NavDestination.CHAT, NavDestination.FRIENDS)

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.FRIENDS, selected)
        assertLockBarWidthsAndTouchHeights("wide-after-click", NavDestination.FRIENDS, NavDestination.CHAT)
    }

    @Test
    fun pipBoyConsoleShell_docksTelemetryInLeftRailOnShortWideScreensAndPreservesBottomBarOnPortraitAndTablet() {
        kotlinx.coroutines.runBlocking {
            testHost().errorRecoveryManager.setOnlineStatus(true)
        }
        var viewportWidth by mutableStateOf(844.dp)
        var viewportHeight by mutableStateOf(390.dp)
        var selected by mutableStateOf(NavDestination.WORLD)
        var subtitle by mutableStateOf("")
        var topOsInset = 0.dp
        var bottomOsInset = 0.dp

        composeRule.setContent {
            val layout = LayoutPacks.byKey("pipboy")
            val isWide = viewportWidth >= LpLayoutModel.NARROW_BREAKPOINT_DP.dp
            val isCompactHeight = viewportHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
            val density = LocalDensity.current
            val chromeInsets = safeAreaChromeInsets()
            topOsInset = with(density) { chromeInsets.getTop(this).toDp() }
            bottomOsInset = with(density) { chromeInsets.getBottom(this).toDp() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                CompositionLocalProvider(LocalCrtEffectsEnabled provides true) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.PIP_BOY,
                            state = makeState(
                                isWide = isWide,
                                isCompactHeight = isCompactHeight,
                                selected = selected,
                                onSelect = { selected = it },
                                subtitle = subtitle,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("pipboy_body_marker")) {
                                Text("World viewport")
                            }
                        }
                    }
                }
            }
        }

        // 1. Landscape phone (844x390dp): bottom bar hidden, telemetry docked in left rail, vertical chrome <= 61dp (<16%)
        composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertExists()
        val _ = composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertExists()

        val rootBounds = composeRule.onNodeWithTag("shell_pipboy_root").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("pipboy_body_marker").getUnclippedBoundsInRoot()
        val compactTopChrome = (bodyBounds.top - rootBounds.top) - topOsInset
        val compactBottomChrome = (rootBounds.bottom - bodyBounds.bottom) - bottomOsInset
        val totalVerticalChrome = compactTopChrome + compactBottomChrome
        assertTrue(
            "Landscape phone Pip-Boy bottom chrome $compactBottomChrome must be 0.dp",
            compactBottomChrome <= 0.5.dp,
        )
        assertTrue(
            "Landscape phone Pip-Boy vertical chrome before OS insets $totalVerticalChrome must be <= 61.0.dp (<16% of 390dp)",
            totalVerticalChrome <= 61.0.dp,
        )

        val inRailTelemetry = hasAnyAncestor(hasTestTag("shell_pipboy_rail_telemetry"))
        val _ = composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").performScrollTo()
        composeRule.waitForIdle()
        val _ = composeRule.onNode(inRailTelemetry and hasText("LINK")).assertIsDisplayed()
        val _ = composeRule.onNode(inRailTelemetry and hasText("L$")).assertIsDisplayed()
        val _ = composeRule.onNode(inRailTelemetry and hasText("1,250")).assertIsDisplayed()
        val _ = composeRule.onNode(inRailTelemetry and hasText("CRT")).assertIsDisplayed()
        val _ = composeRule.onNode(inRailTelemetry and hasText("ON")).assertIsDisplayed()

        for (dest in NavDestination.ALL_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tabNode.assertExists()
            val tabBounds = tabNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Pip-Boy rail tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
        }
        val lastDest = NavDestination.ALL_ITEMS.last()
        val _ = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("Scrolling to and clicking last rail tab should select $lastDest", lastDest, selected)

        // 2. Portrait phone (360x800dp) on WORLD: compact world chrome <= 96.dp, telemetry collapsed behind 48dp toggle
        composeRule.runOnUiThread {
            viewportWidth = 360.dp
            viewportHeight = 800.dp
            selected = NavDestination.WORLD
            subtitle = "Welcome Island · 128,128"
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_pipboy_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
        val toggleNode = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle")
        val _ = toggleNode.assertIsDisplayed()
        val toggleBounds = toggleNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Pip-Boy world telemetry toggle width (${toggleBounds.width}) must be >= 48.dp",
            toggleBounds.width >= 47.5.dp,
        )
        assertTrue(
            "Pip-Boy world telemetry toggle height (${toggleBounds.height}) must be >= 48.dp",
            toggleBounds.height >= 47.5.dp,
        )
        val portraitRootBounds = composeRule.onNodeWithTag("shell_pipboy_root").getUnclippedBoundsInRoot()
        val portraitBodyBounds = composeRule.onNodeWithTag("pipboy_body_marker").getUnclippedBoundsInRoot()
        val portraitWorldTopChrome = (portraitBodyBounds.top - portraitRootBounds.top) - topOsInset
        val portraitWorldBottomChrome = (portraitRootBounds.bottom - portraitBodyBounds.bottom) - bottomOsInset
        val portraitWorldTotalChrome = portraitWorldTopChrome + portraitWorldBottomChrome
        assertTrue(
            "Portrait phone Pip-Boy WORLD docked vertical chrome ($portraitWorldTotalChrome = $portraitWorldTopChrome top + $portraitWorldBottomChrome bottom) must be <= 96.0.dp",
            portraitWorldTotalChrome <= 96.0.dp,
        )

        // Tapping the toggle expands the translucent floating telemetry strip with POS, LINK, L$, CRT without growing docked chrome.
        val _ = toggleNode.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertIsDisplayed()
        val inTelemetryBar = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
        val _ = composeRule.onNode(inTelemetryBar and hasText("POS")).assertExists()
        val _ = composeRule.onNode(inTelemetryBar and hasText("LINK")).assertExists()
        val _ = composeRule.onNode(inTelemetryBar and hasText("L$")).assertExists()
        val _ = composeRule.onNode(inTelemetryBar and hasText("1,250")).assertExists()
        val _ = composeRule.onNode(inTelemetryBar and hasText("CRT")).assertExists()
        // Tapping again collapses the floating telemetry strip.
        val _ = toggleNode.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()

        // Leaving WORLD on portrait phone restores the standard docked telemetry strip.
        composeRule.runOnUiThread {
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertExists()

        // 3. Landscape tablet (1024x600dp) on WORLD: rail height cannot hold 168dp telemetry, so telemetry undocks to top strip
        composeRule.runOnUiThread {
            viewportWidth = 1024.dp
            viewportHeight = 600.dp
            selected = NavDestination.WORLD
            subtitle = ""
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertExists()
        composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertExists()
        val tabletWorldRootBounds = composeRule.onNodeWithTag("shell_pipboy_root").getUnclippedBoundsInRoot()
        val tabletWorldBodyBounds = composeRule.onNodeWithTag("pipboy_body_marker").getUnclippedBoundsInRoot()
        val tabletWorldBottomChrome = (tabletWorldRootBounds.bottom - tabletWorldBodyBounds.bottom) - bottomOsInset
        assertTrue(
            "Tablet WORLD bottom chrome ($tabletWorldBottomChrome) must be 0.dp when start rail is active",
            tabletWorldBottomChrome <= 0.5.dp,
        )

        // 4. Landscape tablet (1024x768dp) on non-WORLD (INVENTORY): telemetry undocks to top strip so start rail fits without overflow
        composeRule.runOnUiThread {
            viewportWidth = 1024.dp
            viewportHeight = 768.dp
            selected = NavDestination.INVENTORY
            subtitle = ""
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertExists()
        composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertIsDisplayed()
        val tabletRootBounds = composeRule.onNodeWithTag("shell_pipboy_root").getUnclippedBoundsInRoot()
        val tabletBodyBounds = composeRule.onNodeWithTag("pipboy_body_marker").getUnclippedBoundsInRoot()
        val tabletBottomChrome = (tabletRootBounds.bottom - tabletBodyBounds.bottom) - bottomOsInset
        assertTrue(
            "Landscape tablet Pip-Boy bottom chrome ($tabletBottomChrome) must be 0.dp when start rail is active",
            tabletBottomChrome <= 0.5.dp,
        )
        val _ = composeRule.onNode(inTelemetryBar and hasText("POS")).assertIsDisplayed()
        val _ = composeRule.onNode(inTelemetryBar and hasText("LINK")).assertIsDisplayed()
        val _ = composeRule.onNode(inTelemetryBar and hasText("L$")).assertIsDisplayed()
        val _ = composeRule.onNode(inTelemetryBar and hasText("1,250")).assertIsDisplayed()
        val _ = composeRule.onNode(inTelemetryBar and hasText("CRT")).assertIsDisplayed()
    }

    @Test
    fun pipBoyConsoleShell_worldModeAvoidsDockedTwoRowTelemetryAt150FontScaleAndDocksRailOn1280x800Tablet() {
        kotlinx.coroutines.runBlocking {
            testHost().errorRecoveryManager.setOnlineStatus(true)
        }
        var viewportWidth by mutableStateOf(360.dp)
        var viewportHeight by mutableStateOf(800.dp)
        var activeFontScale by mutableFloatStateOf(1.5f)
        var observedOverlayTopInset = 0.dp

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val layout = LayoutPacks.byKey("pipboy")
            val isWide = viewportWidth >= LpLayoutModel.NARROW_BREAKPOINT_DP.dp
            val isCompactHeight = viewportHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                LocalCrtEffectsEnabled provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.PIP_BOY,
                            state = makeState(
                                isWide = isWide,
                                isCompactHeight = isCompactHeight,
                                selected = NavDestination.WORLD,
                                onSelect = {},
                                subtitle = "Ahern (128, 128)",
                            ),
                        ) {
                            observedOverlayTopInset = LocalShellOverlayInsets.current.calculateTopPadding()
                            Box(Modifier.fillMaxSize().testTag("pipboy_world_body_marker")) {
                                Text("World viewport")
                            }
                        }
                    }
                }
            }
        }

        // 1. Portrait 360x800dp at 1.5x font scale: telemetry collapsed by default, avoiding the 78dp two-row docked expansion.
        composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertDoesNotExist()
        val collapsedBodyTop = composeRule.onNodeWithTag("pipboy_world_body_marker").getUnclippedBoundsInRoot().top
        assertEquals("Collapsed WORLD mode must report 0.dp top overlay inset", 0.dp, observedOverlayTopInset)

        // Expanding telemetry shows floating 2x2 strip and reports its height via LocalShellOverlayInsets without pushing docked body down.
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertIsDisplayed()
        val expandedBodyTop = composeRule.onNodeWithTag("pipboy_world_body_marker").getUnclippedBoundsInRoot().top
        assertEquals("Expanding floating telemetry must not increase docked top chrome", collapsedBodyTop, expandedBodyTop)
        assertTrue(
            "Expanded floating telemetry must report positive LocalShellOverlayInsets top clearance, got $observedOverlayTopInset",
            observedOverlayTopInset > 24.dp,
        )

        // 2. Wide 1280x800dp landscape tablet on WORLD: rail height cannot hold 168dp telemetry without overflow, so telemetry undocks into top strip.
        composeRule.runOnUiThread {
            activeFontScale = 1.0f
            viewportWidth = 1280.dp
            viewportHeight = 800.dp
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertExists()
        val _ = composeRule.onNodeWithTag("shell_pipboy_rail").assertExists()
        composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").assertDoesNotExist()
    }

    @Test
    fun polishedGlassShell_switchesFromDockToRailAt720dpAlignedWithLayoutModel() {
        assertEquals(LpViewportClass.NARROW, LpLayoutModel.viewportClass(LpViewport(719, 800)))
        assertEquals(LpViewportClass.WIDE, LpLayoutModel.viewportClass(LpViewport(720, 800)))

        var viewportWidthDp by mutableStateOf(719.dp)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.key == "polished" }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                BoxWithConstraints(Modifier.size(width = viewportWidthDp, height = 800.dp)) {
                    val isWide = maxWidth >= LpLayoutModel.NARROW_BREAKPOINT_DP.dp
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            selected = NavDestination.WORLD,
                            onSelect = {},
                        ),
                    ) {
                        Text("Polished breakpoint body")
                    }
                }
            }
        }

        // At 719.dp (narrow), PolishedGlassShell renders the floating bottom dock, not the wide rail.
        val _ = composeRule.onNodeWithTag("shell_polished_dock").assertExists()
        composeRule.onNodeWithTag("shell_polished_rail").assertDoesNotExist()

        // At 720.dp (wide), PolishedGlassShell switches to the side NavigationRail.
        composeRule.runOnUiThread {
            viewportWidthDp = 720.dp
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_polished_rail").assertExists()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
    }

    @Test
    fun polishedGlassShell_switchesFromDockToRailAtUnified600dpShellBreakpoint() {
        assertEquals(600.dp, MEDIUM_WIDTH_BREAKPOINT)

        var viewportWidthDp by mutableStateOf(599.dp)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.key == "polished" }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                BoxWithConstraints(Modifier.size(width = viewportWidthDp, height = 800.dp)) {
                    val isWide = maxWidth >= MEDIUM_WIDTH_BREAKPOINT
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            selected = NavDestination.WORLD,
                            onSelect = {},
                        ),
                    ) {
                        Text("Polished 600dp shell breakpoint body")
                    }
                }
            }
        }

        // Below 600.dp: compact floating bottom dock, no wide rail.
        val _ = composeRule.onNodeWithTag("shell_polished_dock").assertExists()
        composeRule.onNodeWithTag("shell_polished_rail").assertDoesNotExist()

        // At 600.dp: wide NavigationRail active.
        composeRule.runOnUiThread {
            viewportWidthDp = 600.dp
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_polished_rail").assertExists()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
    }

    @Test
    fun chamferedShells_cyberpunkAndStargatePreserveTouchTargetsAndChamferIndicatorShape() {
        val cases = listOf(
            Triple(NavChrome.CYBERPUNK, "shell_cyberpunk_bar", "shell_cyberpunk_rail"),
            Triple(NavChrome.STARGATE_COMMAND, "shell_stargate_dock", "shell_stargate_rail"),
        )

        var activeChrome by mutableStateOf(cases.first().first)
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.WORLD)
        var observedNavShape: androidx.compose.ui.graphics.Shape? = null

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                observedNavShape = LocalLinkpointLook.current.navIndicatorShape
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Chamfered shell body")
                    }
                }
            }
        }

        for ((chrome, compactTag, wideTag) in cases) {
            composeRule.runOnUiThread {
                activeChrome = chrome
                isWide = false
                selected = NavDestination.WORLD
            }
            composeRule.waitForIdle()

            assertTrue(
                "$chrome navIndicatorShape must be CutCornerShape, got $observedNavShape",
                observedNavShape is CutCornerShape,
            )
            val _ = composeRule.onNodeWithTag(compactTag).assertIsDisplayed()
            for (dest in NavDestination.COMPACT_ITEMS) {
                val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "$chrome compact tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                    bounds.width >= 47.5.dp,
                )
                assertTrue(
                    "$chrome compact tab ${dest.testTagKey} height ${bounds.height} must be >= 52.dp",
                    bounds.height >= 51.5.dp,
                )
            }
            val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").performClick()
            composeRule.waitForIdle()
            assertEquals("$chrome compact tab click should select CHAT", NavDestination.CHAT, selected)

            composeRule.runOnUiThread {
                isWide = true
                selected = NavDestination.WORLD
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag(wideTag).assertIsDisplayed()
            for (dest in listOf(NavDestination.WORLD, NavDestination.CHAT, NavDestination.FRIENDS, NavDestination.INVENTORY)) {
                val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "$chrome wide tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                    bounds.width >= 47.5.dp,
                )
                assertTrue(
                    "$chrome wide tab ${dest.testTagKey} height ${bounds.height} must be >= 52.dp",
                    bounds.height >= 51.5.dp,
                )
            }
            val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").performClick()
            composeRule.waitForIdle()
            assertEquals("$chrome wide tab click should select INVENTORY", NavDestination.INVENTORY, selected)
        }
    }

    @Test
    fun cyberpunkLayoutWireframePreview_rendersChamferedPathsWithoutClipping() {
        val path = Path()
        path.setChamferedRect(left = 2f, top = 4f, width = 20f, height = 10f, cut = 3f)
        val bounds = path.getBounds()
        assertEquals(2f, bounds.left, 0.01f)
        assertEquals(4f, bounds.top, 0.01f)
        assertEquals(22f, bounds.right, 0.01f)
        assertEquals(14f, bounds.bottom, 0.01f)

        path.setChamferedRect(left = 0f, top = 0f, width = 0f, height = 10f, cut = 3f)
        assertTrue("Zero-width chamfered rect path must be empty", path.isEmpty)

        var selected by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.CYBERPUNK) {
                LayoutWireframePreview(
                    chrome = NavChrome.CYBERPUNK,
                    selected = selected,
                    modifier = Modifier
                        .size(width = 48.dp, height = 32.dp)
                        .testTag("cyberpunk_wireframe_preview"),
                )
            }
        }

        for (isSelected in listOf(true, false)) {
            composeRule.runOnUiThread { selected = isSelected }
            composeRule.waitForIdle()
            val previewBounds = composeRule
                .onNodeWithTag("cyberpunk_wireframe_preview")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(48f, previewBounds.width.value, 0.5f)
            assertEquals(32f, previewBounds.height.value, 0.5f)
        }
    }

    @Test
    fun pressEditorialShell_rendersCompactBottomBarAt360dpAndWideRailAt840dp() {
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("press")) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_EDITORIAL,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Press body")
                    }
                }
            }
        }

        // Compact (360dp): renders shell_press_bar without shell_press_rail, 48dp touch targets, and tab selection.
        val _ = composeRule.onNodeWithTag("shell_press_bar").assertExists()
        composeRule.onNodeWithTag("shell_press_rail").assertDoesNotExist()
        for (dest in NavDestination.COMPACT_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Press compact tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "Press compact tab ${dest.testTagKey} height ${bounds.height} must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
        }

        val _ = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("Press compact tab activation should select MAP", NavDestination.MAP, selected)

        // Wide (840dp): renders shell_press_rail without shell_press_bar and exposes all 12 destinations.
        composeRule.runOnUiThread {
            isWide = true
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_press_rail").assertExists()
        composeRule.onNodeWithTag("shell_press_bar").assertDoesNotExist()
        for (dest in NavDestination.ALL_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
        }

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals("Press wide rail tab activation should select WORLD", NavDestination.WORLD, selected)
    }

    @Test
    fun brutalistShell_rendersCompactBottomBarAt360dpAndWideRailAt840dp() {
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.BRUTALIST) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BRUTALIST,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Brutalist body")
                    }
                }
            }
        }

        // Compact (360dp): renders shell_brutalist_bar without shell_brutalist_rail, >= 48dp touch targets, and tab selection.
        val _ = composeRule.onNodeWithTag("shell_brutalist_bar").assertExists()
        composeRule.onNodeWithTag("shell_brutalist_rail").assertDoesNotExist()
        for (dest in NavDestination.COMPACT_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Brutalist compact tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "Brutalist compact tab ${dest.testTagKey} height ${bounds.height} must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
        }

        val _ = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("Brutalist compact tab activation should select MAP", NavDestination.MAP, selected)

        // Wide (840dp): renders shell_brutalist_rail without shell_brutalist_bar and exposes all 12 destinations.
        composeRule.runOnUiThread {
            isWide = true
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_brutalist_rail").assertExists()
        composeRule.onNodeWithTag("shell_brutalist_bar").assertDoesNotExist()
        for (dest in NavDestination.ALL_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
        }

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals("Brutalist wide rail tab activation should select WORLD", NavDestination.WORLD, selected)
    }

    @Test
    fun terminalWireframeShell_formatsBracketedTitleByUppercaseHeadersAndPreservesChromeTags() {
        var uppercaseHeaders by mutableStateOf(true)
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val layout = LayoutPacks.TERMINAL.copy(uppercaseHeaders = uppercaseHeaders)
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_TERMINAL,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Terminal body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("[ LOCAL CHAT ]").assertIsDisplayed()
        composeRule.onNodeWithText("[ Local Chat ]").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_terminal_bar").assertExists()
        composeRule.onNodeWithTag("shell_terminal_rail").assertDoesNotExist()

        composeRule.runOnUiThread {
            uppercaseHeaders = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("[ Local Chat ]").assertIsDisplayed()
        composeRule.onNodeWithText("[ LOCAL CHAT ]").assertDoesNotExist()

        composeRule.runOnUiThread {
            uppercaseHeaders = true
            isWide = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("[ LOCAL CHAT ]").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_terminal_rail").assertExists()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun portraitTablet800x1280_rendersWideRailUncollapsedHeadersAndWorldSplitCockpit() {
        assertPortraitTabletBreakpointsAndSplitCockpit()
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun portraitTablet768x1024_rendersWideRailUncollapsedHeadersAndWorldSplitCockpit() {
        assertPortraitTabletBreakpointsAndSplitCockpit()
    }

    private fun assertPortraitTabletBreakpointsAndSplitCockpit() {
        val host = testHost()
        var fontScaleOverride by mutableFloatStateOf(1.0f)
        var showSplitCockpitPreview by mutableStateOf(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScaleOverride),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    val windowClass = currentLinkpointWindowClass()
                    if (!showSplitCockpitPreview) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                        )
                    } else {
                        val splitMode = resolveSplitCockpitMode(windowClass)
                        val (worldWeight, dockedWeight) = splitCockpitWeights(windowClass)
                        RootSplitCockpitContent(
                            host = host,
                            splitMode = splitMode,
                            currentPosture = windowClass.posture,
                            containerOriginInWindow = androidx.compose.ui.geometry.Offset.Zero,
                            containerMaxWidthPx = 0f,
                            containerMaxHeightPx = 0f,
                            worldWeight = worldWeight,
                            dockedWeight = dockedWeight,
                            mountWorldViewport = true,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            onSelectSplitPaneTab = {},
                            onCollapseSplitCockpit = {},
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Wide rail is deferred below 840dp on flat portrait tablets (768dp / 800dp), so compact
        // bottom dock renders while consolidated header slots stay expanded at 1.0x.
        val _ = composeRule.onNodeWithTag("shell_polished_dock").assertExists()
        composeRule.onNodeWithTag("shell_polished_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertExists()
        composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()

        // At 1.5x font scale secondary actions stay inside the Account Hub sheet;
        // the hub slot remains and no overflow trigger appears.
        composeRule.runOnUiThread {
            fontScaleOverride = 1.5f
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertExists()
        composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()

        // World split cockpit stacks vertically at full width in PORTRAIT_STACKED on portrait tablets
        composeRule.runOnUiThread {
            fontScaleOverride = 1.0f
            showSplitCockpitPreview = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stub_world_viewport").assertExists()
        val _ = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertExists()
        composeRule.onNodeWithTag("posture_hinge_spacer").assertDoesNotExist()
        val worldBounds = composeRule.onNodeWithTag("stub_world_viewport").getUnclippedBoundsInRoot()
        val dockedBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val totalHeight = worldBounds.height.value + dockedBounds.height.value
        assertTrue(
            "Portrait tablet split cockpit panes must stack vertically",
            dockedBounds.top >= worldBounds.bottom - 2.dp,
        )
        assertEquals(worldBounds.width.value, dockedBounds.width.value, 2f)
        val worldHeightRatio = worldBounds.height.value / totalHeight
        assertTrue("Expected ~0.56 world height ratio, got $worldHeightRatio", worldHeightRatio in 0.52f..0.60f)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun ultraCompact320x533dp_lcarsAndWinampShellsPreserveTitleWidthAndFoldBalanceIntoOverflow() {
        assertTrue(
            "533.dp flip-phone height must activate isCompactHeight",
            533.dp < SHELL_COMPACT_HEIGHT_BREAKPOINT,
        )
        assertTrue(
            "320.dp flip-phone width must activate isUltraCompactWidth",
            320.dp < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT,
        )
        assertTrue("320dp must fold balance pill into overflow", shouldFoldBalanceIntoOverflow(320))
        assertTrue("359dp must fold balance pill into overflow", shouldFoldBalanceIntoOverflow(359))
        assertTrue("360dp must keep balance pill inline", !shouldFoldBalanceIntoOverflow(360))
        assertTrue(
            "360dp at 1.3x font scale must keep balance pill inline",
            !shouldFoldBalanceIntoOverflow(screenWidthDp = 360, fontScale = 1.3f),
        )
        assertTrue(
            "360dp at 1.5x font scale must fold balance pill into overflow",
            shouldFoldBalanceIntoOverflow(screenWidthDp = 360, fontScale = 1.5f),
        )
        assertTrue(
            "360dp at 2.0x font scale must fold balance pill into overflow",
            shouldFoldBalanceIntoOverflow(screenWidthDp = 360, fontScale = 2.0f),
        )
        assertTrue(
            "360dp with largeTypeEnabled must fold balance pill into overflow",
            shouldFoldBalanceIntoOverflow(screenWidthDp = 360, fontScale = 1.0f, largeTypeEnabled = true),
        )
        assertTrue(
            "Wide 720dp viewport at 1.5x font scale must keep balance pill inline",
            !shouldFoldBalanceIntoOverflow(screenWidthDp = 720, fontScale = 1.5f),
        )
        assertTrue(
            "360dp with 81.4dp LCARS reserved leading width at 1.0x font scale must fold balance pill",
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 360,
                fontScale = 1.0f,
                reservedLeadingWidthDp = 81.4f,
            ),
        )
        assertTrue(
            "360dp with 81.4dp LCARS reserved leading width at 1.3x font scale must fold balance pill",
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 360,
                fontScale = 1.3f,
                reservedLeadingWidthDp = 81.4f,
            ),
        )
        assertTrue(
            "Wide 600dp viewport with 81.4dp LCARS reserved leading width at 1.0x must keep balance pill inline",
            !shouldFoldBalanceIntoOverflow(
                screenWidthDp = 600,
                fontScale = 1.0f,
                reservedLeadingWidthDp = 81.4f,
            ),
        )
        assertTrue(
            "Wide 600dp viewport with 81.4dp LCARS reserved leading width at 1.3x must keep balance pill inline",
            !shouldFoldBalanceIntoOverflow(
                screenWidthDp = 600,
                fontScale = 1.3f,
                reservedLeadingWidthDp = 81.4f,
            ),
        )
        assertTrue(
            "Wide 840dp viewport with 360dp effective canopy width at 1.0x must keep balance pill inline",
            !shouldFoldBalanceIntoOverflow(
                screenWidthDp = 840,
                fontScale = 1.0f,
                reservedLeadingWidthDp = 480f,
            ),
        )
        assertTrue(
            "Wide 840dp viewport with 360dp effective canopy width at 1.5x must fold balance pill",
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 840,
                fontScale = 1.5f,
                reservedLeadingWidthDp = 480f,
            ),
        )
        assertTrue(
            "Wide 840dp viewport with 360dp effective canopy width at 2.0x must fold balance pill",
            shouldFoldBalanceIntoOverflow(
                screenWidthDp = 840,
                fontScale = 2.0f,
                reservedLeadingWidthDp = 480f,
            ),
        )

        val cases = listOf(NavChrome.LCARS_SPLIT_FRAME, NavChrome.WINAMP_CLASSIC)
        var activeChrome by mutableStateOf(cases.first())
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val isCompactHeight = maxHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
                    val isUltraCompactWidth = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            isWide = maxWidth >= LpLayoutModel.NARROW_BREAKPOINT_DP.dp,
                            isCompactHeight = isCompactHeight,
                            isUltraCompactWidth = isUltraCompactWidth,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Flip phone body")
                    }
                }
            }
        }

        for (chrome in cases) {
            composeRule.runOnUiThread {
                activeChrome = chrome
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            // Inline balance pill is folded into overflow menu at 320dp.
            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            val muteBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
            val moreBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
            assertTrue("$chrome mute button width ${muteBounds.width} >= 48.dp", muteBounds.width >= 47.5.dp)
            assertTrue("$chrome mute button height ${muteBounds.height} >= 48.dp", muteBounds.height >= 47.5.dp)
            assertTrue("$chrome overflow button width ${moreBounds.width} >= 48.dp", moreBounds.width >= 47.5.dp)
            assertTrue("$chrome overflow button height ${moreBounds.height} >= 48.dp", moreBounds.height >= 47.5.dp)
            assertTrue(
                "$chrome overflow button right (${moreBounds.right}) must fit within 320.dp",
                moreBounds.right <= 321.dp,
            )

            // Screen title slot retains >= 120.dp horizontal width without overlapping inline actions.
            val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            assertTrue(
                "$chrome title slot width ${titleSlotBounds.width} must be >= 120.dp at 320dp",
                titleSlotBounds.width >= 120.dp,
            )
            assertTrue(
                "$chrome title slot right (${titleSlotBounds.right}) must not clip into mute button (${muteBounds.left})",
                titleSlotBounds.right <= muteBounds.left + 1.dp,
            )

            // Opening overflow menu exposes the folded balance action.
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").assertExists()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
            composeRule.waitForIdle()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpAt150PercentFontScaleFoldsBalanceIntoOverflowWithoutOverlap() {
        RuntimeEnvironment.setFontScale(1.5f)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first()
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val isCompactHeight = maxHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
                    val isUltraCompactWidth = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
                    LinkpointNavChromeShell(
                        navChrome = layout.navChrome,
                        state = makeState(
                            isWide = maxWidth >= LpLayoutModel.NARROW_BREAKPOINT_DP.dp,
                            isCompactHeight = isCompactHeight,
                            isUltraCompactWidth = isUltraCompactWidth,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Diagnostics body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        val muteBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
        val moreBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
        val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
        assertTrue("Mute button must keep >= 48dp width", muteBounds.width >= 47.5.dp)
        assertTrue("Overflow button must keep >= 48dp width", moreBounds.width >= 47.5.dp)
        assertTrue(
            "Title slot right (${titleSlotBounds.right}) must stay clear of mute button (${muteBounds.left})",
            titleSlotBounds.right <= muteBounds.left,
        )

        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("account_hub_balance_button").assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun ultraCompact320x533dp_metroPivotShellUsesSingleCompactBottomTabBarUnder112dpChrome() {
        kotlinx.coroutines.runBlocking {
            testHost().errorRecoveryManager.setOnlineStatus(true)
        }
        var selected by mutableStateOf(NavDestination.CHAT)
        var topOsInset = 0.dp
        var bottomOsInset = 0.dp

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.TOP_PIVOT }
            val density = LocalDensity.current
            val chromeInsets = safeAreaChromeInsets()
            topOsInset = with(density) { chromeInsets.getTop(this).toDp() }
            bottomOsInset = with(density) { chromeInsets.getBottom(this).toDp() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val isCompactHeight = maxHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
                    val isUltraCompactWidth = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = maxWidth >= LpLayoutModel.NARROW_BREAKPOINT_DP.dp,
                            isCompactHeight = isCompactHeight,
                            isUltraCompactWidth = isUltraCompactWidth,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("metro_ultra_compact_body")) {
                            Text("Metro flip body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        kotlinx.coroutines.runBlocking {
            testHost().errorRecoveryManager.setOnlineStatus(true)
        }
        composeRule.waitForIdle()

        // Panorama overflow trigger is replaced by single compact bottom-tab bar.
        composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("metro_appbar_more_button").assertDoesNotExist()
        val topBarBounds = composeRule.onNodeWithTag("shell_metro_pivot").getUnclippedBoundsInRoot()
        val bottomBarBounds = composeRule.onNodeWithTag("shell_metro_appbar").getUnclippedBoundsInRoot()
        val topChromeHeight = topBarBounds.height - topOsInset
        val bottomChromeHeight = bottomBarBounds.height - bottomOsInset
        val combinedChromeHeight = topChromeHeight + bottomChromeHeight
        assertTrue(
            "Metro ultra-compact combined chrome height $combinedChromeHeight (top=$topChromeHeight, bottom=$bottomChromeHeight, topOs=$topOsInset, bottomOs=$bottomOsInset) must be < 112.dp",
            combinedChromeHeight < 112.dp,
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue("Metro compact tab ${dest.testTagKey} width ${bounds.width} >= 48.dp", bounds.width >= 47.5.dp)
            assertTrue("Metro compact tab ${dest.testTagKey} height ${bounds.height} >= 48.dp", bounds.height >= 47.5.dp)
        }

        val _ = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)
    }

    @Test
    fun ultraCompact320x533dp_metroPivotShellWorldSuppressesTopHeaderAndExposesOverflowActions() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val host = testHost()
        kotlinx.coroutines.runBlocking {
            host.errorRecoveryManager.setOnlineStatus(true)
        }
        host.closeNotificationDrawer()
        host.setPocketModeEnabled(true)
        host.setPrivacyShieldManualEnabled(true)
        val _ = host.session.recordMissedVoiceCall(
            IncomingVoiceCall(
                callId = "metro-ultra-compact-world-call-1",
                sessionId = UUID.randomUUID(),
                callerId = UUID.randomUUID(),
                callerName = "Ada Lovelace",
            ),
        )
        var selected by mutableStateOf(NavDestination.WORLD)
        var balanceClicks = 0
        var topOsInset = 0.dp

        try {
            composeRule.setContent {
                val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.TOP_PIVOT }
                val density = LocalDensity.current
                val chromeInsets = safeAreaChromeInsets()
                topOsInset = with(density) { chromeInsets.getTop(this).toDp() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isCompactHeight = maxHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
                        val isUltraCompactWidth = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.TOP_PIVOT,
                            state = makeState(
                                isWide = maxWidth >= LpLayoutModel.NARROW_BREAKPOINT_DP.dp,
                                isCompactHeight = isCompactHeight,
                                isUltraCompactWidth = isUltraCompactWidth,
                                selected = selected,
                                onSelect = { selected = it },
                                onOpenBalance = { balanceClicks++ },
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("metro_ultra_compact_world_body")) {
                                Text("Metro world body")
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            kotlinx.coroutines.runBlocking {
                host.errorRecoveryManager.setOnlineStatus(true)
            }
            composeRule.waitForIdle()

            // Top ShellHeaderRow is suppressed on World in COMPACT_BAR mode; non-OS top chrome is 0.dp.
            composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()
            composeRule.onNodeWithTag("shell_header_title_slot").assertDoesNotExist()
            val topBarBounds = composeRule.onNodeWithTag("shell_metro_pivot").getUnclippedBoundsInRoot()
            val topChromeHeight = topBarBounds.height - topOsInset
            assertTrue(
                "Metro ultra-compact World non-OS top chrome height $topChromeHeight (total=${topBarBounds.height}, topOs=$topOsInset) must be 0.dp",
                topChromeHeight <= 0.5.dp,
            )

            // Bottom tabs keep >= 48.dp targets alongside the trailing 48.dp World overflow menu trigger.
            for (dest in NavDestination.COMPACT_ITEMS) {
                val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
                val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue("Metro compact tab ${dest.testTagKey} width ${bounds.width} >= 48.dp", bounds.width >= 47.5.dp)
                assertTrue("Metro compact tab ${dest.testTagKey} height ${bounds.height} >= 48.dp", bounds.height >= 47.5.dp)
            }

            val moreBounds = composeRule.onNodeWithTag("metro_appbar_more_button").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Metro World overflow button width ${moreBounds.width} >= 48.dp", moreBounds.width >= 47.5.dp)
            assertTrue("Metro World overflow button height ${moreBounds.height} >= 48.dp", moreBounds.height >= 47.5.dp)
            assertTrue(
                "Metro World overflow button right (${moreBounds.right}) must fit within 320.dp",
                moreBounds.right <= 321.dp,
            )

            // Unread notification count rolls up onto the trailing overflow badge and stateDescription.
            val _ = composeRule.onNodeWithTag("metro_appbar_more_badge", useUnmergedTree = true).assertExists()
            val moreStateDesc = composeRule.onNodeWithTag("metro_appbar_more_button")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription)
                .orEmpty()
            assertTrue(
                "Expected metro_appbar_more_button stateDescription to include unread count, got '$moreStateDesc'",
                moreStateDesc.contains("1"),
            )

            // Opening the overflow menu exposes World balance, safety pills, Sound, Notifications, and Account Hub.
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_balance").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_pocket_mode").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_privacy_shield").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_sound").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_notifications").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_notifications_badge", useUnmergedTree = true).assertExists()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_account_hub").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("metro_appbar_action_balance").performClick()
            composeRule.waitForIdle()
            assertEquals("Clicking World balance action must invoke onOpenBalance", 1, balanceClicks)

            // Re-open overflow menu and verify Account Hub sheet opens from shell_metro_appbar.
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_account_hub").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("account_hub_sheet").assertIsDisplayed()

            // Switching to CHAT restores ShellHeaderRow and removes the World overflow trigger.
            composeRule.runOnUiThread {
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_header_title_slot").assertExists()
            composeRule.onNodeWithTag("metro_appbar_more_button").assertDoesNotExist()
        } finally {
            host.closeNotificationDrawer()
            host.setPocketModeEnabled(false)
            host.setPrivacyShieldManualEnabled(false)
            host.session.markAllNotificationsRead()
            host.session.clearReadNotifications()
            kotlinx.coroutines.runBlocking {
                host.errorRecoveryManager.setOnlineStatus(true)
            }
        }
    }

    @Test
    fun ultraCompact320x533dp_metroPivotShellWorldRestoresHeaderForSubscreenAndKeepsErrorBannerOffline() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val host = testHost()
        kotlinx.coroutines.runBlocking {
            host.errorRecoveryManager.setOnlineStatus(false)
        }
        var subscreenHeader by mutableStateOf<ShellSubscreenHeader?>(null)

        try {
            composeRule.setContent {
                val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.TOP_PIVOT }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isCompactHeight = maxHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
                        val isUltraCompactWidth = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.TOP_PIVOT,
                            state = makeState(
                                isWide = maxWidth >= LpLayoutModel.NARROW_BREAKPOINT_DP.dp,
                                isCompactHeight = isCompactHeight,
                                isUltraCompactWidth = isUltraCompactWidth,
                                selected = NavDestination.WORLD,
                                onSelect = {},
                            ).copy(subscreenHeader = subscreenHeader),
                        ) {
                            Text("Metro world body")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Offline ErrorRecoveryBanner stays visible inside ShellTopBarFrame even when ShellHeaderRow is hidden.
            composeRule.onNodeWithTag("shell_header_title_slot").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("error_recovery_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").assertIsDisplayed()

            // Hosted subscreen header restores ShellHeaderRow and hides the World-only overflow trigger.
            kotlinx.coroutines.runBlocking {
                host.errorRecoveryManager.setOnlineStatus(true)
            }
            composeRule.runOnUiThread {
                subscreenHeader = ShellSubscreenHeader(title = "Parcel Details", onBack = {})
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shell_header_title_slot").assertIsDisplayed()
            composeRule.onNodeWithTag("metro_appbar_more_button").assertDoesNotExist()
        } finally {
            kotlinx.coroutines.runBlocking {
                host.errorRecoveryManager.setOnlineStatus(true)
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun moreScreen_sectionTilesUseSingleColumnBelow360dpAndTwoColumnsAt360dp() {
        var viewportWidth by mutableStateOf(320.dp)
        val worldTiles = MoreScreen.entries.filter { it.section == MoreSection.WORLD_AND_ASSETS }
        assertTrue("Expected at least 2 World and Assets tiles in MoreScreen", worldTiles.size >= 2)
        val firstTileTag = "more_item_${worldTiles[0].name.lowercase()}"
        val secondTileTag = "more_item_${worldTiles[1].name.lowercase()}"

        composeRule.setContent {
            // COMPACT density: COMFORTABLE packs intentionally step down to a
            // single column at 360dp (min tile text width), so pin the
            // two-column breakpoint with a pack that keeps two columns there.
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.COMPACT) {
                Box(Modifier.size(width = viewportWidth, height = 533.dp)) {
                    MoreScreen(host = testHost())
                }
            }
        }
        composeRule.waitForIdle()

        // At 320dp: single column — second tile stacks below first tile with full width.
        val firstNarrow = composeRule.onNodeWithTag(firstTileTag).getUnclippedBoundsInRoot()
        val secondNarrow = composeRule.onNodeWithTag(secondTileTag).getUnclippedBoundsInRoot()
        assertTrue(
            "At 320dp section tiles must stack in 1 column (first=$firstNarrow, second=$secondNarrow)",
            secondNarrow.top >= firstNarrow.bottom - 1.dp,
        )
        assertTrue(
            "At 320dp section tiles must span full content width (firstWidth=${firstNarrow.width})",
            firstNarrow.width >= 240.dp,
        )

        // At 360dp: 2 columns — first and second tiles sit side-by-side on the same row.
        composeRule.runOnUiThread { viewportWidth = 360.dp }
        composeRule.waitForIdle()

        val firstStandard = composeRule.onNodeWithTag(firstTileTag).getUnclippedBoundsInRoot()
        val secondStandard = composeRule.onNodeWithTag(secondTileTag).getUnclippedBoundsInRoot()
        assertTrue(
            "At 360dp section tiles must render in 2 columns (first=$firstStandard, second=$secondStandard)",
            secondStandard.left >= firstStandard.right - 1.dp && kotlin.math.abs(secondStandard.top.value - firstStandard.top.value) <= 2f,
        )
    }

    @Test
    fun compactDockShell_preservesTouchTargetsAt360dpAndTightensTopBarUnderCompactHeight() {
        var viewportWidth by mutableStateOf(360.dp)
        var viewportHeight by mutableStateOf(800.dp)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val isWide = viewportWidth >= LpLayoutModel.NARROW_BREAKPOINT_DP.dp
            val isCompactHeight = viewportHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.COMPACT) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.COMPACT_DOCK,
                        state = makeState(
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Compact Dock body")
                    }
                }
            }
        }

        // Standard phone (360x800dp): bottom dock shown, subtitle visible, all compact tabs >= 48dp.
        composeRule.onNodeWithTag("shell_compact_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_compact_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_compact_topbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Local Chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Welcome Island · 128,128").assertIsDisplayed()
        val standardTopBarHeight = composeRule
            .onNodeWithTag("shell_compact_topbar")
            .getUnclippedBoundsInRoot()
            .height

        for (dest in NavDestination.COMPACT_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "CompactDock 360dp tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "CompactDock 360dp tab ${dest.testTagKey} height ${bounds.height} must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
        }

        val _ = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("CompactDock 360dp tab click should select MAP", NavDestination.MAP, selected)

        // Compact-height phone (360x440dp, < 480dp): top bar tightens, title stays readable, tabs keep >= 48dp.
        composeRule.runOnUiThread {
            viewportWidth = 360.dp
            viewportHeight = 440.dp
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_compact_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_compact_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_compact_topbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Local Chat").assertIsDisplayed()
        composeRule.onNodeWithText("Welcome Island · 128,128").assertDoesNotExist()
        val compactTopBarHeight = composeRule
            .onNodeWithTag("shell_compact_topbar")
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "CompactDock compact-height top bar ($compactTopBarHeight) must be shorter than standard ($standardTopBarHeight)",
            standardTopBarHeight - compactTopBarHeight >= 3.5.dp,
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "CompactDock compact-height tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "CompactDock compact-height tab ${dest.testTagKey} height ${bounds.height} must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
        }

        val _ = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("CompactDock compact-height tab click should select WORLD", NavDestination.WORLD, selected)

        // Wide compact-height landscape (840x440dp): side rail shown, bottom bar hidden, header actions merged into rail.
        composeRule.runOnUiThread {
            viewportWidth = 840.dp
            viewportHeight = 440.dp
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_compact_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_compact_topbar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").assertIsDisplayed()
        composeRule.onNodeWithText("Welcome Island · 128,128").assertDoesNotExist()
        for (dest in NavDestination.ALL_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
        }
    }

    @Test
    fun compactDockShell_renders72DpSlimWideRailWith48DpTargetsAndPreservesPhoneBottomDock() {
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("compact")) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.COMPACT_DOCK,
                        state = makeState(
                            isWide = isWide,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Compact Dock body")
                    }
                }
            }
        }

        // Narrow phone (360dp): preserves bottom dock bar without left rail and keeps >= 48dp touch targets.
        val _ = composeRule.onNodeWithTag("shell_compact_bar").assertExists()
        composeRule.onNodeWithTag("shell_compact_rail").assertDoesNotExist()
        for (dest in NavDestination.COMPACT_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Compact Dock phone tab ${dest.testTagKey} width ${bounds.width} must be >= 48.dp",
                bounds.width >= 47.5.dp,
            )
            assertTrue(
                "Compact Dock phone tab ${dest.testTagKey} height ${bounds.height} must be >= 48.dp",
                bounds.height >= 47.5.dp,
            )
        }

        // Wide (840dp): renders ultra-slim 72dp rail (narrower than LCARS 76dp) with >= 48dp targets.
        composeRule.runOnUiThread {
            isWide = true
            selected = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_compact_rail").assertIsDisplayed().getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("shell_compact_bar").assertDoesNotExist()
        assertTrue(
            "Compact Dock wide rail width ${railBounds.width} must resolve to 72.dp (within 68.dp..74.dp)",
            railBounds.width >= 68.dp && railBounds.width <= 74.dp,
        )
        assertTrue(
            "Compact Dock wide rail width ${railBounds.width} must be strictly narrower than LCARS 76.dp",
            railBounds.width < 75.5.dp,
        )

        for (dest in NavDestination.ALL_ITEMS) {
            val _ = composeRule.onAllNodesWithTag("nav_tab_${dest.testTagKey}").assertCountEquals(1)
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Compact Dock wide rail tab ${dest.testTagKey} width ${tabBounds.width} must be >= 48.dp",
                tabBounds.width >= 47.5.dp,
            )
            assertTrue(
                "Compact Dock wide rail tab ${dest.testTagKey} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
        }

        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals("Compact Dock wide rail click should select WORLD", NavDestination.WORLD, selected)
    }

    @Test
    fun compactDockLayoutWireframePreview_rendersSlimLeftRailGeometry() {
        val rects = computeCompactDockWireframeRects(widthPx = 48f, heightPx = 32f)
        assertEquals(2f, rects.railTopLeft.x, 0.01f)
        assertEquals(2f, rects.railTopLeft.y, 0.01f)
        assertTrue(
            "Compact Dock wireframe rail width ${rects.railSize.width} must be slim (positive and < 9f)",
            rects.railSize.width > 0f && rects.railSize.width < 9f,
        )
        assertEquals(28f, rects.railSize.height, 0.01f)
        assertTrue(
            "Divider x (${rects.dividerX}) must sit to the right of the left rail",
            rects.dividerX > rects.railTopLeft.x + rects.railSize.width,
        )
        assertTrue(
            "Top bar and content must sit to the right of the divider without overlap",
            rects.topBarTopLeft.x > rects.dividerX && rects.contentTopLeft.x == rects.topBarTopLeft.x,
        )
        assertTrue(
            "Content viewport must sit below compact top bar with positive area",
            rects.contentTopLeft.y > rects.topBarTopLeft.y + rects.topBarSize.height &&
                rects.contentSize.width > rects.railSize.width &&
                rects.contentSize.height > 0f,
        )

        // Degenerate zero size must not produce negative dimensions.
        val zeroRects = computeCompactDockWireframeRects(widthPx = 0f, heightPx = 0f)
        assertEquals(0f, zeroRects.railSize.width, 0.01f)
        assertEquals(0f, zeroRects.railSize.height, 0.01f)
        assertEquals(0f, zeroRects.contentSize.width, 0.01f)
        assertEquals(0f, zeroRects.contentSize.height, 0.01f)

        var selected by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("compact")) {
                LayoutWireframePreview(
                    chrome = NavChrome.COMPACT_DOCK,
                    selected = selected,
                    modifier = Modifier
                        .size(width = 48.dp, height = 32.dp)
                        .testTag("compact_dock_wireframe_preview"),
                )
            }
        }

        for (isSelected in listOf(true, false)) {
            composeRule.runOnUiThread { selected = isSelected }
            composeRule.waitForIdle()
            val previewBounds = composeRule
                .onNodeWithTag("compact_dock_wireframe_preview")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(48f, previewBounds.width.value, 0.5f)
            assertEquals(32f, previewBounds.height.value, 0.5f)
        }
    }

    @Test
    fun orbitalHudLayoutWireframePreview_scalesGeometryAndCornerRadiusByDisplayDensity() {
        val tileSizesDp = listOf(48f to 32f, 64f to 48f, 72f to 48f)
        for ((widthDp, heightDp) in tileSizesDp) {
            val base = computeOrbitalHudWireframeGeometry(
                widthPx = widthDp,
                heightPx = heightDp,
                density = 1f,
            )

            // 1x baseline must match historical raw-pixel proportions exactly.
            assertEquals(Offset(8f, 2f), base.canopyTopLeft)
            assertEquals(Size(widthDp - 16f, 3f), base.canopySize)
            assertEquals(CornerRadius(3f, 3f), base.canopyCornerRadius)
            assertEquals(Offset(3f, 7f), base.viewportTopLeft)
            assertEquals(Size(widthDp - 6f, heightDp - 15f), base.viewportSize)
            assertEquals(CornerRadius(6f, 6f), base.viewportCornerRadius)
            assertEquals(Offset(9f, heightDp - 6f), base.dockTopLeft)
            assertEquals(Size(widthDp - 18f, 4f), base.dockSize)
            assertEquals(CornerRadius(4f, 4f), base.dockCornerRadius)

            for (density in listOf(1f, 2f, 3f, 4f)) {
                val widthPx = widthDp * density
                val heightPx = heightDp * density
                val geom = computeOrbitalHudWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                )

                assertEquals(base.canopyTopLeft.x * density, geom.canopyTopLeft.x, 0.01f)
                assertEquals(base.canopyTopLeft.y * density, geom.canopyTopLeft.y, 0.01f)
                assertEquals(base.canopySize.width * density, geom.canopySize.width, 0.01f)
                assertEquals(base.canopySize.height * density, geom.canopySize.height, 0.01f)
                assertEquals(base.canopyCornerRadius.x * density, geom.canopyCornerRadius.x, 0.01f)
                assertEquals(base.canopyCornerRadius.y * density, geom.canopyCornerRadius.y, 0.01f)

                assertEquals(base.viewportTopLeft.x * density, geom.viewportTopLeft.x, 0.01f)
                assertEquals(base.viewportTopLeft.y * density, geom.viewportTopLeft.y, 0.01f)
                assertEquals(base.viewportSize.width * density, geom.viewportSize.width, 0.01f)
                assertEquals(base.viewportSize.height * density, geom.viewportSize.height, 0.01f)
                assertEquals(base.viewportCornerRadius.x * density, geom.viewportCornerRadius.x, 0.01f)
                assertEquals(base.viewportCornerRadius.y * density, geom.viewportCornerRadius.y, 0.01f)

                assertEquals(base.dockTopLeft.x * density, geom.dockTopLeft.x, 0.01f)
                assertEquals(base.dockTopLeft.y * density, geom.dockTopLeft.y, 0.01f)
                assertEquals(base.dockSize.width * density, geom.dockSize.width, 0.01f)
                assertEquals(base.dockSize.height * density, geom.dockSize.height, 0.01f)
                assertEquals(base.dockCornerRadius.x * density, geom.dockCornerRadius.x, 0.01f)
                assertEquals(base.dockCornerRadius.y * density, geom.dockCornerRadius.y, 0.01f)

                val canopyBottom = geom.canopyTopLeft.y + geom.canopySize.height
                val viewportBottom = geom.viewportTopLeft.y + geom.viewportSize.height
                val dockBottom = geom.dockTopLeft.y + geom.dockSize.height
                assertTrue(
                    "Canopy ($canopyBottom) must sit strictly above viewport (${geom.viewportTopLeft.y}) at ${density}x",
                    canopyBottom < geom.viewportTopLeft.y,
                )
                assertTrue(
                    "Viewport ($viewportBottom) must sit strictly above dock (${geom.dockTopLeft.y}) at ${density}x",
                    viewportBottom < geom.dockTopLeft.y,
                )
                assertTrue(
                    "Dock ($dockBottom) must stay inside canvas height ($heightPx) at ${density}x",
                    dockBottom <= heightPx,
                )
            }
        }

        // Outer corner radius scales by density for ORBITAL_HUD and clamps non-positive densities,
        // while leaving LIQUID_GLASS unchanged.
        assertEquals(CornerRadius(10f, 10f), wireframeOuterCornerRadius(NavChrome.ORBITAL_HUD))
        assertEquals(CornerRadius(20f, 20f), wireframeOuterCornerRadius(NavChrome.ORBITAL_HUD, density = 2f))
        assertEquals(CornerRadius(30f, 30f), wireframeOuterCornerRadius(NavChrome.ORBITAL_HUD, density = 3f))
        assertEquals(CornerRadius(40f, 40f), wireframeOuterCornerRadius(NavChrome.ORBITAL_HUD, density = 4f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.ORBITAL_HUD, density = 0f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.ORBITAL_HUD, density = -2f))
        assertEquals(CornerRadius(10f, 10f), wireframeOuterCornerRadius(NavChrome.LIQUID_GLASS, density = 3f))

        // Degenerate zero, negative, narrow, or short canvases and non-positive densities must remain bounded and non-negative.
        val edgeCases = listOf(
            Triple(0f, 0f, 3f),
            Triple(-10f, -5f, 4f),
            Triple(4f, 4f, 3f),
            Triple(10f, 10f, 3f),
            Triple(30f, 20f, 3f),
            Triple(48f, 32f, 0f),
            Triple(48f, 32f, -2f),
        )
        for ((w, h, d) in edgeCases) {
            val safeW = w.coerceAtLeast(0f)
            val safeH = h.coerceAtLeast(0f)
            val edge = computeOrbitalHudWireframeGeometry(widthPx = w, heightPx = h, density = d)
            assertTrue("Canopy width must be >= 0", edge.canopySize.width >= 0f)
            assertTrue("Canopy height must be >= 0", edge.canopySize.height >= 0f)
            assertTrue("Canopy corner radius must be >= 0", edge.canopyCornerRadius.x >= 0f && edge.canopyCornerRadius.y >= 0f)
            assertTrue("Viewport width must be >= 0", edge.viewportSize.width >= 0f)
            assertTrue("Viewport height must be >= 0", edge.viewportSize.height >= 0f)
            assertTrue("Viewport corner radius must be >= 0", edge.viewportCornerRadius.x >= 0f && edge.viewportCornerRadius.y >= 0f)
            assertTrue("Dock width must be >= 0", edge.dockSize.width >= 0f)
            assertTrue("Dock height must be >= 0", edge.dockSize.height >= 0f)
            assertTrue("Dock corner radius must be >= 0", edge.dockCornerRadius.x >= 0f && edge.dockCornerRadius.y >= 0f)

            assertTrue(
                "Canopy must stay within canvas bounds [0..$safeW, 0..$safeH]",
                edge.canopyTopLeft.x >= 0f &&
                    edge.canopyTopLeft.x + edge.canopySize.width <= safeW &&
                    edge.canopyTopLeft.y >= 0f &&
                    edge.canopyTopLeft.y + edge.canopySize.height <= safeH,
            )
            assertTrue(
                "Viewport must stay within canvas bounds [0..$safeW, 0..$safeH]",
                edge.viewportTopLeft.x >= 0f &&
                    edge.viewportTopLeft.x + edge.viewportSize.width <= safeW &&
                    edge.viewportTopLeft.y >= 0f &&
                    edge.viewportTopLeft.y + edge.viewportSize.height <= safeH,
            )
            assertTrue(
                "Dock must stay within canvas bounds [0..$safeW, 0..$safeH]",
                edge.dockTopLeft.x >= 0f &&
                    edge.dockTopLeft.x + edge.dockSize.width <= safeW &&
                    edge.dockTopLeft.y >= 0f &&
                    edge.dockTopLeft.y + edge.dockSize.height <= safeH,
            )
            assertTrue(
                "Canopy bottom must not exceed viewport top",
                edge.canopyTopLeft.y + edge.canopySize.height <= edge.viewportTopLeft.y,
            )
            assertTrue(
                "Viewport bottom must not exceed dock top",
                edge.viewportTopLeft.y + edge.viewportSize.height <= edge.dockTopLeft.y,
            )
        }

        // Compose rendering across 1x..4x display densities and selection states.
        val orbitalLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }
        var selected by mutableStateOf(true)
        var previewDensity by mutableFloatStateOf(1f)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = previewDensity, fontScale = 1f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout) {
                    LayoutWireframePreview(
                        chrome = NavChrome.ORBITAL_HUD,
                        selected = selected,
                        modifier = Modifier
                            .size(width = 72.dp, height = 48.dp)
                            .testTag("orbital_hud_wireframe_preview_hdpi"),
                    )
                }
            }
        }

        for (d in listOf(1f, 2f, 3f, 4f)) {
            for (isSelected in listOf(true, false)) {
                composeRule.runOnUiThread {
                    previewDensity = d
                    selected = isSelected
                }
                composeRule.waitForIdle()
                val previewBounds = composeRule
                    .onNodeWithTag("orbital_hud_wireframe_preview_hdpi")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertEquals(72f, previewBounds.width.value, 0.5f)
                assertEquals(48f, previewBounds.height.value, 0.5f)
            }
        }
    }

    @Test
    fun compactDockLayoutWireframePreview_scalesByDisplayDensityAndMirrorsForRtl() {
        val tileSizesDp = listOf(48f to 32f, 64f to 48f, 72f to 48f)
        for ((widthDp, heightDp) in tileSizesDp) {
            val baseLtr = computeCompactDockWireframeRects(
                widthPx = widthDp,
                heightPx = heightDp,
                density = 1f,
                isRtl = false,
                highContrast = false,
            )
            for (density in listOf(1f, 3f, 4f)) {
                val widthPx = widthDp * density
                val heightPx = heightDp * density
                val ltr = computeCompactDockWireframeRects(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                    highContrast = false,
                )
                val ltrHighContrast = computeCompactDockWireframeRects(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                    highContrast = true,
                )
                val rtl = computeCompactDockWireframeRects(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = true,
                    highContrast = false,
                )
                val rtlHighContrast = computeCompactDockWireframeRects(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = true,
                    highContrast = true,
                )

                assertEquals(baseLtr.railTopLeft.x * density, ltr.railTopLeft.x, 0.01f)
                assertEquals(baseLtr.railTopLeft.y * density, ltr.railTopLeft.y, 0.01f)
                assertEquals(baseLtr.railSize.width * density, ltr.railSize.width, 0.01f)
                assertEquals(baseLtr.railSize.height * density, ltr.railSize.height, 0.01f)
                assertEquals(baseLtr.dividerX * density, ltr.dividerX, 0.01f)
                assertEquals(density, ltr.dividerStrokeWidth, 0.01f)
                assertEquals(2f * density, ltrHighContrast.dividerStrokeWidth, 0.01f)
                assertEquals(2f * density, rtlHighContrast.dividerStrokeWidth, 0.01f)
                assertTrue(
                    "High contrast divider stroke (${ltrHighContrast.dividerStrokeWidth}) must be thicker than standard (${ltr.dividerStrokeWidth})",
                    ltrHighContrast.dividerStrokeWidth > ltr.dividerStrokeWidth,
                )
                val hcHalfStroke = ltrHighContrast.dividerStrokeWidth * 0.5f
                assertTrue(
                    "LTR High Contrast divider stroke must clear rail and content rects at ${density}x",
                    ltrHighContrast.railTopLeft.x + ltrHighContrast.railSize.width < ltrHighContrast.dividerX - hcHalfStroke &&
                        ltrHighContrast.dividerX + hcHalfStroke < ltrHighContrast.contentTopLeft.x,
                )
                assertTrue(
                    "RTL High Contrast divider stroke must clear content and rail rects at ${density}x",
                    rtlHighContrast.contentTopLeft.x + rtlHighContrast.contentSize.width < rtlHighContrast.dividerX - hcHalfStroke &&
                        rtlHighContrast.dividerX + hcHalfStroke < rtlHighContrast.railTopLeft.x,
                )
                assertEquals(baseLtr.topBarTopLeft.x * density, ltr.topBarTopLeft.x, 0.01f)
                assertEquals(baseLtr.topBarTopLeft.y * density, ltr.topBarTopLeft.y, 0.01f)
                assertEquals(baseLtr.topBarSize.width * density, ltr.topBarSize.width, 0.01f)
                assertEquals(baseLtr.topBarSize.height * density, ltr.topBarSize.height, 0.01f)
                assertEquals(baseLtr.contentTopLeft.x * density, ltr.contentTopLeft.x, 0.01f)
                assertEquals(baseLtr.contentTopLeft.y * density, ltr.contentTopLeft.y, 0.01f)
                assertEquals(baseLtr.contentSize.width * density, ltr.contentSize.width, 0.01f)
                assertEquals(baseLtr.contentSize.height * density, ltr.contentSize.height, 0.01f)

                assertEquals(ltr.railSize.width, rtl.railSize.width, 0.01f)
                assertEquals(ltr.railSize.height, rtl.railSize.height, 0.01f)
                assertEquals(ltr.topBarSize.width, rtl.topBarSize.width, 0.01f)
                assertEquals(ltr.topBarSize.height, rtl.topBarSize.height, 0.01f)
                assertEquals(ltr.contentSize.width, rtl.contentSize.width, 0.01f)
                assertEquals(ltr.contentSize.height, rtl.contentSize.height, 0.01f)
                assertEquals(ltr.railTopLeft.y, rtl.railTopLeft.y, 0.01f)
                assertEquals(ltr.topBarTopLeft.y, rtl.topBarTopLeft.y, 0.01f)
                assertEquals(ltr.contentTopLeft.y, rtl.contentTopLeft.y, 0.01f)

                // RTL must horizontally mirror rail, divider, top bar, and content around canvas midpoint.
                assertEquals(widthPx - ltr.railTopLeft.x, rtl.railTopLeft.x + rtl.railSize.width, 0.01f)
                assertEquals(widthPx - ltr.dividerX, rtl.dividerX, 0.01f)
                assertEquals(widthPx - ltr.topBarTopLeft.x, rtl.topBarTopLeft.x + rtl.topBarSize.width, 0.01f)
                assertEquals(widthPx - ltr.contentTopLeft.x, rtl.contentTopLeft.x + rtl.contentSize.width, 0.01f)
                assertTrue(
                    "RTL content/topBar right edge must sit strictly left of divider, which sits left of right rail at ${density}x",
                    rtl.contentTopLeft.x + rtl.contentSize.width < rtl.dividerX &&
                        rtl.dividerX < rtl.railTopLeft.x,
                )
            }
        }

        // Outer corner radius scales by density for COMPACT_DOCK and clamps non-positive densities.
        assertEquals(CornerRadius(3f, 3f), wireframeOuterCornerRadius(NavChrome.COMPACT_DOCK))
        assertEquals(CornerRadius(9f, 9f), wireframeOuterCornerRadius(NavChrome.COMPACT_DOCK, density = 3f))
        assertEquals(CornerRadius(12f, 12f), wireframeOuterCornerRadius(NavChrome.COMPACT_DOCK, density = 4f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.COMPACT_DOCK, density = 0f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.COMPACT_DOCK, density = -2f))

        // Divider color must meet the standard and high-contrast chrome floors across light and dark palettes.
        val compactPack = LayoutPacks.byKey("compact")
        val lightAndDarkPalettes = listOf(
            Palettes.ALL.first { it.light },
            Palettes.ALL.first { !it.light },
        )
        for (palette in lightAndDarkPalettes) {
            val cs = buildLinkpointColorScheme(palette, compactPack)
            for (highContrast in listOf(false, true)) {
                val dividerColor = compactDockWireframeDividerColor(
                    colorScheme = cs,
                    frameBg = cs.background,
                    highContrast = highContrast,
                )
                val ratio = ColorContrast.contrastRatio(dividerColor, cs.background)
                val minFloor = ColorContrast.chromeFloor(highContrast)
                assertTrue(
                    "Compact Dock divider contrast ($ratio) must meet chromeFloor ($minFloor) for ${palette.key} (hc=$highContrast)",
                    ratio >= minFloor - 0.01,
                )
            }
        }

        // Degenerate zero, negative, or narrow canvases and non-positive densities must remain bounded and non-negative.
        val edgeCases = listOf(
            Triple(0f, 0f, 3f),
            Triple(-10f, -5f, 4f),
            Triple(4f, 4f, 3f),
            Triple(10f, 10f, 3f),
            Triple(48f, 32f, 0f),
            Triple(48f, 32f, -2f),
        )
        for ((w, h, d) in edgeCases) {
            val safeW = w.coerceAtLeast(0f)
            val safeH = h.coerceAtLeast(0f)
            for (isRtl in listOf(false, true)) {
                for (highContrast in listOf(false, true)) {
                    val edge = computeCompactDockWireframeRects(
                        widthPx = w,
                        heightPx = h,
                        density = d,
                        isRtl = isRtl,
                        highContrast = highContrast,
                    )
                    assertTrue("Rail width must be >= 0", edge.railSize.width >= 0f)
                    assertTrue("Rail height must be >= 0", edge.railSize.height >= 0f)
                    assertTrue("Divider stroke width must be >= 0", edge.dividerStrokeWidth >= 0f)
                    assertTrue("Top bar width must be >= 0", edge.topBarSize.width >= 0f)
                    assertTrue("Top bar height must be >= 0", edge.topBarSize.height >= 0f)
                    assertTrue("Content width must be >= 0", edge.contentSize.width >= 0f)
                    assertTrue("Content height must be >= 0", edge.contentSize.height >= 0f)
                    assertTrue(
                        "Divider x (${edge.dividerX}) must stay within [0, $safeW]",
                        edge.dividerX in 0f..safeW,
                    )
                    assertTrue(
                        "Divider vertical endpoints must stay within [0, $safeH]",
                        edge.railTopLeft.y >= 0f && edge.railTopLeft.y + edge.railSize.height <= safeH,
                    )
                }
            }
        }

        // Compose rendering under RTL, high display densities (3x and 4x), and High Contrast mode.
        var selected by mutableStateOf(true)
        var previewDensity by mutableFloatStateOf(3f)
        var highContrast by mutableStateOf(false)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalDensity provides Density(density = previewDensity, fontScale = 1f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.byKey("compact"),
                    highContrastOverride = highContrast,
                ) {
                    LayoutWireframePreview(
                        chrome = NavChrome.COMPACT_DOCK,
                        selected = selected,
                        modifier = Modifier
                            .size(width = 72.dp, height = 48.dp)
                            .testTag("compact_dock_wireframe_preview_rtl_hdpi"),
                    )
                }
            }
        }

        for (d in listOf(3f, 4f)) {
            for (hc in listOf(false, true)) {
                for (isSelected in listOf(true, false)) {
                    composeRule.runOnUiThread {
                        previewDensity = d
                        highContrast = hc
                        selected = isSelected
                    }
                    composeRule.waitForIdle()
                    val previewBounds = composeRule
                        .onNodeWithTag("compact_dock_wireframe_preview_rtl_hdpi")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertEquals(72f, previewBounds.width.value, 0.5f)
                    assertEquals(48f, previewBounds.height.value, 0.5f)
                }
            }
        }
    }

    @Test
    fun swissGridLayoutWireframePreview_scalesByDisplayDensityMirrorsForRtlAndThickensInHighContrast() {
        val tileSizesDp = listOf(48f to 32f, 64f to 48f, 72f to 48f)
        for ((widthDp, heightDp) in tileSizesDp) {
            val baseLtr = computeSwissGridWireframeGeometry(
                widthPx = widthDp,
                heightPx = heightDp,
                density = 1f,
                isRtl = false,
                highContrast = false,
            )
            for (density in listOf(1f, 3f, 4f)) {
                val widthPx = widthDp * density
                val heightPx = heightDp * density
                val ltr = computeSwissGridWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                    highContrast = false,
                )
                val ltrHighContrast = computeSwissGridWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                    highContrast = true,
                )
                val rtl = computeSwissGridWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = true,
                    highContrast = false,
                )

                assertEquals(baseLtr.railTopLeft.x * density, ltr.railTopLeft.x, 0.01f)
                assertEquals(baseLtr.railTopLeft.y * density, ltr.railTopLeft.y, 0.01f)
                assertEquals(baseLtr.railSize.width * density, ltr.railSize.width, 0.01f)
                assertEquals(baseLtr.railSize.height * density, ltr.railSize.height, 0.01f)
                assertEquals(baseLtr.dividerX * density, ltr.dividerX, 0.01f)
                assertEquals(density, ltr.dividerStrokeWidth, 0.01f)
                assertEquals(2f * density, ltrHighContrast.dividerStrokeWidth, 0.01f)
                assertTrue(
                    "High contrast divider stroke (${ltrHighContrast.dividerStrokeWidth}) must be thicker than standard (${ltr.dividerStrokeWidth})",
                    ltrHighContrast.dividerStrokeWidth > ltr.dividerStrokeWidth,
                )
                assertEquals(baseLtr.topStartCellTopLeft.x * density, ltr.topStartCellTopLeft.x, 0.01f)
                assertEquals(baseLtr.topStartCellTopLeft.y * density, ltr.topStartCellTopLeft.y, 0.01f)
                assertEquals(baseLtr.topStartCellSize.width * density, ltr.topStartCellSize.width, 0.01f)
                assertEquals(baseLtr.topStartCellSize.height * density, ltr.topStartCellSize.height, 0.01f)
                assertEquals(baseLtr.topEndCellTopLeft.x * density, ltr.topEndCellTopLeft.x, 0.01f)
                assertEquals(baseLtr.topEndCellTopLeft.y * density, ltr.topEndCellTopLeft.y, 0.01f)
                assertEquals(baseLtr.topEndCellSize.width * density, ltr.topEndCellSize.width, 0.01f)
                assertEquals(baseLtr.topEndCellSize.height * density, ltr.topEndCellSize.height, 0.01f)
                assertEquals(baseLtr.bottomCellTopLeft.x * density, ltr.bottomCellTopLeft.x, 0.01f)
                assertEquals(baseLtr.bottomCellTopLeft.y * density, ltr.bottomCellTopLeft.y, 0.01f)
                assertEquals(baseLtr.bottomCellSize.width * density, ltr.bottomCellSize.width, 0.01f)
                assertEquals(baseLtr.bottomCellSize.height * density, ltr.bottomCellSize.height, 0.01f)

                assertEquals(ltr.railSize.width, rtl.railSize.width, 0.01f)
                assertEquals(ltr.railSize.height, rtl.railSize.height, 0.01f)
                assertEquals(ltr.topStartCellSize.width, rtl.topStartCellSize.width, 0.01f)
                assertEquals(ltr.topStartCellSize.height, rtl.topStartCellSize.height, 0.01f)
                assertEquals(ltr.topEndCellSize.width, rtl.topEndCellSize.width, 0.01f)
                assertEquals(ltr.topEndCellSize.height, rtl.topEndCellSize.height, 0.01f)
                assertEquals(ltr.bottomCellSize.width, rtl.bottomCellSize.width, 0.01f)
                assertEquals(ltr.bottomCellSize.height, rtl.bottomCellSize.height, 0.01f)
                assertEquals(ltr.railTopLeft.y, rtl.railTopLeft.y, 0.01f)
                assertEquals(ltr.topStartCellTopLeft.y, rtl.topStartCellTopLeft.y, 0.01f)
                assertEquals(ltr.topEndCellTopLeft.y, rtl.topEndCellTopLeft.y, 0.01f)
                assertEquals(ltr.bottomCellTopLeft.y, rtl.bottomCellTopLeft.y, 0.01f)

                // RTL must horizontally mirror rail, divider, and grid cells around canvas midpoint.
                assertEquals(widthPx - ltr.railTopLeft.x, rtl.railTopLeft.x + rtl.railSize.width, 0.01f)
                assertEquals(widthPx - ltr.dividerX, rtl.dividerX, 0.01f)
                assertEquals(widthPx - ltr.topStartCellTopLeft.x, rtl.topStartCellTopLeft.x + rtl.topStartCellSize.width, 0.01f)
                assertEquals(widthPx - ltr.topEndCellTopLeft.x, rtl.topEndCellTopLeft.x + rtl.topEndCellSize.width, 0.01f)
                assertEquals(widthPx - ltr.bottomCellTopLeft.x, rtl.bottomCellTopLeft.x + rtl.bottomCellSize.width, 0.01f)
                assertTrue(
                    "RTL grid right edge must sit strictly left of divider, which sits left of right rail at ${density}x",
                    rtl.bottomCellTopLeft.x + rtl.bottomCellSize.width < rtl.dividerX &&
                        rtl.dividerX < rtl.railTopLeft.x,
                )
            }
        }

        // Sharp outer corner radius remains 0px across all densities for SWISS_GRID.
        for (density in listOf(1f, 3f, 4f, 0f, -2f)) {
            assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.SWISS_GRID, density = density))
        }

        // Divider color must meet the standard and high-contrast chrome floors across palettes.
        val swissPack = LayoutPacks.byKey("swiss")
        for (palette in listOf(Palettes.ALL.first(), Palettes.ALL.last())) {
            val cs = buildLinkpointColorScheme(palette, swissPack)
            for (highContrast in listOf(false, true)) {
                val dividerColor = swissGridWireframeDividerColor(
                    colorScheme = cs,
                    frameBg = cs.background,
                    highContrast = highContrast,
                )
                val ratio = ColorContrast.contrastRatio(dividerColor, cs.background)
                val minFloor = ColorContrast.chromeFloor(highContrast)
                assertTrue(
                    "Swiss Grid divider contrast ($ratio) must meet chromeFloor ($minFloor) for ${palette.key} (hc=$highContrast)",
                    ratio >= minFloor - 0.01,
                )
            }
        }

        // Degenerate zero, negative, or narrow canvases and non-positive densities must remain bounded and non-negative.
        val edgeCases = listOf(
            Triple(0f, 0f, 3f),
            Triple(-10f, -5f, 4f),
            Triple(4f, 4f, 3f),
            Triple(10f, 10f, 3f),
            Triple(48f, 32f, 0f),
            Triple(48f, 32f, -2f),
        )
        for ((w, h, d) in edgeCases) {
            val safeW = w.coerceAtLeast(0f)
            val safeH = h.coerceAtLeast(0f)
            for (isRtl in listOf(false, true)) {
                for (highContrast in listOf(false, true)) {
                    val edge = computeSwissGridWireframeGeometry(
                        widthPx = w,
                        heightPx = h,
                        density = d,
                        isRtl = isRtl,
                        highContrast = highContrast,
                    )
                    assertTrue("Rail width must be >= 0", edge.railSize.width >= 0f)
                    assertTrue("Rail height must be >= 0", edge.railSize.height >= 0f)
                    assertTrue("Divider stroke width must be >= 0", edge.dividerStrokeWidth >= 0f)
                    assertTrue("Top start cell width must be >= 0", edge.topStartCellSize.width >= 0f)
                    assertTrue("Top start cell height must be >= 0", edge.topStartCellSize.height >= 0f)
                    assertTrue("Top end cell width must be >= 0", edge.topEndCellSize.width >= 0f)
                    assertTrue("Top end cell height must be >= 0", edge.topEndCellSize.height >= 0f)
                    assertTrue("Bottom cell width must be >= 0", edge.bottomCellSize.width >= 0f)
                    assertTrue("Bottom cell height must be >= 0", edge.bottomCellSize.height >= 0f)
                    assertTrue(
                        "Divider x (${edge.dividerX}) must stay within [0, $safeW]",
                        edge.dividerX in 0f..safeW,
                    )
                    assertTrue(
                        "Divider vertical endpoints must stay within [0, $safeH]",
                        edge.railTopLeft.y >= 0f && edge.railTopLeft.y + edge.railSize.height <= safeH,
                    )
                }
            }
        }

        // Compose rendering under RTL, high display densities (3x and 4x), and High Contrast mode.
        var selected by mutableStateOf(true)
        var previewDensity by mutableFloatStateOf(3f)
        var highContrast by mutableStateOf(false)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalDensity provides Density(density = previewDensity, fontScale = 1f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.byKey("swiss"),
                    highContrastOverride = highContrast,
                ) {
                    LayoutWireframePreview(
                        chrome = NavChrome.SWISS_GRID,
                        selected = selected,
                        modifier = Modifier
                            .size(width = 72.dp, height = 48.dp)
                            .testTag("swiss_grid_wireframe_preview_rtl_hdpi"),
                    )
                }
            }
        }

        for (d in listOf(3f, 4f)) {
            for (hc in listOf(false, true)) {
                for (isSelected in listOf(true, false)) {
                    composeRule.runOnUiThread {
                        previewDensity = d
                        highContrast = hc
                        selected = isSelected
                    }
                    composeRule.waitForIdle()
                    val previewBounds = composeRule
                        .onNodeWithTag("swiss_grid_wireframe_preview_rtl_hdpi")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertEquals(72f, previewBounds.width.value, 0.5f)
                    assertEquals(48f, previewBounds.height.value, 0.5f)
                }
            }
        }
    }

    @Test
    fun pspXmbLayoutWireframePreview_scalesByDisplayDensityThickensInHighContrastAndMeetsContrastFloor() {
        val tileSizesDp = listOf(48f to 32f, 64f to 48f, 72f to 48f)
        for ((widthDp, heightDp) in tileSizesDp) {
            val base = computePspXmbWireframeGeometry(
                widthPx = widthDp,
                heightPx = heightDp,
                density = 1f,
                highContrast = false,
            )
            for (density in listOf(1f, 3f, 4f)) {
                val widthPx = widthDp * density
                val heightPx = heightDp * density
                val standard = computePspXmbWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    highContrast = false,
                )
                val highContrast = computePspXmbWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    highContrast = true,
                )

                assertEquals(base.waveStart.x * density, standard.waveStart.x, 0.01f)
                assertEquals(base.waveStart.y * density, standard.waveStart.y, 0.01f)
                assertEquals(base.waveControl1.x * density, standard.waveControl1.x, 0.01f)
                assertEquals(base.waveControl1.y * density, standard.waveControl1.y, 0.01f)
                assertEquals(base.waveControl2.x * density, standard.waveControl2.x, 0.01f)
                assertEquals(base.waveControl2.y * density, standard.waveControl2.y, 0.01f)
                assertEquals(base.waveEnd.x * density, standard.waveEnd.x, 0.01f)
                assertEquals(base.waveEnd.y * density, standard.waveEnd.y, 0.01f)
                assertEquals(2f * density, standard.waveStrokeWidth, 0.01f)
                assertEquals(3f * density, highContrast.waveStrokeWidth, 0.01f)
                assertTrue(
                    "High contrast wave stroke (${highContrast.waveStrokeWidth}) must be thicker than standard (${standard.waveStrokeWidth})",
                    highContrast.waveStrokeWidth > standard.waveStrokeWidth,
                )

                assertEquals(5, standard.pivotDots.size)
                for (i in 0..4) {
                    val baseDot = base.pivotDots[i]
                    val scaledDot = standard.pivotDots[i]
                    assertEquals(i == 2, scaledDot.isActive)
                    assertEquals(baseDot.center.x * density, scaledDot.center.x, 0.01f)
                    assertEquals(baseDot.center.y * density, scaledDot.center.y, 0.01f)
                    assertEquals(baseDot.radius * density, scaledDot.radius, 0.01f)
                }

                assertEquals(base.dockTopLeft.x * density, standard.dockTopLeft.x, 0.01f)
                assertEquals(base.dockTopLeft.y * density, standard.dockTopLeft.y, 0.01f)
                assertEquals(base.dockSize.width * density, standard.dockSize.width, 0.01f)
                assertEquals(base.dockSize.height * density, standard.dockSize.height, 0.01f)
                assertEquals(3f * density, standard.dockCornerRadius.x, 0.01f)
                assertEquals(3f * density, standard.dockCornerRadius.y, 0.01f)

                assertEquals(base.activePillTopLeft.x * density, standard.activePillTopLeft.x, 0.01f)
                assertEquals(base.activePillTopLeft.y * density, standard.activePillTopLeft.y, 0.01f)
                assertEquals(base.activePillSize.width * density, standard.activePillSize.width, 0.01f)
                assertEquals(base.activePillSize.height * density, standard.activePillSize.height, 0.01f)
                assertEquals(2f * density, standard.activePillCornerRadius.x, 0.01f)
                assertEquals(2f * density, standard.activePillCornerRadius.y, 0.01f)

                // Active pill must remain centered within dock bounds on all tile sizes including 48x32 dp.
                val dockCenterX = standard.dockTopLeft.x + standard.dockSize.width * 0.5f
                val pillCenterX = standard.activePillTopLeft.x + standard.activePillSize.width * 0.5f
                assertEquals(dockCenterX, pillCenterX, 0.01f)
                assertTrue(
                    "Active pill must stay inside dock horizontally",
                    standard.activePillTopLeft.x >= standard.dockTopLeft.x &&
                        standard.activePillTopLeft.x + standard.activePillSize.width <=
                        standard.dockTopLeft.x + standard.dockSize.width + 0.01f,
                )
                assertTrue(
                    "Active pill must stay inside dock vertically",
                    standard.activePillTopLeft.y >= standard.dockTopLeft.y &&
                        standard.activePillTopLeft.y + standard.activePillSize.height <=
                        standard.dockTopLeft.y + standard.dockSize.height + 0.01f,
                )
            }
        }

        // Outer corner radius scales cleanly with display density and clamps non-positive densities to 0px.
        assertEquals(CornerRadius(8f, 8f), wireframeOuterCornerRadius(NavChrome.PSP_XMB, density = 1f))
        assertEquals(CornerRadius(24f, 24f), wireframeOuterCornerRadius(NavChrome.PSP_XMB, density = 3f))
        assertEquals(CornerRadius(32f, 32f), wireframeOuterCornerRadius(NavChrome.PSP_XMB, density = 4f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.PSP_XMB, density = 0f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.PSP_XMB, density = -2f))

        // Contrast must meet chromeFloor across all 64 canonical palettes in standard and High Contrast modes.
        val pspPack = LayoutPacks.PSP_XMB
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pspPack)
            for (selected in listOf(true, false)) {
                for (highContrast in listOf(false, true)) {
                    val colors = pspXmbWireframeColors(
                        colorScheme = cs,
                        selected = selected,
                        frameBg = cs.background,
                        highContrast = highContrast,
                    )
                    val minFloor = ColorContrast.chromeFloor(highContrast)
                    val waveRatio = ColorContrast.contrastRatio(colors.wave, cs.background)
                    val activeDotRatio = ColorContrast.contrastRatio(colors.activeDot, cs.background)
                    val inactiveDotRatio = ColorContrast.contrastRatio(colors.inactiveDot, cs.background)
                    val dockRatio = ColorContrast.contrastRatio(colors.dock, cs.background)
                    val activePillRatio = ColorContrast.contrastRatio(colors.activePill, colors.dock)
                    assertTrue(
                        "PSP XMB wave contrast ($waveRatio) must meet $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        waveRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "PSP XMB activeDot contrast ($activeDotRatio) must meet $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        activeDotRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "PSP XMB inactiveDot contrast ($inactiveDotRatio) must meet $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        inactiveDotRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "PSP XMB dock contrast ($dockRatio) must meet $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        dockRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "PSP XMB activePill vs dock contrast ($activePillRatio) must meet $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        activePillRatio >= minFloor - 0.01,
                    )
                }
            }
        }

        // Degenerate zero, negative, or narrow canvases and non-positive densities must remain bounded and non-negative.
        val edgeCases = listOf(
            Triple(0f, 0f, 3f),
            Triple(-10f, -5f, 4f),
            Triple(4f, 4f, 3f),
            Triple(10f, 10f, 3f),
            Triple(48f, 32f, 0f),
            Triple(48f, 32f, -2f),
        )
        for ((w, h, d) in edgeCases) {
            val safeW = w.coerceAtLeast(0f)
            val safeH = h.coerceAtLeast(0f)
            for (highContrast in listOf(false, true)) {
                val edge = computePspXmbWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = d,
                    highContrast = highContrast,
                )
                assertTrue("Wave stroke width must be >= 0", edge.waveStrokeWidth >= 0f)
                assertTrue("Wave start must stay in bounds", edge.waveStart.x in 0f..safeW && edge.waveStart.y in 0f..safeH)
                assertTrue("Wave control1 must stay in bounds", edge.waveControl1.x in 0f..safeW && edge.waveControl1.y in 0f..safeH)
                assertTrue("Wave control2 must stay in bounds", edge.waveControl2.x in 0f..safeW && edge.waveControl2.y in 0f..safeH)
                assertTrue("Wave end must stay in bounds", edge.waveEnd.x in 0f..safeW && edge.waveEnd.y in 0f..safeH)
                assertEquals(5, edge.pivotDots.size)
                for (dot in edge.pivotDots) {
                    assertTrue("Dot radius must be >= 0 and finite", dot.radius >= 0f && !dot.radius.isNaN())
                    assertTrue("Dot center must stay in bounds", dot.center.x in 0f..safeW && dot.center.y in 0f..safeH)
                }
                assertTrue("Dock width must be >= 0", edge.dockSize.width >= 0f)
                assertTrue("Dock height must be >= 0", edge.dockSize.height >= 0f)
                assertTrue("Dock corner radius must be >= 0", edge.dockCornerRadius.x >= 0f && edge.dockCornerRadius.y >= 0f)
                assertTrue(
                    "Dock must stay in bounds",
                    edge.dockTopLeft.x in 0f..safeW &&
                        edge.dockTopLeft.y in 0f..safeH &&
                        edge.dockTopLeft.x + edge.dockSize.width <= safeW + 0.01f &&
                        edge.dockTopLeft.y + edge.dockSize.height <= safeH + 0.01f,
                )
                assertTrue("Active pill width must be >= 0", edge.activePillSize.width >= 0f)
                assertTrue("Active pill height must be >= 0", edge.activePillSize.height >= 0f)
                assertTrue("Active pill corner radius must be >= 0", edge.activePillCornerRadius.x >= 0f && edge.activePillCornerRadius.y >= 0f)
                assertTrue(
                    "Active pill must stay inside dock",
                    edge.activePillTopLeft.x >= edge.dockTopLeft.x - 0.01f &&
                        edge.activePillTopLeft.y >= edge.dockTopLeft.y - 0.01f &&
                        edge.activePillTopLeft.x + edge.activePillSize.width <= edge.dockTopLeft.x + edge.dockSize.width + 0.01f &&
                        edge.activePillTopLeft.y + edge.activePillSize.height <= edge.dockTopLeft.y + edge.dockSize.height + 0.01f,
                )
            }
        }

        // Compose rendering under high display densities (3x and 4x) and High Contrast mode.
        var selected by mutableStateOf(true)
        var previewDensity by mutableFloatStateOf(3f)
        var highContrast by mutableStateOf(false)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = previewDensity, fontScale = 1f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PSP_XMB,
                    highContrastOverride = highContrast,
                ) {
                    LayoutWireframePreview(
                        chrome = NavChrome.PSP_XMB,
                        selected = selected,
                        modifier = Modifier
                            .size(width = 72.dp, height = 48.dp)
                            .testTag("psp_xmb_wireframe_preview_hdpi"),
                    )
                }
            }
        }

        for (d in listOf(3f, 4f)) {
            for (hc in listOf(false, true)) {
                for (isSelected in listOf(true, false)) {
                    composeRule.runOnUiThread {
                        previewDensity = d
                        highContrast = hc
                        selected = isSelected
                    }
                    composeRule.waitForIdle()
                    val previewBounds = composeRule
                        .onNodeWithTag("psp_xmb_wireframe_preview_hdpi")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertEquals(72f, previewBounds.width.value, 0.5f)
                    assertEquals(48f, previewBounds.height.value, 0.5f)
                }
            }
        }
    }

    @Test
    fun terminalLayoutWireframePreview_scalesGeometryByDisplayDensity() {
        val tileSizesDp = listOf(48f to 32f, 64f to 48f, 72f to 48f)
        for ((widthDp, heightDp) in tileSizesDp) {
            val base = computeTerminalWireframeGeometry(
                widthPx = widthDp,
                heightPx = heightDp,
                density = 1f,
            )
            for (density in listOf(1f, 3f, 4f)) {
                val widthPx = widthDp * density
                val heightPx = heightDp * density
                val geom = computeTerminalWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                )
                val geomHighContrast = computeTerminalWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    highContrast = true,
                )

                assertEquals(density, geom.strokePx, 0.01f)
                assertEquals(2f * density, geomHighContrast.strokePx, 0.01f)
                assertTrue(
                    "High contrast stroke (${geomHighContrast.strokePx}) must be thicker than standard (${geom.strokePx}) at ${density}x",
                    geomHighContrast.strokePx > geom.strokePx,
                )
                assertEquals(base.headerTopLeft.x * density, geom.headerTopLeft.x, 0.01f)
                assertEquals(base.headerTopLeft.y * density, geom.headerTopLeft.y, 0.01f)
                assertEquals(base.headerSize.width * density, geom.headerSize.width, 0.01f)
                assertEquals(base.headerSize.height * density, geom.headerSize.height, 0.01f)
                assertEquals(base.bodyTopLeft.y * density, geom.bodyTopLeft.y, 0.01f)
                assertEquals(base.bodySize.height * density, geom.bodySize.height, 0.01f)
                assertEquals(base.footerTopLeft.y * density, geom.footerTopLeft.y, 0.01f)
                assertEquals(base.footerSize.height * density, geom.footerSize.height, 0.01f)

                assertTrue(
                    "Header interior (${geom.headerSize.height - geom.strokePx}) must stay open above strokePx (${geom.strokePx}) at ${density}x",
                    geom.headerSize.height - geom.strokePx > geom.strokePx,
                )
                assertTrue(
                    "Body interior (${geom.bodySize.height - geom.strokePx}) must stay open above strokePx (${geom.strokePx}) at ${density}x",
                    geom.bodySize.height - geom.strokePx > geom.strokePx,
                )
                assertTrue(
                    "Footer interior (${geom.footerSize.height - geom.strokePx}) must stay open above strokePx (${geom.strokePx}) at ${density}x",
                    geom.footerSize.height - geom.strokePx > geom.strokePx,
                )
                assertTrue(
                    "High contrast header interior (${geomHighContrast.headerSize.height - geomHighContrast.strokePx}) must stay open above strokePx (${geomHighContrast.strokePx}) at ${widthDp}x${heightDp}dp ${density}x",
                    geomHighContrast.headerSize.height - geomHighContrast.strokePx > geomHighContrast.strokePx,
                )
                assertTrue(
                    "High contrast body interior (${geomHighContrast.bodySize.height - geomHighContrast.strokePx}) must stay open above strokePx (${geomHighContrast.strokePx}) at ${widthDp}x${heightDp}dp ${density}x",
                    geomHighContrast.bodySize.height - geomHighContrast.strokePx > geomHighContrast.strokePx,
                )
                assertTrue(
                    "High contrast footer interior (${geomHighContrast.footerSize.height - geomHighContrast.strokePx}) must stay open above strokePx (${geomHighContrast.strokePx}) at ${widthDp}x${heightDp}dp ${density}x",
                    geomHighContrast.footerSize.height - geomHighContrast.strokePx > geomHighContrast.strokePx,
                )

                val headerBottom = geom.headerTopLeft.y + geom.headerSize.height
                val bodyBottom = geom.bodyTopLeft.y + geom.bodySize.height
                val footerBottom = geom.footerTopLeft.y + geom.footerSize.height
                assertTrue(
                    "Header ($headerBottom) must sit strictly above body (${geom.bodyTopLeft.y}) at ${density}x",
                    headerBottom < geom.bodyTopLeft.y,
                )
                assertTrue(
                    "Body ($bodyBottom) must sit strictly above footer (${geom.footerTopLeft.y}) at ${density}x",
                    bodyBottom < geom.footerTopLeft.y,
                )
                assertTrue(
                    "Footer ($footerBottom) must stay inside canvas height ($heightPx) at ${density}x",
                    footerBottom <= heightPx,
                )

                assertEquals(widthPx * 0.42f, geom.bodyVerticalDividerStart.x, 0.01f)
                assertEquals(geom.bodyTopLeft.y, geom.bodyVerticalDividerStart.y, 0.01f)
                assertEquals(bodyBottom, geom.bodyVerticalDividerEnd.y, 0.01f)
                assertEquals(geom.bodyTopLeft.y + geom.bodySize.height * 0.5f, geom.bodyHorizontalDividerStart.y, 0.01f)
                assertEquals(geom.bodyHorizontalDividerStart.y, geom.bodyHorizontalDividerEnd.y, 0.01f)

                assertTrue(
                    "Footer prompt (${geom.footerPromptStart.x}..${geom.footerPromptEnd.x}) must span positively inside footer at ${density}x",
                    geom.footerPromptStart.x >= geom.footerTopLeft.x &&
                        geom.footerPromptEnd.x > geom.footerPromptStart.x &&
                        geom.footerPromptEnd.x <= geom.footerTopLeft.x + geom.footerSize.width,
                )
                assertEquals(widthPx * 0.32f, geom.footerPromptEnd.x, 0.01f)
            }
        }

        // Frame stroke and interior grid colors must meet standard and High Contrast chrome floors across light and dark palettes.
        val terminalLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_TERMINAL }
        val lightAndDarkPalettes = listOf(
            Palettes.ALL.first { it.light },
            Palettes.ALL.first { !it.light },
        )
        for (palette in lightAndDarkPalettes) {
            val cs = buildLinkpointColorScheme(palette, terminalLayout)
            for (highContrast in listOf(false, true)) {
                val minFloor = ColorContrast.chromeFloor(highContrast)
                for (selected in listOf(true, false)) {
                    val colors = terminalWireframeColors(
                        colorScheme = cs,
                        selected = selected,
                        frameBg = cs.background,
                        highContrast = highContrast,
                    )
                    val frameRatio = ColorContrast.contrastRatio(colors.frameStrokeColor, cs.background)
                    val gridRatio = ColorContrast.contrastRatio(colors.gridLineColor, cs.background)
                    assertTrue(
                        "Terminal frame stroke contrast ($frameRatio) must meet chromeFloor ($minFloor) for ${palette.key} (selected=$selected, hc=$highContrast)",
                        frameRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "Terminal grid line contrast ($gridRatio) must meet chromeFloor ($minFloor) for ${palette.key} (selected=$selected, hc=$highContrast)",
                        gridRatio >= minFloor - 0.01,
                    )
                }
            }
        }

        // Degenerate zero-size and narrow/short containers must never invert or produce negative dimensions.
        for ((w, h, d) in listOf(Triple(0f, 0f, 3f), Triple(10f, 10f, 3f), Triple(30f, 24f, 3f), Triple(-5f, -5f, 4f))) {
            for (highContrast in listOf(false, true)) {
                val edge = computeTerminalWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = d,
                    highContrast = highContrast,
                )
                assertTrue("Header width must be >= 0 (hc=$highContrast)", edge.headerSize.width >= 0f)
                assertTrue("Header height must be >= 0 (hc=$highContrast)", edge.headerSize.height >= 0f)
                assertTrue("Body width must be >= 0 (hc=$highContrast)", edge.bodySize.width >= 0f)
                assertTrue("Body height must be >= 0 (hc=$highContrast)", edge.bodySize.height >= 0f)
                assertTrue("Footer width must be >= 0 (hc=$highContrast)", edge.footerSize.width >= 0f)
                assertTrue("Footer height must be >= 0 (hc=$highContrast)", edge.footerSize.height >= 0f)
                assertTrue(
                    "Header bottom must not exceed body top (hc=$highContrast)",
                    edge.headerTopLeft.y + edge.headerSize.height <= edge.bodyTopLeft.y,
                )
                assertTrue(
                    "Body bottom must not exceed footer top (hc=$highContrast)",
                    edge.bodyTopLeft.y + edge.bodySize.height <= edge.footerTopLeft.y,
                )
                assertTrue(
                    "Footer prompt end X must be >= start X on narrow containers (hc=$highContrast)",
                    edge.footerPromptEnd.x >= edge.footerPromptStart.x,
                )
            }
        }

        var selected by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = terminalLayout) {
                LayoutWireframePreview(
                    chrome = NavChrome.BOTTOM_TERMINAL,
                    selected = selected,
                    modifier = Modifier
                        .size(width = 48.dp, height = 32.dp)
                        .testTag("terminal_wireframe_preview"),
                )
            }
        }

        for (isSelected in listOf(true, false)) {
            composeRule.runOnUiThread { selected = isSelected }
            composeRule.waitForIdle()
            val previewBounds = composeRule
                .onNodeWithTag("terminal_wireframe_preview")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(48f, previewBounds.width.value, 0.5f)
            assertEquals(32f, previewBounds.height.value, 0.5f)
        }
    }

    @Test
    fun pipBoyLayoutWireframePreview_scalesByDisplayDensityMirrorsForRtlEnforcesContrastAndGatesCrtScanlines() {
        val tileSizesDp = listOf(48f to 32f, 64f to 48f, 72f to 48f)
        for ((widthDp, heightDp) in tileSizesDp) {
            val baseLtr = computePipBoyWireframeGeometry(
                widthPx = widthDp,
                heightPx = heightDp,
                density = 1f,
                isRtl = false,
                highContrast = false,
            )
            assertEquals(3, baseLtr.telemetrySegments.size)
            assertEquals(1, baseLtr.telemetrySegments.count { it.isActive })
            assertEquals(0, baseLtr.telemetrySegments.first { it.isActive }.logicalIndex)

            for (density in listOf(1f, 3f, 4f)) {
                val widthPx = widthDp * density
                val heightPx = heightDp * density
                val ltr = computePipBoyWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                    highContrast = false,
                )
                val ltrHighContrast = computePipBoyWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                    highContrast = true,
                )
                val rtl = computePipBoyWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = true,
                    highContrast = false,
                )

                // Density scaling for strokes, top telemetry blocks, middle CRT viewport, and bottom notched tab bar.
                assertEquals(density, ltr.strokeWidth, 0.01f)
                assertEquals(2f * density, ltrHighContrast.strokeWidth, 0.01f)
                assertTrue(
                    "High contrast stroke (${ltrHighContrast.strokeWidth}) must be thicker than standard (${ltr.strokeWidth})",
                    ltrHighContrast.strokeWidth > ltr.strokeWidth,
                )
                assertEquals(density, ltr.scanlineStrokeWidth, 0.01f)
                assertEquals(baseLtr.screenTopLeft.x * density, ltr.screenTopLeft.x, 0.01f)
                assertEquals(baseLtr.screenTopLeft.y * density, ltr.screenTopLeft.y, 0.01f)
                assertEquals(baseLtr.screenSize.width * density, ltr.screenSize.width, 0.01f)
                assertEquals(baseLtr.screenSize.height * density, ltr.screenSize.height, 0.01f)
                assertEquals(baseLtr.tabBarRuleY * density, ltr.tabBarRuleY, 0.01f)
                assertEquals(baseLtr.activeTabTopLeft.x * density, ltr.activeTabTopLeft.x, 0.01f)
                assertEquals(baseLtr.activeTabTopLeft.y * density, ltr.activeTabTopLeft.y, 0.01f)
                assertEquals(baseLtr.activeTabSize.width * density, ltr.activeTabSize.width, 0.01f)
                assertEquals(baseLtr.activeTabSize.height * density, ltr.activeTabSize.height, 0.01f)

                for (i in 0..2) {
                    val baseSeg = baseLtr.telemetrySegments[i]
                    val ltrSeg = ltr.telemetrySegments[i]
                    val rtlSeg = rtl.telemetrySegments[i]
                    assertEquals(baseSeg.topLeft.x * density, ltrSeg.topLeft.x, 0.01f)
                    assertEquals(baseSeg.topLeft.y * density, ltrSeg.topLeft.y, 0.01f)
                    assertEquals(baseSeg.size.width * density, ltrSeg.size.width, 0.01f)
                    assertEquals(baseSeg.size.height * density, ltrSeg.size.height, 0.01f)
                    assertEquals(ltrSeg.topLeft.y, rtlSeg.topLeft.y, 0.01f)
                    assertEquals(ltrSeg.size.width, rtlSeg.size.width, 0.01f)
                    assertEquals(ltrSeg.size.height, rtlSeg.size.height, 0.01f)
                    assertEquals(widthPx - ltrSeg.topLeft.x, rtlSeg.topLeft.x + rtlSeg.size.width, 0.01f)
                }

                // Vertical anatomy: top telemetry above middle CRT screen above bottom notched tab bar.
                val telemetryBottom = ltr.telemetrySegments.maxOf { it.topLeft.y + it.size.height }
                val screenBottom = ltr.screenTopLeft.y + ltr.screenSize.height
                val activeTabBottom = ltr.activeTabTopLeft.y + ltr.activeTabSize.height
                assertTrue(
                    "Top telemetry ($telemetryBottom) must sit strictly above CRT screen (${ltr.screenTopLeft.y}) at ${density}x",
                    telemetryBottom < ltr.screenTopLeft.y,
                )
                assertTrue(
                    "CRT screen ($screenBottom) must sit strictly above bottom notched tab bar (${ltr.tabBarRuleY}) at ${density}x",
                    screenBottom < ltr.tabBarRuleY,
                )
                assertEquals(ltr.tabBarRuleY, ltr.activeTabTopLeft.y, 0.01f)
                assertTrue(
                    "Bottom notched tab ($activeTabBottom) must stay inside canvas height ($heightPx) at ${density}x",
                    activeTabBottom <= heightPx,
                )
                assertTrue(
                    "Scanlines must lie strictly inside CRT screen vertical bounds at ${density}x",
                    ltr.scanlineYs.size == 2 &&
                        ltr.scanlineYs.all { it > ltr.screenTopLeft.y && it < screenBottom } &&
                        ltr.scanlineEndX > ltr.scanlineStartX,
                )

                // RTL mirroring: active telemetry segment and active bottom notched tab mirror horizontally around canvas midpoint.
                val ltrActiveTelemetry = ltr.telemetrySegments.first { it.isActive }
                val rtlActiveTelemetry = rtl.telemetrySegments.first { it.isActive }
                assertTrue(
                    "LTR active telemetry segment must sit on left half while RTL sits on right half at ${density}x",
                    ltrActiveTelemetry.topLeft.x + ltrActiveTelemetry.size.width < widthPx * 0.5f &&
                        rtlActiveTelemetry.topLeft.x > widthPx * 0.5f,
                )
                assertEquals(
                    widthPx - ltr.activeTabTopLeft.x,
                    rtl.activeTabTopLeft.x + rtl.activeTabSize.width,
                    0.01f,
                )
                assertEquals(ltr.activeTabTopLeft.y, rtl.activeTabTopLeft.y, 0.01f)
                assertEquals(ltr.activeTabSize.width, rtl.activeTabSize.width, 0.01f)
                assertEquals(ltr.activeTabSize.height, rtl.activeTabSize.height, 0.01f)
            }
        }

        // Square outer corner radius contract remains 0px across all densities for PIP_BOY.
        for (density in listOf(1f, 3f, 4f, 0f, -2f)) {
            assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.PIP_BOY, density = density))
        }

        // CRT scanline gating: enabled only when CRT effects are on AND High Contrast is off.
        assertTrue(shouldDrawPipBoyWireframeScanlines(crtEnabled = true, highContrast = false))
        assertFalse(shouldDrawPipBoyWireframeScanlines(crtEnabled = false, highContrast = false))
        assertFalse(shouldDrawPipBoyWireframeScanlines(crtEnabled = true, highContrast = true))
        assertFalse(shouldDrawPipBoyWireframeScanlines(crtEnabled = false, highContrast = true))

        // Accent and muted strokes must meet standard and high-contrast chrome floors across light and dark palettes.
        val pipBoyPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.PIP_BOY }
        val lightAndDarkPalettes = listOf(
            Palettes.ALL.first { it.light },
            Palettes.ALL.first { !it.light },
        )
        for (palette in lightAndDarkPalettes) {
            val cs = buildLinkpointColorScheme(palette, pipBoyPack)
            for (highContrast in listOf(false, true)) {
                val minFloor = ColorContrast.chromeFloor(highContrast)
                for (selected in listOf(true, false)) {
                    val colors = pipBoyWireframeColors(
                        colorScheme = cs,
                        selected = selected,
                        frameBg = cs.background,
                        highContrast = highContrast,
                    )
                    val accentRatio = ColorContrast.contrastRatio(colors.accent, cs.background)
                    val mutedRatio = ColorContrast.contrastRatio(colors.muted, cs.background)
                    assertTrue(
                        "Pip-Boy accent contrast ($accentRatio) must meet chromeFloor ($minFloor) for ${palette.key} (selected=$selected, hc=$highContrast)",
                        accentRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "Pip-Boy muted contrast ($mutedRatio) must meet chromeFloor ($minFloor) for ${palette.key} (selected=$selected, hc=$highContrast)",
                        mutedRatio >= minFloor - 0.01,
                    )
                }
            }
        }

        // Degenerate zero, negative, or narrow/short canvases and non-positive densities must remain bounded and non-negative.
        val edgeCases = listOf(
            Triple(0f, 0f, 3f),
            Triple(-10f, -5f, 4f),
            Triple(4f, 4f, 3f),
            Triple(10f, 10f, 3f),
            Triple(30f, 20f, 3f),
            Triple(48f, 32f, 0f),
            Triple(48f, 32f, -2f),
        )
        for ((w, h, d) in edgeCases) {
            val safeW = w.coerceAtLeast(0f)
            val safeH = h.coerceAtLeast(0f)
            for (isRtl in listOf(false, true)) {
                for (highContrast in listOf(false, true)) {
                    val edge = computePipBoyWireframeGeometry(
                        widthPx = w,
                        heightPx = h,
                        density = d,
                        isRtl = isRtl,
                        highContrast = highContrast,
                    )
                    assertTrue("Stroke width must be >= 0", edge.strokeWidth >= 0f)
                    assertTrue("Scanline stroke width must be >= 0", edge.scanlineStrokeWidth >= 0f)
                    assertTrue("Screen width must be >= 0", edge.screenSize.width >= 0f)
                    assertTrue("Screen height must be >= 0", edge.screenSize.height >= 0f)
                    assertTrue("Active tab width must be >= 0", edge.activeTabSize.width >= 0f)
                    assertTrue("Active tab height must be >= 0", edge.activeTabSize.height >= 0f)
                    assertTrue("Scanline end X must be >= start X", edge.scanlineEndX >= edge.scanlineStartX)
                    assertTrue("Tab bar right must be >= left", edge.tabBarRight >= edge.tabBarLeft)
                    assertTrue(
                        "Screen must stay inside [0..$safeW, 0..$safeH]",
                        edge.screenTopLeft.x >= 0f &&
                            edge.screenTopLeft.x + edge.screenSize.width <= safeW + 0.01f &&
                            edge.screenTopLeft.y >= 0f &&
                            edge.screenTopLeft.y + edge.screenSize.height <= safeH + 0.01f,
                    )
                    assertTrue(
                        "Active tab must stay inside [0..$safeW, 0..$safeH]",
                        edge.activeTabTopLeft.x >= 0f &&
                            edge.activeTabTopLeft.x + edge.activeTabSize.width <= safeW + 0.01f &&
                            edge.activeTabTopLeft.y >= 0f &&
                            edge.activeTabTopLeft.y + edge.activeTabSize.height <= safeH + 0.01f,
                    )
                    for (seg in edge.telemetrySegments) {
                        assertTrue("Telemetry segment width must be >= 0", seg.size.width >= 0f)
                        assertTrue("Telemetry segment height must be >= 0", seg.size.height >= 0f)
                        assertTrue(
                            "Telemetry segment bottom must not exceed screen top",
                            seg.topLeft.y + seg.size.height <= edge.screenTopLeft.y + 0.01f,
                        )
                    }
                    assertTrue(
                        "Screen bottom must not exceed bottom tab bar rule",
                        edge.screenTopLeft.y + edge.screenSize.height <= edge.tabBarRuleY + 0.01f,
                    )
                }
            }
        }

        // Compose rendering across 1x/3x/4x densities, LTR/RTL, High Contrast, CRT enabled/disabled, and selection states.
        var selected by mutableStateOf(true)
        var previewDensity by mutableFloatStateOf(1f)
        var highContrast by mutableStateOf(false)
        var crtEnabled by mutableStateOf(true)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides direction,
                LocalDensity provides Density(density = previewDensity, fontScale = 1f),
                LocalCrtEffectsEnabled provides crtEnabled,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = pipBoyPack,
                    highContrastOverride = highContrast,
                ) {
                    LayoutWireframePreview(
                        chrome = NavChrome.PIP_BOY,
                        selected = selected,
                        modifier = Modifier
                            .size(width = 72.dp, height = 48.dp)
                            .testTag("pip_boy_wireframe_preview_contract"),
                    )
                }
            }
        }

        for (d in listOf(1f, 3f, 4f)) {
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                for (hc in listOf(false, true)) {
                    for (crt in listOf(true, false)) {
                        for (isSelected in listOf(true, false)) {
                            composeRule.runOnUiThread {
                                previewDensity = d
                                direction = dir
                                highContrast = hc
                                crtEnabled = crt
                                selected = isSelected
                            }
                            composeRule.waitForIdle()
                            val previewBounds = composeRule
                                .onNodeWithTag("pip_boy_wireframe_preview_contract")
                                .assertIsDisplayed()
                                .getUnclippedBoundsInRoot()
                            assertEquals(72f, previewBounds.width.value, 0.5f)
                            assertEquals(48f, previewBounds.height.value, 0.5f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun brutalistLoginHeaderAndShellNavTabs_useDisplayMonospaceFontWithZeroTracking() {
        val host = testHost()
        host.setLayout(LayoutPacks.BRUTALIST.key)
        host.setPalette(Palettes.ALL.first().key)

        var showLogin by mutableStateOf(true)
        var isWide by mutableStateOf(false)
        var largeType by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val viewportWidth = if (isWide) 840.dp else 360.dp
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
                largeTypeEnabled = largeType,
            ) {
                Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                    if (showLogin) {
                        LoginScreen(host = host)
                    } else {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BRUTALIST,
                            state = makeState(
                                isWide = isWide,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Text("Brutalist body")
                        }
                    }
                }
            }
        }

        fun resolveTextLayout(matcher: SemanticsMatcher, label: String): TextLayoutResult {
            val node = composeRule.onNode(matcher, useUnmergedTree = true)
            val _ = node.assertExists()
            val action = node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            val results = mutableListOf<TextLayoutResult>()
            assertTrue("Expected GetTextLayoutResult action on $label", action?.invoke(results) == true)
            assertTrue("Expected non-empty TextLayoutResult for $label", results.isNotEmpty())
            return results.first()
        }

        // 1. Login header banner uses PackFontRegistry.MONOSPACE and 0.sp tracking in normal and large-type modes.
        for (large in listOf(false, true)) {
            composeRule.runOnUiThread {
                showLogin = true
                isWide = false
                largeType = large
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("login_header_brutalist").assertExists()
            val headerLayout = resolveTextLayout(
                matcher = hasAnyAncestor(hasTestTag("login_header_brutalist")) and hasText("GRID ACCESS // LINKPOINT"),
                label = "login_header_brutalist (largeType=$large)",
            )
            assertEquals(
                "login_header_brutalist fontFamily (largeType=$large)",
                PackFontRegistry.MONOSPACE,
                headerLayout.layoutInput.style.fontFamily,
            )
            assertEquals(
                "login_header_brutalist letterSpacing (largeType=$large)",
                0.sp,
                headerLayout.layoutInput.style.letterSpacing,
            )
            assertTrue(
                "login_header_brutalist must not clip vertically (largeType=$large)",
                !headerLayout.didOverflowHeight,
            )
        }

        // 2. Compact bottom bar (360dp) and wide rail (840dp) tab labels use PackFontRegistry.MONOSPACE and 0.sp tracking.
        for (large in listOf(false, true)) {
            composeRule.runOnUiThread {
                showLogin = false
                isWide = false
                largeType = large
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_brutalist_bar").assertExists()
            composeRule.onNodeWithTag("shell_brutalist_rail").assertDoesNotExist()
            for (dest in NavDestination.COMPACT_ITEMS) {
                val tabTag = "nav_tab_${dest.testTagKey}"
                val tabBounds = composeRule.onNodeWithTag(tabTag).getUnclippedBoundsInRoot()
                assertTrue(
                    "Brutalist compact tab ${dest.testTagKey} height ${tabBounds.height} >= 48.dp (largeType=$large)",
                    tabBounds.height >= 47.5.dp,
                )
                val tabTextLayout = resolveTextLayout(
                    matcher = hasAnyAncestor(hasTestTag("shell_brutalist_bar")) and
                        hasAnyAncestor(hasTestTag(tabTag)) and
                        SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                    label = "shell_brutalist_bar/$tabTag (largeType=$large)",
                )
                assertEquals(
                    "shell_brutalist_bar $tabTag fontFamily (largeType=$large)",
                    PackFontRegistry.MONOSPACE,
                    tabTextLayout.layoutInput.style.fontFamily,
                )
                assertEquals(
                    "shell_brutalist_bar $tabTag letterSpacing (largeType=$large)",
                    0.sp,
                    tabTextLayout.layoutInput.style.letterSpacing,
                )
                assertTrue(
                    "shell_brutalist_bar $tabTag must not clip vertically (largeType=$large)",
                    !tabTextLayout.didOverflowHeight,
                )
            }

            composeRule.runOnUiThread {
                isWide = true
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_brutalist_rail").assertExists()
            composeRule.onNodeWithTag("shell_brutalist_bar").assertDoesNotExist()
            for (dest in NavDestination.ALL_ITEMS) {
                val tabTag = "nav_tab_${dest.testTagKey}"
                val tabBounds = composeRule.onNodeWithTag(tabTag).getUnclippedBoundsInRoot()
                assertTrue(
                    "Brutalist rail tab ${dest.testTagKey} height ${tabBounds.height} >= 48.dp (largeType=$large)",
                    tabBounds.height >= 47.5.dp,
                )
                val tabTextLayout = resolveTextLayout(
                    matcher = hasAnyAncestor(hasTestTag("shell_brutalist_rail")) and
                        hasAnyAncestor(hasTestTag(tabTag)) and
                        SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                    label = "shell_brutalist_rail/$tabTag (largeType=$large)",
                )
                assertEquals(
                    "shell_brutalist_rail $tabTag fontFamily (largeType=$large)",
                    PackFontRegistry.MONOSPACE,
                    tabTextLayout.layoutInput.style.fontFamily,
                )
                assertEquals(
                    "shell_brutalist_rail $tabTag letterSpacing (largeType=$large)",
                    0.sp,
                    tabTextLayout.layoutInput.style.letterSpacing,
                )
                assertTrue(
                    "shell_brutalist_rail $tabTag must not clip vertically (largeType=$large)",
                    !tabTextLayout.didOverflowHeight,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allTabletRails_fitAll12DestinationsInsideViewportAt1024x768dp() {
        assertAllTabletRailsFitWithoutVerticalClipping(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun allTabletRails_fitAll12DestinationsInsideViewportAt1280x800dp() {
        assertAllTabletRailsFitWithoutVerticalClipping(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
        )
    }

    private fun assertAllTabletRailsFitWithoutVerticalClipping(
        viewportWidthDp: androidx.compose.ui.unit.Dp,
        viewportHeightDp: androidx.compose.ui.unit.Dp,
    ) {
        // Win95 Classic uses a horizontal wide taskbar (`shell_win95_taskbar`) rather than a vertical rail.
        val railTags = mapOf(
            NavChrome.BOTTOM_DOCK to "shell_polished_rail",
            NavChrome.BOTTOM_TERMINAL to "shell_terminal_rail",
            NavChrome.LCARS_SPLIT_FRAME to "shell_lcars_rail",
            NavChrome.TOP_PIVOT to "shell_metro_rail",
            NavChrome.LEFT_RAIL to "shell_rule_rail_rail",
            NavChrome.BOTTOM_EDITORIAL to "shell_press_rail",
            NavChrome.ORBITAL_HUD to "shell_orbital_rail",
            NavChrome.COMPACT_DOCK to "shell_compact_rail",
            NavChrome.SWISS_GRID to "shell_swiss_rail",
            NavChrome.BRUTALIST to "shell_brutalist_rail",
            NavChrome.SKEUOMORPH to "shell_skeuomorph_rail",
            NavChrome.CYBERPUNK to "shell_cyberpunk_rail",
            NavChrome.PIP_BOY to "shell_pipboy_rail",
            NavChrome.STARGATE_COMMAND to "shell_stargate_rail",
            NavChrome.LIQUID_GLASS to "shell_liquid_glass_rail",
            NavChrome.M3_EXPRESSIVE to "shell_m3_expressive_rail",
            NavChrome.WINAMP_CLASSIC to "shell_winamp_rail",
            NavChrome.FRUTIGER_AERO to "shell_frutiger_aero_rail",
            NavChrome.PSP_XMB to "shell_psp_xmb_rail",
            NavChrome.MAC_AQUA to "shell_mac_aqua_rail",
        )
        assertEquals(NavChrome.entries.size - 1, railTags.size)

        var activeChrome by mutableStateOf(NavChrome.LCARS_SPLIT_FRAME)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            isWide = true,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                        ),
                    ) {
                        Text("Tablet fit body")
                    }
                }
            }
        }

        val failures = mutableListOf<String>()
        for (chrome in NavChrome.entries.filterNot { it == NavChrome.WIN95_CLASSIC }) {
            composeRule.runOnUiThread { activeChrome = chrome }
            composeRule.waitForIdle()

            val railTag = requireNotNull(railTags[chrome]) { "Missing rail tag for $chrome" }
            val railBounds = composeRule.onNodeWithTag(railTag).getUnclippedBoundsInRoot()

            for (dest in NavDestination.ALL_ITEMS) {
                val tabTag = if (chrome == NavChrome.FRUTIGER_AERO && dest == NavDestination.MORE) {
                    "aero_start_orb_button"
                } else {
                    "nav_tab_${dest.testTagKey}"
                }
                val tabBounds = composeRule.onNodeWithTag(tabTag).getUnclippedBoundsInRoot()
                if (tabBounds.top < railBounds.top - 1.dp) {
                    failures += "$chrome (${viewportWidthDp}x$viewportHeightDp) ${dest.testTagKey} top ${tabBounds.top} < rail top ${railBounds.top}"
                    break
                }
                if (tabBounds.bottom > railBounds.bottom + 1.dp) {
                    failures += "$chrome (${viewportWidthDp}x$viewportHeightDp) ${dest.testTagKey} bottom ${tabBounds.bottom} (h=${tabBounds.height}, top=${tabBounds.top}) > rail bottom ${railBounds.bottom}"
                    break
                }
            }
        }
        assertTrue(
            "Tablet rails clipped at ${viewportWidthDp}x$viewportHeightDp:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tabletRails_showOverflowIndicatorsAtLargeFontScalesAndHideAfterScrollingToBottom() {
        val representativeShells = listOf(
            NavChrome.LCARS_SPLIT_FRAME to "shell_lcars_rail",
            NavChrome.BOTTOM_DOCK to "shell_polished_rail",
            NavChrome.M3_EXPRESSIVE to "shell_m3_expressive_rail",
            NavChrome.SWISS_GRID to "shell_swiss_rail",
        )

        var activeChrome by mutableStateOf(representativeShells.first().first)
        var currentFontScale by mutableFloatStateOf(1.5f)
        var currentHeight by mutableStateOf(540.dp)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = currentFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    Box(Modifier.size(width = 1024.dp, height = currentHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                isWide = true,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Text("Large font scale body")
                        }
                    }
                }
            }
        }

        for ((heightDp, scale) in listOf(540.dp to 1.5f, 540.dp to 2.0f)) {
            for ((chrome, railTag) in representativeShells) {
                composeRule.runOnUiThread {
                    activeChrome = chrome
                    currentHeight = heightDp
                    currentFontScale = scale
                    selected = NavDestination.CHAT
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag(railTag).assertExists()
                assertTrue(
                    "Expected adaptive_rail_overflow_bottom for $chrome at height=$heightDp fontScale=$scale",
                    composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty(),
                )

                // Scroll to the last destination, then advance past any trailing decorative footer
                // via the tappable bottom overflow chevron until the bottom indicator disappears.
                val lastDest = NavDestination.ALL_ITEMS.last()
                val _ = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").performScrollTo()
                composeRule.waitForIdle()
                repeat(3) {
                    if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
                        composeRule.waitForIdle()
                    }
                }

                composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()
                val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_top").assertExists()
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tabletRails_selectingLastDestinationBringsItIntoViewWithinRailBounds() {
        val representativeShells = listOf(
            NavChrome.LCARS_SPLIT_FRAME to "shell_lcars_rail",
            NavChrome.BOTTOM_DOCK to "shell_polished_rail",
            NavChrome.M3_EXPRESSIVE to "shell_m3_expressive_rail",
            NavChrome.WINAMP_CLASSIC to "shell_winamp_rail",
            NavChrome.SWISS_GRID to "shell_swiss_rail",
        )

        var activeChrome by mutableStateOf(representativeShells.first().first)
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                isWide = true,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Text("BringIntoView body")
                        }
                    }
                }
            }
        }

        val lastDest = NavDestination.ALL_ITEMS.last()
        for ((chrome, railTag) in representativeShells) {
            composeRule.runOnUiThread {
                activeChrome = chrome
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            composeRule.runOnUiThread {
                selected = lastDest
            }
            composeRule.waitForIdle()

            val railBounds = composeRule.onNodeWithTag(railTag).getUnclippedBoundsInRoot()
            val lastTabBounds = composeRule.onNodeWithTag("nav_tab_${lastDest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "$chrome last tab top ${lastTabBounds.top} must be >= rail top ${railBounds.top} after bringIntoView",
                lastTabBounds.top >= railBounds.top - 1.dp,
            )
            assertTrue(
                "$chrome last tab bottom ${lastTabBounds.bottom} must be <= rail bottom ${railBounds.bottom} after bringIntoView",
                lastTabBounds.bottom <= railBounds.bottom + 1.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun polishedGlassRail_keepsStackedColumnTabsAcrossTabletsFoldablesAndCompactHeight() {
        var viewportWidth by mutableStateOf(1280.dp)
        var viewportHeight by mutableStateOf(800.dp)
        var isWide by mutableStateOf(true)
        var isCompactHeight by mutableStateOf(false)
        var capturedDensity by mutableStateOf(Density(1f))

        composeRule.setContent {
            capturedDensity = LocalDensity.current
            val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.WORLD,
                            onSelect = {},
                        ),
                    ) {
                        Text("Polished glass rail body")
                    }
                }
            }
        }

        fun resolveTextLayout(matcher: SemanticsMatcher, label: String): TextLayoutResult {
            val node = composeRule.onNode(matcher, useUnmergedTree = true)
            val _ = node.assertExists()
            val action = node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            val results = mutableListOf<TextLayoutResult>()
            assertTrue("Expected GetTextLayoutResult action on $label", action?.invoke(results) == true)
            assertTrue("Expected non-empty TextLayoutResult for $label", results.isNotEmpty())
            return results.first()
        }

        val tabletViewports = listOf(
            Triple(840.dp, 720.dp, true),
            Triple(1024.dp, 600.dp, false),
            Triple(1024.dp, 768.dp, true),
            Triple(1280.dp, 800.dp, true),
        )
        for ((widthDp, heightDp, mustFitWithoutScroll) in tabletViewports) {
            composeRule.runOnUiThread {
                viewportWidth = widthDp
                viewportHeight = heightDp
                isWide = true
                isCompactHeight = false
            }
            composeRule.waitForIdle()

            // PolishedGlassShell keeps stacked vertical Column items across all rail states so
            // labels stay horizontally centered and receive the full inner rail width without
            // ellipsizing while all 12 destinations fit cleanly on 1024x768 and 1280x800 tablets.
            val railBounds = composeRule.onNodeWithTag("shell_polished_rail").getUnclippedBoundsInRoot()
            for (dest in NavDestination.ALL_ITEMS) {
                val tabTag = "nav_tab_${dest.testTagKey}"
                val tabBounds = composeRule.onNodeWithTag(tabTag).getUnclippedBoundsInRoot()
                val iconBounds = composeRule
                    .onNodeWithTag("nav_tab_icon_${dest.testTagKey}", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                if (mustFitWithoutScroll) {
                    assertTrue(
                        "Polished rail (${widthDp}x$heightDp) $tabTag top ${tabBounds.top} must be >= rail top ${railBounds.top}",
                        tabBounds.top >= railBounds.top - 1.dp,
                    )
                    assertTrue(
                        "Polished rail (${widthDp}x$heightDp) $tabTag bottom ${tabBounds.bottom} must be <= rail bottom ${railBounds.bottom}",
                        tabBounds.bottom <= railBounds.bottom + 1.dp,
                    )
                } else {
                    assertTrue(
                        "Polished rail (${widthDp}x$heightDp) $tabTag height ${tabBounds.height} should stay at compact 48.dp target",
                        tabBounds.height in 47.5.dp..49.5.dp,
                    )
                }

                val textMatcher = hasAnyAncestor(hasTestTag("shell_polished_rail")) and
                    hasAnyAncestor(hasTestTag(tabTag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
                val tabTextLayout = resolveTextLayout(
                    matcher = textMatcher,
                    label = "shell_polished_rail/$tabTag (${widthDp}x$heightDp)",
                )
                assertFalse(
                    "Polished rail (${widthDp}x$heightDp) $tabTag label must not clip vertically " +
                        "(lines=${tabTextLayout.lineCount}, size=${tabTextLayout.size}, maxWidth=${tabTextLayout.layoutInput.constraints.maxWidth})",
                    tabTextLayout.didOverflowHeight,
                )
                assertFalse(
                    "Polished rail (${widthDp}x$heightDp) $tabTag label must not ellipsize " +
                        "(lines=${tabTextLayout.lineCount}, size=${tabTextLayout.size}, maxWidth=${tabTextLayout.layoutInput.constraints.maxWidth})",
                    tabTextLayout.isLineEllipsized(tabTextLayout.lineCount - 1),
                )
                val maxLabelWidthDp = with(capturedDensity) { tabTextLayout.layoutInput.constraints.maxWidth.toDp() }
                val textBounds = composeRule.onNode(textMatcher, useUnmergedTree = true).getUnclippedBoundsInRoot()
                val tabCenterX = (tabBounds.left + tabBounds.right) / 2f
                val textCenterX = (textBounds.left + textBounds.right) / 2f
                assertTrue(
                    "Polished rail (${widthDp}x$heightDp) $tabTag should use full stacked label width (~80.dp), got $maxLabelWidthDp",
                    maxLabelWidthDp >= 75.dp,
                )
                assertTrue(
                    "Polished rail (${widthDp}x$heightDp) $tabTag label should be horizontally centered in stacked Column (tabCenterX=$tabCenterX, textCenterX=$textCenterX)",
                    abs((textCenterX - tabCenterX).value) <= 2f,
                )
                assertTrue(
                    "Polished rail (${widthDp}x$heightDp) $tabTag label should sit below icon in stacked Column (iconBottom=${iconBounds.bottom}, textTop=${textBounds.top})",
                    iconBounds.bottom <= textBounds.top + 1.dp,
                )
            }
            if (!mustFitWithoutScroll) {
                val lastTabTag = "nav_tab_${NavDestination.ALL_ITEMS.last().testTagKey}"
                val _ = composeRule.onNodeWithTag(lastTabTag).performScrollTo()
                composeRule.waitForIdle()
                val scrolledLastBounds = composeRule.onNodeWithTag(lastTabTag).getUnclippedBoundsInRoot()
                assertTrue(
                    "Polished rail (${widthDp}x$heightDp) $lastTabTag bottom ${scrolledLastBounds.bottom} must be <= rail bottom ${railBounds.bottom} after scroll",
                    scrolledLastBounds.bottom <= railBounds.bottom + 1.dp,
                )
            }
        }

        val compactViewports = listOf(
            Triple(640.dp, 360.dp, false),
            Triple(800.dp, 360.dp, true),
        )
        for ((widthDp, heightDp, wide) in compactViewports) {
            composeRule.runOnUiThread {
                viewportWidth = widthDp
                viewportHeight = heightDp
                isWide = wide
                isCompactHeight = true
            }
            composeRule.waitForIdle()

            val tabTag = "nav_tab_${NavDestination.WORLD.testTagKey}"
            val tabBounds = composeRule.onNodeWithTag(tabTag).getUnclippedBoundsInRoot()
            val iconBounds = composeRule
                .onNodeWithTag("nav_tab_icon_${NavDestination.WORLD.testTagKey}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val textMatcher = hasAnyAncestor(hasTestTag("shell_polished_rail")) and
                hasAnyAncestor(hasTestTag(tabTag)) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
            val tabTextLayout = resolveTextLayout(
                matcher = textMatcher,
                label = "shell_polished_rail/$tabTag (${widthDp}x$heightDp compact)",
            )
            val maxLabelWidthDp = with(capturedDensity) { tabTextLayout.layoutInput.constraints.maxWidth.toDp() }
            assertTrue(
                "Polished rail (${widthDp}x$heightDp compact) $tabTag should keep full stacked label width (~80.dp), got $maxLabelWidthDp",
                maxLabelWidthDp >= 75.dp,
            )

            val textBounds = composeRule.onNode(textMatcher, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val tabCenterX = (tabBounds.left + tabBounds.right) / 2f
            val textCenterX = (textBounds.left + textBounds.right) / 2f
            assertTrue(
                "Polished rail (${widthDp}x$heightDp compact) $tabTag label should stay horizontally centered in stacked Column (tabCenterX=$tabCenterX, textCenterX=$textCenterX)",
                abs((textCenterX - tabCenterX).value) <= 2f,
            )
            assertTrue(
                "Polished rail (${widthDp}x$heightDp compact) $tabTag label should sit below icon in stacked Column (iconBottom=${iconBounds.bottom}, textTop=${textBounds.top})",
                iconBounds.bottom <= textBounds.top + 1.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dp_fontScaleFoldsBalancePillIntoOverflowAt150And200PercentWhilePreserving100PercentInline() {
        assertFalse(
            "360dp at 1.0x font scale must keep balance pill inline",
            shouldFoldBalanceIntoOverflow(360, fontScale = 1.0f),
        )
        assertFalse(
            "360dp at 1.3x font scale must keep balance pill inline",
            shouldFoldBalanceIntoOverflow(360, fontScale = 1.3f),
        )
        assertTrue(
            "360dp at 1.5x font scale must fold balance pill into overflow",
            shouldFoldBalanceIntoOverflow(360, fontScale = 1.5f),
        )
        assertTrue(
            "360dp at 2.0x font scale must fold balance pill into overflow",
            shouldFoldBalanceIntoOverflow(360, fontScale = 2.0f),
        )
        assertFalse(
            "1024dp tablet at 2.0x font scale must keep balance pill inline",
            shouldFoldBalanceIntoOverflow(1024, fontScale = 2.0f),
        )

        var fontScaleOverride by mutableFloatStateOf(1.0f)
        var balanceClicks = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScaleOverride),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    LinkpointNavChromeShell(
                        navChrome = LayoutPacks.POLISHED.navChrome,
                        state = makeState(
                            isWide = false,
                            isCompactHeight = false,
                            isUltraCompactWidth = false,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                        ).copy(
                            onOpenBalance = { balanceClicks++ },
                        ),
                    ) {
                        Text("Compact phone body")
                    }
                }
            }
        }

        // 1.0x font scale: consolidated Account Hub slot stays inline alongside
        // the sound button; balance itself lives inside the hub sheet.
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertExists()
        val _ = composeRule.onNodeWithTag("topbar_sound_button").assertExists()
        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()

        // 1.5x and 2.0x font scale: balance pill folds into ThemedOverflowActionMenu as account_hub_balance_button.
        for (scale in listOf(1.5f, 2.0f)) {
            composeRule.runOnUiThread {
                fontScaleOverride = scale
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            val muteBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
            val moreBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
            assertTrue("Mute button width ${muteBounds.width} >= 48.dp at ${scale}x", muteBounds.width >= 47.5.dp)
            assertTrue("Mute button height ${muteBounds.height} >= 48.dp at ${scale}x", muteBounds.height >= 47.5.dp)
            assertTrue("Overflow button width ${moreBounds.width} >= 48.dp at ${scale}x", moreBounds.width >= 47.5.dp)

            val clicksBefore = balanceClicks
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").assertExists()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Tapping folded account_hub_balance_button at ${scale}x must invoke onOpenBalance",
                clicksBefore + 1,
                balanceClicks,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360x640dp_lcarsNonWorldHeaderFoldsBalanceIntoOverflowAndPreservesTitleWidth() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp")
        var fontScaleOverride by mutableFloatStateOf(1.0f)
        var balanceClicks = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScaleOverride),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isCompactHeight = maxHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
                        val isUltraCompactWidth = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeState(
                                isWide = maxWidth >= LpLayoutModel.NARROW_BREAKPOINT_DP.dp,
                                isCompactHeight = isCompactHeight,
                                isUltraCompactWidth = isUltraCompactWidth,
                                selected = NavDestination.CHAT,
                                onSelect = {},
                            ).copy(
                                onOpenBalance = { balanceClicks++ },
                            ),
                        ) {
                            Text("LCARS compact body")
                        }
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 1.3f)) {
            composeRule.runOnUiThread {
                fontScaleOverride = scale
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            val muteBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
            val moreBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
            val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            assertTrue(
                "LCARS title slot width ${titleSlotBounds.width} must stay >= 120.dp at 360x640dp (${scale}x)",
                titleSlotBounds.width >= 120.dp,
            )
            assertTrue(
                "LCARS title slot right (${titleSlotBounds.right}) must not clip into mute button (${muteBounds.left}) at ${scale}x",
                titleSlotBounds.right <= muteBounds.left + 1.dp,
            )
            assertTrue("Mute button width ${muteBounds.width} >= 48.dp at ${scale}x", muteBounds.width >= 47.5.dp)
            assertTrue("Overflow button width ${moreBounds.width} >= 48.dp at ${scale}x", moreBounds.width >= 47.5.dp)

            val clicksBefore = balanceClicks
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").assertExists()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Tapping folded account_hub_balance_button on LCARS at ${scale}x must invoke onOpenBalance",
                clicksBefore + 1,
                balanceClicks,
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun terminalWideRail_usesTextOnlyWidthAndBudgetsMergedHeaderOnStandardAndCompactLandscapeViewports() {
        var viewportWidth by mutableStateOf(840.dp)
        var viewportHeight by mutableStateOf(800.dp)
        var isCompactHeight by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_TERMINAL }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_TERMINAL,
                        state = makeState(
                            isWide = true,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("Terminal wide body")
                    }
                }
            }
        }

        fun resolveTextLayout(matcher: SemanticsMatcher, label: String): TextLayoutResult {
            val node = composeRule.onNode(matcher, useUnmergedTree = true)
            val _ = node.assertExists()
            val action = node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            val results = mutableListOf<TextLayoutResult>()
            assertTrue("Expected GetTextLayoutResult action on $label", action?.invoke(results) == true)
            assertTrue("Expected non-empty TextLayoutResult for $label", results.isNotEmpty())
            return results.first()
        }

        // Standard wide viewport (840x800dp): 150dp text-only rail with non-clipped uppercase monospace labels.
        composeRule.waitForIdle()
        val standardRailBounds = composeRule.onNodeWithTag("shell_terminal_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "Terminal wide rail width ${standardRailBounds.width} must resolve to ~150.dp",
            standardRailBounds.width >= 149.dp && standardRailBounds.width <= 151.dp,
        )
        composeRule.onNodeWithTag("shell_compact_rail_header").assertDoesNotExist()

        val expectedLabels = listOf(
            NavDestination.WORLD to "3D WORLD",
            NavDestination.FRIENDS to "FRIENDS",
            NavDestination.OUTFITS to "OUTFITS",
            NavDestination.OBJECTS to "OBJECTS",
        )
        for ((dest, expectedLabel) in expectedLabels) {
            val tabTag = "nav_tab_${dest.testTagKey}"
            val tabBounds = composeRule.onNodeWithTag(tabTag).getUnclippedBoundsInRoot()
            assertTrue(
                "Terminal tab $tabTag height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
            assertTrue(
                "Terminal tab $tabTag must stay within rail bounds (${tabBounds.left}..${tabBounds.right} vs ${standardRailBounds.left}..${standardRailBounds.right})",
                tabBounds.left >= standardRailBounds.left - 0.5.dp && tabBounds.right <= standardRailBounds.right + 0.5.dp,
            )
            val labelMatcher = hasAnyAncestor(hasTestTag("shell_terminal_rail")) and
                hasAnyAncestor(hasTestTag(tabTag)) and
                hasText(expectedLabel, substring = false, ignoreCase = false)
            val textLayout = resolveTextLayout(
                matcher = labelMatcher,
                label = "shell_terminal_rail/$tabTag (840x800)",
            )
            assertFalse(
                "Terminal tab $tabTag label '$expectedLabel' must not be ellipsized at 150dp " +
                    "(lines=${textLayout.lineCount}, size=${textLayout.size}, maxWidth=${textLayout.layoutInput.constraints.maxWidth})",
                textLayout.isLineEllipsized(textLayout.lineCount - 1),
            )
            assertFalse(
                "Terminal tab $tabTag label '$expectedLabel' must not overflow vertically at 150dp",
                textLayout.didOverflowHeight,
            )
            assertTrue(
                "Terminal tab $tabTag label '$expectedLabel' width (${textLayout.size.width}) must fit within maxWidth (${textLayout.layoutInput.constraints.maxWidth})",
                textLayout.size.width <= textLayout.layoutInput.constraints.maxWidth,
            )
            assertEquals(
                "Terminal tab $tabTag label '$expectedLabel' should fit on a single line at 150dp",
                1,
                textLayout.lineCount,
            )
        }

        // Compact landscape viewport (840x412dp): merged header + divider + NAV budgeted with >= 48dp touch targets.
        composeRule.runOnUiThread {
            viewportWidth = 840.dp
            viewportHeight = 412.dp
            isCompactHeight = true
        }
        composeRule.waitForIdle()

        val compactRailBounds = composeRule.onNodeWithTag("shell_terminal_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact landscape Terminal rail width ${compactRailBounds.width} must resolve to ~150.dp",
            compactRailBounds.width >= 149.dp && compactRailBounds.width <= 151.dp,
        )
        val headerTriggerBounds = composeRule.onNodeWithTag("shell_rail_header_actions_button").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact landscape merged header trigger height ${headerTriggerBounds.height} must be >= 48.dp",
            headerTriggerBounds.height >= 47.5.dp,
        )
        assertTrue(
            "Compact landscape merged header trigger width ${headerTriggerBounds.width} must be >= 48.dp",
            headerTriggerBounds.width >= 47.5.dp,
        )

        for ((dest, expectedLabel) in listOf(NavDestination.WORLD to "3D WORLD", NavDestination.FRIENDS to "FRIENDS")) {
            val tabTag = "nav_tab_${dest.testTagKey}"
            val _ = composeRule.onNodeWithTag(tabTag).performScrollTo()
            composeRule.waitForIdle()
            val tabBounds = composeRule.onNodeWithTag(tabTag).getUnclippedBoundsInRoot()
            assertTrue(
                "Compact landscape Terminal tab $tabTag height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
            assertTrue(
                "Compact landscape Terminal tab $tabTag must stay within rail horizontal bounds",
                tabBounds.left >= compactRailBounds.left - 0.5.dp && tabBounds.right <= compactRailBounds.right + 0.5.dp,
            )
            val labelMatcher = hasAnyAncestor(hasTestTag("shell_terminal_rail")) and
                hasAnyAncestor(hasTestTag(tabTag)) and
                hasText(expectedLabel, substring = false, ignoreCase = false)
            val textLayout = resolveTextLayout(
                matcher = labelMatcher,
                label = "shell_terminal_rail/$tabTag (840x412 compact)",
            )
            assertFalse(
                "Compact landscape Terminal tab $tabTag label '$expectedLabel' must not be ellipsized",
                textLayout.isLineEllipsized(textLayout.lineCount - 1),
            )
            assertFalse(
                "Compact landscape Terminal tab $tabTag label '$expectedLabel' must not overflow vertically",
                textLayout.didOverflowHeight,
            )
            assertEquals(
                "Compact landscape Terminal tab $tabTag label '$expectedLabel' should fit on a single line",
                1,
                textLayout.lineCount,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun ruleAndRailShellRailTabs_exposeFullTalkBackLabelsForAbbreviatedTabsAndPreserveBadgeSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val artDecoLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LEFT_RAIL }
        var viewportWidthDp by mutableIntStateOf(800)
        var viewportHeightDp by mutableIntStateOf(360)
        var isCompactHeight by mutableStateOf(true)
        var badges by mutableStateOf<Map<NavDestination, Int>>(emptyMap())

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = artDecoLayout,
            ) {
                Box(Modifier.size(width = viewportWidthDp.dp, height = viewportHeightDp.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            isWide = true,
                            selected = NavDestination.WORLD,
                            onSelect = {},
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidthDp.dp,
                            destinationBadges = badges,
                        ),
                    ) {
                        Text("Art Deco Rail Semantics")
                    }
                }
            }
        }

        val configurations = listOf(
            Triple(800, 360, true),
            Triple(1280, 800, false),
        )
        for ((widthDp, heightDp, compactHeight) in configurations) {
            composeRule.runOnUiThread {
                viewportWidthDp = widthDp
                viewportHeightDp = heightDp
                isCompactHeight = compactHeight
                badges = emptyMap()
            }
            composeRule.waitForIdle()

            val inventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_inventory).uppercase()),
                inventoryNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertEquals(
                listOf(app.getString(R.string.tab_inventory)),
                inventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )

            val muteNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.MUTE_LIST.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_mute_list).uppercase()),
                muteNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertEquals(
                listOf(app.getString(R.string.tab_mute_list)),
                muteNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )

            val transactionsNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.TRANSACTIONS.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_transactions).uppercase()),
                transactionsNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertEquals(
                listOf(app.getString(R.string.tab_transactions)),
                transactionsNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )

            // Non-abbreviated rail labels ("3D World", "Friends") keep their existing spoken text.
            val worldNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_world_rail).uppercase()),
                worldNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertNull(worldNode.config.getOrNull(SemanticsProperties.ContentDescription))

            val friendsNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(FeatureSocialR.string.tab_friends).uppercase()),
                friendsNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertNull(friendsNode.config.getOrNull(SemanticsProperties.ContentDescription))

            // With unread badges visible, child shell_tab_unread_count semantics are exposed via StateDescription alongside full names.
            composeRule.runOnUiThread {
                badges = mapOf(
                    NavDestination.INVENTORY to 3,
                    NavDestination.MUTE_LIST to 1,
                    NavDestination.TRANSACTIONS to 5,
                    NavDestination.FRIENDS to 2,
                )
            }
            composeRule.waitForIdle()

            val badgedInventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_inventory)),
                badgedInventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals(
                app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 3, 3),
                badgedInventoryNode.config.getOrNull(SemanticsProperties.StateDescription),
            )

            val badgedMuteNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.MUTE_LIST.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_mute_list)),
                badgedMuteNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals(
                app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 1, 1),
                badgedMuteNode.config.getOrNull(SemanticsProperties.StateDescription),
            )

            val badgedTransactionsNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.TRANSACTIONS.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(R.string.tab_transactions)),
                badgedTransactionsNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals(
                app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 5, 5),
                badgedTransactionsNode.config.getOrNull(SemanticsProperties.StateDescription),
            )

            val badgedFriendsNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").fetchSemanticsNode()
            assertEquals(
                listOf(app.getString(FeatureSocialR.string.tab_friends).uppercase()),
                badgedFriendsNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )
            assertNull(badgedFriendsNode.config.getOrNull(SemanticsProperties.ContentDescription))
            assertEquals(
                app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 2, 2),
                badgedFriendsNode.config.getOrNull(SemanticsProperties.StateDescription),
            )
        }
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun overflowingWideRail_attachesFocusRingToOverflowButtonsAndGroupsRailFocus() {
        var focusManager: FocusManager? = null
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            focusManager = LocalFocusManager.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyberv"),
                    layout = LayoutPacks.CYBERPUNK,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 420.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.CYBERPUNK,
                            state = makeState(
                                isWide = true,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Text("Overflowing rail focus body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Bottom overflow button is visible, >= 48dp tall, accepts focus, and attaches LinkpointFocusRingElement.
        val bottomOverflow = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom")
        val _ = bottomOverflow.assertExists()
        val bottomBounds = bottomOverflow.getUnclippedBoundsInRoot()
        assertTrue(
            "adaptive_rail_overflow_bottom height ${bottomBounds.height} must be >= 48.dp",
            bottomBounds.height >= 47.5.dp,
        )
        val _ = bottomOverflow.requestFocus().assertIsFocused()
        assertTrue(
            "adaptive_rail_overflow_bottom must attach linkpointFocusRingIndicator",
            bottomOverflow.fetchSemanticsNode().layoutInfo.getModifierInfo()
                .any { it.modifier.toString().contains("LinkpointFocusRingElement") },
        )

        // ScrollableShellRail scrollable Column attaches focusGroup() and traverses cohesively across rail tabs.
        val firstTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.ALL_ITEMS[0].testTagKey}")
        val secondTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.ALL_ITEMS[1].testTagKey}")
        var ancestor = firstTab.fetchSemanticsNode().layoutInfo.parentInfo
        var hasFocusGroupAncestor = false
        while (ancestor != null) {
            if (ancestor.getModifierInfo().any { it.modifier.toString().contains("FocusGroup") }) {
                hasFocusGroupAncestor = true
                break
            }
            ancestor = ancestor.parentInfo
        }
        assertTrue(
            "ScrollableShellRail scrollable Column must attach Modifier.focusGroup()",
            hasFocusGroupAncestor,
        )

        val _ = firstTab.requestFocus().assertIsFocused()
        val fm = requireNotNull(focusManager) { "FocusManager must be initialized" }
        var movedDown = false
        composeRule.runOnUiThread {
            movedDown = fm.moveFocus(FocusDirection.Down)
        }
        composeRule.waitForIdle()
        assertTrue("Directional FocusDirection.Down must succeed inside grouped rail", movedDown)
        val _ = secondTab.assertIsFocused()

        // Scroll down via bottom overflow control until adaptive_rail_overflow_top appears, then verify focus ring on it.
        val _ = bottomOverflow.performClick()
        composeRule.waitForIdle()
        val topOverflow = composeRule.onNodeWithTag("adaptive_rail_overflow_top")
        val _ = topOverflow.assertExists()
        val topBounds = topOverflow.getUnclippedBoundsInRoot()
        assertTrue(
            "adaptive_rail_overflow_top height ${topBounds.height} must be >= 48.dp",
            topBounds.height >= 47.5.dp,
        )
        val _ = topOverflow.requestFocus().assertIsFocused()
        assertTrue(
            "adaptive_rail_overflow_top must attach linkpointFocusRingIndicator",
            topOverflow.fetchSemanticsNode().layoutInfo.getModifierInfo()
                .any { it.modifier.toString().contains("LinkpointFocusRingElement") },
        )

        fun activateOverflowUntilHidden(tag: String) {
            repeat(20) {
                if (composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) {
                    val control = composeRule.onNodeWithTag(tag)
                    val _ = control.requestFocus().assertIsFocused()
                    val _ = control.performKeyInput { pressKey(Key.Enter) }
                    composeRule.waitForIdle()
                }
            }
            composeRule.onNodeWithTag(tag).assertDoesNotExist()
        }

        fun scrollRange() = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                hasAnyAncestor(hasTestTag("shell_cyberpunk_rail")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().single().config[SemanticsProperties.VerticalScrollAxisRange]

        // The final focused overflow button disappears inside the current edge threshold;
        // its accepted keyboard action must still reach the actual scroll edge.
        activateOverflowUntilHidden("adaptive_rail_overflow_bottom")
        val bottomRange = scrollRange()
        assertEquals("Keyboard overflow must finish at the bottom edge", bottomRange.maxValue(), bottomRange.value(), 0.5f)
        activateOverflowUntilHidden("adaptive_rail_overflow_top")
        assertEquals("Keyboard overflow must finish at the top edge", 0f, scrollRange().value(), 0.5f)
    }
}
