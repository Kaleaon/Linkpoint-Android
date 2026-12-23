package app.linkpoint.viewer.ui

import android.view.KeyEvent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import org.junit.Assert.assertEquals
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
    fun developerSettingsTogglesKeypadModeOverride() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setKeypadModeOverrideEnabled(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                DeveloperSettingsScreen(host = app.host)
            }
        }

        val toggle = composeRule.onNodeWithTag("dev_settings_keypad_mode_toggle")
        val _ = toggle.performScrollTo()
        val _ = toggle.assertIsDisplayed()
        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertTrue(app.host.keypadModeOverrideEnabled.value)
        app.host.setKeypadModeOverrideEnabled(false)
    }

    @Test
    fun developerSettingsReportsHardwareKeypadStatusWhenOverrideIsOff() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setKeypadModeOverrideEnabled(false)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                    developerOverrideEnabled = false,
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

        // Switch remains bound to keypadModeOverrideEnabled.
        val _ = composeRule.onNodeWithTag("dev_settings_keypad_mode_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(app.host.keypadModeOverrideEnabled.value)
        val _ = composeRule.onNodeWithText(app.getString(R.string.shell_dev_keypad_mode_enabled_summary))
            .assertIsDisplayed()
        app.host.setKeypadModeOverrideEnabled(false)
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
}
