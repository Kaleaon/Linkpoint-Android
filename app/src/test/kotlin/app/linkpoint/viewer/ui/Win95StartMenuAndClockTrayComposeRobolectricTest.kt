package app.linkpoint.viewer.ui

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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Win95StartMenuAndClockTrayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeWin95State(
        isWide: Boolean,
        viewportWidthDp: Dp,
        selectedDestination: NavDestination = NavDestination.WORLD,
        onSelectDestination: (NavDestination) -> Unit = {},
        onOpenAppearance: () -> Unit = {},
        onOpenBalance: () -> Unit = {},
        onOpenMyProfile: () -> Unit = {},
        onLogout: () -> Unit = {},
        destinationBadges: Map<NavDestination, Int> = emptyMap(),
        desktopChrome: DesktopChromeState = DesktopChromeState(enabled = false, clockText = "14:25"),
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$ 2,500",
        isWide = isWide,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        destinationBadges = destinationBadges,
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = onOpenMyProfile,
        onOpenAppearance = onOpenAppearance,
        onLogout = onLogout,
        selectedDestination = selectedDestination,
        onSelectDestination = onSelectDestination,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor("win95"),
        telemetry = ShellTelemetrySummary(
            fps = 60,
            simStatus = "SIM OK",
            regionName = "Ahern",
            regionMaturity = "G",
            connectionState = ConnectionState.CONNECTED,
        ),
        desktopChrome = desktopChrome,
        splitMode = if (isWide && desktopChrome.enabled) {
            SplitCockpitMode.DESKTOP_FLOATERS
        } else {
            SplitCockpitMode.NONE
        },
    )

    private fun bevelOnTag(tag: String): Bevel3DFrameElement {
        val bevels = composeRule.onNodeWithTag(tag)
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Expected exactly one Bevel3DFrameElement on $tag", 1, bevels.size)
        return bevels.single()
    }

    private fun assertInsetInsideBounds(
        tag: String,
        outerBounds: DpRect,
        minInset: Dp = 4.dp,
    ) {
        val node = composeRule.onNodeWithTag(tag)
        val _ = node.assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected $tag left (${bounds.left}) >= outer left + $minInset (${outerBounds.left + minInset})",
            bounds.left >= outerBounds.left + minInset - 0.5.dp,
        )
        assertTrue(
            "Expected $tag right (${bounds.right}) <= outer right - $minInset (${outerBounds.right - minInset})",
            bounds.right <= outerBounds.right - minInset + 0.5.dp,
        )
        assertTrue(
            "Expected $tag top (${bounds.top}) >= outer top + $minInset (${outerBounds.top + minInset})",
            bounds.top >= outerBounds.top + minInset - 0.5.dp,
        )
        assertTrue(
            "Expected $tag bottom (${bounds.bottom}) <= outer bottom - $minInset (${outerBounds.bottom - minInset})",
            bounds.bottom <= outerBounds.bottom - minInset + 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun classicWin95Shell_startMenuOpensSunkenTriggersAllActionsAndShowsWideClockTray() {
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var appearanceClicks = 0
        var balanceClicks = 0
        var profileClicks = 0
        var logoutClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    Win95ClassicShell(
                        state = makeWin95State(
                            isWide = true,
                            viewportWidthDp = 1024.dp,
                            selectedDestination = selectedDestination,
                            onSelectDestination = { selectedDestination = it },
                            onOpenAppearance = { appearanceClicks++ },
                            onOpenBalance = { balanceClicks++ },
                            onOpenMyProfile = { profileClicks++ },
                            onLogout = { logoutClicks++ },
                            destinationBadges = mapOf(NavDestination.CHAT to 3),
                            desktopChrome = DesktopChromeState(enabled = false, clockText = "14:25"),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collapsedLabel = app.getString(R.string.a11y_state_collapsed)
        val expandedLabel = app.getString(R.string.a11y_state_expanded)
        val expectedChatUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 3, 3)

        // Wide ClassicWin95Shell mounts sunken clock tray at trailing edge inside 4dp bevel inset
        val taskbarBounds = composeRule.onNodeWithTag("shell_win95_taskbar").getUnclippedBoundsInRoot()
        assertInsetInsideBounds("win95_taskbar_clock_tray", taskbarBounds)
        val trayBevel = bevelOnTag("win95_taskbar_clock_tray")
        assertTrue("Win95 taskbar clock tray must be sunken", trayBevel.sunken)
        val _ = composeRule.onNodeWithTag("win95_taskbar_clock_text", useUnmergedTree = true).assertTextContains("14:25")
        val _ = composeRule.onNodeWithTag("win95_taskbar_tray_unread", useUnmergedTree = true).assertIsDisplayed()
        val trayUnreadNode = composeRule.onNodeWithTag("win95_taskbar_tray_unread", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(listOf(expectedChatUnread), trayUnreadNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertNull("Tray unread semantics must replace bare digits", trayUnreadNode.config.getOrNull(SemanticsProperties.Text))

        // Start button starts raised, collapsed, and popup closed
        assertFalse("Idle Start button must be raised", bevelOnTag("win95_start_button").sunken)
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsNotSelected()
        val collapsedStartNode = composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode()
        assertEquals(Role.Button, collapsedStartNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(collapsedLabel, collapsedStartNode.config.getOrNull(SemanticsProperties.StateDescription))
        composeRule.onNodeWithTag("win95_start_menu_popup").assertDoesNotExist()

        // Clicking Start opens beveled popup with vertical branding sidebar and sinks Start button
        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_popup").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_start_menu_sidebar").assertIsDisplayed()
        assertTrue("Open Start button must sink", bevelOnTag("win95_start_button").sunken)
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsSelected()
        val expandedStartNode = composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode()
        assertEquals(expandedLabel, expandedStartNode.config.getOrNull(SemanticsProperties.StateDescription))
        val popupBevel = bevelOnTag("win95_start_menu_popup")
        assertTrue("Start menu popup must use double bevel", popupBevel.doubleBevel)
        assertFalse("Start menu popup must be raised", popupBevel.sunken)

        // Destination rows are grouped with SelectableGroup, expose Selected, and use ShellTabBadge
        val destinationsGroupNode = composeRule.onNodeWithTag("win95_start_menu_destinations_group").fetchSemanticsNode()
        assertNotNull(
            "Start menu destination rows must expose SelectableGroup semantics",
            destinationsGroupNode.config.getOrNull(SemanticsProperties.SelectableGroup),
        )
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_world").assertIsSelected()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_chat").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").assertIsNotSelected()
        val chatMenuItemNode = composeRule.onNodeWithTag("win95_start_menu_item_chat").fetchSemanticsNode()
        assertEquals(expectedChatUnread, chatMenuItemNode.config.getOrNull(SemanticsProperties.StateDescription))
        assertFalse(
            "Start menu item text must not include raw badge digit '3'",
            chatMenuItemNode.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "3" },
        )
        val _ = composeRule.onNodeWithTag("win95_start_menu_badge_chat", useUnmergedTree = true).assertExists()
        for (utilityTag in listOf(
            "win95_start_menu_item_appearance",
            "win95_start_menu_item_balance",
            "win95_start_menu_item_profile",
            "win95_start_menu_item_logout",
        )) {
            val utilityNode = composeRule.onNodeWithTag(utilityTag).fetchSemanticsNode()
            assertNull(
                "Utility action $utilityTag must not expose Selected semantics",
                utilityNode.config.getOrNull(SemanticsProperties.Selected),
            )
        }

        // All Start menu items preserve >= 48dp minimum touch targets
        for (tag in listOf(
            "win95_start_menu_item_world",
            "win95_start_menu_item_chat",
            "win95_start_menu_item_more",
            "win95_start_menu_item_appearance",
            "win95_start_menu_item_balance",
            "win95_start_menu_item_profile",
            "win95_start_menu_item_logout",
        )) {
            val itemNode = composeRule.onNodeWithTag(tag)
            val _ = itemNode.assertWidthIsAtLeast(48.dp)
            val _ = itemNode.assertHeightIsAtLeast(48.dp)
        }

        // Selecting More hub runs onSelectDestination(MORE), closes popup, and keeps Start selected + collapsed
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selectedDestination)
        composeRule.onNodeWithTag("win95_start_menu_popup").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsSelected()
        assertEquals(
            collapsedLabel,
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Re-open and verify account actions
        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_appearance").performClick()
        composeRule.waitForIdle()
        assertEquals(1, appearanceClicks)
        composeRule.onNodeWithTag("win95_start_menu_popup").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_balance").performClick()
        composeRule.waitForIdle()
        assertEquals(1, balanceClicks)
        composeRule.onNodeWithTag("win95_start_menu_popup").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_profile").performClick()
        composeRule.waitForIdle()
        assertEquals(1, profileClicks)
        composeRule.onNodeWithTag("win95_start_menu_popup").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_logout").performClick()
        composeRule.waitForIdle()
        assertEquals(1, logoutClicks)
        composeRule.onNodeWithTag("win95_start_menu_popup").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopModeWin95_showsBottomClockTrayHidesTopBarClockAndDismissesStartMenuOnEscape() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeWin95State(
                            isWide = true,
                            viewportWidthDp = 1024.dp,
                            destinationBadges = mapOf(NavDestination.CHAT to 2),
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = defaultDesktopFloaters(),
                                clockText = "14:25",
                            ),
                        ),
                    ) {
                        Text("Win95 Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collapsedLabel = app.getString(R.string.a11y_state_collapsed)
        val expandedLabel = app.getString(R.string.a11y_state_expanded)
        val expectedTrayUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 2, 2)

        // Top menu bar hides duplicate clock while retaining balance, region, FPS, and Theme Studio
        composeRule.onNodeWithTag("desktop_status_clock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_region").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_fps").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()

        // Bottom taskbar mounts recessed clock tray inside 4dp bevel inset while keeping pills & dock visible
        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        assertInsetInsideBounds("win95_taskbar_clock_tray", taskbarBounds)
        assertTrue("Desktop taskbar clock tray must be sunken", bevelOnTag("win95_taskbar_clock_tray").sunken)
        val _ = composeRule.onNodeWithTag("win95_taskbar_clock_text", useUnmergedTree = true).assertTextContains("14:25")
        val desktopTrayUnreadNode = composeRule.onNodeWithTag("win95_taskbar_tray_unread", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(listOf(expectedTrayUnread), desktopTrayUnreadNode.config.getOrNull(SemanticsProperties.ContentDescription))
        val _ = composeRule.onNodeWithTag("desktop_taskbar_floater_pills").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").assertIsDisplayed()

        // Open Start menu and dismiss via Escape key
        assertEquals(
            collapsedLabel,
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_popup").assertIsDisplayed()
        assertTrue("Start button must sink while popup is open", bevelOnTag("win95_start_button").sunken)
        assertEquals(
            expandedLabel,
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val _ = composeRule.onNodeWithTag("win95_start_menu_popup").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("win95_start_menu_popup").assertDoesNotExist()
        assertFalse("Start button must return to raised after Escape dismissal", bevelOnTag("win95_start_button").sunken)
        assertEquals(
            collapsedLabel,
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp", fontScale = 2.0f)
    fun compactPhone320dpAt2xFontScale_hidesClockTrayAndConstrainsStartMenuPopupToViewport() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 320.dp, height = 533.dp)) {
                    Win95ClassicShell(
                        state = makeWin95State(
                            isWide = false,
                            viewportWidthDp = 320.dp,
                            desktopChrome = DesktopChromeState(enabled = false, clockText = "14:25"),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Compact phone omits trailing clock tray so navigation tabs keep full touch targets
        composeRule.onNodeWithTag("win95_taskbar_clock_tray").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        // Start menu popup constrains width and height within 320x533 viewport even at 2.0x font scale
        val startNode = composeRule.onNodeWithTag("win95_start_button")
        val _ = startNode.assertIsDisplayed()
        val _ = startNode.performClick()
        composeRule.waitForIdle()
        val _ = startNode.assertIsSelected()
        val popupBounds = composeRule.onNodeWithTag("win95_start_menu_popup").getUnclippedBoundsInRoot()
        assertTrue("Start menu width (${popupBounds.width}) must fit 320dp viewport", popupBounds.width <= 320.dp)
        assertTrue("Start menu height (${popupBounds.height}) must fit 533dp viewport", popupBounds.height <= 533.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWin95DesktopThemes_keepTopBarClockAndOmitWin95ClockTray() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("mac_aqua"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.MAC_AQUA,
                        state = makeWin95State(
                            isWide = true,
                            viewportWidthDp = 1024.dp,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = defaultDesktopFloaters(),
                                clockText = "14:25",
                            ),
                        ),
                    ) {
                        Text("Mac Aqua Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_status_clock").assertIsDisplayed().assertTextContains("14:25")
        composeRule.onNodeWithTag("win95_taskbar_clock_tray").assertDoesNotExist()
    }

    @Test
    fun tabletop720x800_clampsStartMenuBelowHorizontalHingeAndPreservesScroll() {
        RuntimeEnvironment.setQualifiers("w720dp-h800dp-port")
        verifyTabletopStartMenuClamping(viewportWidthDp = 720, viewportHeightDp = 800, hingeHeightDp = 16f)
    }

    @Test
    fun tabletop800x720_clampsStartMenuBelowHorizontalHingeAndPreservesScroll() {
        RuntimeEnvironment.setQualifiers("w800dp-h720dp-land")
        verifyTabletopStartMenuClamping(viewportWidthDp = 800, viewportHeightDp = 720, hingeHeightDp = 16f)
    }

    private fun verifyTabletopStartMenuClamping(
        viewportWidthDp: Int,
        viewportHeightDp: Int,
        hingeHeightDp: Float,
    ) {
        val hingeTopDp = viewportHeightDp * 0.5f - hingeHeightDp * 0.5f
        val hingeBottomDp = viewportHeightDp * 0.5f + hingeHeightDp * 0.5f
        var logoutClicks = 0

        composeRule.setContent {
            val density = LocalDensity.current.density
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = (hingeTopDp * density).toInt(),
                    right = (viewportWidthDp * density).toInt(),
                    bottom = (hingeBottomDp * density).toInt(),
                ),
            )
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(
                    palette = Palettes.byKey("win95_classic"),
                    layout = LayoutPacks.WIN95,
                ) {
                    Box(Modifier.size(width = viewportWidthDp.dp, height = viewportHeightDp.dp)) {
                        Win95ClassicShell(
                            state = makeWin95State(
                                isWide = false,
                                viewportWidthDp = viewportWidthDp.dp,
                                onLogout = { logoutClicks++ },
                                desktopChrome = DesktopChromeState(enabled = false, clockText = "14:25"),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val startNode = composeRule.onNodeWithTag("win95_start_button")
        val _ = startNode.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val startBounds = startNode.getUnclippedBoundsInRoot()
        val _ = startNode.performClick()
        composeRule.waitForIdle()

        val popupNode = composeRule.onNodeWithTag("win95_start_menu_popup")
        val _ = popupNode.assertIsDisplayed()
        val popupBounds = popupNode.getUnclippedBoundsInRoot()
        val popupTopInHostDp = startBounds.top.value - popupBounds.height.value
        assertTrue(
            "Tabletop ${viewportWidthDp}x${viewportHeightDp}dp Start menu top (${popupTopInHostDp}dp; startTop=${startBounds.top}, popupHeight=${popupBounds.height}) must stay at or below hinge bottom (${hingeBottomDp}dp)",
            popupTopInHostDp >= hingeBottomDp - 1.5f,
        )

        // All 9 items remain reachable by vertical scroll and preserve >= 48dp touch targets
        val logoutItem = composeRule.onNodeWithTag("win95_start_menu_item_logout")
        val _ = logoutItem.performScrollTo()
        composeRule.waitForIdle()
        val _ = logoutItem.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = logoutItem.performClick()
        composeRule.waitForIdle()
        assertEquals(1, logoutClicks)
        composeRule.onNodeWithTag("win95_start_menu_popup").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun narrowBook600dpLtr_16dpHinge_clampsStartMenuInsideLeadingPane() {
        verifyNarrowBookStartMenuClamping(
            viewportWidthDp = 600,
            viewportHeightDp = 800,
            hingeWidthDp = 16f,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun narrowBook600dpRtl_32dpHinge_clampsStartMenuInsideLeadingPane() {
        verifyNarrowBookStartMenuClamping(
            viewportWidthDp = 600,
            viewportHeightDp = 800,
            hingeWidthDp = 32f,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    private fun verifyNarrowBookStartMenuClamping(
        viewportWidthDp: Int,
        viewportHeightDp: Int,
        hingeWidthDp: Float,
        layoutDirection: LayoutDirection,
    ) {
        val hingeLeftDp = viewportWidthDp * 0.5f - hingeWidthDp * 0.5f
        val hingeRightDp = viewportWidthDp * 0.5f + hingeWidthDp * 0.5f
        val leadingPaneWidthDp = if (layoutDirection == LayoutDirection.Ltr) {
            hingeLeftDp
        } else {
            viewportWidthDp - hingeRightDp
        }

        composeRule.setContent {
            val density = LocalDensity.current.density
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = (hingeLeftDp * density).toInt(),
                    top = 0,
                    right = (hingeRightDp * density).toInt(),
                    bottom = (viewportHeightDp * density).toInt(),
                ),
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("win95_classic"),
                    layout = LayoutPacks.WIN95,
                ) {
                    Box(Modifier.size(width = viewportWidthDp.dp, height = viewportHeightDp.dp)) {
                        Win95ClassicShell(
                            state = makeWin95State(
                                isWide = false,
                                viewportWidthDp = viewportWidthDp.dp,
                                desktopChrome = DesktopChromeState(enabled = false, clockText = "14:25"),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val startNode = composeRule.onNodeWithTag("win95_start_button")
        val _ = startNode.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val startBounds = startNode.getUnclippedBoundsInRoot()
        val _ = startNode.performClick()
        composeRule.waitForIdle()

        val popupNode = composeRule.onNodeWithTag("win95_start_menu_popup")
        val _ = popupNode.assertIsDisplayed()
        val popupBounds = popupNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Book ${viewportWidthDp}dp ($layoutDirection, hinge=${hingeWidthDp}dp) Start menu width (${popupBounds.width}) must stay within leading pane (${leadingPaneWidthDp}dp)",
            popupBounds.width.value <= leadingPaneWidthDp + 0.5f,
        )
        if (layoutDirection == LayoutDirection.Ltr) {
            val popupRightInHostDp = startBounds.left.value + popupBounds.width.value
            assertTrue(
                "Book ${viewportWidthDp}dp LTR Start menu right (${popupRightInHostDp}dp) must stay clear of hinge left (${hingeLeftDp}dp)",
                popupRightInHostDp <= hingeLeftDp + 1.5f,
            )
        } else {
            val popupLeftInHostDp = startBounds.right.value - popupBounds.width.value
            assertTrue(
                "Book ${viewportWidthDp}dp RTL Start menu left (${popupLeftInHostDp}dp) must stay clear of hinge right (${hingeRightDp}dp)",
                popupLeftInHostDp >= hingeRightDp - 1.5f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun win95StartButtonMenuAndClockTray_preserveFullPluralUnreadSemanticsAbove99() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collapsedLabel = app.getString(R.string.a11y_state_collapsed)
        val expandedLabel = app.getString(R.string.a11y_state_expanded)
        val expectedMoreUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 120, 120)
        val expectedChatUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 105, 105)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    Win95ClassicShell(
                        state = makeWin95State(
                            isWide = true,
                            viewportWidthDp = 1024.dp,
                            selectedDestination = NavDestination.MORE,
                            destinationBadges = mapOf(
                                NavDestination.CHAT to 105,
                                NavDestination.MORE to 120,
                            ),
                            desktopChrome = DesktopChromeState(enabled = false, clockText = "14:25"),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Active MORE with closed popup stays selected + collapsed with full 120 unread semantics
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsSelected()
        assertEquals(
            "$collapsedLabel, $expectedMoreUnread",
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        // Clock tray announces full 120 unread semantics instead of bare "99+"
        val trayUnreadNode = composeRule.onNodeWithTag("win95_taskbar_tray_unread", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(listOf(expectedMoreUnread), trayUnreadNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertNull(trayUnreadNode.config.getOrNull(SemanticsProperties.Text))

        // Opening Start menu flips StateDescription to expanded + unread and mounts distinct popup badges
        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "$expandedLabel, $expectedMoreUnread",
            composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = composeRule.onNodeWithTag("nav_tab_badge_chat", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("win95_start_menu_badge_chat", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("win95_start_menu_badge_more", useUnmergedTree = true).assertExists()

        val chatMenuNode = composeRule.onNodeWithTag("win95_start_menu_item_chat").fetchSemanticsNode()
        assertEquals(expectedChatUnread, chatMenuNode.config.getOrNull(SemanticsProperties.StateDescription))
        assertFalse(
            "Start menu chat item must not merge visual '99+' text",
            chatMenuNode.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "99+" },
        )
        val moreMenuNode = composeRule.onNodeWithTag("win95_start_menu_item_more").fetchSemanticsNode()
        assertEquals(expectedMoreUnread, moreMenuNode.config.getOrNull(SemanticsProperties.StateDescription))
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").assertIsSelected()
    }
}
