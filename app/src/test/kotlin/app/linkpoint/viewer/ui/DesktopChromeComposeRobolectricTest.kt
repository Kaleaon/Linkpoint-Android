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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.buildDesktopKeyboardShortcutGroups
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.DesktopCornerStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class DesktopChromeComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeDesktopState(
        isWide: Boolean = true,
        isCompactHeight: Boolean = false,
        desktopChrome: DesktopChromeState = DesktopChromeState(enabled = true, clockText = "14:25"),
        splitMode: SplitCockpitMode = if (isWide && desktopChrome.enabled) {
            SplitCockpitMode.DESKTOP_FLOATERS
        } else {
            SplitCockpitMode.NONE
        },
        onOpenBalance: () -> Unit = {},
        onOpenAppearance: () -> Unit = {},
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 2,500",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = {},
        onOpenAppearance = onOpenAppearance,
        onLogout = {},
        selectedDestination = NavDestination.WORLD,
        onSelectDestination = {},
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
        splitMode = splitMode,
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

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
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

        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_world_teleport_home").performClick()
        assertEquals(listOf(DesktopMenuAction.TeleportHome), actions)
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
    fun winampClassicShell_routesDesktopModeThroughWinampChassisWithBeveledMenuAndTaskbar() {
        val toggledFloaters = mutableListOf<String>()
        val sentMessages = mutableListOf<String>()
        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        var camHudActive by mutableStateOf(false)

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
                                onSendNearbyChat = { sentMessages += it },
                                onFloaterPillClick = { clickedPills += it },
                                onToggleCamHud = { camHudActive = !camHudActive },
                                onDockButtonClick = { clickedDockButtons += it },
                            ),
                        ),
                    ) {
                        Text("Winamp Desktop 3D World")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Winamp chassis elements render on desktop; mobile start rail & dock are suppressed.
        val _ = composeRule.onNodeWithTag("shell_winamp_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_winamp_titlebar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_winamp_led_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_winamp_desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_winamp_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_dock").assertDoesNotExist()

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
        assertTrue(
            shouldShowWinampTitlebar(
                isWide = true,
                isCompactHeight = false,
                selectedDestination = NavDestination.WORLD,
                isDesktopMode = true,
            ),
        )
        assertFalse(
            shouldShowWinampTitlebar(
                isWide = true,
                isCompactHeight = true,
                selectedDestination = NavDestination.WORLD,
                isDesktopMode = true,
            ),
        )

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
                        ),
                    ) {
                        Text("Compact Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_winamp_titlebar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_winamp_led_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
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
    fun desktopShellBreakpoint_gatesDesktopWorkspaceShellTo1440dpFlatAndPreservesWideRailBelow1440dp() {
        var viewportWidth by mutableStateOf(720.dp)
        var viewportHeight by mutableStateOf(900.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                val windowClass = classifyLinkpointWindowClass(
                    widthDp = viewportWidth.value,
                    heightDp = viewportHeight.value,
                    posture = WindowPostureState.FLAT,
                    desktopFloatersEnabled = true,
                )
                val splitMode = resolveSplitCockpitMode(
                    windowClass = windowClass,
                    desktopFloatersEnabled = true,
                )
                val desktopEnabled = splitMode == SplitCockpitMode.DESKTOP_FLOATERS
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(
                            isWide = windowClass.useWideRail,
                            isCompactHeight = viewportHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT,
                            desktopChrome = DesktopChromeState(enabled = desktopEnabled, clockText = "14:25"),
                            splitMode = splitMode,
                        ),
                    ) {
                        Text("World Viewport")
                    }
                }
            }
        }

        // Below 1440dp (720dp, 900dp, 1024dp), DesktopWorkspaceShell must NOT mount even when desktopFloatersEnabled is true.
        for (width in listOf(720.dp, 900.dp, 1024.dp)) {
            composeRule.runOnIdle {
                viewportWidth = width
                viewportHeight = 768.dp
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_bar").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar").assertDoesNotExist()
        }

        // Compact height (< 480dp) at 1440dp must NOT enter DESKTOP_FLOATERS either.
        composeRule.runOnIdle {
            viewportWidth = 1440.dp
            viewportHeight = 420.dp
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar").assertDoesNotExist()

        // At 1440dp flat with height >= 480dp, DesktopWorkspaceShell mounts.
        composeRule.runOnIdle {
            viewportWidth = 1440.dp
            viewportHeight = 900.dp
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
    }

    @Test
    fun desktopTaskbar_reservesVisibleFloaterPillsWidthAcross720dpTo1440dpAt1x15x2xFontScales() {
        val openIds = setOf("chat", "inventory", "friends", "radar", "map", "search")
        val floaters = defaultDesktopFloaters().map { floater ->
            when {
                floater.id == "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                floater.id == "radar" || floater.id == "map" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                floater.id in openIds -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        var viewportWidth by mutableStateOf(720.dp)
        var fontScale by mutableStateOf(1.0f)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(Modifier.size(width = viewportWidth, height = 768.dp)) {
                        DesktopTaskbar(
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
        }

        for (width in listOf(720.dp, 900.dp, 1024.dp, 1440.dp)) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnIdle {
                    viewportWidth = width
                    fontScale = scale
                }
                composeRule.waitForIdle()

                val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
                val pillsBounds = composeRule.onNodeWithTag("desktop_taskbar_floater_pills").getUnclippedBoundsInRoot()
                val chatBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
                val camBounds = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").getUnclippedBoundsInRoot()
                val dockBtnBounds = composeRule.onNodeWithTag("desktop_dock_btn_fly").getUnclippedBoundsInRoot()

                assertTrue(
                    "Floater pills strip must never starve at $width / ${scale}x (was ${pillsBounds.width})",
                    pillsBounds.width >= 100.dp,
                )
                assertTrue(
                    "Taskbar height must be >= 40dp at $width / ${scale}x (was ${taskbarBounds.height})",
                    taskbarBounds.height >= DESKTOP_CHROME_TASKBAR_HEIGHT - 1.dp,
                )
                assertTrue(
                    "Chat form height must be >= 26dp at $width / ${scale}x (was ${chatBounds.height})",
                    chatBounds.height >= DESKTOP_CHAT_INPUT_HEIGHT - 1.dp,
                )
                assertTrue(
                    "CAM HUD button must fit within taskbar height at $width / ${scale}x",
                    camBounds.height <= taskbarBounds.height + 1.dp,
                )
                assertTrue(
                    "Dock button must fit within taskbar height at $width / ${scale}x",
                    dockBtnBounds.height <= taskbarBounds.height + 1.dp,
                )
                if (scale == 1.0f) {
                    assertEquals(40f, taskbarBounds.height.value, 1f)
                    assertEquals(26f, chatBounds.height.value, 1f)
                } else if (scale >= 2.0f) {
                    assertTrue(
                        "Chat form must expand above 26dp at 2.0x font scale (was ${chatBounds.height})",
                        chatBounds.height > DESKTOP_CHAT_INPUT_HEIGHT,
                    )
                }
            }
        }
    }

    @Test
    fun desktopMenuBars_expandFluidlyAt15xAnd20xFontScalesAcrossDefaultWinampAndWin95() {
        var fontScale by mutableStateOf(1.0f)
        var activeChrome by mutableStateOf(NavChrome.BOTTOM_DOCK)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                val (palette, layout) = when (activeChrome) {
                    NavChrome.WINAMP_CLASSIC -> Palettes.byKey("winamp_classic") to LayoutPacks.WINAMP
                    NavChrome.WIN95_CLASSIC -> Palettes.byKey("retro_os") to LayoutPacks.WIN95
                    else -> Palettes.ALL.first() to LayoutPacks.DEFAULT
                }
                LinkpointTheme(
                    palette = palette,
                    layout = layout,
                ) {
                    Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(enabled = true, clockText = "14:25"),
                                splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                            ),
                        ) {
                            Text("Menu Bar Scale Body")
                        }
                    }
                }
            }
        }

        for (chrome in listOf(NavChrome.BOTTOM_DOCK, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC)) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnIdle {
                    activeChrome = chrome
                    fontScale = scale
                }
                composeRule.waitForIdle()

                val barTag = when (chrome) {
                    NavChrome.WINAMP_CLASSIC -> "shell_winamp_desktop_menu_bar"
                    NavChrome.WIN95_CLASSIC -> "desktop_menu_buttons_row"
                    else -> "desktop_menu_bar"
                }
                val minFloor = if (chrome == NavChrome.WIN95_CLASSIC) 28.dp else DESKTOP_MENU_BAR_HEIGHT
                val barBounds = composeRule.onNodeWithTag(barTag).getUnclippedBoundsInRoot()
                assertTrue(
                    "$chrome menu bar height must be >= $minFloor at ${scale}x (was ${barBounds.height})",
                    barBounds.height >= minFloor - 1.dp,
                )
                if (scale == 1.0f) {
                    assertEquals(minFloor.value, barBounds.height.value, 1f)
                } else if (scale >= 2.0f) {
                    assertTrue(
                        "$chrome menu bar must expand above $minFloor at 2.0x font scale (was ${barBounds.height})",
                        barBounds.height > minFloor,
                    )
                }
                DesktopMenuId.entries.forEach { menu ->
                    val _ = composeRule.onNodeWithTag("desktop_menu_header_${menu.testTagKey}").assertIsDisplayed()
                }
            }
        }
    }

    @Test
    fun desktopMinimisedTray_scrollsHorizontallyWhenSixFloatersAreMinimised() {
        val host = testHost()
        val minimisedIds = listOf("chat", "inventory", "friends", "radar", "map", "search")
        minimisedIds.forEachIndexed { index, panelId ->
            host.floatLayoutPanel(panelId, LpRect(40 + index * 20, 40, 320, 240))
            host.minimiseLayoutPanel(panelId)
        }
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2.0f)) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Box(Modifier.size(width = 720.dp, height = 768.dp)) {
                            DesktopFloatersHost(
                                host = host,
                                mountWorldViewport = false,
                                toggleZen = {},
                                worldViewport = { _, _, _, _ -> },
                                panelContentOverride = { panelId ->
                                    Text(text = panelId, modifier = Modifier.testTag("fake_panel_$panelId"))
                                },
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val tray = composeRule.onNodeWithTag("desktop_minimised_tray")
            val _ = tray.assertIsDisplayed()
            assertTrue(
                "desktop_minimised_tray must expose horizontal scroll semantics",
                hasScrollAction().matches(tray.fetchSemanticsNode()),
            )
            for (panelId in minimisedIds) {
                val chipTag = "desktop_restore_$panelId"
                val _ = tray.performScrollToNode(hasTestTag(chipTag))
                composeRule.waitForIdle()
                val chipBounds = composeRule.onNodeWithTag(chipTag).getUnclippedBoundsInRoot()
                assertTrue(
                    "Minimised restore chip $panelId must keep >= 48dp touch height (was ${chipBounds.height})",
                    chipBounds.height >= 47.5.dp,
                )
            }
        } finally {
            minimisedIds.forEach { host.closeLayoutPanel(it) }
        }
    }

    @Test
    fun floaterWindowFrame_expandsActiveAndShadedTitlebarsAtHighFontScalesWith48dpCaptionButtons() {
        var fontScale by mutableStateOf(1.0f)
        var shaded by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(
                    palette = Palettes.byKey("retro_os"),
                    layout = LayoutPacks.WIN95,
                ) {
                    Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                        FloaterWindowFrame(
                            panelId = "chat",
                            title = "Nearby Chat",
                            rect = LpRect(24, 24, 380, 280),
                            viewport = LpViewport(1440, 900),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = shaded,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = { shaded = !shaded },
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text("Floater Body")
                        }
                    }
                }
            }
        }

        // At 1.0x font scale, Win95 titlebar and shaded floater retain compact 32dp height.
        composeRule.waitForIdle()
        assertEquals(32f, composeRule.onNodeWithTag("floater_titlebar_chat").getUnclippedBoundsInRoot().height.value, 1f)
        composeRule.runOnIdle { shaded = true }
        composeRule.waitForIdle()
        assertEquals(32f, composeRule.onNodeWithTag("desktop_floater_chat").getUnclippedBoundsInRoot().height.value, 1f)

        // At 1.5x and 2.0x font scales, both active and shaded titlebars expand to >= 48dp for scaled text and 48dp caption targets.
        for (scale in listOf(1.5f, 2.0f)) {
            for (isShaded in listOf(false, true)) {
                composeRule.runOnIdle {
                    fontScale = scale
                    shaded = isShaded
                }
                composeRule.waitForIdle()

                val titlebarBounds = composeRule.onNodeWithTag("floater_titlebar_chat").getUnclippedBoundsInRoot()
                assertTrue(
                    "Titlebar must expand to >= 48dp at ${scale}x (shaded=$isShaded, was ${titlebarBounds.height})",
                    titlebarBounds.height >= 47.5.dp,
                )
                if (isShaded) {
                    val floaterBounds = composeRule.onNodeWithTag("desktop_floater_chat").getUnclippedBoundsInRoot()
                    assertTrue(
                        "Shaded floater must expand to >= 48dp at ${scale}x (was ${floaterBounds.height})",
                        floaterBounds.height >= 47.5.dp,
                    )
                }
                for (action in listOf("shade", "minimise", "close")) {
                    val btnBounds = composeRule.onNodeWithTag("floater_${action}_chat").getUnclippedBoundsInRoot()
                    assertTrue(
                        "Caption button $action width must be >= 48dp at ${scale}x (was ${btnBounds.width})",
                        btnBounds.width >= 47.5.dp,
                    )
                    assertTrue(
                        "Caption button $action height must be >= 48dp at ${scale}x (was ${btnBounds.height})",
                        btnBounds.height >= 47.5.dp,
                    )
                }
            }
        }
    }

    @Test
    fun desktopCameraHud_expandsWidthAtHighFontScalesSoOrbAndLookNeverClip() {
        var fontScale by mutableStateOf(1.0f)
        var camMode by mutableStateOf(CameraMode.ORBIT)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        DesktopCameraHud(
                            camMode = camMode,
                            onAction = {},
                            onClose = {},
                        )
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            for (mode in listOf(CameraMode.ORBIT, CameraMode.MOUSELOOK)) {
                composeRule.runOnIdle {
                    fontScale = scale
                    camMode = mode
                }
                composeRule.waitForIdle()

                val expectedLabel = if (mode == CameraMode.MOUSELOOK) "LOOK" else "ORB"
                val hudBounds = composeRule.onNodeWithTag("desktop_camera_hud").getUnclippedBoundsInRoot()
                val toggleNode = composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle")
                val _ = toggleNode.assertIsDisplayed().assertTextEquals(expectedLabel)
                val toggleBounds = toggleNode.getUnclippedBoundsInRoot()

                assertTrue(
                    "Camera HUD width must be >= 184dp at ${scale}x/$expectedLabel (was ${hudBounds.width})",
                    hudBounds.width >= DESKTOP_CAMERA_HUD_WIDTH - 1.dp,
                )
                assertTrue(
                    "Mode toggle must preserve >= 48dp touch height at ${scale}x/$expectedLabel (was ${toggleBounds.height})",
                    toggleBounds.height >= 47.5.dp,
                )
                if (scale == 1.0f) {
                    assertEquals(DESKTOP_CAMERA_HUD_WIDTH.value, hudBounds.width.value, 1f)
                } else if (scale >= 2.0f && mode == CameraMode.MOUSELOOK) {
                    assertTrue(
                        "Camera HUD must expand wider than 184dp for 2.0x LOOK toggle (was ${hudBounds.width})",
                        hudBounds.width > DESKTOP_CAMERA_HUD_WIDTH,
                    )
                }
            }
        }
    }
}
