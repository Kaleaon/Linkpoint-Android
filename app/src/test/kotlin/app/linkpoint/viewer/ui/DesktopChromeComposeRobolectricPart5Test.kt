package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.DesktopShadowSpec
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.cyberpunkChamferShape
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.resolveDesktopDropdownMenuItemShape
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlShape
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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
class DesktopChromeComposeRobolectricPart5Test : DesktopChromeComposeRobolectricTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun desktopMenuDropdownFallbackRespectsLiveShortcutGatingState() {
        val dispatched = mutableListOf<DesktopMenuAction>()
        var gating by mutableStateOf(
            DesktopShortcutGatingState(
                textInputFocused = false,
                hasOpenShellModal = false,
                hasOpenWorldOverlay = true,
            ),
        )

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
                                onMenuAction = { dispatched += it },
                                shortcutGating = gating,
                                onPreviewShortcutKeyEvent = null,
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val dropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file")
        val _ = dropdown.assertIsDisplayed()

        // 1. World overlay open -> fallback must suppress Ctrl+Q, Ctrl+Shift+H, and Ctrl+M.
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) }
            withKeyDown(Key.CtrlLeft) {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.H) }
            }
            withKeyDown(Key.CtrlLeft) { pressKey(Key.M) }
        }
        composeRule.waitForIdle()
        assertTrue("World overlay must suppress fallback shortcuts", dispatched.isEmpty())
        val _ = dropdown.assertIsDisplayed()

        // 2. Shell modal open -> fallback must suppress shortcuts.
        gating = DesktopShortcutGatingState(
            textInputFocused = false,
            hasOpenShellModal = true,
            hasOpenWorldOverlay = false,
        )
        composeRule.waitForIdle()
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) }
            withKeyDown(Key.CtrlLeft) { pressKey(Key.M) }
        }
        composeRule.waitForIdle()
        assertTrue("Shell modal must suppress fallback shortcuts", dispatched.isEmpty())
        val _ = dropdown.assertIsDisplayed()

        // 3. Text input focused -> fallback must suppress shortcuts.
        gating = DesktopShortcutGatingState(
            textInputFocused = true,
            hasOpenShellModal = false,
            hasOpenWorldOverlay = false,
        )
        composeRule.waitForIdle()
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) }
            withKeyDown(Key.CtrlLeft) {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.H) }
            }
        }
        composeRule.waitForIdle()
        assertTrue("Focused text input must suppress fallback shortcuts", dispatched.isEmpty())
        val _ = dropdown.assertIsDisplayed()

        // 4. Clearing all gates restores fallback shortcut dispatch and closes the dropdown.
        gating = DesktopShortcutGatingState()
        composeRule.waitForIdle()
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) }
        }
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.Logout), dispatched)
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            withKeyDown(Key.CtrlLeft) {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.H) }
            }
        }
        composeRule.waitForIdle()
        assertEquals(
            listOf(DesktopMenuAction.Logout, DesktopMenuAction.TeleportHome),
            dispatched,
        )

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.M) }
        }
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                DesktopMenuAction.Logout,
                DesktopMenuAction.TeleportHome,
                DesktopMenuAction.ToggleWorldMap,
            ),
            dispatched,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBarFallbackDropdown_suppressesShortcutsWhenLiveGatesActiveAndRestoresWhenCleared() {
        var textFocused = false
        var shellModalOpen = false
        var worldOverlayOpen = true
        val dispatchedActions = mutableListOf<DesktopMenuAction>()

        composeRule.setContent {
            val state = makeDesktopState().copy(
                desktopChrome = DesktopChromeState(
                    enabled = true,
                    onMenuAction = { dispatchedActions += it },
                    onPreviewShortcutKeyEvent = null,
                    isTextInputFocused = { textFocused },
                    hasOpenModal = { shellModalOpen },
                    hasOpenWorldOverlay = { worldOverlayOpen },
                ),
            )
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(state = state)
                }
            }
        }
        composeRule.waitForIdle()

        val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
        val _ = fileHeader.performClick()
        composeRule.waitForIdle()
        val dropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        // World overlay active: Ctrl+Q, Ctrl+Shift+H, and Ctrl+M are all suppressed and dropdown stays open
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) } }
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.H) } }
        }
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.M) } }
        composeRule.waitForIdle()
        assertTrue("Expected no actions while worldOverlayOpen=true, got $dispatchedActions", dispatchedActions.isEmpty())
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        // Shell modal active: suppressed
        worldOverlayOpen = false
        shellModalOpen = true
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) } }
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.M) } }
        composeRule.waitForIdle()
        assertTrue("Expected no actions while shellModalOpen=true, got $dispatchedActions", dispatchedActions.isEmpty())

        // Text input focused: suppressed
        shellModalOpen = false
        textFocused = true
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.M) } }
        composeRule.waitForIdle()
        assertTrue("Expected no actions while textFocused=true, got $dispatchedActions", dispatchedActions.isEmpty())

        // All gates cleared: Ctrl+M dispatches ToggleWorldMap and closes the dropdown
        textFocused = false
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.M) } }
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.ToggleWorldMap), dispatchedActions)
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun rootPreviewKeyEvent_suppressesDesktopShortcutsWhileWorldOverlayOpenAndRestoresWhenClosed() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousOverlayOpen = host.worldInput.overlayOpen
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null
        try {
            composeRule.setContent {
                inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            worldViewportOverride = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            composeRule.waitForIdle()

            val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file")
            val _ = fileHeader.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()

            // Simulate an active WorldScreen overlay (synced via host.worldInput.overlayOpen)
            host.worldInput.overlayOpen = true
            assertFalse(host.layoutState.value.panels["inventory"]?.open == true)
            assertFalse(host.layoutState.value.panels["map"]?.open == true)

            val _ = fileHeader.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.I) } }
            val _ = fileHeader.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.M) } }
            composeRule.waitForIdle()
            assertFalse(
                "Ctrl+I must be suppressed while host.worldInput.overlayOpen is true",
                host.layoutState.value.panels["inventory"]?.open == true,
            )
            assertFalse(
                "Ctrl+M must be suppressed while host.worldInput.overlayOpen is true",
                host.layoutState.value.panels["map"]?.open == true,
            )

            // Also verify from an open DesktopMenuBar dropdown while world overlay is active
            val _ = fileHeader.performClick()
            composeRule.waitForIdle()
            val dropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()
            val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.I) } }
            composeRule.waitForIdle()
            assertFalse(
                "Ctrl+I from open dropdown must be suppressed while host.worldInput.overlayOpen is true",
                host.layoutState.value.panels["inventory"]?.open == true,
            )
            val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

            // Closing the world overlay restores shortcuts immediately
            host.worldInput.overlayOpen = false
            val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.I) } }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()
            assertTrue(
                "Ctrl+I must open inventory floater once host.worldInput.overlayOpen is false",
                host.layoutState.value.panels["inventory"]?.open == true,
            )
        } finally {
            host.worldInput.overlayOpen = previousOverlayOpen
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @Test
    fun desktopTaskbarCamHudToggle_bindsToViewerHostAndSuppressesDuplicateFloatingToggle() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        val previousCamHudVisible = host.desktopCameraHudVisible.value
        host.setDesktopFloatersEnabled(true)
        host.setDesktopCameraHudVisible(false)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")
        try {
            composeRule.setContent {
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            worldViewportOverride = { isWorldVisible, isZen, toggleZen, focusChat ->
                                WorldScreenHudTestHost(
                                    host = host,
                                    selection = selection,
                                    isActive = isWorldVisible,
                                    zenMode = isZen,
                                    onToggleZen = toggleZen,
                                    onFocusChat = focusChat,
                                    hasDesktopTaskbar = !isZen,
                                )
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Exactly one CAM HUD toggle exists in desktop mode (inside DesktopTaskbar).
            val _ = composeRule.onAllNodesWithTag("desktop_taskbar_cam_hud_toggle").assertCountEquals(1)
            composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertDoesNotExist()

            // Clicking the taskbar CAM HUD toggle enables ViewerHost.desktopCameraHudVisible and shows DesktopCameraHud.
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
            composeRule.waitForIdle()
            assertTrue(host.desktopCameraHudVisible.value)
            val _ = composeRule.onAllNodesWithTag("desktop_taskbar_cam_hud_toggle").assertCountEquals(1)
            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertExists()

            // Closing DesktopCameraHud via its own close button clears ViewerHost state and taskbar active indicator.
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_close").performClick()
            composeRule.waitForIdle()
            assertFalse(host.desktopCameraHudVisible.value)
            composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        } finally {
            host.setDesktopCameraHudVisible(previousCamHudVisible)
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @Test
    fun desktopTaskbarCamHudToggle_fromNonWorldDestinationNavigatesToWorldWhenEnabling() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        val previousCamHudVisible = host.desktopCameraHudVisible.value
        host.setDesktopFloatersEnabled(true)
        host.setDesktopCameraHudVisible(false)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "CHAT")
        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            worldViewportOverride = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            assertEquals("CHAT", host.activeAppTab.value)
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertDoesNotExist()

            // Enabling CAM HUD from CHAT toggles ViewerHost state and navigates to WORLD.
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
            composeRule.waitForIdle()
            assertTrue(host.desktopCameraHudVisible.value)
            assertEquals("WORLD", host.activeAppTab.value)
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertExists()

            // Disabling CAM HUD from CHAT does not force navigation back to WORLD.
            val _ = host.requestAppNavigation(tab = "CHAT")
            composeRule.waitForIdle()
            assertEquals("CHAT", host.activeAppTab.value)

            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
            composeRule.waitForIdle()
            assertFalse(host.desktopCameraHudVisible.value)
            assertEquals("CHAT", host.activeAppTab.value)
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        } finally {
            host.setDesktopCameraHudVisible(previousCamHudVisible)
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktopWorkspaceShell_liquidGlassRendersFloatingCapsulesAndControlsInGlassAndOpaqueFallbackModes() {
        var glassEnabled by mutableStateOf(true)
        var capturedOverlayInsetsTop = 0.dp
        var capturedOverlayInsetsBottom = 0.dp
        val sentMessages = mutableListOf<String>()
        var camHudClicks = 0
        val floaterClicks = mutableListOf<String>()

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                "map" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("liquid_glass"),
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = glassEnabled,
            ) {
                Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LIQUID_GLASS,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                camHudActive = true,
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
                                onFloaterPillClick = { floaterClicks += it },
                                onToggleCamHud = { camHudClicks++ },
                            ),
                        ),
                    ) {
                        val insets = LocalShellOverlayInsets.current
                        capturedOverlayInsetsTop = insets.calculateTopPadding()
                        capturedOverlayInsetsBottom = insets.calculateBottomPadding()
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("desktop_liquid_glass_full_bleed_content"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Glass-enabled mode: floating frosted overlay shell with full-bleed content & reported insets
        val _ = composeRule.onNodeWithTag("desktop_workspace_frosted_shell").assertIsDisplayed()
        val contentBounds = composeRule.onNodeWithTag("desktop_liquid_glass_full_bleed_content").getUnclippedBoundsInRoot()
        val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()

        assertTrue(
            "Full-bleed content must start behind floating menu bar (top=${contentBounds.top})",
            contentBounds.top <= 1.dp,
        )
        assertTrue(
            "Floating menu bar capsule must be inset horizontally (left=${menuBounds.left})",
            menuBounds.left > 0.dp,
        )
        assertTrue(
            "Floating taskbar capsule must be inset horizontally (left=${taskbarBounds.left})",
            taskbarBounds.left > 0.dp,
        )
        assertTrue(
            "Overlay top inset must be reported ($capturedOverlayInsetsTop)",
            capturedOverlayInsetsTop >= LayoutPacks.LIQUID_GLASS.desktopAdaptation.menuBar.height,
        )
        assertTrue(
            "Overlay bottom inset must be reported ($capturedOverlayInsetsBottom)",
            capturedOverlayInsetsBottom >= LayoutPacks.LIQUID_GLASS.desktopAdaptation.taskbar.height,
        )

        // All taskbar controls (chat, focused/minimized/unfocused pills, CAM HUD) are displayed and interactive
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active")
            .performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_map_unfocused").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertIsDisplayed()

        // Verify canonical 14.dp taskbar token shapes for LIQUID_GLASS controls
        val liquidGlassCs = buildLinkpointColorScheme(Palettes.byKey("liquid_glass"), LayoutPacks.LIQUID_GLASS)
        val liquidGlassExtra = buildLinkpointExtraColors(Palettes.byKey("liquid_glass"), LayoutPacks.LIQUID_GLASS, liquidGlassCs)
        val liquidGlassLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, liquidGlassCs, liquidGlassExtra)
        val expectedLiquidGlassShape = RoundedCornerShape(14.dp)
        assertEquals(
            expectedLiquidGlassShape,
            resolveDesktopTaskbarControlShape(liquidGlassLook, RectangleShape),
        )
        assertTrue(
            "Expected LIQUID_GLASS desktop_taskbar_chat_form to use $expectedLiquidGlassShape",
            expectedLiquidGlassShape in extractModifierShapes(
                composeRule.onNodeWithTag("desktop_taskbar_chat_form").fetchSemanticsNode(),
            ),
        )
        assertTrue(
            "Expected LIQUID_GLASS desktop_floater_pill_inventory_active to use $expectedLiquidGlassShape",
            expectedLiquidGlassShape in extractModifierShapes(
                composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").fetchSemanticsNode(),
            ),
        )
        assertTrue(
            "Expected LIQUID_GLASS desktop_taskbar_cam_hud_toggle to use $expectedLiquidGlassShape",
            expectedLiquidGlassShape in extractModifierShapes(
                composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").fetchSemanticsNode(),
            ),
        )

        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Hello Glass")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performClick()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Hello Glass"), sentMessages)
        assertEquals(listOf("radar"), floaterClicks)
        assertEquals(1, camHudClicks)

        // Active shader glass suppresses drop shadows on floating capsules
        assertEquals(
            "Active Liquid Glass menu bar must suppress drop shadow",
            0f,
            nodeShadowElevations("desktop_menu_bar").maxOrNull() ?: 0f,
            0.01f,
        )
        assertEquals(
            "Active Liquid Glass taskbar must suppress drop shadow",
            0f,
            nodeShadowElevations("desktop_taskbar").maxOrNull() ?: 0f,
            0.01f,
        )

        // Switch to glassEnabled = false (opaque fallback) and confirm geometry, elevation & interactivity
        composeRule.runOnIdle { glassEnabled = false }
        composeRule.waitForIdle()

        val expectedFallbackShadowPx = with(composeRule.density) { 6.dp.toPx() }
        assertEquals(
            "Liquid Glass fallback menu bar must restore 6.dp drop shadow",
            expectedFallbackShadowPx,
            nodeShadowElevations("desktop_menu_bar").maxOrNull() ?: 0f,
            0.01f,
        )
        assertEquals(
            "Liquid Glass fallback taskbar must restore 6.dp drop shadow",
            expectedFallbackShadowPx,
            nodeShadowElevations("desktop_taskbar").maxOrNull() ?: 0f,
            0.01f,
        )

        val fallbackMenuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val fallbackTaskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        assertEquals(menuBounds.left, fallbackMenuBounds.left)
        assertEquals(taskbarBounds.left, fallbackTaskbarBounds.left)
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(2, camHudClicks)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun cyberpunkDesktopChromeRendersChamferedMenuBarTaskbarAndControlsAndSwitchesCleanly() {
        val sentMessages = mutableListOf<String>()
        val floaterClicks = mutableListOf<String>()
        var camHudClicks = 0
        var activePack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var capturedLook: app.linkpoint.viewer.theme.ResolvedLook? = null

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            val palette = when (activePack.key) {
                LayoutPacks.CYBERPUNK.key -> Palettes.byKey("vaporwave")
                LayoutPacks.WIN95.key -> Palettes.byKey("win95_classic")
                LayoutPacks.LCARS.key -> Palettes.byKey("lcars")
                LayoutPacks.LIQUID_GLASS.key -> Palettes.byKey("liquid_glass")
                else -> Palettes.byKey("ink")
            }
            LinkpointTheme(
                palette = palette,
                layout = activePack,
            ) {
                capturedLook = LocalLinkpointLook.current
                val state = makeDesktopState(
                    isWide = true,
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        clockText = "22:45",
                        floaters = floaters,
                        camHudActive = true,
                        onToggleCamHud = { camHudClicks++ },
                        onFloaterPillClick = { floaterClicks += it },
                        onSendNearbyChat = {
                            sentMessages += it
                            SlashCommandDispatchResult.ChatSent
                        },
                    ),
                )
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(
                        state = state,
                        modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter),
                    )
                    DesktopTaskbar(
                        state = state,
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val cyberpunkLook = requireNotNull(capturedLook)
        assertEquals(LayoutPacks.CYBERPUNK.desktopAdaptation, cyberpunkLook.desktopAdaptation)
        assertEquals(app.linkpoint.viewer.theme.CardStyle.CHAMFER, cyberpunkLook.look.card)

        val cyberpunkMenuBar = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = cyberpunkLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunkLook),
            isChamfer = cyberpunkLook.look.card == app.linkpoint.viewer.theme.CardStyle.CHAMFER,
            chamferMode = cyberpunkLook.chamferMode,
        )
        val cyberpunkTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = cyberpunkLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunkLook),
            isChamfer = cyberpunkLook.look.card == app.linkpoint.viewer.theme.CardStyle.CHAMFER,
            chamferMode = cyberpunkLook.chamferMode,
        )
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkMenuBar.controlShape)
        assertEquals(cyberpunkChamferShape(6.dp), cyberpunkMenuBar.dropdownShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkTaskbar.buttonShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkTaskbar.quickChatShape)
        assertEquals(cyberpunkChamferShape(6.dp), resolveDesktopDropdownMenuItemShape(cyberpunkLook))

        // Open View menu dropdown and verify menu bar, dropdown item, inline chat, pills, and CAM HUD toggle are interactive
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Jack in")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Jack in"), sentMessages)
        assertEquals(listOf("radar"), floaterClicks)
        assertEquals(1, camHudClicks)

        // Switching between Cyberpunk, Win95, Polished, LCARS, and Liquid Glass resolves each pack's geometry cleanly
        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.POLISHED, LayoutPacks.LCARS, LayoutPacks.LIQUID_GLASS, LayoutPacks.CYBERPUNK)) {
            composeRule.runOnIdle { activePack = pack }
            composeRule.waitForIdle()
            val resolved = requireNotNull(capturedLook)
            val isSharp = LookResolver.isSharpBevel(resolved)
            val isChamfer = resolved.look.card == app.linkpoint.viewer.theme.CardStyle.CHAMFER
            val menu = LookResolver.resolveDesktopMenuBarChrome(
                resolved.desktopAdaptation,
                isSharp,
                isChamfer,
                chamferMode = resolved.chamferMode,
            )
            val taskbar = LookResolver.resolveDesktopTaskbarChrome(
                resolved.desktopAdaptation,
                isSharp,
                isChamfer,
                chamferMode = resolved.chamferMode,
            )
            when (pack.key) {
                LayoutPacks.WIN95.key -> {
                    assertEquals(RectangleShape, menu.dropdownShape)
                    assertEquals(RectangleShape, taskbar.buttonShape)
                }

                LayoutPacks.CYBERPUNK.key -> {
                    assertEquals(cyberpunkChamferShape(6.dp), menu.dropdownShape)
                    assertEquals(cyberpunkChamferShape(4.dp), taskbar.buttonShape)
                }

                else -> {
                    assertTrue("${pack.key} dropdownShape must be RoundedCornerShape", menu.dropdownShape is RoundedCornerShape)
                    assertTrue("${pack.key} buttonShape must be RoundedCornerShape", taskbar.buttonShape is RoundedCornerShape)
                }
            }
        }
    }

    @Test
    fun desktopWorkspaceShell_liquidGlassDecouplesImeInsetsFromOverlayHeightAndPreventsDoubleShift() {
        var hostView: View? = null
        var densityValue = 1f
        var capturedOverlayInsetsBottom = 0.dp
        val sentMessages = mutableListOf<String>()

        composeRule.setContent {
            hostView = LocalView.current
            densityValue = LocalDensity.current.density
            CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("liquid_glass"),
                    layout = LayoutPacks.LIQUID_GLASS,
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LIQUID_GLASS,
                        state = makeDesktopState(
                            selectedDestination = NavDestination.CHAT,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = defaultDesktopFloaters(),
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
                            ),
                        ),
                    ) {
                        val overlayInsets = LocalShellOverlayInsets.current
                        capturedOverlayInsetsBottom = overlayInsets.calculateBottomPadding()
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(overlayInsets)
                                .testTag("desktop_liquid_glass_ime_content"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val rootView = requireNotNull(hostView)
        val baselineOverlayBottom = capturedOverlayInsetsBottom
        val baselineContentBounds = composeRule
            .onNodeWithTag("desktop_liquid_glass_ime_content")
            .getUnclippedBoundsInRoot()
        val baselineTaskbarBounds = composeRule
            .onNodeWithTag("desktop_taskbar")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Baseline bottom overlay inset must cover taskbar height ($baselineOverlayBottom)",
            baselineOverlayBottom >= LayoutPacks.LIQUID_GLASS.desktopAdaptation.taskbar.height,
        )

        // Dispatch a 240dp soft keyboard IME inset and verify single-IME shift (no double counting).
        val imeHeightDp = 240.dp
        val imeHeightPx = (imeHeightDp.value * densityValue).toInt()
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(rootView, insets)
        }
        composeRule.waitForIdle()

        val imeOverlayBottom = capturedOverlayInsetsBottom
        val imeContentBounds = composeRule
            .onNodeWithTag("desktop_liquid_glass_ime_content")
            .getUnclippedBoundsInRoot()
        val imeTaskbarBounds = composeRule
            .onNodeWithTag("desktop_taskbar")
            .getUnclippedBoundsInRoot()

        assertTrue(
            "LocalShellOverlayInsets bottom padding must stay equal to non-IME taskbar height " +
                "(baseline=$baselineOverlayBottom, ime=$imeOverlayBottom)",
            kotlin.math.abs((imeOverlayBottom - baselineOverlayBottom).value) <= 1f,
        )

        val taskbarLiftDp = baselineTaskbarBounds.bottom - imeTaskbarBounds.bottom
        assertTrue(
            "DesktopTaskbar must remain visible and lift by one IME height ($imeHeightDp), actual lift=$taskbarLiftDp",
            kotlin.math.abs((taskbarLiftDp - imeHeightDp).value) <= 2f,
        )

        val contentShiftDp = baselineContentBounds.bottom - imeContentBounds.bottom
        assertTrue(
            "Destination content must shift up by exactly one IME height ($imeHeightDp), actual shift=$contentShiftDp",
            kotlin.math.abs((contentShiftDp - imeHeightDp).value) <= 2f,
        )

        // Inline chat input in DesktopTaskbar remains visible and interactive while IME is open.
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Above keyboard")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Above keyboard"), sentMessages)
    }

    @Test
    fun desktopShadow_rendersOffsetSoftAndHardShadowsAndNoOpsForNone() {
        assertSame(Modifier, Modifier.desktopShadow(DesktopShadowSpec.NONE, RectangleShape))
        assertSame(
            Modifier,
            Modifier.desktopShadow(
                spec = DesktopShadowSpec(
                    enabled = true,
                    offsetX = 4.dp,
                    offsetY = 8.dp,
                    blurRadius = 6.dp,
                    color = Color.Transparent,
                ),
                shape = RoundedCornerShape(4.dp),
            ),
        )

        val softSpec = DesktopShadowSpec(
            enabled = true,
            offsetX = 16.dp,
            offsetY = 20.dp,
            blurRadius = 8.dp,
            color = Color(0xCC000000),
        )
        val hardSpec = DesktopShadowSpec(
            enabled = true,
            offsetX = 12.dp,
            offsetY = 14.dp,
            blurRadius = 0.dp,
            color = Color(0xFF000000),
        )
        var activeSpec by mutableStateOf(softSpec)
        var activeShape by mutableStateOf<androidx.compose.ui.graphics.Shape>(RoundedCornerShape(4.dp))
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(
                    modifier = Modifier
                        .size(200.dp)
                        .background(Color.White)
                        .testTag("desktop_shadow_canvas"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(60.dp)
                            .desktopShadow(spec = activeSpec, shape = activeShape)
                            .background(Color.White, activeShape),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootView = requireNotNull(hostView)

        // 1. Soft shadow: box spans [70, 130], shifted shadow spans [86, 146] x [90, 150] with 8px blur
        val softBitmap = captureNodeBitmap(rootView, "desktop_shadow_canvas")
        val softBelowColor = Color(softBitmap.getPixel(100, 144))
        val softBlurTailColor = Color(softBitmap.getPixel(100, 152))
        val softAboveColor = Color(softBitmap.getPixel(100, 56))
        assertTrue(
            "Soft shadow must darken pixels on the positive offset side (y=144), got $softBelowColor",
            softBelowColor.red < 0.7f && softBelowColor.green < 0.7f && softBelowColor.blue < 0.7f,
        )
        assertTrue(
            "Soft shadow blur must extend past the unblurred offset edge (y=152), got $softBlurTailColor",
            softBlurTailColor.red < 0.95f,
        )
        assertEquals(
            "Opposite side of positive offset (y=56) must remain unshadowed white",
            Color.White,
            softAboveColor,
        )

        // 2. Hard shadow (blurRadius = 0.dp): shifted rect spans [82, 142] x [84, 144] with crisp edge
        composeRule.runOnIdle {
            activeSpec = hardSpec
            activeShape = RectangleShape
        }
        composeRule.waitForIdle()
        val hardBitmap = captureNodeBitmap(rootView, "desktop_shadow_canvas")
        assertEquals("Hard shadow must fill inside offset bounds (y=140)", Color.Black, Color(hardBitmap.getPixel(100, 140)))
        assertEquals("Hard shadow must not bleed past offset edge (y=146)", Color.White, Color(hardBitmap.getPixel(100, 146)))
        assertEquals("Opposite side of hard shadow offset (y=56) must remain white", Color.White, Color(hardBitmap.getPixel(100, 56)))

        // 3. DesktopShadowSpec.NONE: draws no shadow pixels
        composeRule.runOnIdle { activeSpec = DesktopShadowSpec.NONE }
        composeRule.waitForIdle()
        val noneBitmap = captureNodeBitmap(rootView, "desktop_shadow_canvas")
        assertEquals("NONE shadow must leave offset side white (y=140)", Color.White, Color(noneBitmap.getPixel(100, 140)))
        assertEquals("NONE shadow must leave opposite side white (y=56)", Color.White, Color(noneBitmap.getPixel(100, 56)))
    }

    @Test
    fun desktopMenuBar_dropdownMenuZeroesSurfaceShadowElevationToAvoidDoubleShadow() {
        val expectedMenuBarChrome = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = LayoutPacks.POLISHED.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(LayoutPacks.POLISHED),
            isChamfer = LayoutPacks.POLISHED.look.card == CardStyle.CHAMFER,
        )
        assertTrue(
            "POLISHED dropdownShadow must be enabled with positive blurRadius for this regression test",
            expectedMenuBarChrome.dropdownShadow.enabled && expectedMenuBarChrome.dropdownShadow.blurRadius > 0.dp,
        )
        assertTrue(
            "LookResolver dropdownShadowElevation token must stay positive for contract compatibility",
            expectedMenuBarChrome.dropdownShadowElevation > 0.dp,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(),
                    ) {
                        Text("3D World Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val menuItemNode = composeRule.onNodeWithTag("desktop_menu_item_file_upload")
            .assertIsDisplayed()
            .fetchSemanticsNode()

        // Walk up to the DropdownMenu popup root and verify no ancestor surface stacks non-zero shadowElevation
        val ancestorShadowElevations = generateSequence(menuItemNode.layoutInfo) { it.parentInfo }
            .flatMap { layoutInfo -> extractModifierShadowElevations(layoutInfo.getModifierInfo().map { it.modifier }).asSequence() }
            .toList()
        assertTrue(
            "Desktop dropdown menu must zero surface shadowElevation when desktopShadow is attached, got $ancestorShadowElevations",
            ancestorShadowElevations.none { it > 0f },
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_sharpBevelDropdownsAttachHardOffsetDesktopShadowAndSuppressWhenFlat() {
        var activePack by mutableStateOf(LayoutPacks.WIN95)
        var flatOverlayChrome by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                val baseLook = LocalLinkpointLook.current
                val effectiveLook = if (flatOverlayChrome) {
                    baseLook.copy(flatOverlayChrome = true)
                } else {
                    baseLook
                }
                CompositionLocalProvider(LocalLinkpointLook provides effectiveLook) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeDesktopState(),
                        ) {
                            Text("3D World Viewport")
                        }
                    }
                }
            }
        }

        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            val expectedChrome = LookResolver.resolveDesktopMenuBarChrome(
                desktopAdaptation = pack.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(pack),
                flatOverlayChrome = false,
                isChamfer = pack.look.card == CardStyle.CHAMFER,
            )
            assertTrue(
                "${pack.key} dropdownShadow must be enabled with 2.dp hard-offset and 0.dp blur",
                expectedChrome.dropdownShadow.enabled &&
                    expectedChrome.dropdownShadow.offsetX == 2.dp &&
                    expectedChrome.dropdownShadow.offsetY == 2.dp &&
                    expectedChrome.dropdownShadow.blurRadius == 0.dp &&
                    expectedChrome.dropdownShadow.color.alpha > 0f,
            )
            assertEquals(
                "${pack.key} LookResolver dropdownShadowElevation must remain 0.dp for sharp-bevel",
                0.dp,
                expectedChrome.dropdownShadowElevation,
            )
            val flatChrome = LookResolver.resolveDesktopMenuBarChrome(
                desktopAdaptation = pack.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(pack),
                flatOverlayChrome = true,
                isChamfer = pack.look.card == CardStyle.CHAMFER,
            )
            assertEquals(
                "${pack.key} dropdownShadow must resolve to NONE when flatOverlayChrome is true",
                DesktopShadowSpec.NONE,
                flatChrome.dropdownShadow,
            )

            composeRule.runOnIdle {
                activePack = pack
                flatOverlayChrome = false
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
            composeRule.waitForIdle()
            val normalItemNode = composeRule.onNodeWithTag("desktop_menu_item_file_upload")
                .assertIsDisplayed()
                .fetchSemanticsNode()

            val normalAncestors = generateSequence(normalItemNode.layoutInfo) { it.parentInfo }.toList()
            val normalShadowElevations = normalAncestors
                .flatMap { layoutInfo -> extractModifierShadowElevations(layoutInfo.getModifierInfo().map { it.modifier }) }
            assertTrue(
                "${pack.key} dropdown menu must keep Material shadowElevation at 0.dp, got $normalShadowElevations",
                normalShadowElevations.none { it > 0f },
            )
            val normalDrawWithCacheCount = normalAncestors
                .flatMap { layoutInfo -> layoutInfo.getModifierInfo().map { it.modifier } }
                .count { it.javaClass.name.contains("DrawWithCache") }

            composeRule.runOnIdle { flatOverlayChrome = true }
            composeRule.waitForIdle()
            val flatItemNode = composeRule.onNodeWithTag("desktop_menu_item_file_upload")
                .assertIsDisplayed()
                .fetchSemanticsNode()

            val flatAncestors = generateSequence(flatItemNode.layoutInfo) { it.parentInfo }.toList()
            val flatShadowElevations = flatAncestors
                .flatMap { layoutInfo -> extractModifierShadowElevations(layoutInfo.getModifierInfo().map { it.modifier }) }
            assertTrue(
                "${pack.key} flat dropdown menu must keep Material shadowElevation at 0.dp, got $flatShadowElevations",
                flatShadowElevations.none { it > 0f },
            )
            val flatDrawWithCacheCount = flatAncestors
                .flatMap { layoutInfo -> layoutInfo.getModifierInfo().map { it.modifier } }
                .count { it.javaClass.name.contains("DrawWithCache") }

            assertEquals(
                "${pack.key} dropdown menu must attach Modifier.desktopShadow (DrawWithCache) unless flatOverlayChrome is true",
                flatDrawWithCacheCount + 1,
                normalDrawWithCacheCount,
            )

            // Close dropdown before switching to the next layout pack
            val _ = composeRule.onNodeWithTag("desktop_menu_item_file_upload").performKeyInput {
                pressKey(Key.Escape)
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun macAquaTaskbar_fitsAllEightDockButtonsWithoutClippingAt1024DpAndShowsOverflowCuesWhenConstrained() {
        var containerWidth by mutableStateOf(1024.dp)
        val openFloaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "radar" -> floater.copy(isOpen = true, isFocused = true)
                "chat" -> floater.copy(isOpen = true, isFocused = false)
                "friends" -> floater.copy(isOpen = true, isMinimized = true)
                else -> floater.copy(isOpen = false)
            }
        }
        val aquaPalette = Palettes.byKey("aqua_pinstripe")

        composeRule.setContent {
            LinkpointTheme(
                palette = aquaPalette,
                layout = LayoutPacks.MAC_AQUA,
            ) {
                Box(modifier = Modifier.size(width = containerWidth, height = 160.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = openFloaters,
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // At 1024.dp under Mac Aqua (1000.dp inner width), all 8 default dock buttons fit inside
        // desktop_taskbar_dock_buttons with zero clipping and no scroll overflow cues.
        val dockBounds = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val floaterPillsBounds = composeRule.onNodeWithTag("desktop_taskbar_floater_pills")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected floater pills strip >= 120.dp at 1024.dp under Mac Aqua, got ${floaterPillsBounds.width}",
            floaterPillsBounds.width >= DESKTOP_FLOATER_PILLS_MIN_WIDTH,
        )
        for (buttonId in DesktopDockButtonId.DEFAULT_DOCK_IDS) {
            val buttonBounds = composeRule.onNodeWithTag("desktop_dock_btn_${buttonId.id}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Dock button ${buttonId.id} left (${buttonBounds.left}) clipped outside dock left (${dockBounds.left})",
                buttonBounds.left >= dockBounds.left - 1.dp,
            )
            assertTrue(
                "Dock button ${buttonId.id} right (${buttonBounds.right}) clipped outside dock right (${dockBounds.right})",
                buttonBounds.right <= dockBounds.right + 1.dp,
            )
            val iconBounds = composeRule.onNodeWithTag("desktop_dock_icon_${buttonId.id}", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Dock button ${buttonId.id} icon width (${iconBounds.width}) must be positive",
                iconBounds.width > 0.dp,
            )
            assertTrue(
                "Dock button ${buttonId.id} icon (${iconBounds.left}..${iconBounds.right}) must sit within button (${buttonBounds.left}..${buttonBounds.right})",
                iconBounds.left >= buttonBounds.left - 1.dp && iconBounds.right <= buttonBounds.right + 1.dp,
            )
        }
        composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end").assertDoesNotExist()

        // Shrink viewport to 720.dp where 8 dock buttons must scroll horizontally -> end overflow cue appears.
        composeRule.runOnIdle {
            containerWidth = 720.dp
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_start").assertDoesNotExist()

        // Scroll to the last dock button (SUN) -> start overflow cue appears.
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_sun").performScrollTo()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_start").assertIsDisplayed()
    }

    @Test
    fun desktopTaskbar_activeDockButtonsRenderCheckmarkAndLeadingIconWithoutDuplicateSemantics() {
        val dockButtons = defaultDesktopDockButtons().map { btn ->
            if (btn.id == DesktopDockButtonId.FLY || btn.id == DesktopDockButtonId.SUN) {
                btn.copy(active = true)
            } else {
                btn
            }
        }
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                Box(modifier = Modifier.size(width = 1024.dp, height = 160.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = defaultDesktopFloaters(),
                                dockButtons = dockButtons,
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        for (activeId in listOf(DesktopDockButtonId.FLY, DesktopDockButtonId.SUN)) {
            val checkBounds = composeRule.onNodeWithTag("desktop_dock_active_${activeId.id}", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val iconNode = composeRule.onNodeWithTag("desktop_dock_icon_${activeId.id}", useUnmergedTree = true)
                .assertIsDisplayed()
            val iconBounds = iconNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Active checkmark (${checkBounds.right}) must precede leading icon (${iconBounds.left}) on ${activeId.id}",
                checkBounds.right <= iconBounds.left + 1.dp,
            )
            assertFalse(
                "Decorative dock icon ${activeId.id} must not expose duplicate contentDescription",
                SemanticsProperties.ContentDescription in iconNode.fetchSemanticsNode().config,
            )
        }
    }

    @Test
    fun brutalistDesktopTaskbar_skipsOffscreenDockFadeMaskAndRendersHardEdgeDividersInLtrAndRtl() {
        val openFloaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "radar" -> floater.copy(isOpen = true, isFocused = true)
                "chat" -> floater.copy(isOpen = true, isFocused = false)
                else -> floater.copy(isOpen = false)
            }
        }
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activePack,
                ) {
                    Box(modifier = Modifier.size(width = 720.dp, height = 160.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = openFloaters,
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Brutalist LTR: end overflow cue appears, offscreen graphicsLayer fade mask is skipped,
        // and parent dock Box carries the 1dp vertical edge divider DrawWithContent modifier.
        val endBoundsLtr = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_start").assertDoesNotExist()
        val dockRowLtr = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").fetchSemanticsNode()
        val dockBoundsLtr = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").getUnclippedBoundsInRoot()
        val dockRowModifiersLtr = dockRowLtr.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist desktop dock strip must skip offscreen fade mask (BlockGraphicsLayer + DrawWithContent), got ${dockRowModifiersLtr.map { it.javaClass.simpleName }}",
            dockRowModifiersLtr.none {
                it.javaClass.name.contains("BlockGraphicsLayer") || it.javaClass.name.contains("DrawWithContent")
            },
        )
        val dockContainerModifiersLtr = dockRowLtr.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "Brutalist desktop dock container must attach 1dp vertical edge divider DrawWithContent modifier",
            dockContainerModifiersLtr.any { it.javaClass.name.contains("DrawWithContent") },
        )
        val endMidX = (endBoundsLtr.left + endBoundsLtr.right) / 2
        val dockMidX = (dockBoundsLtr.left + dockBoundsLtr.right) / 2
        assertTrue(
            "In LTR, end overflow chevron ($endMidX) must sit on the right half of the dock strip (mid=$dockMidX)",
            endMidX > dockMidX,
        )

        // Brutalist RTL: end overflow chevron flips to the left edge and still skips offscreen fade mask.
        layoutDirection = LayoutDirection.Rtl
        composeRule.waitForIdle()
        val endBoundsRtl = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val dockRowRtl = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").fetchSemanticsNode()
        val dockBoundsRtl = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").getUnclippedBoundsInRoot()
        val dockRowModifiersRtl = dockRowRtl.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist RTL desktop dock strip must skip offscreen fade mask (BlockGraphicsLayer + DrawWithContent)",
            dockRowModifiersRtl.none {
                it.javaClass.name.contains("BlockGraphicsLayer") || it.javaClass.name.contains("DrawWithContent")
            },
        )
        val dockContainerModifiersRtl = dockRowRtl.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "Brutalist RTL desktop dock container must attach 1dp vertical edge divider DrawWithContent modifier",
            dockContainerModifiersRtl.any { it.javaClass.name.contains("DrawWithContent") },
        )
        val endMidXRtl = (endBoundsRtl.left + endBoundsRtl.right) / 2
        val dockMidXRtl = (dockBoundsRtl.left + dockBoundsRtl.right) / 2
        assertTrue(
            "In RTL, end overflow chevron ($endMidXRtl) must sit on the left half of the dock strip (mid=$dockMidXRtl)",
            endMidXRtl < dockMidXRtl,
        )

        // Frosted Liquid Glass pack preserves CompositingStrategy.Offscreen fade mask on dock buttons.
        layoutDirection = LayoutDirection.Ltr
        activePack = LayoutPacks.LIQUID_GLASS
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end").assertIsDisplayed()
        val lgDockRow = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").fetchSemanticsNode()
        val lgDockRowModifiers = lgDockRow.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Liquid Glass desktop dock strip must preserve offscreen fade mask (BlockGraphicsLayer + DrawWithContent), got ${lgDockRowModifiers.map { it.javaClass.simpleName }}",
            lgDockRowModifiers.any { it.javaClass.name.contains("BlockGraphicsLayer") } &&
                lgDockRowModifiers.any { it.javaClass.name.contains("DrawWithContent") },
        )
        val lgDockContainerModifiers = lgDockRow.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "Liquid Glass desktop dock container must not attach Brutalist flat edge divider DrawWithContent modifier",
            lgDockContainerModifiers.none { it.javaClass.name.contains("DrawWithContent") },
        )
    }

    @Test
    fun desktopTaskbar_rendersLocalizedSecondaryInventoryPillsAndKeepsViewMenuAtTwentyItems() {
        val base = app.linkpoint.viewer.layout.LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1024, heightDp = 768),
        )
        val closedPanels = base.panels.mapValues { (id, panel) ->
            if (id == "world_3d") panel else panel.copy(open = false, minimised = false, stackIndex = 0)
        }
        val invBase = closedPanels.getValue("inventory")
        val stateWithSecondary = base.copy(
            panels = closedPanels +
                ("inventory" to invBase.copy(open = true, minimised = false, stackIndex = 1)) +
                ("inventory#2" to invBase.copy(open = true, minimised = false, stackIndex = 3)) +
                ("inventory#3" to invBase.copy(open = true, minimised = true, stackIndex = 2)) +
                ("inventory#4" to invBase.copy(open = true, minimised = false, stackIndex = 2)),
        )
        val floaters = buildDesktopFloatersFromLayout(stateWithSecondary)
        val clickedPills = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                                clockText = "14:25",
                                onFloaterPillClick = { clickedPills += it },
                            ),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory#2_active")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("Inventory #2")
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory#3_minimized")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("Inventory #3")
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory#4_unfocused")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("Inventory #4")

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory#3_minimized")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("inventory#3"), clickedPills)

        // View menu remains strictly 20 canonical floaters (no secondary inventory#2..#4 rows).
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory#2").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory#3").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory#4").assertDoesNotExist()
    }

    @Test
    fun desktopTaskbarQuickChatPreservesDraftOnIgnoredOrErrorAndAnnouncesStatusAndErrors() {
        var nextResult: SlashCommandDispatchResult = SlashCommandDispatchResult.Ignored
        val dispatched = mutableListOf<String>()
        val snackbarHostState = SnackbarHostState()

        composeRule.setContent {
            CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    onSendNearbyChat = { message ->
                                        dispatched += message
                                        nextResult
                                    },
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val sayButton = composeRule.onNodeWithTag("desktop_taskbar_chat_say")

        // 1. Disconnected / Ignored result preserves chatDraft and does not emit error/status.
        input.performTextInput("/123 hello")
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("/123 hello"), dispatched)
        val _ = input.assertTextContains("/123 hello", substring = true)
        composeRule.onNodeWithTag("desktop_taskbar_chat_status").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar_chat_error").assertDoesNotExist()

        // 2. Validation / dispatch Error with clearInput = false preserves draft and surfaces assertive error.
        val errorMessage = "Usage: /tp x y [z] or /tp Region/x/y/z"
        nextResult = SlashCommandDispatchResult.Error(errorMessage, clearInput = false)
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        val _ = input.assertTextContains("/123 hello", substring = true)
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_error")
            .assertContentDescriptionEquals(errorMessage)
        assertEquals(errorMessage, snackbarHostState.currentSnackbarData?.visuals?.message)

        // 3. Status result clears draft, clears prior error announcement, and announces polite status.
        val statusMessage = "Draw distance set to 128 m"
        nextResult = SlashCommandDispatchResult.Status(statusMessage)
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals("", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        composeRule.onNodeWithTag("desktop_taskbar_chat_error").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_status")
            .assertContentDescriptionEquals(statusMessage)
        assertEquals(statusMessage, snackbarHostState.currentSnackbarData?.visuals?.message)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun polishedAndPspXmbDesktopShellsAvoidFloatingFrostedCapsuleChromeAndPreserveAdaptationShapes() {
        val cases = listOf(
            Triple(LayoutPacks.POLISHED, Palettes.byKey("material_design_dark"), 12.dp),
            Triple(LayoutPacks.PSP_XMB, Palettes.byKey("xmb_wave"), 8.dp),
        )
        var caseIndex by mutableIntStateOf(0)
        var glassEnabled by mutableStateOf(true)
        var capturedOverlayInsetsTop = (-1).dp
        var capturedOverlayInsetsBottom = (-1).dp
        var camHudClicks = 0

        val floaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            val (layout, palette, _) = cases[caseIndex]
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = palette,
                    layout = layout,
                ) {
                    Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = layout.navChrome,
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = floaters,
                                    camHudActive = false,
                                    onToggleCamHud = { camHudClicks++ },
                                ),
                            ),
                        ) {
                            val insets = LocalShellOverlayInsets.current
                            capturedOverlayInsetsTop = insets.calculateTopPadding()
                            capturedOverlayInsetsBottom = insets.calculateBottomPadding()
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("desktop_non_capsule_frosted_content"),
                            )
                        }
                    }
                }
            }
        }

        for (index in cases.indices) {
            val (layout, palette, expectedRadius) = cases[index]
            assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(layout))
            assertFalse(LookResolver.usesFrostedCapsuleFloaterCorners(layout))

            val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(
                desktopAdaptation = layout.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(layout),
                isChamfer = layout.look.card == CardStyle.CHAMFER,
            )
            assertEquals(
                "${layout.key} buttonShape must match DesktopAdaptation",
                RoundedCornerShape(expectedRadius),
                taskbarChrome.buttonShape,
            )
            assertEquals(
                "${layout.key} quickChatShape must match DesktopAdaptation",
                RoundedCornerShape(expectedRadius),
                taskbarChrome.quickChatShape,
            )

            for (glass in listOf(true, false)) {
                composeRule.runOnIdle {
                    caseIndex = index
                    glassEnabled = glass
                }
                composeRule.waitForIdle()

                val label = "${layout.key}/${palette.key} glass=$glass"
                composeRule.onNodeWithTag("desktop_workspace_frosted_shell").assertDoesNotExist()
                if (layout == LayoutPacks.PSP_XMB) {
                    val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertIsDisplayed()
                } else {
                    composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertDoesNotExist()
                }
                val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
                val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
                val contentBounds = composeRule.onNodeWithTag("desktop_non_capsule_frosted_content").getUnclippedBoundsInRoot()

                assertTrue(
                    "$label menu bar must be edge-to-edge, not a horizontally inset capsule (left=${menuBounds.left})",
                    menuBounds.left <= 1.dp,
                )
                assertTrue(
                    "$label taskbar must be edge-to-edge, not a horizontally inset capsule (left=${taskbarBounds.left})",
                    taskbarBounds.left <= 1.dp,
                )
                assertTrue(
                    "$label content must sit below scaffold menu bar (contentTop=${contentBounds.top}, menuBottom=${menuBounds.bottom})",
                    contentBounds.top >= menuBounds.bottom - 1.dp,
                )
                assertEquals("$label top overlay inset must be 0dp", 0.dp, capturedOverlayInsetsTop)
                assertEquals("$label bottom overlay inset must be 0dp", 0.dp, capturedOverlayInsetsBottom)
                val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
            }
        }

        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(1, camHudClicks)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktopTaskbar_usesCanonicalTokenRadiiForMacAquaLiquidGlassAndOrbitalControls() {
        val cases = listOf(
            Triple(LayoutPacks.MAC_AQUA, "aqua_pinstripe", 10.dp),
            Triple(LayoutPacks.LIQUID_GLASS, "liquid_glass", 14.dp),
            Triple(LayoutPacks.ORBITAL, "orbital_dark", 999.dp),
        )
        var caseIndex by mutableStateOf(0)
        val floaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val dockButtons = defaultDesktopDockButtons().map { btn ->
            if (btn.id == DesktopDockButtonId.INV) btn.copy(active = true) else btn
        }

        composeRule.setContent {
            val (layout, paletteKey, _) = cases[caseIndex]
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = layout,
                glassEffectsEnabled = true,
            ) {
                Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = layout.navChrome,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                dockButtons = dockButtons,
                                camHudActive = true,
                            ),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        cases.forEachIndexed { index, (layout, _, expectedRadius) ->
            composeRule.runOnIdle { caseIndex = index }
            composeRule.waitForIdle()

            val expectedShape = RoundedCornerShape(expectedRadius)
            val fullPillShape = RoundedCornerShape(999.dp)
            val controlTags = listOf(
                "desktop_taskbar_chat_form",
                "desktop_floater_pill_inventory_active",
                "desktop_taskbar_cam_hud_toggle",
                "desktop_dock_btn_inv",
            )
            controlTags.forEach { tag ->
                val node = composeRule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode()
                val shapes = extractModifierShapes(node)
                assertTrue(
                    "${layout.key} $tag must use canonical $expectedShape, got $shapes",
                    expectedShape in shapes,
                )
                if (expectedRadius != 999.dp) {
                    assertFalse(
                        "${layout.key} $tag must not override shape with $fullPillShape, got $shapes",
                        fullPillShape in shapes,
                    )
                }
            }

            if (layout == LayoutPacks.MAC_AQUA) {
                val expectedGelRadius = "cornerRadius=${expectedRadius.value}.dp"
                listOf(
                    "desktop_floater_pill_inventory_active",
                    "desktop_taskbar_cam_hud_toggle",
                    "desktop_dock_btn_inv",
                ).forEach { tag ->
                    val mods = collectModifierNamesAndStrings(
                        composeRule.onNodeWithTag(tag).fetchSemanticsNode(),
                    )
                    assertTrue(
                        "MAC_AQUA $tag must pass $expectedGelRadius to Modifier.macAquaGel, got $mods",
                        mods.any { (name, desc) ->
                            name == "ThemedMacAquaGelElement" && desc.contains(expectedGelRadius)
                        },
                    )
                }
            }
        }
    }
}
