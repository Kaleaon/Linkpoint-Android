package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.feature.settings.R as SettingsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Behavioral Compose Robolectric tests verifying:
 * - Direct 2D HUD layout editor launch from [QuickPrefsDrawer] without routing through Settings.
 * - [WorldHudOverlayState.enterHud2dEditLayoutMode] closing Quick-Prefs and activating 2D edit mode in place.
 * - Undo snackbar snapshot & restoration for both World 2D banner resets and Settings full HUD layout resets.
 * - Disabled / no-op guard when no custom positions or non-default layout settings exist.
 */
@RunWith(RobolectricTestRunner::class)
class HudLayoutQuickLaunchAndUndoComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildAllSixClusterPositions(): Map<Hud2dClusterId, Hud2dClusterPosition> = mapOf(
        Hud2dClusterId.TOP_ESSENTIALS to Hud2dClusterPosition(0.5f, 0f),
        Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(1f, 0.5f),
        Hud2dClusterId.ACTION_CLUSTER to Hud2dClusterPosition(0f, 0.5f),
        Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.5f, 1f),
        Hud2dClusterId.MINIMAP to Hud2dClusterPosition(0f, 0f),
        Hud2dClusterId.PERF_LAG to Hud2dClusterPosition(1f, 0f),
    )

    private fun buildFullyCustomizedHudLayout(): HudOverlayLayoutSettings = HudOverlayLayoutSettings(
        globalScale = 1.25f,
        horizontalPadding = 0.12f,
        topPadding = 0.08f,
        bottomPadding = 0.16f,
        clusterPositions = buildAllSixClusterPositions(),
        topEssentialsScale = 0.85f,
        movementPadScale = 1.15f,
        actionClusterScale = 1.20f,
        chatBarScale = 0.90f,
        minimapScale = 1.30f,
        perfOverlayScale = 0.80f,
    ).normalized()

    @Test
    fun quickPrefsDrawerExposes48dpDirectEdit2dHudLayoutButtonAlongsideSettingsRow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        var closeCount = 0
        var openSettingsCount = 0
        var edit2dCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = { closeCount += 1 },
                    onOpenHudLayoutSettings = { openSettingsCount += 1 },
                    onEdit2dHudLayout = { edit2dCount += 1 },
                )
            }
        }
        composeRule.waitForIdle()

        val settingsRow = composeRule.onNodeWithTag("quick_prefs_hud_layout_settings_row")
        val _ = settingsRow.performScrollTo()
        val _ = settingsRow.assertIsDisplayed()

        val edit2dButton = composeRule.onNodeWithTag("quick_prefs_edit_2d_hud_layout_button")
        val _ = edit2dButton.performScrollTo()
        val _ = edit2dButton.assertIsDisplayed()
        val _ = edit2dButton.assertWidthIsAtLeast(48.dp)
        val _ = edit2dButton.assertHeightIsAtLeast(48.dp)
        val _ = edit2dButton.performClick()
        composeRule.waitForIdle()

        assertEquals("Tapping Edit 2D HUD Layout must close Quick-Prefs", 1, closeCount)
        assertEquals("Tapping Edit 2D HUD Layout must enter 2D edit mode directly", 1, edit2dCount)
        assertEquals("Tapping Edit 2D HUD Layout must not navigate to Settings", 0, openSettingsCount)
    }

    @Test
    fun worldOverlayStateEnters2dEditModeDirectlyFromQuickPrefs() {
        val initial = WorldHudOverlayState(activeTool = ActiveWorldTool.QUICK_PREFS)
        val next = initial.enterHud2dEditLayoutMode()

        assertEquals(ActiveWorldTool.NONE, next.activeTool)
        assertTrue(next.hud2dEditLayoutMode)
    }

    @Test
    fun world2dBannerResetSnapshotsClusterPositionsAndUndoRestoresWhilePreservingScalesAndPaddings() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialLayout = buildFullyCustomizedHudLayout()
        host.updateHudOverlayLayoutSettings { initialLayout }

        val snackbarHost = SnackbarHostState()

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            val layout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHost) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Hud2dLayoutEditBanner(
                            hasCustomPositions = layout.hasCustomClusterPositions,
                            onResetLayout = {
                                resetHud2dClusterPositionsWithUndo(
                                    host = host,
                                    ctx = app,
                                    scope = scope,
                                    snackbarHost = snackbarHost,
                                )
                            },
                            onDone = {},
                        )
                        LinkpointSnackbarHost(
                            hostState = snackbarHost,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val resetBtn = composeRule.onNodeWithTag("world_hud_2d_edit_reset")
        val _ = resetBtn.assertIsDisplayed()
        val _ = resetBtn.assertIsEnabled()
        val _ = resetBtn.assertTextEquals(
            app.getString(
                UiComponentsR.string.hud_layout_edit_2d_reset_button,
                app.getString(SettingsR.string.hud_layout_orientation_portrait),
            ),
        )
        val _ = resetBtn.performClick()
        composeRule.waitForIdle()

        val afterReset = host.hudOverlayLayoutSettings.value
        assertTrue("Banner reset must clear all 6 custom cluster positions", afterReset.clusterPositions.isEmpty())
        assertEquals("Banner reset must preserve global scale", initialLayout.globalScale, afterReset.globalScale, 1e-4f)
        assertEquals(
            "Banner reset must preserve horizontal padding",
            initialLayout.horizontalPadding,
            afterReset.horizontalPadding,
            1e-4f,
        )
        assertEquals("Banner reset must preserve top padding", initialLayout.topPadding, afterReset.topPadding, 1e-4f)
        assertEquals("Banner reset must preserve bottom padding", initialLayout.bottomPadding, afterReset.bottomPadding, 1e-4f)
        assertEquals(
            "Banner reset must preserve cluster scales",
            initialLayout.minimapScale,
            afterReset.minimapScale,
            1e-4f,
        )

        val _ = composeRule.onNodeWithText(
            app.getString(
                SettingsR.string.hud_layout_edit_2d_reset_undo,
                app.getString(SettingsR.string.hud_layout_orientation_portrait),
            ),
        ).assertIsDisplayed()
        val undoNode = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_undo_action))
        val _ = undoNode.assertIsDisplayed()
        val _ = undoNode.performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Tapping Undo must restore all 6 cluster positions while keeping scales and paddings intact",
            initialLayout,
            host.hudOverlayLayoutSettings.value,
        )
    }

    @Test
    fun world2dBannerResetStaysDisabledAndShowsNoSnackbarWhenNoCustomPositionsExist() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val scalesOnly = HudOverlayLayoutSettings.DEFAULT.copy(globalScale = 1.20f, horizontalPadding = 0.10f).normalized()
        host.updateHudOverlayLayoutSettings { scalesOnly }

        val snackbarHost = SnackbarHostState()
        lateinit var capturedScope: CoroutineScope

        composeRule.setContent {
            capturedScope = rememberCoroutineScope()
            val layout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Hud2dLayoutEditBanner(
                    hasCustomPositions = layout.hasCustomClusterPositions,
                    onResetLayout = {
                        resetHud2dClusterPositionsWithUndo(host, app, capturedScope, snackbarHost)
                    },
                    onDone = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_hud_2d_edit_reset").assertIsNotEnabled()

        composeRule.runOnIdle {
            resetHud2dClusterPositionsWithUndo(host, app, capturedScope, snackbarHost)
        }
        composeRule.waitForIdle()

        assertNull("Resetting with no custom positions must not show a snackbar", snackbarHost.currentSnackbarData)
        assertEquals(scalesOnly, host.hudOverlayLayoutSettings.value)
    }

    @Test
    fun settingsHudLayoutResetSnapshotsAllSixteenFieldsAndUndoRestoresAllValues() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialLayout = buildFullyCustomizedHudLayout()
        host.updateHudOverlayLayoutSettings { initialLayout }
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        host.openSettingsTargetKey.value = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY

        val snackbarHost = SnackbarHostState()

        composeRule.setContent {
            val hostState = remember { snackbarHost }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides hostState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        SettingsScreen(host = host)
                        LinkpointSnackbarHost(
                            hostState = hostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val resetBtn = composeRule.onNodeWithTag("settings_hud_layout_reset_button")
        val _ = resetBtn.performScrollTo()
        val _ = resetBtn.assertIsDisplayed()
        val _ = resetBtn.assertIsEnabled()
        val _ = resetBtn.assertTextEquals(app.getString(R.string.hud_layout_reset_button))
        val showPrimaryBtn = composeRule.onNodeWithTag("settings_hud_layout_show_all_button")
        val _ = showPrimaryBtn.performScrollTo()
        val _ = showPrimaryBtn.assertIsDisplayed()
        val _ = showPrimaryBtn.assertTextEquals(app.getString(R.string.hud_visibility_show_all_button))
        val _ = resetBtn.performScrollTo()
        val _ = resetBtn.performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Settings reset must reset all 16 HUD layout settings to defaults",
            HudOverlayLayoutSettings.DEFAULT,
            host.hudOverlayLayoutSettings.value,
        )

        val _ = composeRule.onNodeWithText(app.getString(SettingsR.string.hud_layout_reset_undo)).assertIsDisplayed()
        val undoNode = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_undo_action))
        val _ = undoNode.assertIsDisplayed()
        val _ = undoNode.performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Tapping Undo must restore all 16 prior HUD layout settings",
            initialLayout,
            host.hudOverlayLayoutSettings.value,
        )
    }

    @Test
    fun settingsHudLayoutResetStaysDisabledAndShowsNoSnackbarWhenAlreadyDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetHudOverlayLayoutSettings()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        host.openSettingsTargetKey.value = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY

        val snackbarHost = SnackbarHostState()
        lateinit var capturedScope: CoroutineScope

        composeRule.setContent {
            capturedScope = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHost) {
                    SettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val resetBtn = composeRule.onNodeWithTag("settings_hud_layout_reset_button")
        val _ = resetBtn.performScrollTo()
        val _ = resetBtn.assertIsNotEnabled()

        composeRule.runOnIdle {
            resetHudOverlayLayoutSettingsWithUndo(host, app, capturedScope, snackbarHost)
        }
        composeRule.waitForIdle()

        assertNull("Resetting when already default must not show a snackbar", snackbarHost.currentSnackbarData)
        assertEquals(HudOverlayLayoutSettings.DEFAULT, host.hudOverlayLayoutSettings.value)
    }

    @Test
    fun world2dBannerResetInLandscapeClearsOnlyLandscapeAndUndoRestoresLandscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val portraitPositions = mapOf(
            Hud2dClusterId.MINIMAP to Hud2dClusterPosition(0f, 0.5f),
            Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.5f, 0f),
        )
        val landscapePositions = mapOf(
            Hud2dClusterId.MINIMAP to Hud2dClusterPosition(1f, 0.25f),
            Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0f, 1f),
        )
        val initialLayout = HudOverlayLayoutSettings(
            globalScale = 1.15f,
            clusterPositions = portraitPositions,
            landscapeClusterPositions = landscapePositions,
        ).normalized()
        host.updateHudOverlayLayoutSettings { initialLayout }

        val snackbarHost = SnackbarHostState()
        composeRule.setContent {
            val scope = rememberCoroutineScope()
            val layout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHost) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Hud2dLayoutEditBanner(
                            hasCustomPositions = layout.hasCustomClusterPositions(Hud2dLayoutOrientation.LANDSCAPE),
                            orientation = Hud2dLayoutOrientation.LANDSCAPE,
                            onResetLayout = {
                                resetHud2dClusterPositionsWithUndo(
                                    host = host,
                                    ctx = app,
                                    scope = scope,
                                    snackbarHost = snackbarHost,
                                    orientation = Hud2dLayoutOrientation.LANDSCAPE,
                                )
                            },
                            onDone = {},
                        )
                        LinkpointSnackbarHost(
                            hostState = snackbarHost,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val resetBtn = composeRule.onNodeWithTag("world_hud_2d_edit_reset")
        val _ = resetBtn.assertIsEnabled()
        val _ = resetBtn.assertTextEquals(
            app.getString(
                UiComponentsR.string.hud_layout_edit_2d_reset_button,
                app.getString(SettingsR.string.hud_layout_orientation_landscape),
            ),
        )
        val _ = resetBtn.performClick()
        composeRule.waitForIdle()

        val afterReset = host.hudOverlayLayoutSettings.value
        assertTrue(
            "Landscape reset must clear landscape cluster positions",
            afterReset.clusterPositionsFor(Hud2dLayoutOrientation.LANDSCAPE).isEmpty(),
        )
        assertEquals(
            "Landscape reset must preserve portrait cluster positions intact",
            portraitPositions,
            afterReset.clusterPositionsFor(Hud2dLayoutOrientation.PORTRAIT),
        )
        assertEquals(initialLayout.globalScale, afterReset.globalScale, 1e-4f)

        val _ = composeRule.onNodeWithText(
            app.getString(
                SettingsR.string.hud_layout_edit_2d_reset_undo,
                app.getString(SettingsR.string.hud_layout_orientation_landscape),
            ),
        ).assertIsDisplayed()
        val undoNode = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_undo_action))
        val _ = undoNode.assertIsDisplayed()
        val _ = undoNode.performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Undo after landscape reset must restore landscape positions while preserving portrait",
            initialLayout,
            host.hudOverlayLayoutSettings.value,
        )
    }

    @Test
    fun fullHudLayoutResetClearsAndRestoresBothPortraitAndLandscapeProfiles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialLayout = buildFullyCustomizedHudLayout().copy(
            landscapeClusterPositions = mapOf(
                Hud2dClusterId.MINIMAP to Hud2dClusterPosition(1f, 0.25f),
                Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.5f, 1f),
            ),
        ).normalized()
        host.updateHudOverlayLayoutSettings { initialLayout }

        val snackbarHost = SnackbarHostState()
        lateinit var capturedScope: CoroutineScope

        composeRule.setContent {
            capturedScope = rememberCoroutineScope()
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHost) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        LinkpointSnackbarHost(
                            hostState = snackbarHost,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            resetHudOverlayLayoutSettingsWithUndo(host, app, capturedScope, snackbarHost)
        }
        composeRule.waitForIdle()

        assertEquals(HudOverlayLayoutSettings.DEFAULT, host.hudOverlayLayoutSettings.value)
        assertTrue(host.hudOverlayLayoutSettings.value.clusterPositions.isEmpty())
        assertTrue(host.hudOverlayLayoutSettings.value.landscapeClusterPositions.isEmpty())

        val undoNode = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_undo_action))
        val _ = undoNode.assertIsDisplayed()
        val _ = undoNode.performClick()
        composeRule.waitForIdle()

        assertEquals(initialLayout, host.hudOverlayLayoutSettings.value)
    }
}
