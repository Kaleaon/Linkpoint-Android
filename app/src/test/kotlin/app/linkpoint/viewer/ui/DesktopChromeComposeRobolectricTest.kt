package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.buildDesktopKeyboardShortcutGroups
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.DesktopCornerStyle
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h768dp-land")
class DesktopChromeComposeRobolectricTest : DesktopChromeComposeRobolectricTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val expectedAdaptation = requireNotNull(Palettes.ALL.first().desktopAdaptation)
        assertTrue(
            "Menu bar height (${menuBounds.height}) must be >= adaptation height (${expectedAdaptation.menuBar.height})",
            menuBounds.height >= expectedAdaptation.menuBar.height - 1.dp,
        )
        assertTrue(
            "Taskbar height (${taskbarBounds.height}) must be >= adaptation height (${expectedAdaptation.taskbar.height})",
            taskbarBounds.height >= expectedAdaptation.taskbar.height - 1.dp,
        )

        // All 7 menus exist
        assertEquals(7, DesktopMenuId.entries.size)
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
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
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

        // Inline Nearby Chat form dimensions (260dp..340dp wide, >= 48dp high)
        val chatFormBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        assertTrue(
            "Chat form width must be in 260..340dp, got ${chatFormBounds.width}",
            chatFormBounds.width in 260.dp..340.dp,
        )
        assertEquals(48f, chatFormBounds.height.value, 1f)

        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Hello Ahern")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        assertEquals(listOf("Hello Ahern"), sentMessages)

        // Floater pills (active, unfocused, minimized)
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_friends_unfocused").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performScrollTo().performClick()
        assertEquals(listOf("inventory", "friends", "radar"), clickedPills)

        // CAM HUD toggle
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        assertTrue(camHudActive)

        // All 8 default dock buttons exist, expose localized contentDescription, and fire callbacks
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        DesktopDockButtonId.DEFAULT_DOCK_IDS.forEach { id ->
            val _ = composeRule.onNodeWithTag("desktop_dock_btn_${id.id}")
                .performScrollTo()
                .assertContentDescriptionEquals(appContext.getString(id.contentDescriptionRes))
                .performClick()
        }
        assertEquals(DesktopDockButtonId.DEFAULT_DOCK_IDS, clickedDockButtons)
    }

    @Test
    fun win95ClassicShell_rendersInteractiveMenusAndDesktopTaskbarInDesktopMode() {
        val actions = mutableListOf<DesktopMenuAction>()
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var inputModeManager: InputModeManager? = null
        val floaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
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

        // Start button satisfies 48dp touch target, 2dp double bevel, focus ring traversal, and selects MORE
        val startNode = composeRule.onNodeWithTag("win95_start_button")
        val startBounds = startNode.getUnclippedBoundsInRoot()
        assertTrue("win95_start_button width ${startBounds.width} >= 48.dp", startBounds.width >= 47.5.dp)
        assertTrue("win95_start_button height ${startBounds.height} >= 48.dp", startBounds.height >= 47.5.dp)
        val _ = startNode.assertIsNotSelected()
        val startIdleBevels = startNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("win95_start_button must apply exactly one Bevel3DFrameElement", 1, startIdleBevels.size)
        assertEquals("win95_start_button bevel thickness must be 2dp", 2.dp, startIdleBevels.single().strokeWidth)
        assertTrue("win95_start_button must use doubleBevel", startIdleBevels.single().doubleBevel)
        assertFalse("Unselected win95_start_button bevel must be raised", startIdleBevels.single().sunken)

        composeRule.runOnIdle {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
        }
        val _ = startNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = startNode.assertIsFocused()

        val _ = startNode.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_popup").assertIsDisplayed()
        val _ = startNode.assertIsSelected()
        val startSelectedBevels = startNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Selected win95_start_button must apply exactly one Bevel3DFrameElement", 1, startSelectedBevels.size)
        assertEquals("Selected win95_start_button bevel thickness must be 2dp", 2.dp, startSelectedBevels.single().strokeWidth)
        assertTrue("Selected win95_start_button must use doubleBevel", startSelectedBevels.single().doubleBevel)
        assertTrue("Selected win95_start_button bevel must invert to sunken", startSelectedBevels.single().sunken)

        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selectedDestination)
        val _ = startNode.assertIsSelected()

        val sayBevels = composeRule.onNodeWithTag("desktop_taskbar_chat_say")
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Win95 SAY button must apply exactly one Bevel3DFrameElement", 1, sayBevels.size)
        assertEquals("Win95 SAY button bevel thickness must be 2dp", 2.dp, sayBevels.single().strokeWidth)
        assertTrue("Win95 SAY button must use doubleBevel", sayBevels.single().doubleBevel)
        assertFalse("Win95 SAY button bevel must be raised", sayBevels.single().sunken)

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

        // German menu headers loaded from values-de/strings_shell.xml (case-insensitive to respect DesktopAdaptation.menuBar.textTransform)
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertTextContains("Datei", ignoreCase = true)
        val _ = composeRule.onNodeWithTag("desktop_menu_header_edit").assertTextContains("Bearbeiten", ignoreCase = true)
        val _ = composeRule.onNodeWithTag("desktop_menu_header_build").assertTextContains("Bauen", ignoreCase = true)

        // German dock button labels loaded from values-de/strings_shell.xml
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").assertTextContains("FLUG")
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_sun").assertTextContains("SONNE")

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
    @Config(qualifiers = "w412dp-h915dp-port")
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
        val groups = buildDesktopKeyboardShortcutGroups(ApplicationProvider.getApplicationContext())
        assertEquals(
            listOf("Desktop Menu", "Build Mode", "Floaters & Windows"),
            groups.map { it.label.toString() },
        )
        assertTrue(groups.all { it.items.isNotEmpty() })

        val allItems = groups.flatMap { it.items }.associateBy { it.label.toString() }
        assertEquals(android.view.KeyEvent.KEYCODE_S, allItems["Take Snapshot"]?.keycode)
        assertEquals(
            android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_SHIFT_ON,
            allItems["Take Snapshot"]?.modifiers,
        )
        assertEquals(android.view.KeyEvent.KEYCODE_S, allItems["Sit / Stand"]?.keycode)
        assertEquals(
            android.view.KeyEvent.META_ALT_ON or android.view.KeyEvent.META_SHIFT_ON,
            allItems["Sit / Stand"]?.modifiers,
        )
        assertEquals(android.view.KeyEvent.KEYCODE_F, allItems["Search"]?.keycode)
        assertEquals(android.view.KeyEvent.META_CTRL_ON, allItems["Search"]?.modifiers)
        assertEquals(android.view.KeyEvent.KEYCODE_K, allItems["Command Palette"]?.keycode)
        assertEquals(android.view.KeyEvent.META_CTRL_ON, allItems["Command Palette"]?.modifiers)
        assertEquals(android.view.KeyEvent.KEYCODE_K, allItems["Cycle Side Pane"]?.keycode)
        assertEquals(
            android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_SHIFT_ON,
            allItems["Cycle Side Pane"]?.modifiers,
        )
        assertEquals(android.view.KeyEvent.KEYCODE_TAB, allItems["Cycle Windows & Panes"]?.keycode)
        assertEquals(android.view.KeyEvent.META_CTRL_ON, allItems["Cycle Windows & Panes"]?.modifiers)
        assertEquals(android.view.KeyEvent.KEYCODE_TAB, allItems["Cycle Windows & Panes (Reverse)"]?.keycode)
        assertEquals(
            android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_SHIFT_ON,
            allItems["Cycle Windows & Panes (Reverse)"]?.modifiers,
        )
    }

    @Test
    fun buildDesktopKeyboardShortcutGroups_localizesHeadersAndLabelsForNonEnglishLocale() {
        val baseContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val germanConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(java.util.Locale.GERMAN)
        }
        val germanContext = baseContext.createConfigurationContext(germanConfig)
        val groups = buildDesktopKeyboardShortcutGroups(germanContext)
        assertEquals(
            listOf("Desktop-Menü", "Baumodus", "Floater & Fenster"),
            groups.map { it.label.toString() },
        )
        val allItems = groups.flatMap { it.items }.associateBy { it.label.toString() }
        assertEquals(android.view.KeyEvent.KEYCODE_S, allItems["Schnappschuss aufnehmen"]?.keycode)
        assertEquals(android.view.KeyEvent.KEYCODE_B, allItems["Build-Tools umschalten"]?.keycode)
        assertEquals(android.view.KeyEvent.KEYCODE_S, allItems["Sitzen / Stehen"]?.keycode)
        assertEquals(android.view.KeyEvent.KEYCODE_K, allItems["Befehlspalette"]?.keycode)
        assertEquals(android.view.KeyEvent.KEYCODE_K, allItems["Seitenleiste wechseln"]?.keycode)
    }

    @Test
    fun controlsSettingsScreen_showsDesktopShortcutConflictWarningWhenBoundToReservedChord() {
        val host = testHost()
        val previousConfig = host.worldInput.config.value
        val collidingConfig = app.linkpoint.viewer.input.InputConfig.DEFAULT.withKeyBinding(
            action = app.linkpoint.viewer.input.WorldAction.OPEN_QUICK_MENU,
            chord = app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_F, ctrl = true),
            slot = 0,
        )
        host.updateInputConfig(collidingConfig)
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    ControlsSettingsScreen(host = host)
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("controls_tab_bindings").performClick()
            composeRule.waitForIdle()

            // Trigger a live keyboard capture conflict against Ctrl+Shift+S (Take Snapshot).
            val sitOnGroundPrimary = hasContentDescription("Sit on Ground Primary Key", substring = true)
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(sitOnGroundPrimary)
            composeRule.waitForIdle()
            val _ = composeRule.onNode(sitOnGroundPrimary).performClick()
            composeRule.waitForIdle()
            val listener = host.worldInput.captureListener
            assertTrue("Expected keyboard capture listener to be active", listener != null)
            composeRule.runOnIdle {
                listener?.invoke(
                    app.linkpoint.viewer.input.CapturedInput.Keyboard(
                        app.linkpoint.viewer.input.KeyChord(
                            android.view.KeyEvent.KEYCODE_S,
                            shift = true,
                            ctrl = true,
                        ),
                    ),
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("controls_desktop_conflict_warning")
                .assertIsDisplayed()
                .assertTextContains("Ctrl+Shift+S", substring = true)
                .assertTextContains("Take Snapshot", substring = true)

            // Overwrite / dismiss dialog, then verify inline desktop shortcut conflict warning on OPEN_QUICK_MENU (Ctrl+F -> Search).
            val _ = composeRule.onNodeWithTag("controls_conflict_overwrite").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("bind_desktop_conflict_open_quick_menu"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("bind_desktop_conflict_open_quick_menu")
                .assertIsDisplayed()
                .assertTextContains("Ctrl+F", substring = true)
                .assertTextContains("Search", substring = true)
        } finally {
            host.updateInputConfig(previousConfig)
        }
    }

    @Test
    fun desktopMenuBar_headersExposeExpandableSemanticsAndTelemetryTargetsMeet24dpMinimum() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(state = makeDesktopState())
                }
            }
        }
        composeRule.waitForIdle()

        DesktopMenuId.entries.forEach { menu ->
            val node = composeRule.onNodeWithTag("desktop_menu_header_${menu.testTagKey}")
            val semantics = node.fetchSemanticsNode().config
            assertEquals(Role.Button, semantics.getOrNull(SemanticsProperties.Role))
            assertEquals("Collapsed", semantics.getOrNull(SemanticsProperties.StateDescription))
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("${menu.testTagKey} header width must be >= 48.dp, got ${bounds.width}", bounds.width >= 48.dp)
            assertTrue("${menu.testTagKey} header height must be >= 48.dp, got ${bounds.height}", bounds.height >= 48.dp)
        }

        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Expanded",
            composeRule.onNodeWithTag("desktop_menu_header_view")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            "Collapsed",
            composeRule.onNodeWithTag("desktop_menu_header_file")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription),
        )

        listOf("desktop_status_balance", "desktop_status_theme_trigger").forEach { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val bounds = node.getUnclippedBoundsInRoot()
            assertEquals(Role.Button, node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
            assertTrue("$tag width must be >= 48.dp, got ${bounds.width}", bounds.width >= 48.dp)
            assertTrue("$tag height must be >= 48.dp, got ${bounds.height}", bounds.height >= 48.dp)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_dropdownItemsExposeCheckboxAndButtonRolesAndSyncFocusWithArrowKeys() {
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
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. All 20 View items expose Role.Checkbox and ToggleableState matching visibility.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()

        assertEquals(20, floaters.size)
        floaters.forEach { floater ->
            val itemNode = composeRule.onNodeWithTag("desktop_menu_item_view_floater_${floater.id}")
            val config = itemNode.fetchSemanticsNode().config
            assertEquals(
                "View floater ${floater.id} must expose Role.Checkbox",
                Role.Checkbox,
                config.getOrNull(SemanticsProperties.Role),
            )
            val expectedState = if (floater.isVisibleInViewMenu) ToggleableState.On else ToggleableState.Off
            assertEquals(
                "View floater ${floater.id} toggleableState mismatch",
                expectedState,
                config.getOrNull(SemanticsProperties.ToggleableState),
            )
        }

        // 2. Open File menu and verify action items expose Role.Button and arrow keys move Compose focus.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()

        val uploadNode = composeRule.onNodeWithTag("desktop_menu_item_file_upload")
        val snapshotNode = composeRule.onNodeWithTag("desktop_menu_item_file_snapshot")
        val logoutNode = composeRule.onNodeWithTag("desktop_menu_item_file_logout")

        listOf(uploadNode, snapshotNode, logoutNode).forEach { node ->
            val semanticsNode = node.fetchSemanticsNode()
            assertEquals(Role.Button, semanticsNode.config.getOrNull(SemanticsProperties.Role))
            assertNull(semanticsNode.config.getOrNull(SemanticsProperties.ToggleableState))
            val hasFocusRing = semanticsNode.layoutInfo
                .getModifierInfo()
                .any { it.modifier.javaClass.simpleName == "LinkpointFocusRingElement" }
            assertTrue("Dropdown menu item must attach LinkpointFocusRingElement", hasFocusRing)
        }

        val _ = uploadNode.assertIsFocused()

        val dropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file")
        val _ = dropdown.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = snapshotNode.assertIsFocused()

        val _ = dropdown.performKeyInput { pressKey(Key.MoveEnd) }
        composeRule.waitForIdle()
        val _ = logoutNode.assertIsFocused()

        val _ = dropdown.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        val _ = uploadNode.assertIsFocused()

        val _ = dropdown.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        val _ = logoutNode.assertIsFocused()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_hoverSwitchesOpenMenusSyncsItemFocusAndTabDismissesDropdown() {
        val invokedActions = mutableListOf<DesktopMenuAction>()
        var releaseMenuFocusCount = 0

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
                                floaters = defaultDesktopFloaters(),
                                canUndoBuild = false,
                                canRedoBuild = true,
                                onMenuAction = { invokedActions += it },
                                onReleaseMenuFocus = { releaseMenuFocusCount++ },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Hovering a header while closed does not open its dropdown.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_edit").performMouseInput {
            enter(center)
            exit()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertDoesNotExist()

        // 2. Open File menu, hover Snapshot item, verify Compose focus syncs and Enter activates it.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_file_upload").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_menu_item_file_snapshot").performMouseInput {
            enter(center)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_file_snapshot").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.TakeSnapshot), invokedActions)
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()

        // 3. Re-open File menu and hover Edit header to switch open dropdowns.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_edit").performMouseInput {
            enter(center)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertIsDisplayed()

        // 4. Disabled Edit -> Undo item does not steal focus from Redo when hovered.
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_redo").assertIsFocused()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_undo").performMouseInput {
            enter(center)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_redo").assertIsFocused()

        // 5. Pressing Tab closes the open dropdown and releases menu focus.
        val releaseCountBeforeTab = releaseMenuFocusCount
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_edit").performKeyInput {
            pressKey(Key.Tab)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertDoesNotExist()
        assertEquals(releaseCountBeforeTab + 1, releaseMenuFocusCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopTaskbar_chatInputRetainsLabelAndFocusRingAndControlsExposeStatesAndDescriptions() {
        val sentMessages = mutableListOf<String>()
        var camHudActive by mutableStateOf(false)
        val activeDockIds = setOf(DesktopDockButtonId.FLY, DesktopDockButtonId.INV)
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "friends" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val host = testHost()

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
                                dockButtons = defaultDesktopDockButtons(activeIds = activeDockIds),
                                camHudActive = camHudActive,
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
                                onToggleCamHud = { camHudActive = !camHudActive },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Chat input retains persistent accessible label before & after typing, and form attaches focus ring.
        val chatFormNode = composeRule.onNodeWithTag("desktop_taskbar_chat_form")
        val formHasFocusRing = chatFormNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .any { it.modifier.javaClass.simpleName == "LinkpointFocusRingElement" }
        assertTrue("desktop_taskbar_chat_form must attach LinkpointFocusRingElement", formHasFocusRing)

        val chatInputNode = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        assertEquals(
            listOf("Nearby chat message"),
            chatInputNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val _ = chatInputNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        assertTrue("worldInput.textInputFocused must be true when chat input is focused", host.worldInput.textInputFocused)

        chatInputNode.performTextInput("Hello Ahern")
        composeRule.waitForIdle()
        assertEquals(
            listOf("Nearby chat message"),
            chatInputNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val _ = chatInputNode.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(listOf("Hello Ahern"), sentMessages)

        // 2. Floater pills expose Role.Button, selection state, localized stateDescription, and >= 48.dp targets.
        val activePill = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active")
        assertEquals(Role.Button, activePill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals(true, activePill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        assertEquals("Active window", activePill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        assertTrue(activePill.getUnclippedBoundsInRoot().height >= 48.dp)

        val openPill = composeRule.onNodeWithTag("desktop_floater_pill_friends_unfocused")
        assertEquals(Role.Button, openPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals(false, openPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        assertEquals("Open", openPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))

        val minimizedPill = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized")
        assertEquals(Role.Button, minimizedPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals(false, minimizedPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        assertEquals("Minimized", minimizedPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))

        // 3. CAM HUD exposes full descriptive name, ToggleableState, non-color checkmark when active, and >= 24.dp bounds.
        val camHudNode = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
        assertEquals(
            listOf("Camera HUD controls"),
            camHudNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(Role.Button, camHudNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals(ToggleableState.Off, camHudNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        assertTrue(camHudNode.getUnclippedBoundsInRoot().width >= 48.dp)
        assertTrue(camHudNode.getUnclippedBoundsInRoot().height >= 48.dp)

        val _ = camHudNode.performClick()
        composeRule.waitForIdle()
        assertEquals(ToggleableState.On, camHudNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertExists()

        // 4. All 8 default dock buttons expose their localized contentDescriptionRes, ToggleableState, and non-color cues.
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        DesktopDockButtonId.DEFAULT_DOCK_IDS.forEach { dockId ->
            val btnNode = composeRule.onNodeWithTag("desktop_dock_btn_${dockId.id}")
            val config = btnNode.fetchSemanticsNode().config
            assertEquals(
                "Dock button ${dockId.id} must expose full contentDescription",
                listOf(appContext.getString(dockId.contentDescriptionRes)),
                config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals(Role.Button, config.getOrNull(SemanticsProperties.Role))
            val isActive = dockId in activeDockIds
            assertEquals(
                if (isActive) ToggleableState.On else ToggleableState.Off,
                config.getOrNull(SemanticsProperties.ToggleableState),
            )
            if (isActive) {
                val _ = composeRule.onNodeWithTag("desktop_dock_active_${dockId.id}", useUnmergedTree = true).assertExists()
            } else {
                composeRule.onNodeWithTag("desktop_dock_active_${dockId.id}", useUnmergedTree = true).assertDoesNotExist()
            }
            val bounds = btnNode.getUnclippedBoundsInRoot()
            assertTrue("Dock button ${dockId.id} width must be >= 48.dp", bounds.width >= 48.dp)
            assertTrue("Dock button ${dockId.id} height must be >= 48.dp", bounds.height >= 48.dp)
        }
    }

    @Test
    fun win95ClassicShell_exposesExpandableMenuSemanticsAndMinTargetsInDesktopAndClassicModes() {
        var desktopMode by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = desktopMode,
                            desktopChrome = DesktopChromeState(enabled = desktopMode),
                        ),
                    ) {
                        Text("Win95 Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Desktop mode: DesktopMenuButtonsRow headers are >= 48.dp tall and expose expanded/collapsed semantics.
        val desktopWorldHeader = composeRule.onNodeWithTag("desktop_menu_header_world")
        assertEquals(Role.Button, desktopWorldHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals("Collapsed", desktopWorldHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        val desktopHeaderBounds = desktopWorldHeader.getUnclippedBoundsInRoot()
        assertTrue("Win95 desktop menu header height must be >= 48.dp, got ${desktopHeaderBounds.height}", desktopHeaderBounds.height >= 48.dp)
        val _ = desktopWorldHeader.performClick()
        composeRule.waitForIdle()
        assertEquals("Expanded", desktopWorldHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertEquals(
            listOf(appContext.getString(DesktopDockButtonId.FLY.contentDescriptionRes)),
            composeRule.onNodeWithTag("desktop_dock_btn_fly")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ContentDescription),
        )

        // Classic non-desktop mode: Win95MenuBarStrip headers expose Role.Button and expanded/collapsed stateDescription.
        desktopMode = false
        composeRule.waitForIdle()
        assertFalse(desktopMode)
        val classicFileHeader = composeRule.onNodeWithTag("win95_menu_file")
        assertEquals(Role.Button, classicFileHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals("Collapsed", classicFileHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        val classicBounds = classicFileHeader.getUnclippedBoundsInRoot()
        assertTrue("Win95 classic menu header must be >= 48.dp tall, got ${classicBounds.height}", classicBounds.height >= 48.dp)
        val _ = classicFileHeader.performClick()
        composeRule.waitForIdle()
        assertEquals("Expanded", classicFileHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun winampClassicShell_routesDesktopModeThroughWinampChassisWithBeveledMenuAndTaskbar() {
        testHost().networkMonitor.setOnlineStatus(true)
        val toggledFloaters = mutableListOf<String>()
        val sentMessages = mutableListOf<String>()
        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        var camHudActive by mutableStateOf(false)
        var balanceClicks = 0
        var themeClicks = 0

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.WINAMP,
            ) {
                Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WINAMP_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                camHudActive = camHudActive,
                                onToggleFloater = { toggledFloaters += it },
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
                                onFloaterPillClick = { clickedPills += it },
                                onToggleCamHud = { camHudActive = !camHudActive },
                                onDockButtonClick = { clickedDockButtons += it },
                            ),
                            onOpenBalance = { balanceClicks++ },
                            onOpenAppearance = { themeClicks++ },
                        ),
                    ) {
                        Text("Winamp Desktop 3D World")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Winamp desktop mode routes through DesktopWorkspaceShell with sharp-bevel menu bar and taskbar.
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        assertTrue(
            "Winamp desktop taskbar height must be >= 48.dp, got ${taskbarBounds.height}",
            taskbarBounds.height >= DESKTOP_CHROME_TASKBAR_HEIGHT - 1.dp,
        )
        composeRule.onNodeWithTag("shell_winamp_root").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_titlebar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_led_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_desktop_menu_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("win95_start_button").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_dock").assertDoesNotExist()

        // Duplicate mobile header action icons are absent in DesktopWorkspaceShell.
        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_sound_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_notifications_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_account_hub_button").assertDoesNotExist()

        // Single L$ balance and Theme Studio controls live in the desktop menu telemetry strip.
        composeRule.onAllNodesWithTag("desktop_status_balance").assertCountEquals(1)
        composeRule.onAllNodesWithTag("desktop_status_theme_trigger").assertCountEquals(1)
        val _ = composeRule.onNodeWithTag("desktop_status_balance").performClick()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").performClick()
        assertEquals(1, balanceClicks)
        assertEquals(1, themeClicks)

        // Desktop top chrome stays within a single DesktopMenuBar row (48..54dp at 1x font scale).
        val topBarBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Winamp desktop menu bar must stay within 48..54dp at 1x font scale, got ${topBarBounds.height}",
            topBarBounds.height in 47.dp..54.dp,
        )

        // ThemedDropdownMenu opens from View header with dynamic floater checkmarks.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_view").assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("desktop_menu_check_view_floater_inventory", useUnmergedTree = true)
            .assertExists()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").performClick()
        assertEquals(listOf("inventory"), toggledFloaters)

        // Beveled DesktopTaskbar controls remain fully interactive.
        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Winamp desktop test")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        assertEquals(listOf("Winamp desktop test"), sentMessages)

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performClick()
        assertEquals(listOf("inventory", "radar"), clickedPills)

        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        assertTrue(camHudActive)

        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").performClick()
        assertEquals(listOf(DesktopDockButtonId.FLY), clickedDockButtons)
    }

    @Test
    fun winampClassicShell_compactHeightDesktopModeHidesTitlebarAndKeepsTaskbar() {
        testHost().networkMonitor.setOnlineStatus(true)
        var balanceClicks = 0
        var themeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.WINAMP,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 420.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WINAMP_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            isCompactHeight = true,
                            desktopChrome = DesktopChromeState(enabled = true, clockText = "14:25"),
                            onOpenBalance = { balanceClicks++ },
                            onOpenAppearance = { themeClicks++ },
                        ),
                    ) {
                        Text("Compact Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_winamp_root").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_titlebar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_led_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_desktop_menu_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        composeRule.onNodeWithTag("win95_start_button").assertDoesNotExist()

        composeRule.onAllNodesWithTag("desktop_status_balance").assertCountEquals(1)
        composeRule.onAllNodesWithTag("desktop_status_theme_trigger").assertCountEquals(1)
        val _ = composeRule.onNodeWithTag("desktop_status_balance").performClick()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").performClick()
        assertEquals(1, balanceClicks)
        assertEquals(1, themeClicks)

        val topBarBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact-height Winamp desktop menu bar must stay within 48..54dp at 1x font scale, got ${topBarBounds.height}",
            topBarBounds.height in 47.dp..54.dp,
        )
    }

    @Test
    fun win95ClassicShell_compactHeightDesktopModeRoutesThroughDesktopWorkspaceShell() {
        var balanceClicks = 0
        var themeClicks = 0
        var selectedDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 420.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            isCompactHeight = true,
                            selectedDestination = selectedDestination,
                            onSelectDestination = { selectedDestination = it },
                            desktopChrome = DesktopChromeState(enabled = true, clockText = "14:25"),
                            onOpenBalance = { balanceClicks++ },
                            onOpenAppearance = { themeClicks++ },
                        ),
                    ) {
                        Text("Compact Win95 Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_win95_root").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_top_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_titlebar_icon").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_compact_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selectedDestination)

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").performClick()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").performClick()
        assertEquals(1, balanceClicks)
        assertEquals(1, themeClicks)

        val topBarBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact-height Win95 desktop menu bar must stay within 48..56dp at 1x font scale, got ${topBarBounds.height}",
            topBarBounds.height in 47.dp..56.dp,
        )
    }

    @Test
    fun winampClassicShell_nonDesktopModeKeepsLedStripBalanceAndThemeAndOverflowOptOutsWork() {
        var useOverflowOptOut by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.WINAMP,
            ) {
                if (!useOverflowOptOut) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.WINAMP_CLASSIC,
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(enabled = false, clockText = "14:25"),
                                splitMode = SplitCockpitMode.NONE,
                            ),
                        ) {
                            Text("Winamp Non-Desktop Body")
                        }
                    }
                } else {
                    HeaderActionIcons(
                        state = makeDesktopState(
                            isWide = false,
                            desktopChrome = DesktopChromeState(enabled = false),
                            splitMode = SplitCockpitMode.NONE,
                        ).copy(isUltraCompactWidth = true),
                        forceCollapseSecondary = true,
                        showBalance = false,
                        showAppearance = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_winamp_led_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("topbar_balance_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("topbar_appearance_button").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_menu_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_desktop_menu_bar").assertDoesNotExist()

        composeRule.runOnIdle { useOverflowOptOut = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("topbar_more_actions_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("topbar_balance_menu_item").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()
    }

    @Test
    fun winampClassicFloaterWindowFrame_usesResolvedBevelChromeAndInteractiveControls() {
        val winampPalette = Palettes.byKey("winamp_classic")
        val colorScheme = buildLinkpointColorScheme(winampPalette, LayoutPacks.WINAMP)
        val activeChrome = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.WINAMP,
            colorScheme = colorScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = requireNotNull(winampPalette.desktopAdaptation),
        )
        assertEquals(SurfaceTreatment.BEVEL, LookResolver.surfaceTreatmentFor(LayoutPacks.WINAMP))
        assertTrue(activeChrome.isBevelFrame)
        assertEquals(RectangleShape, activeChrome.shape)
        assertNull(activeChrome.border)
        assertEquals(0.dp, activeChrome.elevation)
        assertEquals(0.dp, activeChrome.shadow.blurRadius)

        var shaded by mutableStateOf(false)
        var minimisedCount = 0
        var closedCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = winampPalette,
                layout = LayoutPacks.WINAMP,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    FloaterWindowFrame(
                        panelId = "chat",
                        title = "Nearby Chat",
                        rect = LpRect(24, 24, 360, 260),
                        viewport = LpViewport(1024, 768),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = shaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shaded = !shaded },
                        onMinimise = { minimisedCount++ },
                        onClose = { closedCount++ },
                    ) {
                        Text("Winamp Floater Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_chat").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("floater_shade_chat").performClick()
        composeRule.waitForIdle()
        assertTrue(shaded)
        composeRule.onNodeWithTag("floater_body_chat").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("floater_minimise_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_chat").performClick()
        assertEquals(1, minimisedCount)
        assertEquals(1, closedCount)
    }

    @Test
    fun winampClassicGeneratedTokens_emitSharpZeroRadiusBevelDesktopAdaptation() {
        val winampPalette = Palettes.byKey("winamp_classic")
        val paletteAdaptation = requireNotNull(winampPalette.desktopAdaptation)
        val scheme = buildLinkpointColorScheme(winampPalette, LayoutPacks.WINAMP)
        val extra = buildLinkpointExtraColors(winampPalette, LayoutPacks.WINAMP, scheme)
        val resolvedAdaptation = LookResolver.resolve(
            layout = LayoutPacks.WINAMP,
            colorScheme = scheme,
            extra = extra,
            paletteEffects = winampPalette.effects,
            paletteDesktopAdaptation = winampPalette.desktopAdaptation,
        ).desktopAdaptation

        for (adaptation in listOf(paletteAdaptation, resolvedAdaptation)) {
            assertEquals(DesktopCornerStyle.SHARP, adaptation.windowChrome.cornerStyle)
            assertEquals(0.dp, adaptation.windowChrome.panelRadius)
            assertEquals(0.dp, adaptation.windowChrome.controlRadius)
            assertEquals(2.dp, adaptation.windowChrome.borderWidth)
            assertEquals(0.dp, adaptation.windowChrome.shadow.blurRadius)
            assertEquals(0.dp, adaptation.menuBar.dropdownRadius)
            assertEquals(0.dp, adaptation.menuBar.dropdownShadow.blurRadius)
            assertEquals(0.dp, adaptation.taskbar.buttonRadius)
            assertEquals(0.dp, adaptation.taskbar.quickChatBorderRadius)
            assertEquals(0.dp, adaptation.cameraHud.panelRadius)
            assertEquals(0.dp, adaptation.cameraHud.buttonRadius)
            assertEquals(0.dp, adaptation.cameraHud.shadow.blurRadius)
            assertEquals(0.dp, adaptation.sweep.titleCapRadius)
        }
    }

    @Test
    fun artDecoFloaterWindowFrame_usesGeometricSteppedChromeAndInteractiveControls() {
        val decoPalette = Palettes.byKey("deco")
        val colorScheme = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL)
        val decoAdaptation = requireNotNull(decoPalette.desktopAdaptation)

        val expectedActiveShadow = decoAdaptation.windowChrome.shadow
        val expectedInactiveShadow = expectedActiveShadow.copy(
            offsetX = expectedActiveShadow.offsetX * 0.5f,
            offsetY = expectedActiveShadow.offsetY * 0.5f,
            blurRadius = expectedActiveShadow.blurRadius * 0.5f,
            color = expectedActiveShadow.color.copy(alpha = (expectedActiveShadow.color.alpha * 0.65f).coerceIn(0f, 1f)),
        )
        for (isShaded in listOf(true, false)) {
            val activeChrome = LookResolver.resolveFloaterChrome(
                layout = LayoutPacks.RULE_RAIL,
                colorScheme = colorScheme,
                isActive = true,
                isShaded = isShaded,
                desktopAdaptation = decoAdaptation,
            )
            val inactiveChrome = LookResolver.resolveFloaterChrome(
                layout = LayoutPacks.RULE_RAIL,
                colorScheme = colorScheme,
                isActive = false,
                isShaded = isShaded,
                desktopAdaptation = decoAdaptation,
            )
            for ((isActive, chrome) in listOf(true to activeChrome, false to inactiveChrome)) {
                assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
                assertTrue("deco + RULE_RAIL must enable isGeometricStepped", chrome.isGeometricStepped)
                assertEquals(RectangleShape, chrome.shape)
                assertEquals(26.dp, chrome.titleBarHeight)
                assertEquals(1.dp, chrome.borderWidth)
                assertNotNull(chrome.border)
                assertEquals(RectangleShape, chrome.actionButtonShape)
                assertEquals(
                    if (isActive) expectedActiveShadow else expectedInactiveShadow,
                    chrome.shadow,
                )
                assertTrue(
                    "deco + RULE_RAIL floater (active=$isActive, shaded=$isShaded) must preserve non-zero elevation",
                    chrome.elevation > 0.dp,
                )
            }
            assertTrue(
                "deco + RULE_RAIL active floater elevation (${activeChrome.elevation}) must exceed inactive (${inactiveChrome.elevation})",
                activeChrome.elevation > inactiveChrome.elevation,
            )
        }

        var focused by mutableStateOf(true)
        var shaded by mutableStateOf(false)
        var minimisedCount = 0
        var closedCount = 0
        var capturedView: View? = null
        var capturedDensity: Density? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = decoPalette,
                layout = LayoutPacks.RULE_RAIL,
            ) {
                capturedView = LocalView.current
                capturedDensity = LocalDensity.current
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    FloaterWindowFrame(
                        panelId = "chat",
                        title = "Nearby Chat",
                        rect = LpRect(24, 24, 360, 260),
                        viewport = LpViewport(1024, 768),
                        stackIndex = 1,
                        isFocused = focused,
                        shaded = shaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = { focused = true },
                        onRectChange = {},
                        onToggleShade = { shaded = !shaded },
                        onMinimise = { minimisedCount++ },
                        onClose = { closedCount++ },
                    ) {
                        Text("Art Deco Floater Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val rootView = requireNotNull(capturedView)
        val density = requireNotNull(capturedDensity)

        val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_divider_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_chat").assertIsDisplayed()

        val focusedExpandedSamples = captureArtDecoFramePixelSamples(
            rootView = rootView,
            tag = "floater_art_deco_frame_chat",
            density = density,
            shaded = false,
        )
        assertArtDecoSteppedFrameVisible(
            samples = focusedExpandedSamples,
            stateLabel = "focused expanded",
        )

        // Switching to unfocused preserves the Art Deco frame and divider while muting metallic trim.
        focused = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_divider_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_chat").assertIsDisplayed()

        val unfocusedExpandedSamples = captureArtDecoFramePixelSamples(
            rootView = rootView,
            tag = "floater_art_deco_frame_chat",
            density = density,
            shaded = false,
        )
        assertArtDecoSteppedFrameVisible(
            samples = unfocusedExpandedSamples,
            stateLabel = "unfocused expanded",
        )
        assertTrue(
            "Focused Art Deco corner brackets must differ visually from unfocused state",
            focusedExpandedSamples.cornerPixels != unfocusedExpandedSamples.cornerPixels,
        )

        // Shaded unfocused Art Deco floater hides the divider while keeping the stepped outer frame.
        shaded = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_art_deco_divider_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").assertIsDisplayed()

        val unfocusedShadedSamples = captureArtDecoFramePixelSamples(
            rootView = rootView,
            tag = "floater_art_deco_frame_chat",
            density = density,
            shaded = true,
        )
        assertArtDecoSteppedFrameVisible(
            samples = unfocusedShadedSamples,
            stateLabel = "unfocused shaded",
        )

        // Restore focused + unshaded state to exercise caption controls.
        focused = true
        shaded = false
        composeRule.waitForIdle()

        // Caption buttons retain >= 48.dp width and full 26.dp titlebar height under stepped framing.
        for (buttonTag in listOf("floater_shade_chat", "floater_minimise_chat", "floater_close_chat")) {
            val _ = composeRule.onNodeWithTag(buttonTag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(26.dp)
        }

        val _ = composeRule.onNodeWithTag("floater_shade_chat").performClick()
        composeRule.waitForIdle()
        assertTrue(shaded)
        composeRule.onNodeWithTag("floater_body_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_art_deco_divider_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").assertIsDisplayed()

        val focusedShadedSamples = captureArtDecoFramePixelSamples(
            rootView = rootView,
            tag = "floater_art_deco_frame_chat",
            density = density,
            shaded = true,
        )
        assertArtDecoSteppedFrameVisible(
            samples = focusedShadedSamples,
            stateLabel = "focused shaded",
        )
        assertTrue(
            "Focused shaded Art Deco corner brackets must differ visually from unfocused shaded state",
            focusedShadedSamples.cornerPixels != unfocusedShadedSamples.cornerPixels,
        )

        val _ = composeRule.onNodeWithTag("floater_minimise_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_chat").performClick()
        assertEquals(1, minimisedCount)
        assertEquals(1, closedCount)
    }

    @Test
    fun cyberpunkFloaterWindowFrame_rendersCornerTicksAndCoercedChamferChrome() {
        val palette = Palettes.byKey("ink")
        var shaded by mutableStateOf(false)
        var focused by mutableStateOf(true)
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.CYBERPUNK,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = focused,
                    isShaded = shaded,
                )
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    FloaterWindowFrame(
                        panelId = "cyber_chat",
                        title = "Nearby Chat",
                        rect = LpRect(24, 24, 360, 260),
                        viewport = LpViewport(1024, 768),
                        stackIndex = 1,
                        isFocused = focused,
                        shaded = shaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shaded = !shaded },
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Cyberpunk Floater Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expandedActive = requireNotNull(capturedChrome)
        assertEquals(CutCornerShape(6.dp), expandedActive.shape)
        assertEquals(CutCornerShape(4.dp), expandedActive.actionButtonShape)
        assertEquals(1.25.dp, expandedActive.borderWidth)
        assertTrue(expandedActive.isCyberpunkCornerTicksFrame)
        assertFalse(expandedActive.isStargateTacticalFrame)
        val _ = composeRule.onNodeWithTag("desktop_floater_cyber_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_cyberpunk_frame_cyber_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_art_deco_frame_cyber_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_body_cyber_chat").assertIsDisplayed()

        // Shaded state coerces to 4.dp chamfer while keeping corner ticks frame
        val _ = composeRule.onNodeWithTag("floater_shade_cyber_chat").performClick()
        composeRule.waitForIdle()
        val shadedActive = requireNotNull(capturedChrome)
        assertTrue(shaded)
        assertEquals(CutCornerShape(4.dp), shadedActive.shape)
        assertEquals(CutCornerShape(4.dp), shadedActive.actionButtonShape)
        assertEquals(1.25.dp, shadedActive.borderWidth)
        assertTrue(shadedActive.isCyberpunkCornerTicksFrame)
        composeRule.onNodeWithTag("floater_body_cyber_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_cyberpunk_frame_cyber_chat").assertIsDisplayed()

        // Unfocused state keeps corner ticks frame rendered
        composeRule.runOnIdle { focused = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_cyberpunk_frame_cyber_chat").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_openDropdownForwardsCtrlTabChordsAndIgnoresModifiedEnter() {
        val dispatchedActions = mutableListOf<DesktopMenuAction>()
        var releaseMenuFocusCount = 0
        var shortcutGating by mutableStateOf(DesktopShortcutGatingState())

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
                                floaters = defaultDesktopFloaters(),
                                shortcutGating = shortcutGating,
                                onMenuAction = { dispatchedActions += it },
                                onReleaseMenuFocus = { releaseMenuFocusCount++ },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Open File dropdown and verify modified Enter chords do not invoke the focused item or close the menu.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val dropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_file_upload").assertIsFocused()

        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        val _ = dropdown.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.Enter) } }
        composeRule.waitForIdle()
        assertTrue("Modified Enter chords must not invoke menu items, got $dispatchedActions", dispatchedActions.isEmpty())
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        // 2. When shortcutGating blocks global shortcuts, Ctrl+Tab and Ctrl+Shift+Tab keep dropdown open.
        composeRule.runOnIdle {
            shortcutGating = DesktopShortcutGatingState(hasOpenShellModal = true)
        }
        composeRule.waitForIdle()
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Tab) } }
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        }
        composeRule.waitForIdle()
        assertTrue("Blocked Ctrl+Tab chords must not dispatch actions, got $dispatchedActions", dispatchedActions.isEmpty())
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        // 3. Clearing shortcutGating lets Ctrl+Tab dispatch CycleWindowOrPaneForward and close the dropdown.
        composeRule.runOnIdle {
            shortcutGating = DesktopShortcutGatingState()
        }
        composeRule.waitForIdle()
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Tab) } }
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.CycleWindowOrPaneForward), dispatchedActions)
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()

        // 4. Re-open File dropdown and verify Ctrl+Shift+Tab dispatches CycleWindowOrPaneBackward.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val reopenedDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()
        val _ = reopenedDropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        }
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                DesktopMenuAction.CycleWindowOrPaneForward,
                DesktopMenuAction.CycleWindowOrPaneBackward,
            ),
            dispatchedActions,
        )
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()

        // 5. Re-open File dropdown and verify unmodified Shift+Tab dismisses it and releases menu focus.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val releaseBeforeShiftTab = releaseMenuFocusCount
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()
        assertEquals(releaseBeforeShiftTab + 1, releaseMenuFocusCount)
    }
}
