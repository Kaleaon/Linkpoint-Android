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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.buildDesktopKeyboardShortcutGroups
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.DesktopCornerStyle
import app.linkpoint.viewer.theme.DesktopHeaderStyle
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
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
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

@RunWith(RobolectricTestRunner::class)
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
    fun artDecoFloaterWindowFrame_usesGeometricSteppedChromeAndInteractiveControls() {
        val decoPalette = Palettes.byKey("deco")
        val colorScheme = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL)
        val decoAdaptation = requireNotNull(decoPalette.desktopAdaptation)

        for (isActive in listOf(true, false)) {
            for (isShaded in listOf(true, false)) {
                val chrome = LookResolver.resolveFloaterChrome(
                    layout = LayoutPacks.RULE_RAIL,
                    colorScheme = colorScheme,
                    isActive = isActive,
                    isShaded = isShaded,
                    desktopAdaptation = decoAdaptation,
                )
                assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
                assertTrue("deco + RULE_RAIL must enable isGeometricStepped", chrome.isGeometricStepped)
                assertEquals(RectangleShape, chrome.shape)
                assertEquals(26.dp, chrome.titleBarHeight)
                assertEquals(1.dp, chrome.borderWidth)
                assertNotNull(chrome.border)
                assertEquals(RectangleShape, chrome.actionButtonShape)
            }
        }

        var shaded by mutableStateOf(false)
        var minimisedCount = 0
        var closedCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = decoPalette,
                layout = LayoutPacks.RULE_RAIL,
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
                        Text("Art Deco Floater Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_divider_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_chat").assertIsDisplayed()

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

        val _ = composeRule.onNodeWithTag("floater_minimise_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_chat").performClick()
        assertEquals(1, minimisedCount)
        assertEquals(1, closedCount)
    }

    @Test
    fun artDecoFloaterChrome_preservesBevelTitlebarSweepPrecedenceAndAccessibilityDegradation() {
        val decoPalette = Palettes.byKey("deco")
        val decoAdaptation = requireNotNull(decoPalette.desktopAdaptation)

        for (pack in listOf(LayoutPacks.WINAMP, LayoutPacks.WIN95, LayoutPacks.LCARS)) {
            val scheme = buildLinkpointColorScheme(decoPalette, pack)
            val chrome = LookResolver.resolveFloaterChrome(
                layout = pack,
                colorScheme = scheme,
                isActive = true,
                isShaded = false,
                desktopAdaptation = decoAdaptation,
            )
            assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
            assertFalse(
                "${pack.key} must retain its own bevel/titlebar/sweep chrome over geometric stepped",
                chrome.isGeometricStepped,
            )
        }

        val metallic = requireNotNull(decoPalette.effects?.metallic)
        val reducedStyle = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = Color(0xFFD4AF37),
            reducedMotion = true,
            highContrast = false,
        )
        assertFalse("Reduced motion must degrade metallic gradient to solid gold", reducedStyle.useGradient)
        assertEquals(listOf(Color(0xFFD4AF37)), reducedStyle.gradientStops)

        val highContrastStyle = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = Color(0xFFD4AF37),
            reducedMotion = false,
            highContrast = true,
        )
        assertFalse("High contrast must degrade metallic gradient to solid gold", highContrastStyle.useGradient)
        assertEquals(listOf(Color(0xFFD4AF37)), highContrastStyle.gradientStops)

        composeRule.setContent {
            LinkpointTheme(
                palette = decoPalette,
                layout = LayoutPacks.RULE_RAIL,
                decorativeMotionAllowed = false,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    FloaterWindowFrame(
                        panelId = "reduced_chat",
                        title = "Nearby Chat",
                        rect = LpRect(24, 24, 360, 260),
                        viewport = LpViewport(1024, 768),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Reduced Motion Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_reduced_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_divider_reduced_chat").assertIsDisplayed()
    }
}
