package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.components.LcarsCodeBadge
import app.linkpoint.viewer.ui.components.LcarsDecorativeLabelKey
import app.linkpoint.viewer.ui.components.LcarsDecorativeTextLayoutKey
import app.linkpoint.viewer.ui.components.LcarsElbowHeader
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedShellsTalkBackAndFocusRegressionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
        railItems: List<NavDestination> = NavDestination.ALL_ITEMS,
        compactItems: List<NavDestination> = NavDestination.COMPACT_ITEMS,
        compactPivotItems: List<NavDestination> = NavDestination.COMPACT_PIVOT_ITEMS,
        dockedDestination: NavDestination? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        dockedDestination = dockedDestination,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        navLayout = NavigationLayoutProjection(
            compactItems = compactItems,
            wideItems = railItems,
            pivotItems = compactPivotItems,
        ),
    )

    @Test
    fun lcarsCodeFor_mapsEveryDestinationByIdentityRegardlessOfOrder() {
        val expectedCodes = mapOf(
            NavDestination.CHAT to "01-CHT",
            NavDestination.FRIENDS to "02-FRN",
            NavDestination.RADAR to "03-RDR",
            NavDestination.GROUPS to "04-GRP",
            NavDestination.MAP to "05-MAP",
            NavDestination.WORLD to "06-WRL",
            NavDestination.INVENTORY to "07-INV",
            NavDestination.OUTFITS to "08-OTF",
            NavDestination.OBJECTS to "09-OBJ",
            NavDestination.PARCEL to "10-PRC",
            NavDestination.TRANSACTIONS to "11-L$",
            NavDestination.MUTE_LIST to "12-MUT",
            NavDestination.MORE to "13-SYS",
        )
        for (dest in NavDestination.ALL_ITEMS.reversed()) {
            assertEquals(expectedCodes.getValue(dest), lcarsCodeFor(dest))
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsWideRail_excludesDecorativeCodeFromTalkBackAndPreservesReorderedLabels() {
        val reorderedRail = listOf(
            NavDestination.WORLD,
            NavDestination.INVENTORY,
            NavDestination.MAP,
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.RADAR,
            NavDestination.OUTFITS,
            NavDestination.OBJECTS,
            NavDestination.PARCEL,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
            NavDestination.MORE,
        )
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("lcars")) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = true,
                            selected = selected,
                            onSelect = { selected = it },
                            railItems = reorderedRail,
                        ),
                    ) {
                        Text("LCARS wide content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val worldBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").getUnclippedBoundsInRoot()
        val inventoryBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").getUnclippedBoundsInRoot()
        val chatBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
        assertTrue("WORLD must appear above INVENTORY in reordered LCARS rail", worldBounds.top < inventoryBounds.top)
        assertTrue("INVENTORY must appear above CHAT in reordered LCARS rail", inventoryBounds.top < chatBounds.top)

        val allRawCodes = NavDestination.ALL_ITEMS.map(::lcarsCodeFor)
        for (dest in reorderedRail) {
            val node = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").fetchSemanticsNode()
            val spokenTexts = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            val spokenCds = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            val combined = spokenTexts + spokenCds
            assertTrue("Tab ${dest.name} must expose a destination label in semantics", spokenTexts.isNotEmpty())
            for (rawCode in allRawCodes) {
                assertFalse(
                    "TalkBack semantics for ${dest.name} must exclude raw LCARS code '$rawCode', got $combined",
                    combined.any { it.contains(rawCode) },
                )
            }
        }
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").assertIsSelected()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").assertIsNotSelected()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun lcarsCompactBottomBar_assignsBlockColorsByActiveVisibleIndex() {
        val reorderedCompact = listOf(
            NavDestination.MAP,
            NavDestination.WORLD,
            NavDestination.INVENTORY,
            NavDestination.MORE,
            NavDestination.FRIENDS,
            NavDestination.CHAT,
        )
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.byKey("lcars")
        val colorScheme = buildLinkpointColorScheme(palette = palette, layout = lcarsLayout)
        val lcarsColors = resolveLcarsChromeColors(colorScheme)
        val expectedSlot0InactiveBg = lcarsColors.primaryBlockFor(0, active = false).background.toArgb()
        val oldStaticMapIndex = NavDestination.COMPACT_ITEMS.indexOf(NavDestination.MAP)
        val oldStaticMapBg = lcarsColors.primaryBlockFor(oldStaticMapIndex, active = false).background.toArgb()
        assertNotEquals(
            "Sanity check: slot 0 and MAP's static slot ($oldStaticMapIndex) should have distinct LCARS band colors",
            expectedSlot0InactiveBg,
            oldStaticMapBg,
        )

        var rootView: View? = null
        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = lcarsLayout) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = false,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                            compactItems = reorderedCompact,
                        ),
                    ) {
                        Text("LCARS compact content")
                    }
                }
            }
        }
        composeRule.waitForIdle()
        // Initial scroll-snap to selected CHAT scrolls slot-0 MAP under the start-edge overflow fade;
        // scroll MAP back into view before rasterizing its pill interior.
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").performScrollTo()
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        val bitmap = createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val mapNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").fetchSemanticsNode()
        val boundsPx = mapNode.boundsInRoot
        // Scan the pill interior instead of trusting one pixel: a single sample can land on
        // the centered icon/label, a border, or a decorative overlay and read darkened
        // (observed 0xff316846 vs the slot-0 0xff6cff9a). The contract under test is which
        // band color fills the pill, so require the slot-0 color to fill a solid share of
        // the interior and the old static-slot color to be absent from it.
        val left = boundsPx.left.roundToInt().coerceIn(0, bitmap.width - 1)
        val right = boundsPx.right.roundToInt().coerceIn(left + 1, bitmap.width)
        val top = boundsPx.top.roundToInt().coerceIn(0, bitmap.height - 1)
        val bottom = boundsPx.bottom.roundToInt().coerceIn(top + 1, bitmap.height)
        var slot0Pixels = 0
        var staticPixels = 0
        var interiorPixels = 0
        for (y in top until bottom) {
            for (x in left until right) {
                interiorPixels++
                when (bitmap.getPixel(x, y)) {
                    expectedSlot0InactiveBg -> slot0Pixels++
                    oldStaticMapBg -> staticPixels++
                }
            }
        }
        assertTrue(
            "Reordered MAP at visible compact slot 0 must be filled with primaryBlockFor(0) " +
                "color (slot0=$slot0Pixels of $interiorPixels interior pixels)",
            slot0Pixels > interiorPixels / 4,
        )
        assertEquals(
            "Reordered MAP must not use static COMPACT_ITEMS index $oldStaticMapIndex color",
            0,
            staticPixels,
        )
    }

    @Test
    fun metroPivotShell_derivesOverflowActionsDynamicallyAndExposesActiveOverflowStateDescription() {
        val customPivot = listOf(
            NavDestination.MAP,
            NavDestination.INVENTORY,
            NavDestination.CHAT,
            NavDestination.OUTFITS,
            NavDestination.MORE,
        )
        var selected by mutableStateOf(NavDestination.MAP)
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeState(
                            isWide = false,
                            selected = selected,
                            onSelect = { selected = it },
                            compactPivotItems = customPivot,
                        ),
                    ) {
                        Text("Metro compact content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Active destination is in the custom pivot strip -> overflow trigger has no active stateDescription.
        val moreWhilePivotActive = composeRule.onNodeWithTag("metro_appbar_more_button").fetchSemanticsNode()
        assertNull(
            "Expected null stateDescription on metro_appbar_more_button when a pivot destination is active",
            moreWhilePivotActive.config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Open overflow menu and verify it dynamically reflects destinations outside customPivot.
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_${NavDestination.WORLD.testTagKey}").assertExists()
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_${NavDestination.FRIENDS.testTagKey}").assertExists()
        // RADAR lives under People Nearby and is excluded from ALL_ITEMS, so it never enters metro overflow.
        composeRule.onNodeWithTag("metro_appbar_dest_${NavDestination.RADAR.testTagKey}").assertDoesNotExist()
        composeRule.onNodeWithTag("metro_appbar_dest_${NavDestination.MAP.testTagKey}").assertDoesNotExist()
        composeRule.onNodeWithTag("metro_appbar_dest_${NavDestination.OUTFITS.testTagKey}").assertDoesNotExist()

        // Select WORLD from overflow menu -> metro_appbar_more_button exposes active destination stateDescription.
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_${NavDestination.WORLD.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, selected)

        val moreWhileOverflowActive = composeRule.onNodeWithTag("metro_appbar_more_button").fetchSemanticsNode()
        assertEquals(
            context.getString(R.string.tab_world),
            moreWhileOverflowActive.config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    fun themedOverflowActionMenu_defaultsStateDescriptionToNullForBackwardCompatibility() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedOverflowActionMenu(
                    actions = listOf(OverflowMenuAction(label = "Item", onClick = {})),
                    triggerTestTag = "compat_overflow_trigger",
                )
            }
        }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithTag("compat_overflow_trigger").fetchSemanticsNode()
        assertNull(node.config.getOrNull(SemanticsProperties.StateDescription))
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun m3ExpressiveRail_groupsFocusAndTraversesReorderedRailItems() {
        val reorderedRail = listOf(
            NavDestination.INVENTORY,
            NavDestination.WORLD,
            NavDestination.MAP,
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.RADAR,
            NavDestination.OUTFITS,
            NavDestination.OBJECTS,
            NavDestination.PARCEL,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
            NavDestination.MORE,
        )
        var focusManager: FocusManager? = null

        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { inputModeManager.requestInputMode(InputMode.Keyboard) }
            focusManager = LocalFocusManager.current
            val m3Layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.M3_EXPRESSIVE }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = m3Layout) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.M3_EXPRESSIVE,
                        state = makeState(
                            isWide = true,
                            selected = NavDestination.INVENTORY,
                            onSelect = {},
                            railItems = reorderedRail,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("m3_body")) {
                            Text("M3 body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val invBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").getUnclippedBoundsInRoot()
        val worldBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").getUnclippedBoundsInRoot()
        val mapBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").getUnclippedBoundsInRoot()
        assertTrue("INVENTORY must appear above WORLD in reordered M3 rail", invBounds.top < worldBounds.top)
        assertTrue("WORLD must appear above MAP in reordered M3 rail", worldBounds.top < mapBounds.top)

        val firstTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}")
        val secondTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
        val thirdTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}")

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
            "AdaptiveM3NavigationRail scrollable Column must attach Modifier.focusGroup()",
            hasFocusGroupAncestor,
        )

        val _ = firstTab.requestFocus().assertIsFocused()

        val fm = requireNotNull(focusManager)
        var movedToWorld = false
        composeRule.runOnUiThread { movedToWorld = fm.moveFocus(FocusDirection.Down) }
        composeRule.waitForIdle()
        assertTrue("FocusDirection.Down from INVENTORY should move focus within AdaptiveM3NavigationRail focusGroup", movedToWorld)
        val _ = secondTab.assertIsFocused()

        var movedToMap = false
        composeRule.runOnUiThread { movedToMap = fm.moveFocus(FocusDirection.Down) }
        composeRule.waitForIdle()
        assertTrue("FocusDirection.Down from WORLD should move focus to MAP", movedToMap)
        val _ = thirdTab.assertIsFocused()
    }

    @Test
    fun win95StartButton_exposesSelectedSemanticsAndSingleConciseLabel() {
        val reorderedCompact = listOf(
            NavDestination.WORLD,
            NavDestination.MAP,
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.INVENTORY,
            NavDestination.MORE,
        )
        var selected by mutableStateOf(NavDestination.WORLD)
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedLabel = context.getString(R.string.shell_classic_start)
        val collapsedLabel = context.getString(UiComponentsR.string.a11y_state_collapsed)
        val expandedLabel = context.getString(UiComponentsR.string.a11y_state_expanded)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("win95")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeState(
                            isWide = false,
                            selected = selected,
                            onSelect = { selected = it },
                            compactItems = reorderedCompact,
                        ),
                    ) {
                        Text("Win95 body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsNotSelected()
        val startNode = composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode()
        assertEquals(
            listOf(expectedLabel),
            startNode.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text },
        )
        assertNull(
            "win95_start_button decorative icon must not add duplicate ContentDescription ('Start menu')",
            startNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(Role.Button, startNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(collapsedLabel, startNode.config.getOrNull(SemanticsProperties.StateDescription))

        // Clicking Start opens the Start menu popup (flipping Selected semantics to true and StateDescription to Expanded),
        // exposes SelectableGroup + Selected semantics on destination items, and selecting More hub routes to NavDestination.MORE.
        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsSelected()
        assertEquals(
            expandedLabel,
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertNotNull(
            composeRule.onNodeWithTag("win95_start_menu_destinations_group")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.SelectableGroup),
        )
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_world").assertIsSelected()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").assertIsNotSelected()
        assertNull(
            composeRule.onNodeWithTag("win95_start_menu_item_appearance")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.Selected),
        )
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selected)
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsSelected()
        assertEquals(
            collapsedLabel,
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Compact-projected overflow destination (OUTFITS -> MORE) also keeps Start selected while collapsed.
        composeRule.runOnUiThread { selected = NavDestination.OUTFITS }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsSelected()
        assertEquals(
            collapsedLabel,
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun win95TaskbarControls_exposeLocalizedUnreadSemanticsAcrossStartButtonMenuAndClockTray() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collapsedLabel = context.getString(UiComponentsR.string.a11y_state_collapsed)
        val expandedLabel = context.getString(UiComponentsR.string.a11y_state_expanded)
        val expectedMoreUnread = context.resources.getQuantityString(R.plurals.shell_tab_unread_count, 5, 5)
        val expectedChatUnread = context.resources.getQuantityString(R.plurals.shell_tab_unread_count, 4, 4)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("win95")) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeState(
                            isWide = true,
                            selected = NavDestination.WORLD,
                            onSelect = {},
                        ).copy(
                            viewportWidthDp = 1024.dp,
                            destinationBadges = mapOf(
                                NavDestination.CHAT to 4,
                                NavDestination.MORE to 5,
                            ),
                            desktopChrome = DesktopChromeState(enabled = false, clockText = "14:25"),
                        ),
                    ) {
                        Text("Win95 wide body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Start button combines collapsed state with MORE unread count.
        assertEquals(
            "$collapsedLabel, $expectedMoreUnread",
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        // Clock tray exposes localized unread contentDescription instead of bare digits.
        val trayNode = composeRule.onNodeWithTag("win95_taskbar_tray_unread", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(listOf(expectedMoreUnread), trayNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertNull(trayNode.config.getOrNull(SemanticsProperties.Text))

        // Open Start menu: expanded state keeps MORE unread count, and menu rows expose ShellTabBadge unread semantics.
        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "$expandedLabel, $expectedMoreUnread",
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            expectedChatUnread,
            composeRule.onNodeWithTag("win95_start_menu_item_chat").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            expectedMoreUnread,
            composeRule.onNodeWithTag("win95_start_menu_item_more").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun pipBoyCompactDock_dpadAndSwipeStepThroughActiveReorderedCompactItems() {
        val reorderedCompact = listOf(
            NavDestination.WORLD,
            NavDestination.MAP,
            NavDestination.INVENTORY,
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.MORE,
        )
        var selected by mutableStateOf(NavDestination.WORLD)
        var focusManager: FocusManager? = null

        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { inputModeManager.requestInputMode(InputMode.Keyboard) }
            focusManager = LocalFocusManager.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    PipBoyConsoleShell(
                        state = makeState(
                            isWide = false,
                            selected = selected,
                            onSelect = { selected = it },
                            compactItems = reorderedCompact,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            Text("PipBoy body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Dock container must remain a traversal group without being focusable itself.
        val dockNode = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").fetchSemanticsNode()
        assertEquals(true, dockNode.config.getOrNull(SemanticsProperties.IsTraversalGroup))
        assertNull(
            "shell_pipboy_bottom_dock container must not be focusable above child tabs",
            dockNode.config.getOrNull(SemanticsProperties.Focused),
        )
        assertNull(
            "shell_pipboy_bottom_dock container must not expose RequestFocus",
            dockNode.config.getOrNull(SemanticsActions.RequestFocus),
        )

        // Focus traverses directly across child nav_tab_* items in reordered order: WORLD -> MAP -> INVENTORY -> MAP.
        val worldTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
        val mapTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}")
        val inventoryTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}")
        val moreTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}")

        val _ = worldTab.requestFocus().assertIsFocused()

        // Horizontal arrow keys must traverse focus between child tabs instead of being swallowed by the dock container.
        val _ = worldTab.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = mapTab.assertIsFocused()
        assertEquals("Arrow traversal alone must not change selection before activation", NavDestination.WORLD, selected)

        val _ = mapTab.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals("Enter on focused MAP tab must activate MAP", NavDestination.MAP, selected)
        val _ = mapTab.assertIsFocused()

        val _ = mapTab.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = inventoryTab.assertIsFocused()

        val _ = inventoryTab.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        val _ = mapTab.assertIsFocused()

        val _ = mapTab.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        val _ = worldTab.assertIsFocused()

        // Leading and trailing dock edges must not hijack selection on outward horizontal arrow keys.
        val _ = worldTab.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        assertEquals("DirectionLeft at first dock tab must not alter selection", NavDestination.MAP, selected)

        val _ = moreTab.requestFocus().assertIsFocused()
        val _ = moreTab.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        assertEquals("DirectionRight at last dock tab must not alter selection", NavDestination.MAP, selected)

        // Restore WORLD selection and focus before verifying FocusManager and swipe traversal.
        val _ = worldTab.requestFocus().assertIsFocused()
        val _ = worldTab.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, selected)

        val fm = requireNotNull(focusManager)
        var movedToMap = false
        composeRule.runOnUiThread { movedToMap = fm.moveFocus(FocusDirection.Right) }
        composeRule.waitForIdle()
        assertTrue("FocusDirection.Right from WORLD tab must move focus to MAP tab", movedToMap)
        val _ = mapTab.assertIsFocused()

        var movedToInventory = false
        composeRule.runOnUiThread { movedToInventory = fm.moveFocus(FocusDirection.Right) }
        composeRule.waitForIdle()
        assertTrue("FocusDirection.Right from MAP tab must move focus to INVENTORY tab", movedToInventory)
        val _ = inventoryTab.assertIsFocused()

        var movedBackToMap = false
        composeRule.runOnUiThread { movedBackToMap = fm.moveFocus(FocusDirection.Left) }
        composeRule.waitForIdle()
        assertTrue("FocusDirection.Left from INVENTORY tab must move focus back to MAP tab", movedBackToMap)
        val _ = mapTab.assertIsFocused()

        // Swipe left advances WORLD -> MAP -> INVENTORY; swipe right rewinds INVENTORY -> MAP.
        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").performTouchInput {
            swipeLeft()
        }
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)

        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").performTouchInput {
            swipeLeft()
        }
        composeRule.waitForIdle()
        assertEquals(NavDestination.INVENTORY, selected)

        val _ = composeRule.onNodeWithTag("shell_pipboy_bottom_dock").performTouchInput {
            swipeRight()
        }
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun pipBoyCompactDock_rtlArrowKeysTraverseVisuallyAndDoNotTrapEdges() {
        val compactOrder = listOf(
            NavDestination.WORLD,
            NavDestination.MAP,
            NavDestination.INVENTORY,
        )
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { inputModeManager.requestInputMode(InputMode.Keyboard) }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        PipBoyConsoleShell(
                            state = makeState(
                                isWide = false,
                                selected = selected,
                                onSelect = { selected = it },
                                compactItems = compactOrder,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                Text("PipBoy RTL body")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val worldTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
        val mapTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}")
        val inventoryTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}")

        // In RTL, WORLD is rightmost and INVENTORY is leftmost, so visual DirectionLeft moves WORLD -> MAP -> INVENTORY.
        val _ = worldTab.requestFocus().assertIsFocused()

        val _ = worldTab.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        val _ = mapTab.assertIsFocused()
        assertEquals(NavDestination.WORLD, selected)

        val _ = mapTab.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        val _ = inventoryTab.assertIsFocused()

        val _ = inventoryTab.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(NavDestination.INVENTORY, selected)

        // Visual DirectionRight moves back INVENTORY -> MAP -> WORLD.
        val _ = inventoryTab.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = mapTab.assertIsFocused()

        val _ = mapTab.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = worldTab.assertIsFocused()

        // Pressing outward at the RTL right edge (WORLD) must not alter selection.
        val _ = worldTab.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        assertEquals(NavDestination.INVENTORY, selected)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun pipBoyCompactDock_scrollableOverflowScrollsFocusedTabsIntoViewOnArrowTraversal() {
        val compactOrder = listOf(
            NavDestination.WORLD,
            NavDestination.MAP,
            NavDestination.INVENTORY,
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.MORE,
        )
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { inputModeManager.requestInputMode(InputMode.Keyboard) }
            CompositionLocalProvider(LocalCompactNavBarAvailableWidth provides 220.dp) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                    Box(Modifier.size(width = 220.dp, height = 800.dp)) {
                        PipBoyConsoleShell(
                            state = makeState(
                                isWide = false,
                                selected = selected,
                                onSelect = { selected = it },
                                compactItems = compactOrder,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                Text("PipBoy scrollable dock body")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val tabs = compactOrder.map { dest ->
            dest to composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
        }
        val _ = tabs.first().second.requestFocus().assertIsFocused()

        for (index in 0 until tabs.lastIndex) {
            val (_, currentNode) = tabs[index]
            val (nextDest, nextNode) = tabs[index + 1]
            val _ = currentNode.performKeyInput { pressKey(Key.DirectionRight) }
            composeRule.waitForIdle()
            val _ = nextNode.assertIsFocused()
            val _ = nextNode.assertIsDisplayed()
            assertEquals(
                "Arrow traversal to $nextDest must not alter selection before Enter",
                NavDestination.WORLD,
                selected,
            )
        }

        val (lastDest, lastNode) = tabs.last()
        val _ = lastNode.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(lastDest, selected)
    }

    @Test
    fun pipBoyConsoleShell_exposesCleanHeadingSemanticsAndFocusableTelemetryToggle() {
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { inputModeManager.requestInputMode(InputMode.Keyboard) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    PipBoyConsoleShell(
                        state = makeState(
                            isWide = false,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            Text("PipBoy world body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Heading must announce clean title text without decorative ASCII brackets.
        val headingNode = composeRule.onNode(isHeading()).fetchSemanticsNode()
        val headingTexts = headingNode.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertEquals(listOf("Welcome Island"), headingTexts)
        assertTrue(
            "Pip-Boy heading semantics must not leak square brackets: $headingTexts",
            headingTexts.none { it.contains("[") || it.contains("]") },
        )

        // Compact WORLD telemetry toggle must be focusable with a single focus target and toggleable.
        val telemetryToggle = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle")
        val _ = telemetryToggle.assertIsNotFocused()
        val _ = telemetryToggle.requestFocus().assertIsFocused()
        val toggleNode = telemetryToggle.fetchSemanticsNode()
        assertTrue(
            "shell_pipboy_telemetry_toggle must expose RequestFocus",
            toggleNode.config.getOrNull(SemanticsActions.RequestFocus) != null,
        )
        assertTrue(
            "shell_pipboy_telemetry_toggle must not create nested duplicate focusable descendants",
            toggleNode.children.none { child -> child.config.getOrNull(SemanticsProperties.Focused) != null },
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lcarsWideRailSubViewsAndDecorativeChrome_clearDuplicateAndDecorativeSemantics() {
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = true,
                            selected = selected,
                            onSelect = { selected = it },
                        ),
                    ) {
                        Text("LCARS chat body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Rail sub-view pills must expose only rowContentDescription, Role.Tab, Selected, and OnClick —
        // no duplicate SemanticsProperties.Text from shortLabel, badgeLabel, or entry.code.
        for ((subId, expectedLabel) in listOf("local" to "Local", "im" to "Messages", "group" to "Groups")) {
            val node = composeRule.onNodeWithTag("lcars_subview_chat_$subId").fetchSemanticsNode()
            val spokenTexts = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            val spokenCds = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            assertTrue(
                "LCARS rail sub-view $subId must not merge duplicate spoken Text entries, got $spokenTexts",
                spokenTexts.isEmpty(),
            )
            assertEquals(
                "LCARS rail sub-view $subId must expose full label in ContentDescription",
                listOf(expectedLabel),
                spokenCds,
            )
            assertEquals(Role.Tab, node.config.getOrNull(SemanticsProperties.Role))
            assertTrue(
                "LCARS rail sub-view $subId must expose Selected semantics",
                node.config.getOrNull(SemanticsProperties.Selected) != null,
            )
            assertTrue(
                "LCARS rail sub-view $subId must expose OnClick semantics",
                node.config.getOrNull(SemanticsActions.OnClick) != null,
            )
        }

        // Top LCARS elbow header decorative label ("LCARS-47") must be cleared from TalkBack.
        val elbowLabelNode = composeRule.onNodeWithTag("shell_lcars_elbow_label").fetchSemanticsNode()
        assertEquals("LCARS-47", elbowLabelNode.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(
            "shell_lcars_elbow_label must expose empty SemanticsProperties.Text",
            elbowLabelNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(),
        )
        assertTrue(
            "shell_lcars_elbow_label must expose empty SemanticsProperties.ContentDescription",
            elbowLabelNode.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty(),
        )

        // No node in the semantics tree should speak decorative LCARS-47 or 47-OK labels.
        assertEquals(0, composeRule.onAllNodesWithText("LCARS-47", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("47-OK", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun lcarsLowerSpineTerminatorAndPrimitives_clearDecorativeSemanticsWhilePreservingTestTags() {
        RuntimeEnvironment.setQualifiers("w1024dp-h1200dp-land")
        var selected by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                Box(Modifier.size(width = 1024.dp, height = 1200.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeState(
                            isWide = true,
                            selected = selected,
                            onSelect = { selected = it },
                            railItems = listOf(NavDestination.WORLD, NavDestination.CHAT, NavDestination.MAP),
                        ),
                    ) {
                        val lcars = LocalLinkpointLook.current.lcars
                        LcarsCodeBadge(
                            label = "LCARS-47",
                            modifier = Modifier.testTag("test_lcars_code_badge"),
                            tokens = lcars,
                        )
                        LcarsElbowHeader(
                            spineWidth = lcars.compactSpineWidth,
                            barHeight = lcars.compactSweepBarHeight,
                            outerRadius = lcars.compactElbowOuterRadius,
                            innerRadius = lcars.compactElbowInnerRadius,
                            gap = lcars.dragHandleGap,
                            elbowOverhang = lcars.compactElbowInnerRadius,
                            minHeight = lcars.compactHeaderMinHeight,
                            elbowLabel = "LCARS-47",
                            elbowLabelTestTag = "test_lcars_elbow_label",
                        ) {
                            Text("Content")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val terminatorNode = composeRule.onNodeWithTag("shell_lcars_lower_spine_terminator").fetchSemanticsNode()
        assertEquals("47-OK", terminatorNode.config.getOrNull(LcarsDecorativeLabelKey))
        val terminatorLayout = requireNotNull(terminatorNode.config.getOrNull(LcarsDecorativeTextLayoutKey)) {
            "47-OK terminator must expose non-spoken LcarsDecorativeTextLayoutKey"
        }
        assertEquals(1, terminatorLayout.lineCount)
        assertFalse("47-OK terminator must not overflow height", terminatorLayout.didOverflowHeight)
        assertFalse("47-OK terminator must not ellipsize", terminatorLayout.isLineEllipsized(0))
        assertTrue(terminatorNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        assertTrue(terminatorNode.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty())

        val badgeNode = composeRule.onNodeWithTag("test_lcars_code_badge").fetchSemanticsNode()
        assertEquals("LCARS-47", badgeNode.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(badgeNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        assertTrue(badgeNode.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty())

        val elbowLabelNode = composeRule.onNodeWithTag("test_lcars_elbow_label").fetchSemanticsNode()
        assertEquals("LCARS-47", elbowLabelNode.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(elbowLabelNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        assertTrue(elbowLabelNode.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty())

        assertEquals(0, composeRule.onAllNodesWithText("47-OK", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("LCARS-47", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun lcarsFloaterElbowBadge_clearsTalkBackSemanticsWhileRecordingNonSpokenState() {
        var isFocused by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                    FloaterWindowFrame(
                        panelId = "radar",
                        title = "Radar",
                        rect = LpRect(40, 40, 420, 320),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = isFocused,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Radar body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val activeBadge = composeRule.onNodeWithTag("floater_elbow_badge_radar").assertIsDisplayed().fetchSemanticsNode()
        assertEquals("LCARS", activeBadge.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(activeBadge.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        assertTrue(activeBadge.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty())
        assertEquals(0, composeRule.onAllNodesWithText("LCARS", useUnmergedTree = true).fetchSemanticsNodes().size)

        composeRule.runOnUiThread { isFocused = false }
        composeRule.waitForIdle()

        val inactiveBadge = composeRule.onNodeWithTag("floater_elbow_badge_radar").assertIsDisplayed().fetchSemanticsNode()
        assertEquals("SYS", inactiveBadge.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(inactiveBadge.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        assertTrue(inactiveBadge.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty())
        assertEquals(0, composeRule.onAllNodesWithText("SYS", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideRailSixSlotProjection_projectsOffRailAndDockedSelectionsOntoMoreAndFriends() {
        var selected by mutableStateOf(NavDestination.GROUPS)
        var docked by mutableStateOf<NavDestination?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = true,
                            selected = selected,
                            onSelect = { selected = it },
                            railItems = NavDestination.PRIMARY_ITEMS,
                            dockedDestination = docked,
                        ),
                    ) {
                        Text("Wide rail content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Off-rail GROUPS projects onto More on the 6-slot wide rail.
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").assertIsSelected()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").assertIsNotSelected()

        // RADAR projects onto Friends when Friends is visible on the wide rail.
        composeRule.runOnUiThread { selected = NavDestination.RADAR }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").assertIsSelected()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").assertIsNotSelected()

        // Split-cockpit docked off-rail destination highlights both primary and More.
        composeRule.runOnUiThread {
            selected = NavDestination.WORLD
            docked = NavDestination.OUTFITS
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").assertIsSelected()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").assertIsSelected()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").assertIsNotSelected()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideTaskbarAndStartOrb_projectOffRailSelectionOntoStartForWin95AndFrutigerAero() {
        var useAero by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.GROUPS)

        composeRule.setContent {
            val packKey = if (useAero) "frutiger_aero" else "win95"
            val chrome = if (useAero) NavChrome.FRUTIGER_AERO else NavChrome.WIN95_CLASSIC
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey(packKey)) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = chrome,
                        state = makeState(
                            isWide = true,
                            selected = selected,
                            onSelect = { selected = it },
                            railItems = NavDestination.PRIMARY_ITEMS,
                        ),
                    ) {
                        Text("Classic taskbar content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Win95 wide taskbar projects off-rail GROUPS onto the Start button.
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsSelected()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").assertIsNotSelected()

        // Frutiger Aero wide rail projects off-rail OUTFITS onto the Start orb.
        composeRule.runOnUiThread {
            useAero = true
            selected = NavDestination.OUTFITS
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertIsSelected()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").assertIsNotSelected()
    }
}
