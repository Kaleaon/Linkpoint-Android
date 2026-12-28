package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.login.Grid
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.Prefs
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
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class KeypadModeComposeRobolectricTest {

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

        val toggleGroup = composeRule.onNodeWithTag("dev_settings_keypad_mode_toggle")
        val _ = toggleGroup.performScrollTo()
        val _ = toggleGroup.assertIsDisplayed()

        val forceOnChip = composeRule.onNodeWithTag("dev_settings_keypad_mode_force_on")
        val _ = forceOnChip.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(KeypadModeOverride.FORCE_ON, app.host.keypadModeOverride.value)
        assertTrue(app.host.keypadModeOverrideEnabled.value)
        assertEquals(KeypadModeOverride.FORCE_ON, Prefs(app).keypadModeOverride)

        val forceOffChip = composeRule.onNodeWithTag("dev_settings_keypad_mode_force_off")
        val _ = forceOffChip.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(KeypadModeOverride.FORCE_OFF, app.host.keypadModeOverride.value)
        assertFalse(app.host.keypadModeOverrideEnabled.value)
        assertEquals(KeypadModeOverride.FORCE_OFF, Prefs(app).keypadModeOverride)
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_dev_keypad_mode_forced_off_summary))
            .assertIsDisplayed()

        val autoChip = composeRule.onNodeWithTag("dev_settings_keypad_mode_auto")
        val _ = autoChip.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(KeypadModeOverride.AUTO, app.host.keypadModeOverride.value)
        assertFalse(app.host.keypadModeOverrideEnabled.value)
        assertEquals(KeypadModeOverride.AUTO, Prefs(app).keypadModeOverride)

        // Verify legacy boolean preference migration when string key is absent.
        app.getSharedPreferences("linkpoint", android.content.Context.MODE_PRIVATE)
            .edit()
            .remove("keypad_mode_override")
            .putBoolean("keypad_mode_override_enabled", true)
            .commit()
        assertEquals(KeypadModeOverride.FORCE_ON, Prefs(app).keypadModeOverride)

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
        assertTrue(app.host.keypadModeOverrideEnabled.value)
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_dev_keypad_mode_enabled_summary))
            .assertIsDisplayed()

        // Selecting Force Off disables keypad mode even on hardware keypad devices.
        val _ = composeRule.onNodeWithTag("dev_settings_keypad_mode_force_off")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(KeypadModeOverride.FORCE_OFF, app.host.keypadModeOverride.value)
        assertFalse(app.host.keypadModeOverrideEnabled.value)
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_dev_keypad_mode_forced_off_subtitle))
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
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    fun nonShellSoftKeyBarHostPreservesTextFieldFocusAndCompositionAcrossImeToggles() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp")
        val softKeyHost = SoftKeyHost()
        var hostView: View? = null
        var disposals = 0
        var typedText by mutableStateOf("")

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
                    hostView = LocalView.current
                    RegisterSoftKeys(
                        left = SoftKeyAction("Options") {},
                        center = SoftKeyAction("Select", legendOnly = true),
                        right = SoftKeyAction("Back") {},
                    )
                    NonShellSoftKeyBarHost {
                        DisposableEffect(Unit) {
                            onDispose { disposals++ }
                        }
                        val focusRequester = remember { FocusRequester() }
                        OutlinedTextField(
                            value = typedText,
                            onValueChange = { typedText = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .testTag("non_shell_text_field"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("non_shell_text_field")
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val _ = field.performClick()
        composeRule.waitForIdle()
        val _ = field.assertIsFocused()

        // Show IME -> SoftKeyBar hides, but text field keeps focus and never disposes.
        composeRule.runOnUiThread {
            dispatchImeInsets(requireNotNull(hostView), imeBottomPx = 320)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("soft_key_bar").assertDoesNotExist()
        val _ = field.assertIsFocused()
        assertEquals(0, disposals)

        field.performTextInput("resident")
        composeRule.waitForIdle()
        val _ = field.assertTextContains("resident")

        // Hide IME -> SoftKeyBar reappears, text field still keeps focus and zero disposals.
        composeRule.runOnUiThread {
            dispatchImeInsets(requireNotNull(hostView), imeBottomPx = 0)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed()
        val _ = field.assertIsFocused()
        assertEquals(0, disposals)
    }

    @Test
    fun accessibleModalOverlayHostPreservesTextFieldFocusAndCompositionAcrossImeToggles() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp")
        val softKeyHost = SoftKeyHost()
        var modalView: View? = null
        var disposals = 0
        var typedText by mutableStateOf("")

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
                    AccessibleModalOverlayHost(
                        paneTitle = "Test Input Overlay",
                        overlayTestTag = "ime_test_accessible_overlay",
                        onDismiss = {},
                    ) { _, _ ->
                        modalView = LocalView.current
                        DisposableEffect(Unit) {
                            onDispose { disposals++ }
                        }
                        OutlinedTextField(
                            value = typedText,
                            onValueChange = { typedText = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("accessible_modal_text_field"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("accessible_modal_text_field")
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = field.performClick()
        composeRule.waitForIdle()
        val _ = field.assertIsFocused()

        composeRule.runOnUiThread {
            dispatchImeInsets(requireNotNull(modalView), imeBottomPx = 320)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = field.assertIsFocused()
        assertEquals(0, disposals)

        field.performTextInput("hello")
        composeRule.waitForIdle()
        val _ = field.assertTextContains("hello")

        composeRule.runOnUiThread {
            dispatchImeInsets(requireNotNull(modalView), imeBottomPx = 0)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = field.assertIsFocused()
        assertEquals(0, disposals)
    }

    @Test
    fun themedModalDialogPreservesTextFieldFocusAndCompositionAcrossImeToggles() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp")
        val softKeyHost = SoftKeyHost()
        var dialogView: View? = null
        var disposals = 0
        var typedText by mutableStateOf("")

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
                    ThemedModalDialog(
                        onDismissRequest = {},
                        paneTitle = "Test Input Dialog",
                    ) {
                        dialogView = LocalView.current
                        DisposableEffect(Unit) {
                            onDispose { disposals++ }
                        }
                        OutlinedTextField(
                            value = typedText,
                            onValueChange = { typedText = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("themed_modal_text_field"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("themed_modal_text_field")
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = field.performClick()
        composeRule.waitForIdle()
        val _ = field.assertIsFocused()

        composeRule.runOnUiThread {
            dispatchImeInsets(requireNotNull(dialogView), imeBottomPx = 320)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("modal_soft_key_bar").assertDoesNotExist()
        val _ = field.assertIsFocused()
        assertEquals(0, disposals)

        field.performTextInput("world")
        composeRule.waitForIdle()
        val _ = field.assertTextContains("world")

        composeRule.runOnUiThread {
            dispatchImeInsets(requireNotNull(dialogView), imeBottomPx = 0)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("modal_soft_key_bar").assertIsDisplayed()
        val _ = field.assertIsFocused()
        assertEquals(0, disposals)
    }

    @Test
    fun loginResponsiveLayoutPreservesWideLayoutAndTextFieldFocusAcrossAdjustResizeImeToggle() {
        RuntimeEnvironment.setQualifiers("w960dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var hostView: View? = null
        var disposals = 0
        var username by mutableStateOf("")
        var simulatedHeightDp by mutableStateOf(600f)

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 960.dp.toPx().roundToInt() }
            val heightPx = with(density) { simulatedHeightDp.dp.toPx().roundToInt() }
            val dynamicWindowInfo = remember(widthPx, heightPx) {
                object : WindowInfo {
                    override val isWindowFocused: Boolean = true
                    override val containerSize: IntSize = IntSize(widthPx, heightPx)
                }
            }
            CompositionLocalProvider(
                LocalWindowInfo provides dynamicWindowInfo,
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalWindowLayoutClass provides classifyWindowLayout(960f, simulatedHeightDp, WindowPostureState.FLAT),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    hostView = LocalView.current
                    LoginResponsiveLayout(
                        host = app.host,
                        grid = Grid(
                            key = "second_life",
                            label = "Second Life",
                            loginUrl = "https://login.agni.lindenlab.com/cgi-bin/login.cgi",
                        ),
                        selectedDest = null,
                        paletteKey = "obsidian",
                        layoutKey = LayoutPacks.DEFAULT.key,
                        appLanguageTag = "",
                        compactPane = CompactLoginPane.SIGN_IN,
                        savedReports = emptyList(),
                        loginFormCard = { cardModifier ->
                            DisposableEffect(Unit) {
                                onDispose { disposals++ }
                            }
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                modifier = cardModifier.testTag("login_ime_focus_field"),
                            )
                        },
                        onOpenLanguagePicker = {},
                        onOpenAppearance = {},
                        onOpenSettings = {},
                        onCompactPaneChange = {},
                        onSelectSplashDestination = { _, _ -> },
                        onClearSplashDestination = {},
                        onOpenCrashDiagnostics = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("login_ime_focus_field")
        val _ = composeRule.onNodeWithTag("login_wide_content").assertIsDisplayed()
        val _ = field.performClick()
        composeRule.waitForIdle()
        val _ = field.assertIsFocused()

        // Simulate adjustResize shrinking window height across the 480dp threshold while IME opens.
        composeRule.runOnUiThread {
            dispatchImeInsets(requireNotNull(hostView), imeBottomPx = 260)
            simulatedHeightDp = 340f
            Snapshot.sendApplyNotifications()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_wide_content").assertIsDisplayed()
        val _ = field.assertIsFocused()
        assertEquals(0, disposals)

        field.performTextInput("avatar")
        composeRule.waitForIdle()
        val _ = field.assertTextContains("avatar")

        // Restore height and hide IME.
        composeRule.runOnUiThread {
            simulatedHeightDp = 600f
            dispatchImeInsets(requireNotNull(hostView), imeBottomPx = 0)
            Snapshot.sendApplyNotifications()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_wide_content").assertIsDisplayed()
        val _ = field.assertIsFocused()
        assertEquals(0, disposals)
    }
}
