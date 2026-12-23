package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.buildDesktopKeyboardShortcutGroups
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class DesktopChromeComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeDesktopState(
        isWide: Boolean = true,
        selectedDestination: NavDestination = NavDestination.WORLD,
        onSelectDestination: (NavDestination) -> Unit = {},
        desktopChrome: DesktopChromeState = DesktopChromeState(enabled = true, clockText = "14:25"),
        onOpenBalance: () -> Unit = {},
        onOpenAppearance: () -> Unit = {},
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 2,500",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = {},
        onOpenAppearance = onOpenAppearance,
        onLogout = {},
        selectedDestination = selectedDestination,
        onSelectDestination = onSelectDestination,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        telemetry = ShellTelemetrySummary(
            fps = 60,
            simStatus = "SIM OK",
            regionName = "Ahern",
            regionMaturity = "G",
            connectionState = ConnectionState.CONNECTED,
        ),
        desktopChrome = desktopChrome,
    )

    @Test
    fun desktopWorkspaceShell_renders32dpMenuBarAnd40dpTaskbarWithLiveTelemetry() {
        var balanceClicks = 0
        var themeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(
                            onOpenBalance = { balanceClicks++ },
                            onOpenAppearance = { themeClicks++ },
                        ),
                    ) {
                        Text("3D World Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        assertEquals(32f, menuBounds.height.value, 1f)
        assertEquals(40f, taskbarBounds.height.value, 1f)

        // All 6 menus exist
        DesktopMenuId.entries.forEach { menu ->
            val _ = composeRule.onNodeWithTag("desktop_menu_header_${menu.testTagKey}").assertIsDisplayed()
        }

        // Trailing status strip displays L$, region + maturity, FPS, clock, and theme trigger
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertTextContains("L$ 2,500")
        val _ = composeRule.onNodeWithTag("desktop_status_region").assertTextContains("Ahern [G]")
        val _ = composeRule.onNodeWithTag("desktop_status_fps").assertTextContains("60 FPS")
        val _ = composeRule.onNodeWithTag("desktop_status_clock").assertTextContains("14:25")

        // Non-Win95 layout packs must NOT render win95_start_button
        composeRule.onNodeWithTag("win95_start_button").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("desktop_status_balance").performClick()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").performClick()
        assertEquals(1, balanceClicks)
        assertEquals(1, themeClicks)
    }

    @Test
    fun desktopMenuBar_viewMenuShowsDynamic20FloaterCheckmarksAndTogglesFloater() {
        val toggled = mutableListOf<String>()
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                                onToggleFloater = { toggled += it },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()

        val dropdownBounds = composeRule.onNodeWithTag("desktop_menu_dropdown_view").getUnclippedBoundsInRoot()
        assertTrue(
            "Dropdown width must be at least 216.dp, got ${dropdownBounds.width}",
            dropdownBounds.width >= 216.dp,
        )

        val itemBounds = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").getUnclippedBoundsInRoot()
        assertTrue(
            "Dropdown item height must be at least 32.dp, got ${itemBounds.height}",
            itemBounds.height >= 32.dp,
        )

        val _ = composeRule
            .onNodeWithTag("desktop_menu_check_view_floater_inventory", useUnmergedTree = true)
            .assertExists()
        composeRule
            .onNodeWithTag("desktop_menu_check_view_floater_radar", useUnmergedTree = true)
            .assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").performClick()
        assertEquals(listOf("inventory"), toggled)
    }

    @Test
    fun desktopTaskbar_supportsNearbyChatFloaterPillsCamHudAndEightDefaultDockButtons() {
        val sentMessages = mutableListOf<String>()
        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        var camHudActive by mutableStateOf(false)

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "friends" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                                camHudActive = camHudActive,
                                onSendNearbyChat = { sentMessages += it },
                                onFloaterPillClick = { clickedPills += it },
                                onToggleCamHud = { camHudActive = !camHudActive },
                                onDockButtonClick = { clickedDockButtons += it },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Inline Nearby Chat form dimensions (260dp..340dp wide, 26dp high)
        val chatFormBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        assertTrue(
            "Chat form width must be in 260..340dp, got ${chatFormBounds.width}",
            chatFormBounds.width in 260.dp..340.dp,
        )
        assertEquals(26f, chatFormBounds.height.value, 1f)

        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Hello Ahern")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        assertEquals(listOf("Hello Ahern"), sentMessages)

        // Floater pills (active, unfocused, minimized)
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_friends_unfocused").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performClick()
        assertEquals(listOf("inventory", "friends", "radar"), clickedPills)

        // CAM HUD toggle
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        assertTrue(camHudActive)

        // All 8 default dock buttons exist and fire callbacks
        DesktopDockButtonId.DEFAULT_DOCK_IDS.forEach { id ->
            val _ = composeRule.onNodeWithTag("desktop_dock_btn_${id.id}").performClick()
        }
        assertEquals(DesktopDockButtonId.DEFAULT_DOCK_IDS, clickedDockButtons)
    }

    @Test
    fun win95ClassicShell_rendersInteractiveMenusAndDesktopTaskbarInDesktopMode() {
        val actions = mutableListOf<DesktopMenuAction>()
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        val floaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            selectedDestination = selectedDestination,
                            onSelectDestination = { selectedDestination = it },
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                                onMenuAction = { actions += it },
                            ),
                        ),
                    ) {
                        Text("Win95 Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsDisplayed()

        // Start button satisfies 48dp touch target, focus ring traversal, and selects MORE
        val startBounds = composeRule.onNodeWithTag("win95_start_button").getUnclippedBoundsInRoot()
        assertTrue("win95_start_button width ${startBounds.width} >= 48.dp", startBounds.width >= 47.5.dp)
        assertTrue("win95_start_button height ${startBounds.height} >= 48.dp", startBounds.height >= 47.5.dp)
        val _ = composeRule.onNodeWithTag("win95_start_button").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsFocused()

        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selectedDestination)

        // Menu headers and taskbar controls support keyboard focus traversal
        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_world").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_world_teleport_home").performClick()
        assertEquals(listOf(DesktopMenuAction.TeleportHome), actions)
    }

    @Test
    @Config(qualifiers = "+de")
    fun desktopChrome_rendersLocalizedMenuAndDockLabelsFromStringResources() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(enabled = true),
                        ),
                    ) {
                        Text("Win95 Localized Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // German menu headers loaded from values-de/strings_shell.xml
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertTextContains("Datei")
        val _ = composeRule.onNodeWithTag("desktop_menu_header_edit").assertTextContains("Bearbeiten")
        val _ = composeRule.onNodeWithTag("desktop_menu_header_build").assertTextContains("Bauen")

        // German dock button labels loaded from values-de/strings_shell.xml
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").assertTextContains("FLUG")
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_home").assertTextContains("HEIM")

        // Open World menu and verify German menu item label
        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_world_teleport_home")
            .assertTextContains("Nach Hause teleportieren")
    }

    @Test
    fun desktopTaskbar_supportsCustomLeadingContentSlot() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(),
                        leadingContent = {
                            Text("Custom", modifier = Modifier.testTag("custom_taskbar_leading"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("custom_taskbar_leading").assertIsDisplayed()
        composeRule.onNodeWithTag("win95_start_button").assertDoesNotExist()
    }

    @Test
    fun win95ClassicShell_preservesLegacyChromeWhenDesktopModeDisabled() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 412.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = false,
                            desktopChrome = DesktopChromeState(enabled = false),
                        ),
                    ) {
                        Text("Win95 Narrow Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_menu_buttons_row").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar").assertDoesNotExist()
    }

    @Test
    fun buildDesktopKeyboardShortcutGroups_registersDesktopMenuBuildAndFloaterGroups() {
        val groups = buildDesktopKeyboardShortcutGroups()
        assertEquals(
            listOf("Desktop Menu", "Build Mode", "Floaters & Windows"),
            groups.map { it.label.toString() },
        )
        assertTrue(groups.all { it.items.isNotEmpty() })
    }
}
