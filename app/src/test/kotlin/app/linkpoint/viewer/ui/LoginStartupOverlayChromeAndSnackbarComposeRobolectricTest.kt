package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral unit and standalone Compose Robolectric tests verifying that [LoginStartupOverlay]
 * resolves and provides [LocalRenderedNavChromeMode] matching connected shell chrome across
 * form factors and layout packs, and mounts an overlay-scoped [LinkpointSnackbarHost] that
 * supports end-to-end Undo restoration without requiring `Root.kt`.
 */
@RunWith(RobolectricTestRunner::class)
class LoginStartupOverlayChromeAndSnackbarComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveShellNavChromeStateMatchesConnectedChromeAcrossFormFactorsAndPacks() {
        val tabletClass = classifyLinkpointWindowClass(
            widthDp = 1024f,
            heightDp = 768f,
            posture = WindowPostureState.FLAT,
            desktopFloatersEnabled = false,
        )
        assertEquals(
            RenderedNavChromeMode.START_RAIL,
            resolveShellNavChromeState(
                navChrome = LayoutPacks.DEFAULT.navChrome,
                windowClass = tabletClass,
                windowWidthDp = 1024.dp,
                windowHeightDp = 768.dp,
                desktopFloatersEnabled = false,
                keypadActive = false,
            ).renderedNavChromeMode,
        )

        val desktopClass = classifyLinkpointWindowClass(
            widthDp = 1440f,
            heightDp = 900f,
            posture = WindowPostureState.FLAT,
            desktopFloatersEnabled = true,
        )
        assertEquals(
            RenderedNavChromeMode.DESKTOP_WORKSPACE,
            resolveShellNavChromeState(
                navChrome = LayoutPacks.DEFAULT.navChrome,
                windowClass = desktopClass,
                windowWidthDp = 1440.dp,
                windowHeightDp = 900.dp,
                desktopFloatersEnabled = true,
                keypadActive = false,
            ).renderedNavChromeMode,
        )

        val phoneClass = classifyLinkpointWindowClass(
            widthDp = 390f,
            heightDp = 844f,
            posture = WindowPostureState.FLAT,
            desktopFloatersEnabled = false,
        )
        assertEquals(
            RenderedNavChromeMode.PIVOT_ONLY,
            resolveShellNavChromeState(
                navChrome = LayoutPacks.METRO.navChrome,
                windowClass = phoneClass,
                windowWidthDp = 390.dp,
                windowHeightDp = 844.dp,
                desktopFloatersEnabled = false,
                keypadActive = false,
            ).renderedNavChromeMode,
        )
        assertEquals(
            RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT,
            resolveShellNavChromeState(
                navChrome = LayoutPacks.PSP_XMB.navChrome,
                windowClass = phoneClass,
                windowWidthDp = 390.dp,
                windowHeightDp = 844.dp,
                desktopFloatersEnabled = false,
                keypadActive = false,
            ).renderedNavChromeMode,
        )
        assertEquals(
            RenderedNavChromeMode.COMPACT_BAR,
            resolveShellNavChromeState(
                navChrome = LayoutPacks.METRO.navChrome,
                windowClass = phoneClass,
                windowWidthDp = 390.dp,
                windowHeightDp = 844.dp,
                desktopFloatersEnabled = false,
                keypadActive = true,
            ).renderedNavChromeMode,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun loginStartupOverlayWideTabletPropagatesStartRailToSettingsNavigationLayoutPanel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousFloaters = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(false)
        host.resetNavigationLayoutSettings()
        host.setCompactGroupsSlot("")
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    LoginStartupOverlay(
                        host = host,
                        startupOverlay = StartupOverlay.SETTINGS,
                        gridKey = "secondlife",
                        name = "Test Resident",
                        onBack = {},
                        onNavigateOverlay = {},
                        onOpenDiagnosticsFromDev = {},
                        onOpenMcpFromDev = {},
                        onConnectAndTeleport = { _, _ -> },
                    )
                }
            }

            openNavigationLayoutPanel()

            composeRule.onNodeWithTag("settings_nav_layout_compact_slots_3").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_nav_layout_compact_slots_4").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_nav_layout_compact_slots_5").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_nav_layout_desktop_notice").assertDoesNotExist()
            val _ = composeRule.onNodeWithText(
                app.getString(R.string.settings_nav_layout_wide_rail_preview_title),
            ).assertIsDisplayed()
            val wideRailLabels = composeRule.onAllNodesWithText(
                app.getString(R.string.settings_nav_layout_status_wide_rail),
            ).fetchSemanticsNodes()
            assertTrue(
                "Expected wide rail row status labels in START_RAIL mode",
                wideRailLabels.isNotEmpty(),
            )
        } finally {
            host.setDesktopFloatersEnabled(previousFloaters)
            host.resetNavigationLayoutSettings()
            host.setCompactGroupsSlot("")
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun loginStartupOverlayDesktopFloatersInsideModalContainerPropagatesDesktopWorkspace() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousFloaters = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(true)
        host.resetNavigationLayoutSettings()
        host.setCompactGroupsSlot("")
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    DesktopOverlayModalContainer {
                        LoginStartupOverlay(
                            host = host,
                            startupOverlay = StartupOverlay.SETTINGS,
                            gridKey = "secondlife",
                            name = "Test Resident",
                            onBack = {},
                            onNavigateOverlay = {},
                            onOpenDiagnosticsFromDev = {},
                            onOpenMcpFromDev = {},
                            onConnectAndTeleport = { _, _ -> },
                        )
                    }
                }
            }

            openNavigationLayoutPanel()

            val _ = composeRule.onNodeWithTag("settings_nav_layout_desktop_notice")
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithText(
                app.getString(R.string.settings_nav_layout_saved_preview_title),
            ).assertIsDisplayed()
        } finally {
            host.setDesktopFloatersEnabled(previousFloaters)
            host.resetNavigationLayoutSettings()
            host.setCompactGroupsSlot("")
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun loginStartupOverlayMetroCompactPortraitPropagatesPivotOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousFloaters = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(false)
        host.resetNavigationLayoutSettings()
        host.setCompactGroupsSlot("")
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.METRO,
                ) {
                    LoginStartupOverlay(
                        host = host,
                        startupOverlay = StartupOverlay.SETTINGS,
                        gridKey = "secondlife",
                        name = "Test Resident",
                        onBack = {},
                        onNavigateOverlay = {},
                        onOpenDiagnosticsFromDev = {},
                        onOpenMcpFromDev = {},
                        onConnectAndTeleport = { _, _ -> },
                    )
                }
            }

            openNavigationLayoutPanel()

            val _ = composeRule.onNodeWithText(
                app.getString(R.string.settings_nav_layout_pivot_preview_title),
                ignoreCase = true,
            ).performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("settings_nav_layout_desktop_notice").assertDoesNotExist()
        } finally {
            host.setDesktopFloatersEnabled(previousFloaters)
            host.resetNavigationLayoutSettings()
            host.setCompactGroupsSlot("")
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun loginStartupOverlayPspXmbCompactPortraitPropagatesDualPivotAndCompact() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousFloaters = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(false)
        host.resetNavigationLayoutSettings()
        host.setCompactGroupsSlot("")
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PSP_XMB,
                ) {
                    LoginStartupOverlay(
                        host = host,
                        startupOverlay = StartupOverlay.SETTINGS,
                        gridKey = "secondlife",
                        name = "Test Resident",
                        onBack = {},
                        onNavigateOverlay = {},
                        onOpenDiagnosticsFromDev = {},
                        onOpenMcpFromDev = {},
                        onConnectAndTeleport = { _, _ -> },
                    )
                }
            }

            openNavigationLayoutPanel()

            val _ = composeRule.onNodeWithText(
                app.getString(R.string.settings_nav_layout_top_pivot_preview_title),
            ).assertIsDisplayed()
            val _ = composeRule.onNodeWithText(
                app.getString(R.string.settings_nav_layout_bottom_bar_preview_title),
            ).assertIsDisplayed()
        } finally {
            host.setDesktopFloatersEnabled(previousFloaters)
            host.resetNavigationLayoutSettings()
            host.setCompactGroupsSlot("")
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun loginStartupOverlayResetNavigationLayoutShowsUndoSnackbarAndRestoresPriorSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousFloaters = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(false)
        val customLayout = NavigationLayoutPreset.EXPLORER.toSettings().copy(compactPrimarySlots = 3)
        host.updateNavigationLayoutSettings { customLayout }
        host.setCompactGroupsSlot("")
        val expectedLayout = host.navigationLayoutSettings.value.normalized()
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    LoginStartupOverlay(
                        host = host,
                        startupOverlay = StartupOverlay.SETTINGS,
                        gridKey = "secondlife",
                        name = "Test Resident",
                        onBack = {},
                        onNavigateOverlay = {},
                        onOpenDiagnosticsFromDev = {},
                        onOpenMcpFromDev = {},
                        onConnectAndTeleport = { _, _ -> },
                    )
                }
            }

            openNavigationLayoutPanel()

            val _ = composeRule.onNodeWithTag("settings_nav_layout_reset")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            assertEquals(NavigationLayoutSettings.DEFAULT, host.navigationLayoutSettings.value)

            val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("undo_snackbar_action")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertEquals(expectedLayout, host.navigationLayoutSettings.value.normalized())

            // Also verify legacy compactGroupsSlot Undo restoration when starting from default layout.
            host.resetNavigationLayoutSettings()
            host.setCompactGroupsSlot("MAP")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("settings_nav_layout_reset")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            assertEquals("", host.compactGroupsSlot.value)

            val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("undo_snackbar_action")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            assertEquals("MAP", host.compactGroupsSlot.value)
        } finally {
            host.setDesktopFloatersEnabled(previousFloaters)
            host.resetNavigationLayoutSettings()
            host.setCompactGroupsSlot("")
        }
    }

    private fun openNavigationLayoutPanel() {
        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToKey(SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY}_header")
            .performClick()
        composeRule.waitForIdle()
    }
}
