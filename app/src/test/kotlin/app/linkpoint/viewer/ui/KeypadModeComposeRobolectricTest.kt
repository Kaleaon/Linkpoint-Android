package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.data.keypadModeOverride
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class KeypadModeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun flipPhone320x533dpForcesBottomTabNavigationAcrossNonTabLayoutPacksAndPreservesTheme() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nonTabPacks = listOf(
            LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME },
            LayoutPacks.ALL.first { it.navChrome == NavChrome.TOP_PIVOT },
            LayoutPacks.ALL.first { it.navChrome == NavChrome.LEFT_RAIL },
        )
        assertEquals(NavChrome.LCARS_SPLIT_FRAME, nonTabPacks[0].navChrome)
        assertEquals(NavChrome.TOP_PIVOT, nonTabPacks[1].navChrome)
        assertEquals(NavChrome.LEFT_RAIL, nonTabPacks[2].navChrome)

        var activePack by mutableStateOf(nonTabPacks[0])
        var observedPrimary: Color? = null
        var observedLook: ResolvedLook? = null
        val softKeyHost = SoftKeyHost()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("amber"),
                    layout = activePack,
                ) {
                    observedPrimary = MaterialTheme.colorScheme.primary
                    observedLook = LocalLinkpointLook.current
                    val snack = remember { SnackbarHostState() }
                    val chromeState = ShellChromeState(
                        title = "Linkpoint",
                        subtitle = "Flip Preview",
                        balance = "L$0",
                        isWide = false,
                        snack = snack,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = activePack,
                        look = LocalLinkpointLook.current,
                    )
                    LinkpointNavChromeShell(
                        navChrome = activePack.navChrome,
                        state = chromeState,
                    ) {
                        Text("Body")
                    }
                }
            }
        }

        for (pack in nonTabPacks) {
            composeRule.runOnUiThread {
                activePack = pack
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_compact_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("nav_tab_chat").assertExists()
            val _ = composeRule.onNodeWithTag("nav_tab_people").assertExists()
            val _ = composeRule.onNodeWithTag("nav_tab_map").assertExists()
            val _ = composeRule.onNodeWithTag("nav_tab_world").assertExists()
            val _ = composeRule.onNodeWithTag("nav_tab_inventory").assertExists()
            val _ = composeRule.onNodeWithTag("nav_tab_more").assertExists()
            assertNotNull("Expected active palette color to be preserved for ${pack.key}", observedPrimary)
            assertNotNull("Expected active ResolvedLook to be preserved for ${pack.key}", observedLook)
        }
    }

    @Test
    fun softKeyBarDisplaysScreenHintsUpdatesForModalDialogAndInvokesCallbacks() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var showDialog by mutableStateOf(false)
        var screenOptionsInvoked = 0
        var screenBackInvoked = 0
        var dialogConfirmInvoked = 0
        var dialogCancelInvoked = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    val snack = remember { SnackbarHostState() }
                    val chromeState = ShellChromeState(
                        title = "Linkpoint",
                        subtitle = "Flip Phone",
                        balance = "L$0",
                        isWide = false,
                        snack = snack,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.FRIENDS,
                        onSelectDestination = {},
                        layout = LayoutPacks.DEFAULT,
                        look = LocalLinkpointLook.current,
                    )
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") { screenOptionsInvoked++ },
                        center = SoftKeyAction("Select", enabled = false) {},
                        right = SoftKeyAction("Back") { screenBackInvoked++ },
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = chromeState,
                    ) {
                        Text("Primary Screen")
                    }
                    if (showDialog) {
                        ConfirmDestructiveDialog(
                            title = "Log Out?",
                            message = "Disconnect from Second Life?",
                            confirmLabel = "Log Out",
                            dismissLabel = "Cancel",
                            onConfirm = {
                                dialogConfirmInvoked++
                                showDialog = false
                            },
                            onDismiss = {
                                dialogCancelInvoked++
                                showDialog = false
                            },
                        )
                    }
                }
            }
        }

        // Screen-level soft keys rendered
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("Options")
        val _ = composeRule.onNodeWithTag("soft_key_center").assertTextEquals("Select")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Back")

        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertEquals(1, screenOptionsInvoked)

        // Open modal dialog -> SoftKeyBar updates to dialog hints
        composeRule.runOnUiThread { showDialog = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("Log Out")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Cancel")

        // Right soft key dismisses dialog and restores screen hints
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, dialogCancelInvoked)
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("Options")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Back")

        // Reopen dialog and confirm via KEYCODE_SOFT_LEFT
        composeRule.runOnUiThread { showDialog = true }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, dialogConfirmInvoked)
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("Options")

        // Screen right soft key still works after dialog closes
        assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(1, screenBackInvoked)
    }

    @Test
    fun touchDeviceHidesSoftKeyBarAndPreservesNonTabLayoutPackChrome() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val metroPack = LayoutPacks.byKey("metro")
        val softKeyHost = SoftKeyHost()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState.INACTIVE,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = metroPack,
                ) {
                    val snack = remember { SnackbarHostState() }
                    val chromeState = ShellChromeState(
                        title = "Linkpoint",
                        subtitle = "Touch Phone",
                        balance = "L$0",
                        isWide = false,
                        snack = snack,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = metroPack,
                        look = LocalLinkpointLook.current,
                    )
                    LinkpointNavChromeShell(
                        navChrome = metroPack.navChrome,
                        state = chromeState,
                    ) {
                        Text("Touch Screen Body")
                    }
                }
            }
        }

        composeRule.onNodeWithTag("soft_key_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_compact_bar").assertDoesNotExist()
    }

    @Test
    fun developerSettingsSwitchesTriStateKeypadModeOverrideAndPersists() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setKeypadModeOverride(KeypadModeOverride.AUTO)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                DeveloperSettingsScreen(host = app.host)
            }
        }

        val toggleContainer = composeRule.onNodeWithTag("dev_settings_keypad_mode_toggle")
        val _ = toggleContainer.performScrollTo().assertIsDisplayed()

        // Select Force On
        val forceOnChip = composeRule.onNodeWithTag("dev_settings_keypad_mode_force_on")
        val _ = forceOnChip.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(KeypadModeOverride.FORCE_ON, app.host.keypadModeOverride.value)
        assertEquals(KeypadModeOverride.FORCE_ON, app.host.prefs.keypadModeOverride)

        // Select Force Off
        val forceOffChip = composeRule.onNodeWithTag("dev_settings_keypad_mode_force_off")
        val _ = forceOffChip.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(KeypadModeOverride.FORCE_OFF, app.host.keypadModeOverride.value)
        assertEquals(KeypadModeOverride.FORCE_OFF, app.host.prefs.keypadModeOverride)
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_dev_keypad_mode_forced_off_summary))
            .assertIsDisplayed()

        // Return to Auto
        val autoChip = composeRule.onNodeWithTag("dev_settings_keypad_mode_auto")
        val _ = autoChip.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(KeypadModeOverride.AUTO, app.host.keypadModeOverride.value)
        assertEquals(KeypadModeOverride.AUTO, app.host.prefs.keypadModeOverride)
    }

    @Test
    fun legacyKeypadModeOverrideEnabledMigratesToForceOn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.prefs.sp.edit()
            .remove("keypad_mode_override")
            .putBoolean("keypad_mode_override_enabled", true)
            .apply()

        assertEquals(KeypadModeOverride.FORCE_ON, app.host.prefs.keypadModeOverride)

        app.host.prefs.sp.edit()
            .remove("keypad_mode_override")
            .putBoolean("keypad_mode_override_enabled", false)
            .apply()

        assertEquals(KeypadModeOverride.AUTO, app.host.prefs.keypadModeOverride)
        app.host.setKeypadModeOverride(KeypadModeOverride.AUTO)
    }

    @Test
    fun developerSettingsReportsHardwareKeypadStatusWhenOverrideIsAuto() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setKeypadModeOverride(KeypadModeOverride.AUTO)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                    developerOverride = KeypadModeOverride.AUTO,
                ),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    DeveloperSettingsScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Keypad Hardware: ON").assertIsDisplayed()

        val panel = composeRule.onNodeWithTag("dev_settings_keypad_mode_panel")
        val _ = panel.performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_dev_keypad_mode_hardware_subtitle))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_dev_keypad_mode_hardware_summary))
            .assertIsDisplayed()

        // Selecting Force On updates host state and summary.
        val _ = composeRule.onNodeWithTag("dev_settings_keypad_mode_force_on")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(KeypadModeOverride.FORCE_ON, app.host.keypadModeOverride.value)
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_dev_keypad_mode_enabled_summary))
            .assertIsDisplayed()

        // Selecting Force Off disables keypad mode even on hardware keypad devices.
        val _ = composeRule.onNodeWithTag("dev_settings_keypad_mode_force_off")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(KeypadModeOverride.FORCE_OFF, app.host.keypadModeOverride.value)
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_dev_keypad_mode_forced_off_summary))
            .assertIsDisplayed()
        app.host.setKeypadModeOverride(KeypadModeOverride.AUTO)
    }

    @Test
    fun compactLandscape640x360dpKeepsBottomTabsAndOmitsStartRailInKeypadMode() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        val compactPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.COMPACT_DOCK }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = compactPack,
                ) {
                    val snack = remember { SnackbarHostState() }
                    val chromeState = ShellChromeState(
                        title = "Linkpoint",
                        subtitle = "Flip Landscape",
                        balance = "L$0",
                        isWide = false,
                        isCompactHeight = true,
                        viewportWidthDp = 640.dp,
                        snack = snack,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = compactPack,
                        look = LocalLinkpointLook.current,
                    )
                    LinkpointNavChromeShell(
                        navChrome = compactPack.navChrome,
                        state = chromeState,
                    ) {
                        Text("Landscape Keypad Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_compact_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_compact_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
    }

    @Test
    fun worldSoftKeysToggleHudAndMoveWithoutNavigatingToMoreAndYieldToModalDialogs() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        val worldInput = WorldInputController(InputConfig.DEFAULT).apply {
            worldActive = true
            viewportFocused = true
        }
        var composeHudFocused by mutableStateOf(false)
        var showDialog by mutableStateOf(false)
        var globalMoreCount = 0
        var worldChatExitCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    val snack = remember { SnackbarHostState() }
                    val chromeState = ShellChromeState(
                        title = "Linkpoint",
                        subtitle = "World",
                        balance = "L$0",
                        isWide = false,
                        snack = snack,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LayoutPacks.DEFAULT,
                        look = LocalLinkpointLook.current,
                    )
                    // Outer Root-level soft keys (should be overridden by world soft keys while WORLD is active).
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") { globalMoreCount++ },
                        center = SoftKeyAction("Select", enabled = false) {},
                        right = SoftKeyAction("Back") {},
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = chromeState,
                    ) {
                        RegisterSoftKeys(
                            left = if (composeHudFocused) {
                                SoftKeyAction("Move") {
                                    composeHudFocused = false
                                    worldInput.viewportFocused = true
                                }
                            } else {
                                SoftKeyAction("HUD") {
                                    composeHudFocused = true
                                    worldInput.viewportFocused = false
                                }
                            },
                            center = SoftKeyAction("Select", enabled = false) {},
                            right = SoftKeyAction("Back") { worldChatExitCount++ },
                            enabled = shouldEnableWorldSoftKeys(
                                isActive = true,
                                isInPip = false,
                                theaterCockpitActive = false,
                                anyOverlayOpen = false,
                                textInputFocused = false,
                                imeVisible = false,
                            ),
                        )
                        Text("3D World")
                    }
                    if (showDialog) {
                        ConfirmDestructiveDialog(
                            title = "Teleport?",
                            message = "Leave current region?",
                            confirmLabel = "Teleport",
                            dismissLabel = "Cancel",
                            onConfirm = { showDialog = false },
                            onDismiss = { showDialog = false },
                        )
                    }
                }
            }
        }

        // Move mode shows HUD on the left soft key.
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("HUD")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Back")

        // Pressing Menu focuses HUD and flips the soft-key label to Move without opening MORE.
        composeRule.runOnUiThread {
            assertTrue(
                dispatchSoftKeyIfEligible(
                    event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU),
                    softKeyHost = softKeyHost,
                    worldInput = worldInput,
                    currentFocus = null,
                ),
            )
        }
        composeRule.waitForIdle()
        assertTrue(composeHudFocused)
        assertEquals(0, globalMoreCount)
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("Move")

        // Pressing Soft Left returns cleanly to Move mode and flips the soft-key label back to HUD.
        composeRule.runOnUiThread {
            assertTrue(
                dispatchSoftKeyIfEligible(
                    event = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT),
                    softKeyHost = softKeyHost,
                    worldInput = worldInput,
                    currentFocus = null,
                ),
            )
        }
        composeRule.waitForIdle()
        assertTrue(!composeHudFocused)
        assertEquals(0, globalMoreCount)
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("HUD")

        // Opening a modal dialog overrides world soft keys on the LIFO stack and restores them on dismiss.
        composeRule.runOnUiThread { showDialog = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("Teleport")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Cancel")

        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("soft_key_left").assertTextEquals("HUD")
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("Back")

        // Right soft key exits to chat.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        assertEquals(1, worldChatExitCount)
    }

    @Test
    fun worldMovementPadOverlayHidesInKeypadModeUnless2dEditModeIsActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var keypadState by mutableStateOf(
            KeypadModeState(
                hasNoTouchscreen = true,
                hasDpadNavigation = true,
                has12KeyKeyboard = true,
            ),
        )
        var hud2dEditLayoutMode by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalKeypadMode provides keypadState) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    val fwd = remember { MutableInteractionSource() }
                    val left = remember { MutableInteractionSource() }
                    val right = remember { MutableInteractionSource() }
                    val back = remember { MutableInteractionSource() }
                    Box(Modifier.fillMaxSize()) {
                        WorldMovementPadOverlay(
                            host = app.host,
                            isConnected = true,
                            bottomSlots = WorldHudSlotLayout.resolve(
                                placement = ThumbstickPlacement.LEFT,
                                oneHandedMode = OneHandedHudMode.OFF,
                            ),
                            extraHudPadH = 0.dp,
                            trailingDrawerClearance = 0.dp,
                            hudBottomClearance = 0.dp,
                            hudEditLayoutMode = false,
                            hud2dEditLayoutMode = hud2dEditLayoutMode,
                            hardwareInputEnabled = true,
                            chatMiniFeedExpanded = false,
                            movementPadRevealed = true,
                            onMovementPadRevealedChange = {},
                            movementControlStyle = MovementControlStyle.DPAD,
                            camMode = CameraMode.ORBIT,
                            alwaysRun = false,
                            rlvaCanAlwaysRun = true,
                            hapticsEnabled = false,
                            joystickHorizontalMode = JoystickHorizontalMode.TURN,
                            isNarrowActionStack = true,
                            joystickDiameter = 96.dp,
                            dpadButtonSize = 48.dp,
                            movementButtonSize = 48.dp,
                            movementSpacing = 6.dp,
                            onTouchJoystickStateChange = {},
                            onPulseForwardStep = {},
                            onPulseTurnStep = {},
                            onPulseStrafeStep = {},
                            fwdInteraction = fwd,
                            leftInteraction = left,
                            rightInteraction = right,
                            backInteraction = back,
                            onSizeChanged = { _, _ -> },
                        )
                    }
                }
            }
        }

        // Hidden in keypad mode when not editing 2D HUD layout.
        composeRule.onNodeWithTag("world_dpad").assertDoesNotExist()

        // Shown in 2D HUD edit layout mode even when keypad mode is active.
        composeRule.runOnUiThread { hud2dEditLayoutMode = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_dpad").assertIsDisplayed()

        // Shown normally on touch devices when keypad mode is inactive.
        composeRule.runOnUiThread {
            hud2dEditLayoutMode = false
            keypadState = KeypadModeState.INACTIVE
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_dpad").assertIsDisplayed()
    }

    private fun dispatchImeInsets(view: View, imeBottomPx: Int) {
        composeRule.runOnUiThread {
            val imeInsets = if (imeBottomPx > 0) {
                Insets.of(0, 0, 0, imeBottomPx)
            } else {
                Insets.NONE
            }
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), imeInsets)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun nonShellSoftKeyBarHostPreservesTextFocusAndCompositionAcrossImeToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var disposeCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(developerOverride = KeypadModeOverride.FORCE_ON),
                LocalSoftKeyRegistry provides softKeyHost,
                LocalWorldInputController provides app.host.worldInput,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    NonShellSoftKeyBarHost {
                        hostView = LocalView.current
                        var value by remember { mutableStateOf("") }
                        DisposableEffect(Unit) {
                            onDispose { disposeCount++ }
                        }
                        ThemedTextField(
                            value = value,
                            onValueChange = { value = it },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("non_shell_ime_input"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val input = composeRule.onNodeWithTag("non_shell_ime_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 300)
        composeRule.onNodeWithTag("soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals(0, disposeCount)

        input.performTextInput("HelloLinkpoint")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("HelloLinkpoint", substring = true)

        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals(0, disposeCount)
    }

    @Test
    fun accessibleModalOverlayHostPreservesTextFocusAndCompositionAcrossImeToggle() {
        val softKeyHost = SoftKeyHost()
        var overlayView: View? = null
        var disposeCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(developerOverride = KeypadModeOverride.FORCE_ON),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    AccessibleModalOverlayHost(
                        paneTitle = "Keypad Modal Overlay",
                        onDismiss = {},
                    ) { headerFocusRequester, _ ->
                        overlayView = LocalView.current
                        var value by remember { mutableStateOf("") }
                        DisposableEffect(Unit) {
                            onDispose { disposeCount++ }
                        }
                        Text(
                            text = "Heading",
                            modifier = Modifier.linkpointFocusableHeader(headerFocusRequester),
                        )
                        ThemedTextField(
                            value = value,
                            onValueChange = { value = it },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("keypad_overlay_ime_input"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(overlayView)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val input = composeRule.onNodeWithTag("keypad_overlay_ime_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 280)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals(0, disposeCount)

        input.performTextInput("ModalText")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("ModalText", substring = true)

        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals(0, disposeCount)
    }

    @Test
    fun themedModalDialogPreservesTextFocusAndCompositionAcrossImeToggle() {
        val softKeyHost = SoftKeyHost()
        var dialogView: View? = null
        var disposeCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(developerOverride = KeypadModeOverride.FORCE_ON),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    ThemedModalDialog(
                        onDismissRequest = {},
                        paneTitle = "Keypad Modal Dialog",
                    ) { _ ->
                        dialogView = LocalView.current
                        var value by remember { mutableStateOf("") }
                        DisposableEffect(Unit) {
                            onDispose { disposeCount++ }
                        }
                        ThemedTextField(
                            value = value,
                            onValueChange = { value = it },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("keypad_dialog_ime_input"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(dialogView)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val input = composeRule.onNodeWithTag("keypad_dialog_ime_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        dispatchImeInsets(view, imeBottomPx = 280)
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = input.assertIsFocused()
        assertEquals(0, disposeCount)

        input.performTextInput("DialogText")
        composeRule.waitForIdle()
        val _ = input.assertTextContains("DialogText", substring = true)

        dispatchImeInsets(view, imeBottomPx = 0)
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = input.assertIsFocused()
        assertEquals(0, disposeCount)
    }

    @Test
    fun loginResponsiveLayoutPreservesFocusAcross480dpHeightShrinkWhileImeIsVisible() {
        RuntimeEnvironment.setQualifiers("w900dp-h520dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var windowLayoutClass by mutableStateOf(
            classifyWindowLayout(
                widthDp = 900f,
                heightDp = 520f,
                posture = WindowPostureState.FLAT,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides windowLayoutClass,
                LocalKeypadMode provides KeypadModeState(developerOverride = KeypadModeOverride.FORCE_ON),
                LocalSoftKeyRegistry provides softKeyHost,
                LocalWorldInputController provides app.host.worldInput,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    NonShellSoftKeyBarHost {
                        hostView = LocalView.current
                        LoginScreen(app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)
        val _ = composeRule.onNodeWithTag("login_wide_content").assertIsDisplayed()
        val nameNode = composeRule.onNodeWithTag("login_name_input")
        val _ = nameNode.requestFocus()
        composeRule.waitForIdle()
        val _ = nameNode.assertIsFocused()

        // Simulate adjustResize shrinking the window across the 480dp threshold while IME opens.
        composeRule.runOnUiThread {
            windowLayoutClass = classifyWindowLayout(
                widthDp = 900f,
                heightDp = 300f,
                posture = WindowPostureState.FLAT,
            )
        }
        dispatchImeInsets(view, imeBottomPx = (220 * view.resources.displayMetrics.density).toInt())

        val _ = composeRule.onNodeWithTag("login_wide_content").assertIsDisplayed()
        val _ = nameNode.assertIsFocused()
        nameNode.performTextInput("ResizeSafeUser")
        composeRule.waitForIdle()
        val _ = nameNode.assertTextContains("ResizeSafeUser", substring = true)
        val _ = nameNode.assertIsFocused()
        assertFalse(
            "Soft key bar should hide while IME is open",
            composeRule.onAllNodesWithTag("soft_key_bar").fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun worldInlineModesRightSoftKeyClearsDiagnosticPickAndRecentersDecoupledCameraBeforeExitingToChat() {
        val softKeyHost = SoftKeyHost()
        var composeHudFocused by mutableStateOf(false)
        var diagnosticPickMode by mutableStateOf(true)
        var isCameraDecoupled by mutableStateOf(true)
        var recenterCount = 0
        var exitToChatCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    RegisterWorldViewportSoftKeys(
                        isActive = true,
                        isInPip = false,
                        zenMode = false,
                        theaterCockpitActive = false,
                        anyOverlayOpen = false,
                        textInputFocused = false,
                        imeVisible = false,
                        composeHudFocused = composeHudFocused,
                        isCameraDecoupled = isCameraDecoupled,
                        chatMiniFeedExpanded = false,
                        hudEditLayoutMode = false,
                        hud2dEditLayoutMode = false,
                        diagnosticPickMode = diagnosticPickMode,
                        onRequestViewportFocus = { composeHudFocused = false },
                        onReleaseViewportFocusToHud = { composeHudFocused = true },
                        onRecenterCamera = {
                            recenterCount++
                            isCameraDecoupled = false
                        },
                        onExitToChat = { exitToChatCount++ },
                        onDismissChatMiniFeed = {},
                        onDismissHudEditLayoutMode = {},
                        onExitHud2dEditLayoutMode = {},
                        onDismissDiagnosticPickMode = { diagnosticPickMode = false },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // While diagnosticPickMode is active, its override sits on top (left = null, right = Back).
        assertEquals(null, softKeyHost.activeEntry.value?.left)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        // 1st right soft key clears diagnosticPickMode without recentering camera or exiting to Chat.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertFalse(diagnosticPickMode)
        assertTrue(isCameraDecoupled)
        assertEquals(0, recenterCount)
        assertEquals(0, exitToChatCount)

        // Base left soft key (HUD/Move) stays active while camera is decoupled.
        assertEquals("HUD", softKeyHost.activeEntry.value?.left?.label)
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertTrue(composeHudFocused)
        assertEquals("Move", softKeyHost.activeEntry.value?.left?.label)

        // 2nd right soft key recenters the decoupled camera without exiting to Chat.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertFalse(isCameraDecoupled)
        assertEquals(1, recenterCount)
        assertEquals(0, exitToChatCount)

        // 3rd right soft key exits World to Chat once inline modes are cleared.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, recenterCount)
        assertEquals(1, exitToChatCount)
    }

    @Test
    fun worldDockedToolSoftKeyStaysAboveBaseEntryWhenCameraDecouples() {
        val softKeyHost = SoftKeyHost()
        var dockedToolOpen by mutableStateOf(true)
        var isCameraDecoupled by mutableStateOf(false)
        var dockedCloseCount = 0
        var recenterCount = 0
        var exitToChatCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    RegisterWorldViewportSoftKeys(
                        isActive = true,
                        isInPip = false,
                        zenMode = false,
                        theaterCockpitActive = false,
                        anyOverlayOpen = false,
                        textInputFocused = false,
                        imeVisible = false,
                        composeHudFocused = false,
                        isCameraDecoupled = isCameraDecoupled,
                        chatMiniFeedExpanded = false,
                        hudEditLayoutMode = false,
                        hud2dEditLayoutMode = false,
                        diagnosticPickMode = false,
                        onRequestViewportFocus = {},
                        onReleaseViewportFocusToHud = {},
                        onRecenterCamera = {
                            recenterCount++
                            isCameraDecoupled = false
                        },
                        onExitToChat = { exitToChatCount++ },
                        onDismissChatMiniFeed = {},
                        onDismissHudEditLayoutMode = {},
                        onExitHud2dEditLayoutMode = {},
                        onDismissDiagnosticPickMode = {},
                    )
                    if (dockedToolOpen) {
                        RegisterSoftKeys(
                            left = null,
                            center = SoftKeyAction(label = "Select", legendOnly = true),
                            right = SoftKeyAction(
                                label = "Close",
                                allowDuringTextInput = true,
                                onInvoke = {
                                    dockedCloseCount++
                                    dockedToolOpen = false
                                },
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        // Decoupling the camera while a docked tool is open updates the base entry in place
        // without jumping above the docked tool override on the LIFO stack.
        composeRule.runOnUiThread { isCameraDecoupled = true }
        composeRule.waitForIdle()
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        // 1st right soft key closes the docked tool first.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertFalse(dockedToolOpen)
        assertEquals(1, dockedCloseCount)
        assertEquals(0, recenterCount)
        assertEquals(0, exitToChatCount)
        assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)

        // 2nd right soft key recenters the decoupled camera.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertFalse(isCameraDecoupled)
        assertEquals(1, recenterCount)
        assertEquals(0, exitToChatCount)

        // 3rd right soft key exits World to Chat.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, exitToChatCount)
    }
}
