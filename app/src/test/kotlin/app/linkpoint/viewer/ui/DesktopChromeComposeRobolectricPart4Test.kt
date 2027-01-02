package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.DesktopBuildCommand
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.DesktopTextTransform
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.cyberpunkChamferShape
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.resolveDesktopDropdownMenuItemShape
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarFocusIndicatorShape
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h768dp-land")
class DesktopChromeComposeRobolectricPart4Test : DesktopChromeComposeRobolectricTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun hoistedDesktopShortcuts_fireFromMenuBarDropdownAndTaskbarAndSuppressDuringInlineChat() {
        val host = testHost()
        val previousLayout = host.layoutState.value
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

            // 1. Focus in DesktopMenuBar header: WAI-ARIA navigation still works and Ctrl+I toggles Inventory.
            val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file")
            val _ = fileHeader.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = fileHeader.assertIsFocused()

            val _ = fileHeader.performKeyInput { pressKey(Key.DirectionRight) }
            composeRule.waitForIdle()
            val editHeader = composeRule.onNodeWithTag("desktop_menu_header_edit")
            val _ = editHeader.assertIsFocused()

            assertFalse(host.layoutState.value.panels["inventory"]?.open == true)
            val _ = editHeader.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.I) }
            }
            composeRule.waitForIdle()
            assertTrue(
                "Ctrl+I from menu header must open inventory floater",
                host.layoutState.value.panels["inventory"]?.open == true,
            )

            // 2. Open DesktopMenuBar dropdown: Ctrl+I closes dropdown and toggles Inventory closed.
            val _ = fileHeader.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.I) }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()
            assertFalse(
                "Ctrl+I from open menu dropdown must toggle inventory floater closed",
                host.layoutState.value.panels["inventory"]?.open == true,
            )

            // 3. Focus in DesktopTaskbar dock button: Ctrl+I toggles Inventory open again.
            val flyDockBtn = composeRule.onNodeWithTag("desktop_dock_btn_fly")
            val _ = flyDockBtn.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = flyDockBtn.assertIsFocused()
            val _ = flyDockBtn.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.I) }
            }
            composeRule.waitForIdle()
            assertTrue(
                "Ctrl+I from taskbar dock button must open inventory floater",
                host.layoutState.value.panels["inventory"]?.open == true,
            )

            // 4. Focus in DesktopInlineChatInput: Ctrl+I is suppressed and text entry remains unaffected.
            val chatInput = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
            val _ = chatInput.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            assertTrue(host.worldInput.textInputFocused)

            val _ = chatInput.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.I) }
            }
            composeRule.waitForIdle()
            assertTrue(
                "Ctrl+I must be suppressed while DesktopInlineChatInput is focused",
                host.layoutState.value.panels["inventory"]?.open == true,
            )

            chatInput.performTextInput("Hello")
            composeRule.waitForIdle()
            val _ = chatInput.assertTextContains("Hello", substring = true)
        } finally {
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun ctrlTabAndCtrlShiftTab_cycleDesktopFloatersInZOrderAndCycleNonWorldSplitPane() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    when (id) {
                        "world_3d" -> panel
                        "radar" -> panel.copy(open = true, minimised = false, stackIndex = 1)
                        "chat" -> panel.copy(open = true, minimised = false, stackIndex = 2)
                        "friends" -> panel.copy(open = true, minimised = true, stackIndex = 4)
                        "inventory" -> panel.copy(open = true, minimised = false, stackIndex = 3)
                        else -> panel.copy(open = false, minimised = false, stackIndex = 0)
                    }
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

            // Initial highest non-minimized stackIndex is "inventory" (3).
            // Registry order of open non-minimized floaters: radar, chat, inventory (friends is minimized).
            val flyDockBtn = composeRule.onNodeWithTag("desktop_dock_btn_fly")
            val _ = flyDockBtn.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()

            // Ctrl+Tab -> focuses and raises "radar"
            val _ = flyDockBtn.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.Tab) }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_active").assertExists()
            val afterFirst = host.layoutState.value.panels
            assertTrue(
                "radar must be raised above chat and inventory",
                afterFirst.getValue("radar").stackIndex > afterFirst.getValue("chat").stackIndex &&
                    afterFirst.getValue("radar").stackIndex > afterFirst.getValue("inventory").stackIndex,
            )

            // Ctrl+Tab -> focuses and raises "chat"
            val _ = flyDockBtn.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.Tab) }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_floater_pill_chat_active").assertExists()
            val afterSecond = host.layoutState.value.panels
            assertTrue(
                "chat must be raised above radar and inventory",
                afterSecond.getValue("chat").stackIndex > afterSecond.getValue("radar").stackIndex &&
                    afterSecond.getValue("chat").stackIndex > afterSecond.getValue("inventory").stackIndex,
            )

            // Ctrl+Shift+Tab -> cycles back to "radar"
            val _ = flyDockBtn.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) }
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_active").assertExists()

            // Navigate to non-world destination with switchable PersistentRadarMapPane (FRIENDS).
            host.setDesktopFloatersEnabled(false)
            composeRule.waitForIdle()
            val _ = host.requestAppNavigation(tab = "PEOPLE")
            composeRule.waitForIdle()
            // Pause autoAdvance before expanding the embedded radar/map side pane, which runs continuous animations.
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
            repeat(5) {
                composeRule.mainClock.advanceTimeBy(16L)
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
            }
            val headerTitle = composeRule.onNodeWithTag("persistent_pane_header_title")
            val bothChip = composeRule.onNodeWithTag("persistent_pane_mode_chip")
            val radarChip = composeRule.onNodeWithTag("persistent_pane_mode_radar")
            val mapChip = composeRule.onNodeWithTag("persistent_pane_mode_map")
            val _ = bothChip.performClick()
            repeat(3) {
                composeRule.mainClock.advanceTimeBy(16L)
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
            }
            val _ = headerTitle.assertTextEquals("RADAR · MAP")
            val _ = bothChip.assertTextEquals("Radar · Map")
            val _ = bothChip.assertIsSelected()
            val _ = radarChip.assertIsNotSelected()
            val _ = mapChip.assertIsNotSelected()

            val _ = bothChip.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.mainClock.advanceTimeBy(50L)

            // Ctrl+Tab cycles BOTH -> RADAR
            val _ = bothChip.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.Tab) }
            }
            composeRule.mainClock.advanceTimeBy(50L)
            val _ = headerTitle.assertTextEquals("RADAR")
            val _ = radarChip.assertIsSelected()
            val _ = bothChip.assertIsNotSelected()
            val _ = mapChip.assertIsNotSelected()
            val _ = bothChip.assertTextEquals("Radar · Map")

            // Ctrl+Shift+Tab cycles RADAR -> BOTH
            val _ = bothChip.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) }
                }
            }
            composeRule.mainClock.advanceTimeBy(50L)
            val _ = headerTitle.assertTextEquals("RADAR · MAP")
            val _ = bothChip.assertIsSelected()
            val _ = radarChip.assertIsNotSelected()
            val _ = mapChip.assertIsNotSelected()

            // Ctrl+Shift+K cycles BOTH -> RADAR
            val _ = bothChip.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    withKeyDown(Key.ShiftLeft) { pressKey(Key.K) }
                }
            }
            composeRule.mainClock.advanceTimeBy(50L)
            val _ = headerTitle.assertTextEquals("RADAR")
            val _ = radarChip.assertIsSelected()
            val _ = bothChip.assertIsNotSelected()
            val _ = mapChip.assertIsNotSelected()

            // Ctrl+Alt+K does not cycle the side pane or open Command Palette
            host.pendingWorldToolNavigation.value = null
            val _ = bothChip.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    withKeyDown(Key.AltLeft) { pressKey(Key.K) }
                }
            }
            composeRule.mainClock.advanceTimeBy(50L)
            val _ = headerTitle.assertTextEquals("RADAR")
            val _ = radarChip.assertIsSelected()
            assertNull(host.pendingWorldToolNavigation.value)

            // Ctrl+K opens Command Palette instead of cycling the persistent side pane
            val _ = bothChip.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.K) }
            }
            repeat(5) {
                composeRule.mainClock.advanceTimeBy(16L)
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
            }
            assertEquals("COMMAND_PALETTE", host.pendingWorldToolNavigation.value?.second)
            val _ = composeRule.onNodeWithTag("stub_world_viewport").assertExists()
        } finally {
            composeRule.mainClock.autoAdvance = true
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @Test
    fun executeDesktopMenuAction_wiresMiniMapVoiceAboutAndDistinctBuildCommands() {
        val host = testHost()
        val session = host.session

        // Mini-map toggle updates host.miniMapState and only switches to WORLD when enabling.
        host.setMiniMapVisible(false)
        host.pendingTabNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleMiniMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertTrue(host.miniMapState.value.visible)
        assertEquals("WORLD", host.pendingTabNavigation.value?.second)

        host.pendingTabNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleMiniMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertFalse(host.miniMapState.value.visible)
        assertNull(host.pendingTabNavigation.value)

        // OpenVoice routes to VOICE_MIXER outside desktop floaters mode, and toggles the "voice" floater in desktop floaters mode.
        host.pendingWorldToolNavigation.value = null
        val toggledFloaters = mutableListOf<String>()
        executeDesktopMenuAction(
            action = DesktopMenuAction.OpenVoice,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = false,
        )
        assertEquals("VOICE_MIXER", host.pendingWorldToolNavigation.value?.second)
        assertTrue(toggledFloaters.isEmpty())

        host.pendingWorldToolNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.OpenVoice,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = true,
        )
        assertEquals(listOf("voice"), toggledFloaters)
        assertNull(host.pendingWorldToolNavigation.value)

        // Non-floaters fallback for "voice" in navigateForDesktopFloater opens voice call UI.
        host.pendingWorldToolNavigation.value = null
        navigateForDesktopFloater(
            floaterId = "voice",
            host = host,
            onSelectDestination = {},
        )
        assertEquals("VOICE_MIXER", host.pendingWorldToolNavigation.value?.second)

        // Non-floaters fallback for "groups" selects NavDestination.GROUPS directly.
        val selectedDestinations = mutableListOf<NavDestination>()
        host.pendingTabNavigation.value = null
        host.pendingMoreNavigation.value = null
        navigateForDesktopFloater(
            floaterId = "groups",
            host = host,
            onSelectDestination = { selectedDestinations += it },
        )
        assertEquals(listOf(NavDestination.GROUPS), selectedDestinations)
        assertNull(host.pendingTabNavigation.value)
        assertNull(host.pendingMoreNavigation.value)

        // Non-floaters fallback for "notices" routes to MORE / NOTICES.
        selectedDestinations.clear()
        host.pendingTabNavigation.value = null
        host.pendingMoreNavigation.value = null
        navigateForDesktopFloater(
            floaterId = "notices",
            host = host,
            onSelectDestination = { selectedDestinations += it },
        )
        assertTrue(selectedDestinations.isEmpty())
        assertEquals("MORE", host.pendingTabNavigation.value?.second)
        assertEquals("NOTICES", host.pendingMoreNavigation.value?.second)

        host.pendingMoreNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.OpenAbout,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertEquals("HELP_GRID_STATUS", host.pendingMoreNavigation.value?.second)

        host.pendingMoreNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.OpenPreferences,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertEquals("SETTINGS", host.pendingMoreNavigation.value?.second)

        // Distinct build commands are queued on host.pendingDesktopBuildCommand.
        val buildActionToCommand = listOf(
            DesktopMenuAction.ToggleBuildTools to DesktopBuildCommand.TOGGLE_BUILD_TOOLS,
            DesktopMenuAction.BuildModeFocus to DesktopBuildCommand.MODE_FOCUS,
            DesktopMenuAction.BuildModeMove to DesktopBuildCommand.MODE_MOVE,
            DesktopMenuAction.BuildModeRotate to DesktopBuildCommand.MODE_ROTATE,
            DesktopMenuAction.BuildModeStretch to DesktopBuildCommand.MODE_STRETCH,
        )
        for ((action, expectedCommand) in buildActionToCommand) {
            host.pendingDesktopBuildCommand.value = null
            executeDesktopMenuAction(
                action = action,
                host = host,
                session = session,
                onOpenAppearance = {},
                onSelectDestination = {},
                onToggleFloater = {},
            )
            assertEquals(expectedCommand, host.pendingDesktopBuildCommand.value?.command)
        }

        // Undo / Redo no-op without opening Build Studio when closed or empty.
        host.reportWorldTool("NONE")
        host.reportBuildUndoRedoAvailability(canUndo = false, canRedo = false)
        host.pendingDesktopBuildCommand.value = null
        host.pendingTabNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.Undo,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertNull(host.pendingDesktopBuildCommand.value)
        assertNull(host.pendingTabNavigation.value)

        // Undo / Redo enqueue when Build Studio is open and history is available.
        host.reportWorldTool("BUILD_STUDIO")
        host.reportBuildUndoRedoAvailability(canUndo = true, canRedo = true)
        executeDesktopMenuAction(
            action = DesktopMenuAction.Undo,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertEquals(DesktopBuildCommand.UNDO, host.pendingDesktopBuildCommand.value?.command)

        executeDesktopMenuAction(
            action = DesktopMenuAction.Redo,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertEquals(DesktopBuildCommand.REDO, host.pendingDesktopBuildCommand.value?.command)

        // Cleanup shared host state.
        host.reportWorldTool("NONE")
        host.reportBuildUndoRedoAvailability(canUndo = false, canRedo = false)
        host.pendingDesktopBuildCommand.value = null
    }

    @Test
    fun executeDesktopMenuAction_toggleWorldMapTogglesFloaterInDesktopModeAndNavigatesOtherwise() {
        val host = testHost()
        val session = host.session
        val toggledFloaters = mutableListOf<String>()
        val selectedDestinations = mutableListOf<NavDestination>()

        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleWorldMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = { selectedDestinations += it },
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = true,
        )
        assertEquals(listOf("map"), toggledFloaters)
        assertTrue(selectedDestinations.isEmpty())

        toggledFloaters.clear()
        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleWorldMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = { selectedDestinations += it },
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = false,
        )
        assertTrue(toggledFloaters.isEmpty())
        assertEquals(listOf(NavDestination.MAP), selectedDestinations)
    }

    @Test
    fun executeDesktopMenuAction_nonFloatersMoreActionsPreserveReturnDestination() {
        val host = testHost()
        val session = host.session

        val nonFloatersMoreActions = listOf(
            DesktopMenuAction.UploadAsset to "ASSET_UPLOAD",
            DesktopMenuAction.OpenAbout to "HELP_GRID_STATUS",
            DesktopMenuAction.OpenGestures to "GESTURES",
            DesktopMenuAction.OpenAreaSearch to "AREA_SEARCH",
            DesktopMenuAction.ShowKeyboardShortcuts to "CONTROLS",
            DesktopMenuAction.OpenPreferences to "SETTINGS",
            DesktopMenuAction.OpenDiagnostics to "DIAGNOSTICS",
            DesktopMenuAction.OpenCache to "CACHE",
        )
        for ((action, expectedMoreScreen) in nonFloatersMoreActions) {
            host.pendingTabNavigation.value = null
            host.pendingTabReturnPreserve.value = null
            host.pendingMoreNavigation.value = null
            executeDesktopMenuAction(
                action = action,
                host = host,
                session = session,
                onOpenAppearance = {},
                onSelectDestination = {},
                onToggleFloater = {},
                isDesktopFloatersMode = false,
            )
            val tabReq = host.pendingTabNavigation.value
            assertNotNull("Expected tab navigation for $action", tabReq)
            assertEquals("MORE", tabReq?.second)
            assertEquals(expectedMoreScreen, host.pendingMoreNavigation.value?.second)
            assertEquals(
                "Non-floaters $action must preserve returnDestination",
                tabReq?.first,
                host.pendingTabReturnPreserve.value,
            )
        }

        host.pendingTabNavigation.value = null
        host.pendingTabReturnPreserve.value = null
        host.pendingMoreNavigation.value = null
    }

    @Test
    fun executeDesktopMenuAction_toggleWorldMapTogglesFloaterInDesktopFloatersModeAndNavigatesOtherwise() {
        val host = testHost()
        val session = host.session
        val toggledFloaters = mutableListOf<String>()
        val selectedDestinations = mutableListOf<NavDestination>()

        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleWorldMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = { selectedDestinations += it },
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = true,
        )
        assertEquals(listOf("map"), toggledFloaters)
        assertTrue(selectedDestinations.isEmpty())

        toggledFloaters.clear()
        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleWorldMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = { selectedDestinations += it },
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = false,
        )
        assertTrue(toggledFloaters.isEmpty())
        assertEquals(listOf(NavDestination.MAP), selectedDestinations)
    }

    @Test
    fun desktopMenuBarAndTaskbar_gateEditUndoRedoAndHighlightActiveMiniAndInvDockButtons() {
        val invokedActions = mutableListOf<DesktopMenuAction>()
        var canUndo by mutableStateOf(false)
        var canRedo by mutableStateOf(false)
        val openInvFloaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val activeIds = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = true,
            desktopModeEnabled = true,
            desktopFloaters = openInvFloaters,
            destination = NavDestination.WORLD,
        )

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
                                floaters = openInvFloaters,
                                dockButtons = defaultDesktopDockButtons(activeIds = activeIds),
                                canUndoBuild = canUndo,
                                canRedoBuild = canRedo,
                                clockText = "14:25",
                                onMenuAction = { invokedActions += it },
                            ),
                        ),
                    ) {
                        Text("3D World Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Active MINI and INV dock buttons render with bold label weight; inactive SNAP stays Medium.
        val miniStyle = readTextStyle(composeRule.onNodeWithTag("desktop_dock_btn_mini"), "mini")
        val invStyle = readTextStyle(composeRule.onNodeWithTag("desktop_dock_btn_inv"), "inv")
        val snapStyle = readTextStyle(composeRule.onNodeWithTag("desktop_dock_btn_snap"), "snap")
        assertEquals(FontWeight.Bold, miniStyle.fontWeight)
        assertEquals(FontWeight.Bold, invStyle.fontWeight)
        assertEquals(FontWeight.Medium, snapStyle.fontWeight)

        // Edit menu gates Undo and Redo as disabled when no build history is available.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_edit").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_undo").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_redo").assertIsNotEnabled()

        // Enabling build history enables Undo and Redo and dispatches their actions.
        canUndo = true
        canRedo = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_undo").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_redo").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_undo").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.Undo), invokedActions)
    }

    @Test
    fun win95DesktopShell_rendersTelemetryStripAndStartButtonWithoutOverflow() {
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var viewportWidthDp by mutableStateOf(1024.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = viewportWidthDp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            selectedDestination = selectedDestination,
                            onSelectDestination = { selectedDestination = it },
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                            ),
                        ),
                    ) {
                        Text("Win95 Desktop Parity Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Desktop win95_start_button opens Start menu popup, where More hub selects NavDestination.MORE
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selectedDestination)

        // Win95 desktop mode routes through DesktopWorkspaceShell with a single DesktopMenuBar,
        // DesktopTaskbar + win95_start_button + sunken taskbar clock tray, and no outer Win95 titlebar.
        composeRule.onNodeWithTag("shell_win95_root").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_top_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_titlebar_icon").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertTextContains("L$ 2,500")
        val _ = composeRule.onNodeWithTag("desktop_status_region").assertTextContains("Ahern [G]")
        val _ = composeRule.onNodeWithTag("desktop_status_fps").assertTextContains("60 FPS")
        composeRule.onNodeWithTag("desktop_status_clock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("win95_taskbar_clock_tray").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_taskbar_clock_text", useUnmergedTree = true).assertTextContains("14:25")
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_sound_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_balance_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()

        val menuButtonsBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row").getUnclippedBoundsInRoot()
        val telemetryBounds = composeRule.onNodeWithTag("desktop_menu_status_strip").getUnclippedBoundsInRoot()
        assertTrue(
            "Telemetry strip (${telemetryBounds.left}) must sit to the right of menu buttons (${menuButtonsBounds.right})",
            telemetryBounds.left >= menuButtonsBounds.right - 1.dp,
        )
        assertTrue(
            "Telemetry strip must not overflow 1024.dp viewport (right=${telemetryBounds.right})",
            telemetryBounds.right <= 1024.dp,
        )

        // Narrow desktop viewport (840dp): menu buttons remain visible while telemetry strip stays within bounds
        composeRule.runOnIdle { viewportWidthDp = 840.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_sound_button").assertDoesNotExist()
        val narrowTelemetryBounds = composeRule.onNodeWithTag("desktop_menu_status_strip").getUnclippedBoundsInRoot()
        assertTrue(
            "Telemetry strip must not overflow 840.dp viewport (right=${narrowTelemetryBounds.right})",
            narrowTelemetryBounds.right <= 840.dp,
        )
    }

    @Test
    fun win95StartButtonDoesNotDoubleFireAudioWhenSelectDestinationEmitsTabSwitch() {
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.WIN95_CLASSIC,
                            state = makeDesktopState(
                                isWide = true,
                                selectedDestination = selectedDestination,
                                onSelectDestination = { destination ->
                                    selectedDestination = destination
                                    capturedSounds += UiInteractionSound.TAB_SWITCH
                                },
                                desktopChrome = DesktopChromeState(enabled = true),
                            ),
                        ) {
                            Text("Win95 Desktop Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()

        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").performClick()
        composeRule.waitForIdle()

        assertEquals(NavDestination.MORE, selectedDestination)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), capturedSounds)
    }

    @Test
    fun win95DesktopModeWithRetroOsPaintsMenuBarAndTaskbarWithPrimarySurface() {
        var resolvedSurface = Color.Unspecified
        var resolvedSurfaceContainer = Color.Unspecified
        lateinit var rootView: View

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("retro_os"),
                layout = LayoutPacks.WIN95,
            ) {
                resolvedSurface = MaterialTheme.colorScheme.surface
                resolvedSurfaceContainer = MaterialTheme.colorScheme.surfaceContainer
                rootView = LocalView.current
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                            ),
                        ),
                    ) {
                        Text("Retro OS Win95 Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNotEquals(
            "retro_os must distinguish primary surface (#C3C7CB) from surfaceContainer (#D6D3CE)",
            resolvedSurface,
            resolvedSurfaceContainer,
        )

        val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val menuButtonsBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row").getUnclippedBoundsInRoot()
        val telemetryBounds = composeRule.onNodeWithTag("desktop_menu_status_strip").getUnclippedBoundsInRoot()
        val menuBarBounds = menuBarNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected unoccupied gap between menu buttons (${menuButtonsBounds.right}) and telemetry strip (${telemetryBounds.left})",
            telemetryBounds.left - menuButtonsBounds.right >= 16.dp,
        )

        val menuBarBitmap = captureNodeBitmap(rootView, "desktop_menu_bar")
        val gapFraction = ((menuButtonsBounds.right + telemetryBounds.left) / 2f - menuBarBounds.left) / menuBarBounds.width
        val sampleX = (menuBarBitmap.width * gapFraction).roundToInt().coerceIn(4, menuBarBitmap.width - 5)
        val sampleY = (menuBarBitmap.height / 2).coerceIn(4, menuBarBitmap.height - 5)
        val menuBarBackdropColor = Color(menuBarBitmap.getPixel(sampleX, sampleY))
        assertEquals(
            "Retro OS Win95 DesktopMenuBar backdrop must paint cs.surface (#C3C7CB) instead of cs.surfaceContainer (#D6D3CE)",
            resolvedSurface.toArgb(),
            menuBarBackdropColor.toArgb(),
        )
        assertNotEquals(
            "Retro OS Win95 DesktopMenuBar backdrop must not fall back to cs.surfaceContainer",
            resolvedSurfaceContainer.toArgb(),
            menuBarBackdropColor.toArgb(),
        )

        val taskbarBitmap = captureNodeBitmap(rootView, "desktop_taskbar")
        val taskbarBounds = taskbarNode.getUnclippedBoundsInRoot()
        assertTrue("Expected taskbar bitmap width > 0 (bounds=$taskbarBounds)", taskbarBitmap.width > 16)
        val taskbarSampleX = (taskbarBitmap.width / 2).coerceIn(4, taskbarBitmap.width - 5)
        val taskbarSampleY = (taskbarBitmap.height - 6).coerceIn(4, taskbarBitmap.height - 5)
        val taskbarBackdropColor = Color(taskbarBitmap.getPixel(taskbarSampleX, taskbarSampleY))
        assertEquals(
            "Retro OS Win95 DesktopTaskbar backdrop must paint cs.surface (#C3C7CB)",
            resolvedSurface.toArgb(),
            taskbarBackdropColor.toArgb(),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_keyboardNavigationAndActivationEmitExpectedAudioCuesWithoutPointerDuplicates() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        val dispatchedActions = mutableListOf<DesktopMenuAction>()
        val toggledFloaters = mutableListOf<String>()
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false)
                else -> floater.copy(isOpen = false, isMinimized = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    floaters = floaters,
                                    onMenuAction = { dispatchedActions += it },
                                    onToggleFloater = { toggledFloaters += it },
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        // 1. Pointer click on File header opens File dropdown -> single BUTTON_TAP
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)

        // 2. Dropdown keyboard traversal, no-op silence, menu switching, and Escape close
        capturedSounds.clear()
        val fileDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file")
        // MoveHome on first item is a no-op -> silent
        val _ = fileDropdown.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        assertTrue("MoveHome on first dropdown item must stay silent", capturedSounds.isEmpty())

        // DirectionDown -> SELECTION_TICK, MoveEnd -> SELECTION_TICK, MoveEnd again -> silent
        val _ = fileDropdown.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = fileDropdown.performKeyInput { pressKey(Key.MoveEnd) }
        composeRule.waitForIdle()
        val _ = fileDropdown.performKeyInput { pressKey(Key.MoveEnd) }
        composeRule.waitForIdle()
        assertEquals(
            listOf(UiInteractionSound.SELECTION_TICK, UiInteractionSound.SELECTION_TICK),
            capturedSounds,
        )

        // DirectionRight switches open dropdown from File to Edit -> BUTTON_TAP
        capturedSounds.clear()
        val _ = fileDropdown.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)

        // Escape closes Edit dropdown -> DRAWER_CLOSE and restores focus to Edit header
        capturedSounds.clear()
        val editDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_edit")
        val _ = editDropdown.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), capturedSounds)

        // 3. Header keyboard traversal (focus restored to Edit header)
        val editHeader = composeRule.onNodeWithTag("desktop_menu_header_edit")
        val _ = editHeader.assertIsFocused()

        // Escape when no menu is open -> silent
        capturedSounds.clear()
        val _ = editHeader.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertTrue("Escape with no open menu must stay silent", capturedSounds.isEmpty())

        // DirectionLeft moves header focus from Edit to File -> SELECTION_TICK
        val _ = editHeader.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

        // MoveHome at index 0 is a no-op -> silent
        val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file")
        val _ = fileHeader.assertIsFocused()
        capturedSounds.clear()
        val _ = fileHeader.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        assertTrue("MoveHome at index 0 must stay silent", capturedSounds.isEmpty())

        // Enter opens File dropdown (BUTTON_TAP), then Enter activates UploadAsset (suppressed because downstream More modal owns audio)
        capturedSounds.clear()
        val _ = fileHeader.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.UploadAsset), dispatchedActions)
        assertEquals(
            listOf(UiInteractionSound.BUTTON_TAP),
            capturedSounds,
        )

        // 4. Pointer click on View header + open inventory item -> single BUTTON_TAP + single TOGGLE_OFF
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("inventory"), toggledFloaters)
        assertEquals(
            listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.TOGGLE_OFF),
            capturedSounds,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_rtlKeyboardNavigationMatchesVisualMenuOrder() {
        val floaters = defaultDesktopFloaters()
        var inputModeManager: InputModeManager? = null

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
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
        composeRule.waitForIdle()

        // Confirm File is visually to the right of Edit in RTL.
        val fileBounds = composeRule.onNodeWithTag("desktop_menu_header_file").getUnclippedBoundsInRoot()
        val editBounds = composeRule.onNodeWithTag("desktop_menu_header_edit").getUnclippedBoundsInRoot()
        assertTrue(
            "In RTL, File header ($fileBounds) must be visually to the right of Edit header ($editBounds)",
            fileBounds.left > editBounds.left,
        )

        // Open File dropdown and verify DirectionLeft moves to Edit and DirectionRight moves back to File.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            pressKey(Key.DirectionLeft)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_edit").performKeyInput {
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        // Escape restores focus to File header; DirectionLeft focuses Edit and DirectionRight returns to File.
        composeRule.runOnIdle {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
        }
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file")
        val editHeader = composeRule.onNodeWithTag("desktop_menu_header_edit")
        val _ = fileHeader.assertIsFocused()

        val _ = fileHeader.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        val _ = editHeader.assertIsFocused()

        val _ = editHeader.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = fileHeader.assertIsFocused()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun desktopTaskbarPillsAndDockButtonsEmitModeAwareSemanticAudioCues() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var splitMode by mutableStateOf(SplitCockpitMode.DESKTOP_FLOATERS)
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "chat" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    Box(Modifier.size(width = 1280.dp, height = 768.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                splitMode = splitMode,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    floaters = floaters,
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        // In DESKTOP_FLOATERS mode: focused pill -> DRAWER_CLOSE, open unfocused -> SELECTION_TICK, minimized -> DRAWER_OPEN
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_chat_unfocused").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                UiInteractionSound.DRAWER_CLOSE,
                UiInteractionSound.SELECTION_TICK,
                UiInteractionSound.DRAWER_OPEN,
            ),
            capturedSounds,
        )

        // Dock buttons: HOME -> BUTTON_TAP, SNAP/AO/SUN -> silent, FLY -> TOGGLE_ON
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_home").performClick()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_snap").performClick()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_ao").performClick()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_sun").performClick()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.TOGGLE_ON),
            capturedSounds,
        )

        // Outside DESKTOP_FLOATERS mode: unfocused/minimized destination pills stay silent, focused pill still emits DRAWER_CLOSE
        composeRule.runOnIdle { splitMode = SplitCockpitMode.WIDE_HORIZONTAL }
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_chat_unfocused").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), capturedSounds)
    }

    @Test
    fun allTwentyOneLayoutPacksRenderDesktopBarsAndBarControlsWithAndWithoutGlassEffects() {
        assertEquals(21, LayoutPacks.ALL.size)

        var activePack by mutableStateOf(LayoutPacks.ALL.first())
        var glassEnabled by mutableStateOf(true)
        var camHudActive by mutableStateOf(true)
        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        val sentMessages = mutableListOf<String>()

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val dockButtons = defaultDesktopDockButtons(activeIds = setOf(DesktopDockButtonId.FLY))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        DesktopWorkspaceShell(
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = floaters,
                                    camHudActive = camHudActive,
                                    dockButtons = dockButtons,
                                    onSendNearbyChat = {
                                        sentMessages += it
                                        SlashCommandDispatchResult.ChatSent
                                    },
                                    onFloaterPillClick = { clickedPills += it },
                                    onToggleCamHud = { camHudActive = !camHudActive },
                                    onDockButtonClick = { clickedDockButtons += it },
                                ),
                            ),
                        ) {
                            Text("21-Pack Desktop Surface Treatment Parity")
                        }
                    }
                }
            }
        }

        val interactiveSpotCheckPacks = setOf(
            "liquid_glass",
            "polished",
            "orbital",
            "psp_xmb",
            "mac_aqua",
            "frutiger_aero",
            "win95",
            "skeuomorph",
        )

        for (pack in LayoutPacks.ALL) {
            val isSharpBevel = LookResolver.isSharpBevel(pack)
            val adaptation = requireNotNull(Palettes.ALL.first().desktopAdaptation)
            val expectedMenuHeight = LookResolver.resolveDesktopMenuBarChrome(adaptation, isSharpBevel).height
            val expectedTaskbarHeight = LookResolver.resolveDesktopTaskbarChrome(adaptation, isSharpBevel).height

            for (glass in listOf(true, false)) {
                composeRule.runOnIdle {
                    activePack = pack
                    glassEnabled = glass
                }
                composeRule.waitForIdle()

                val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
                val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "Pack ${pack.key} (glass=$glass) menu bar height (${menuBounds.height}) must be >= $expectedMenuHeight",
                    menuBounds.height >= expectedMenuHeight - 1.dp,
                )
                assertTrue(
                    "Pack ${pack.key} (glass=$glass) taskbar height (${taskbarBounds.height}) must be >= $expectedTaskbarHeight",
                    taskbarBounds.height >= expectedTaskbarHeight - 1.dp,
                )

                val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_menu_header_view").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").assertIsDisplayed()

                if (glass && pack.key in interactiveSpotCheckPacks) {
                    val prevPills = clickedPills.size
                    val prevDock = clickedDockButtons.size
                    val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performClick()
                    val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").performClick()
                    composeRule.waitForIdle()
                    assertEquals("Pack ${pack.key} pill click must fire", prevPills + 1, clickedPills.size)
                    assertEquals("Pack ${pack.key} dock click must fire", prevDock + 1, clickedDockButtons.size)
                }
            }
        }
    }

    @Test
    fun win95SharpBevelDesktopChrome_resolvesSquareIndicatorsDropdownItemsAndTelemetryStrip() {
        val win95Palette = Palettes.byKey("win95_classic")

        fun resolveLook(pack: app.linkpoint.viewer.theme.LayoutPack): app.linkpoint.viewer.theme.ResolvedLook {
            val cs = buildLinkpointColorScheme(win95Palette, pack)
            val extra = buildLinkpointExtraColors(win95Palette, pack, cs)
            return LookResolver.resolve(pack, cs, extra, win95Palette.effects, win95Palette.desktopAdaptation)
        }

        val win95Look = resolveLook(LayoutPacks.WIN95)
        val winampLook = resolveLook(LayoutPacks.WINAMP)
        val brutalistLook = resolveLook(LayoutPacks.BRUTALIST)
        val polishedLook = resolveLook(LayoutPacks.POLISHED)
        val skeuoLook = resolveLook(LayoutPacks.SKEUOMORPH)
        val aeroLook = resolveLook(LayoutPacks.FRUTIGER_AERO)
        val stargatePalette = Palettes.byKey("stargate_sg1")
        val stargateCs = buildLinkpointColorScheme(stargatePalette, LayoutPacks.STARGATE)
        val stargateExtra = buildLinkpointExtraColors(stargatePalette, LayoutPacks.STARGATE, stargateCs)
        val stargateLook = LookResolver.resolve(
            LayoutPacks.STARGATE,
            stargateCs,
            stargateExtra,
            stargatePalette.effects,
            stargatePalette.desktopAdaptation,
        )
        val cyberpunkPalette = Palettes.byKey("vaporwave")
        val cyberpunkCs = buildLinkpointColorScheme(cyberpunkPalette, LayoutPacks.CYBERPUNK)
        val cyberpunkExtra = buildLinkpointExtraColors(cyberpunkPalette, LayoutPacks.CYBERPUNK, cyberpunkCs)
        val cyberpunkLook = LookResolver.resolve(
            LayoutPacks.CYBERPUNK,
            cyberpunkCs,
            cyberpunkExtra,
            cyberpunkPalette.effects,
            cyberpunkPalette.desktopAdaptation,
        )

        // Taskbar focus indicator shape: RectangleShape for sharp bevel (WIN95, WINAMP) & sharp box (BRUTALIST), CircleShape for rounded packs, CutCornerShape for chamfer packs
        assertEquals(RectangleShape, resolveDesktopTaskbarFocusIndicatorShape(win95Look))
        assertEquals(RectangleShape, resolveDesktopTaskbarFocusIndicatorShape(winampLook))
        assertEquals(RectangleShape, resolveDesktopTaskbarFocusIndicatorShape(brutalistLook))
        assertEquals(CircleShape, resolveDesktopTaskbarFocusIndicatorShape(polishedLook))
        assertEquals(CircleShape, resolveDesktopTaskbarFocusIndicatorShape(skeuoLook))
        assertEquals(CircleShape, resolveDesktopTaskbarFocusIndicatorShape(aeroLook))
        assertEquals(CutCornerShape(2.dp), resolveDesktopTaskbarFocusIndicatorShape(stargateLook))
        assertEquals(cyberpunkChamferShape(2.dp), resolveDesktopTaskbarFocusIndicatorShape(cyberpunkLook))

        // Dropdown menu item shape: RectangleShape for sharp bevel packs, CutCornerShape for chamfer packs, RoundedCornerShape for rounded packs
        assertEquals(RectangleShape, resolveDesktopDropdownMenuItemShape(win95Look))
        assertEquals(RectangleShape, resolveDesktopDropdownMenuItemShape(winampLook))
        assertTrue(resolveDesktopDropdownMenuItemShape(polishedLook) is androidx.compose.foundation.shape.RoundedCornerShape)
        assertTrue(resolveDesktopDropdownMenuItemShape(skeuoLook) is androidx.compose.foundation.shape.RoundedCornerShape)
        assertEquals(
            CutCornerShape(stargateLook.desktopAdaptation.menuBar.dropdownRadius),
            resolveDesktopDropdownMenuItemShape(stargateLook),
        )
        assertEquals(
            cyberpunkChamferShape(cyberpunkLook.desktopAdaptation.menuBar.dropdownRadius),
            resolveDesktopDropdownMenuItemShape(cyberpunkLook),
        )

        // Win95 desktop mode routes through DesktopWorkspaceShell and renders desktop_menu_bar + desktop_menu_status_strip
        var desktopModeEnabled by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(
                palette = win95Palette,
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = desktopModeEnabled,
                                clockText = "14:25",
                            ),
                        ),
                    ) {
                        Text("Win95 Desktop Telemetry Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_win95_top_bar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_region").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_fps").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_status_clock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("win95_taskbar_clock_tray").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsDisplayed()

        // Compact / non-desktop mode omits desktop_menu_bar and desktop_menu_status_strip so Win95MenuBarStrip behavior stays unchanged
        composeRule.runOnIdle { desktopModeEnabled = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_menu_status_strip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_win95_top_bar").assertIsDisplayed()
    }

    @Test
    fun artDecoDesktopChrome_appliesMenuBarTokensAndSharpRuleFocusIndicator() {
        val decoPalette = Palettes.byKey("deco")
        val decoCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL)
        val decoExtra = buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL, decoCs)
        val decoLook = LookResolver.resolve(
            LayoutPacks.RULE_RAIL,
            decoCs,
            decoExtra,
            decoPalette.effects,
            decoPalette.desktopAdaptation,
        )

        assertEquals(
            "Art Deco (RULE_RAIL) sharp CardStyle.RULE must use RectangleShape focus indicator",
            RectangleShape,
            resolveDesktopTaskbarFocusIndicatorShape(decoLook),
        )

        // Verify pure label transform and resolved menu bar chrome helpers
        assertEquals("FILE", LookResolver.applyDesktopTextTransform("File", DesktopTextTransform.UPPERCASE))
        assertEquals("file", LookResolver.applyDesktopTextTransform("File", DesktopTextTransform.LOWERCASE))
        assertEquals("File", LookResolver.applyDesktopTextTransform("File", DesktopTextTransform.NONE))
        val resolvedMenuBar = LookResolver.resolveDesktopMenuBarChrome(decoLook.desktopAdaptation)
        assertEquals(11.sp, resolvedMenuBar.fontSize)
        assertEquals(0.18f, resolvedMenuBar.letterSpacingEm, 0.0001f)

        val pressCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(decoPalette, LayoutPacks.PRESS, pressCs)
        val pressLook = LookResolver.resolve(
            LayoutPacks.PRESS,
            pressCs,
            pressExtra,
            decoPalette.effects,
            decoPalette.desktopAdaptation,
        )
        assertEquals(
            "Press (CardStyle.QUIET + CornerProfile.SHARP) must use RoundedCornerShape(2.dp) focus indicator",
            RoundedCornerShape(2.dp),
            resolveDesktopTaskbarFocusIndicatorShape(pressLook),
        )

        // Non-sharp or non-BOX/BEVEL/RULE/QUIET/CHAMFER layouts retain CircleShape
        val nonSharpOrNonRulePacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.PIP_BOY,
            LayoutPacks.LCARS,
        )
        nonSharpOrNonRulePacks.forEach { pack ->
            val cs = buildLinkpointColorScheme(decoPalette, pack)
            val extra = buildLinkpointExtraColors(decoPalette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra, decoPalette.effects, decoPalette.desktopAdaptation)
            assertEquals(
                "Pack ${pack.key} must retain CircleShape focus indicator",
                CircleShape,
                resolveDesktopTaskbarFocusIndicatorShape(look),
            )
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = decoPalette,
                layout = LayoutPacks.RULE_RAIL,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(state = makeDesktopState())
                }
            }
        }
        composeRule.waitForIdle()

        val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
        val _ = fileHeader.assertTextEquals("FILE")
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").assertTextEquals("VIEW")
        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").assertTextEquals("WORLD")

        val fileStyle = readTextStyle(fileHeader, "Art Deco File menu header")
        assertEquals(11.sp, fileStyle.fontSize)
        assertEquals(0.18.em, fileStyle.letterSpacing)
    }

    @Test
    fun artDecoTaskbarDockButtons_applyUppercaseTransformTrackingAndCleanOverflowAt1000And1024Dp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val decoPalette = Palettes.byKey("deco")
        val defaultPalette = Palettes.byKey("ink")
        var useArtDeco by mutableStateOf(true)
        var viewportWidthDp by mutableStateOf(1000.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = if (useArtDeco) decoPalette else defaultPalette,
                layout = if (useArtDeco) LayoutPacks.RULE_RAIL else LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = viewportWidthDp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = defaultDesktopFloaters().map { floater ->
                                    if (floater.id == "chat") floater.copy(isOpen = true, isFocused = true) else floater
                                },
                                dockButtons = defaultDesktopDockButtons(
                                    activeIds = setOf(DesktopDockButtonId.FLY, DesktopDockButtonId.INV),
                                ),
                                camHudActive = true,
                            ),
                        ),
                    )
                }
            }
        }

        for (width in listOf(1000.dp, 1024.dp)) {
            composeRule.runOnIdle { viewportWidthDp = width }
            composeRule.waitForIdle()

            val stripNode = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").assertIsDisplayed()
            val stripBounds = stripNode.getBoundsInRoot()

            for (dockId in DesktopDockButtonId.DEFAULT_DOCK_IDS) {
                val tag = "desktop_dock_btn_${dockId.id}"
                val node = composeRule.onNodeWithTag(tag)
                val _ = node.assertExists()
                val _ = node.performScrollTo()
                composeRule.waitForIdle()
                val _ = node.assertIsDisplayed()

                val rawLabel = context.getString(dockId.labelRes)
                val expectedLabel = LookResolver.applyDesktopTextTransform(rawLabel, DesktopTextTransform.UPPERCASE)
                val _ = node.assertTextEquals(expectedLabel)
                val _ = node.assertContentDescriptionEquals(context.getString(dockId.contentDescriptionRes))

                val layoutResults = mutableListOf<TextLayoutResult>()
                val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
                assertTrue("Expected GetTextLayoutResult action on $tag at $width", action?.invoke(layoutResults) == true)
                assertTrue("Expected TextLayoutResult on $tag at $width", layoutResults.isNotEmpty())
                val layoutResult = layoutResults.first()
                assertEquals(
                    "Art Deco dock button $tag must apply 0.18.em letterSpacing at $width",
                    0.18.em,
                    layoutResult.layoutInput.style.letterSpacing,
                )
                assertEquals(
                    "Art Deco dock button $tag must remain single-line at $width",
                    1,
                    layoutResult.lineCount,
                )
                assertFalse(
                    "Art Deco dock button $tag must not ellipsize label at $width",
                    layoutResult.isLineEllipsized(0),
                )

                val bounds = node.getBoundsInRoot()
                assertTrue("Art Deco dock button $tag width must be positive at $width", bounds.width > 0.dp)
                assertTrue(
                    "Art Deco dock button $tag height (${bounds.height}) must be >= 48.dp at $width",
                    bounds.height >= 48.dp,
                )
                assertTrue(
                    "Art Deco dock button $tag must not clip vertically inside dock strip at $width",
                    bounds.top >= stripBounds.top - 1.dp && bounds.bottom <= stripBounds.bottom + 1.dp,
                )
            }
        }

        // Non-Art-Deco pack keeps default dock button label styling without Art Deco tracking override.
        composeRule.runOnIdle { useArtDeco = false }
        composeRule.waitForIdle()

        val defaultFly = composeRule.onNodeWithTag("desktop_dock_btn_fly").assertIsDisplayed()
        val _ = defaultFly.assertTextEquals(context.getString(DesktopDockButtonId.FLY.labelRes))
        val defaultFlyStyle = readTextStyle(defaultFly, "Default pack Fly dock button")
        assertNotEquals(
            "Default pack dock button must not inherit Art Deco 0.18.em letterSpacing",
            0.18.em,
            defaultFlyStyle.letterSpacing,
        )
    }

    @Test
    fun desktopMenuBar_appliesNoneAndLowercaseMenuBarTokensByPalette() {
        val paperPalette = Palettes.byKey("paper")
        val metroPalette = Palettes.byKey("metro")
        var useMetro by mutableStateOf(false)

        composeRule.setContent {
            val activePalette = if (useMetro) metroPalette else paperPalette
            val activeLayout = if (useMetro) LayoutPacks.METRO else CanonicalLayoutPacks.COMPACT
            LinkpointTheme(
                palette = activePalette,
                layout = activeLayout,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(state = makeDesktopState())
                }
            }
        }
        composeRule.waitForIdle()

        // paper palette uses DesktopTextTransform.NONE with 11.sp and 0.08.em tracking
        val paperFileHeader = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
        val _ = paperFileHeader.assertTextEquals("File")
        val paperStyle = readTextStyle(paperFileHeader, "Paper File menu header")
        assertEquals(11.sp, paperStyle.fontSize)
        assertEquals(0.08.em, paperStyle.letterSpacing)

        // metro palette uses DesktopTextTransform.LOWERCASE with 11.sp and 0.02.em tracking
        useMetro = true
        composeRule.waitForIdle()

        val metroFileHeader = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
        val _ = metroFileHeader.assertTextEquals("file")
        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").assertTextEquals("world")
        val metroStyle = readTextStyle(metroFileHeader, "Metro File menu header")
        assertEquals(11.sp, metroStyle.fontSize)
        assertEquals(0.02.em, metroStyle.letterSpacing)
    }

    @Test
    fun chamferedDesktopChrome_resolvesCutCornerShapesAndRendersAcrossStargateCyberpunkSharpAndRoundedPacks() {
        val basePalette = Palettes.byKey("ink")

        fun resolveLookFor(pack: app.linkpoint.viewer.theme.LayoutPack): app.linkpoint.viewer.theme.ResolvedLook {
            val cs = buildLinkpointColorScheme(basePalette, pack)
            val extra = buildLinkpointExtraColors(basePalette, pack, cs)
            return LookResolver.resolve(pack, cs, extra, basePalette.effects, pack.desktopAdaptation)
        }

        val stargateLook = resolveLookFor(LayoutPacks.STARGATE)
        val cyberpunkLook = resolveLookFor(CanonicalLayoutPacks.CYBERPUNK)
        val win95Look = resolveLookFor(LayoutPacks.WIN95)
        val polishedLook = resolveLookFor(LayoutPacks.POLISHED)

        // Dropdown menu item shape resolves two-corner cyberpunkChamferShape for Cyberpunk, four-corner CutCornerShape for Stargate, RectangleShape for sharp bevel, RoundedCornerShape for rounded
        assertEquals(CutCornerShape(6.dp), resolveDesktopDropdownMenuItemShape(stargateLook))
        assertEquals(cyberpunkChamferShape(10.dp), resolveDesktopDropdownMenuItemShape(cyberpunkLook))
        assertEquals(RectangleShape, resolveDesktopDropdownMenuItemShape(win95Look))
        assertTrue(resolveDesktopDropdownMenuItemShape(polishedLook) is RoundedCornerShape)

        // Menu bar & taskbar chrome resolvers match ChamferMode
        val stargateMenu = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = stargateLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(stargateLook),
            isChamfer = stargateLook.look.card == CardStyle.CHAMFER,
            chamferMode = stargateLook.chamferMode,
        )
        assertEquals(CutCornerShape(4.dp), stargateMenu.controlShape)
        assertEquals(CutCornerShape(6.dp), stargateMenu.dropdownShape)

        val stargateTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = stargateLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(stargateLook),
            isChamfer = stargateLook.look.card == CardStyle.CHAMFER,
            chamferMode = stargateLook.chamferMode,
        )
        assertEquals(CutCornerShape(4.dp), stargateTaskbar.buttonShape)
        assertEquals(CutCornerShape(4.dp), stargateTaskbar.quickChatShape)

        val cyberpunkMenu = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = cyberpunkLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunkLook),
            isChamfer = cyberpunkLook.look.card == CardStyle.CHAMFER,
            chamferMode = cyberpunkLook.chamferMode,
        )
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkMenu.controlShape)
        assertEquals(cyberpunkChamferShape(10.dp), cyberpunkMenu.dropdownShape)

        val cyberpunkTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = cyberpunkLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunkLook),
            isChamfer = cyberpunkLook.look.card == CardStyle.CHAMFER,
            chamferMode = cyberpunkLook.chamferMode,
        )
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkTaskbar.buttonShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkTaskbar.quickChatShape)

        // Render full DesktopMenuBar (with open dropdown) and DesktopTaskbar across Stargate, Cyberpunk, Win95, and Polished
        var activePack by mutableStateOf(LayoutPacks.STARGATE)
        composeRule.setContent {
            LinkpointTheme(
                palette = basePalette,
                layout = activePack,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(
                        state = makeDesktopState(),
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                    DesktopTaskbar(
                        state = makeDesktopState(),
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }

        val packs = listOf(
            LayoutPacks.STARGATE,
            CanonicalLayoutPacks.CYBERPUNK,
            LayoutPacks.WIN95,
            LayoutPacks.POLISHED,
        )
        for (pack in packs) {
            composeRule.runOnIdle { activePack = pack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
        }
    }
}
