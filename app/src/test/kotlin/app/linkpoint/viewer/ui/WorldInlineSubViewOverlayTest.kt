package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Behavioral unit and Robolectric Compose UI tests for [WorldInlineSubViewOverlay] and
 * [WorldInlineSubViewOverlayHost], verifying CAM/GFX sub-view switching, camera preset actions,
 * five live tap-to-cycle GFX readouts, reactivity to external [ViewerHost] updates, minimum
 * touch targets, and visibility gating.
 */
@RunWith(RobolectricTestRunner::class)
class WorldInlineSubViewOverlayTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createTestHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rawPrefs = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = rawPrefs.edit().clear().commit()
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = SecretStore(rawPrefs, alias = "${prefsName}_key") { key }
        val prefs = Prefs(sp = rawPrefs, secrets = store)
        prefs.mcpEnabled = false
        return ViewerHost(app, prefs)
    }

    @Test
    fun pureCyclingHelpersWrapDeterministically() {
        assertEquals(96f, nextInlineDrawDistanceMeters(64f), 0.01f)
        assertEquals(128f, nextInlineDrawDistanceMeters(96f), 0.01f)
        assertEquals(192f, nextInlineDrawDistanceMeters(128f), 0.01f)
        assertEquals(256f, nextInlineDrawDistanceMeters(192f), 0.01f)
        assertEquals(64f, nextInlineDrawDistanceMeters(256f), 0.01f)

        assertEquals(GraphicsPreset.LOW_MID, nextInlineGraphicsPreset(GraphicsPreset.LOW.toSnapshot()))
        assertEquals(GraphicsPreset.LOW, nextInlineGraphicsPreset(GraphicsPreset.ULTRA.toSnapshot()))

        assertEquals(FrameRateCap.FPS_24, nextInlineFrameRateCap(FrameRateCap.AUTO))
        assertEquals(FrameRateCap.AUTO, nextInlineFrameRateCap(FrameRateCap.FPS_60))

        assertEquals(1, nextInlineShadowDetail(0))
        assertEquals(2, nextInlineShadowDetail(1))
        assertEquals(0, nextInlineShadowDetail(2))
    }

    @Test
    fun visibilityGateHidesByDefaultAndInZenPipImeModalDockedOneHandedAndMacroStates() {
        // Default first-launch state (showInlineCamGfxOverlay = false) hides the overlay.
        assertFalse(
            shouldShowWorldInlineSubViewOverlay(
                showInlineCamGfxOverlay = false,
                zenMode = false,
                isInPip = false,
                imeVisible = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
                hasSelectedPick = false,
                hasQuickTouchBanner = false,
                hud2dEditLayoutMode = false,
            ),
        )
        // Opted-in state shows when no blocking condition is active.
        assertTrue(
            shouldShowWorldInlineSubViewOverlay(
                showInlineCamGfxOverlay = true,
                zenMode = false,
                isInPip = false,
                imeVisible = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
                hasSelectedPick = false,
                hasQuickTouchBanner = false,
                hud2dEditLayoutMode = false,
            ),
        )
        assertFalse(
            shouldShowWorldInlineSubViewOverlay(
                showInlineCamGfxOverlay = true,
                zenMode = true,
                isInPip = false,
                imeVisible = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
                hasSelectedPick = false,
                hasQuickTouchBanner = false,
                hud2dEditLayoutMode = false,
            ),
        )
        assertFalse(
            shouldShowWorldInlineSubViewOverlay(
                showInlineCamGfxOverlay = true,
                zenMode = false,
                isInPip = true,
                imeVisible = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
                hasSelectedPick = false,
                hasQuickTouchBanner = false,
                hud2dEditLayoutMode = false,
            ),
        )
        assertFalse(
            shouldShowWorldInlineSubViewOverlay(
                showInlineCamGfxOverlay = true,
                zenMode = false,
                isInPip = false,
                imeVisible = true,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
                hasSelectedPick = false,
                hasQuickTouchBanner = false,
                hud2dEditLayoutMode = false,
            ),
        )
        assertFalse(
            shouldShowWorldInlineSubViewOverlay(
                showInlineCamGfxOverlay = true,
                zenMode = false,
                isInPip = false,
                imeVisible = false,
                anyOverlayOpen = true,
                dockedViewportHostActive = false,
                hasSelectedPick = false,
                hasQuickTouchBanner = false,
                hud2dEditLayoutMode = false,
            ),
        )
        assertFalse(
            shouldShowWorldInlineSubViewOverlay(
                showInlineCamGfxOverlay = true,
                zenMode = false,
                isInPip = false,
                imeVisible = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = true,
                hasSelectedPick = false,
                hasQuickTouchBanner = false,
                hud2dEditLayoutMode = false,
            ),
        )
        // One-handed mode hides the inline strip so it cannot collide with thumb stack or utility rail.
        assertFalse(
            shouldShowWorldInlineSubViewOverlay(
                showInlineCamGfxOverlay = true,
                zenMode = false,
                isInPip = false,
                imeVisible = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
                hasSelectedPick = false,
                hasQuickTouchBanner = false,
                hud2dEditLayoutMode = false,
                isOneHandedActive = true,
            ),
        )
        // Macro strip without clearance hides the inline strip; with clearance it can stack above.
        assertFalse(
            shouldShowWorldInlineSubViewOverlay(
                showInlineCamGfxOverlay = true,
                zenMode = false,
                isInPip = false,
                imeVisible = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
                hasSelectedPick = false,
                hasQuickTouchBanner = false,
                hud2dEditLayoutMode = false,
                hudMacroStripVisible = true,
                hasMacroStripClearance = false,
            ),
        )
        assertTrue(
            shouldShowWorldInlineSubViewOverlay(
                showInlineCamGfxOverlay = true,
                zenMode = false,
                isInPip = false,
                imeVisible = false,
                anyOverlayOpen = false,
                dockedViewportHostActive = false,
                hasSelectedPick = false,
                hasQuickTouchBanner = false,
                hud2dEditLayoutMode = false,
                hudMacroStripVisible = true,
                hasMacroStripClearance = true,
            ),
        )
        assertEquals(156.dp, resolveWorldInlineSubViewBottomPadding(100.dp, isSeated = true))
        assertEquals(100.dp, resolveWorldInlineSubViewBottomPadding(100.dp, isSeated = false))
        assertEquals(
            150.dp,
            resolveWorldInlineSubViewBottomPadding(
                baseBottomCenterPadding = 100.dp,
                isSeated = false,
                hudMacroStripVisible = true,
                macroStripBottomPadding = 86.dp,
            ),
        )
    }

    @Test
    fun camAndGfxPillSwitchesInlineRowsAndWiresCameraPresets() {
        val host = createTestHost("inline_cam_gfx_pill_test")
        var frontClicks = 0
        var orbitClicks = 0
        var mouselookClicks = 0
        var camMode by mutableStateOf(CameraMode.ORBIT)

        composeRule.setContent {
            val selections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
            val worldSubView = selections[ScreenSubViewRegistry.SCREEN_WORLD] ?: "cam"
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldInlineSubViewOverlayHost(
                    host = host,
                    worldSubView = worldSubView,
                    camMode = camMode,
                    onSnapFront = { frontClicks++ },
                    onSelectOrbit = {
                        orbitClicks++
                        camMode = CameraMode.ORBIT
                    },
                    onSelectMouselook = {
                        mouselookClicks++
                        camMode = CameraMode.MOUSELOOK
                    },
                )
            }
        }

        // Default sub-view is CAM with FRONT / ORBIT / MOUSELOOK presets
        val _ = composeRule.onNodeWithTag("world_inline_subview_cam")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        val _ = composeRule.onNodeWithTag("world_inline_cam_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_inline_cam_front")
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .performClick()
        val _ = composeRule.onNodeWithTag("world_inline_cam_mouselook")
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .performClick()
        val _ = composeRule.onNodeWithTag("world_inline_cam_orbit")
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .performClick()

        assertEquals(1, frontClicks)
        assertEquals(1, mouselookClicks)
        assertEquals(1, orbitClicks)

        // Tap GFX -> switches ScreenSubViewRegistry.SCREEN_WORLD to "gfx" and swaps inline row
        val _ = composeRule.onNodeWithTag("world_inline_subview_gfx")
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .performClick()
        composeRule.waitForIdle()

        assertEquals("gfx", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_WORLD))
        val _ = composeRule.onNodeWithTag("world_inline_subview_gfx").assertIsSelected()
        val _ = composeRule.onNodeWithTag("world_inline_gfx_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("world_inline_cam_row").assertDoesNotExist()

        // Tap CAM -> restores camera preset row
        val _ = composeRule.onNodeWithTag("world_inline_subview_cam").performClick()
        composeRule.waitForIdle()

        assertEquals("cam", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_WORLD))
        val _ = composeRule.onNodeWithTag("world_inline_cam_row").assertIsDisplayed()
        composeRule.onNodeWithTag("world_inline_gfx_strip").assertDoesNotExist()
    }

    @Test
    fun gfxFiveReadoutsCycleViewerHostFlowsAndReactToExternalUpdates() {
        val host = createTestHost("inline_gfx_five_readouts_test")
        host.applyGraphicsPreset(GraphicsPreset.MID)
        host.setDrawDistanceMeters(128f)
        host.setFrameRateCap(FrameRateCap.AUTO)
        host.setShadowDetail(1)
        host.setBatterySaverEnabled(false)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")

        composeRule.setContent {
            val selections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
            val worldSubView = selections[ScreenSubViewRegistry.SCREEN_WORLD] ?: "cam"
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldInlineSubViewOverlayHost(
                    host = host,
                    worldSubView = worldSubView,
                    camMode = CameraMode.ORBIT,
                    onSnapFront = {},
                    onSelectOrbit = {},
                    onSelectMouselook = {},
                )
            }
        }

        // Verify all 5 tiles meet touch target minimums and have accessible descriptions
        val drawNode = composeRule.onNodeWithTag("world_inline_gfx_draw")
        val qualityNode = composeRule.onNodeWithTag("world_inline_gfx_quality")
        val fpsNode = composeRule.onNodeWithTag("world_inline_gfx_fps")
        val shadowsNode = composeRule.onNodeWithTag("world_inline_gfx_shadows")
        val batteryNode = composeRule.onNodeWithTag("world_inline_gfx_battery")

        for (node in listOf(drawNode, qualityNode, fpsNode, shadowsNode, batteryNode)) {
            val _ = node
                .assertIsDisplayed()
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        }
        val _ = drawNode.assertContentDescriptionContains("View distance", substring = true)
        val _ = qualityNode.assertContentDescriptionContains("Graphics quality", substring = true)
        val _ = fpsNode.assertContentDescriptionContains("Frame rate", substring = true)
        val _ = shadowsNode.assertContentDescriptionContains("Shadows", substring = true)
        val _ = batteryNode.assertContentDescriptionContains("Battery mode", substring = true)
        val _ = drawNode.assertTextContains("VIEW DISTANCE")
        val _ = qualityNode.assertTextContains("GRAPHICS")
        val _ = fpsNode.assertTextContains("FRAME RATE")

        // 1. Tap DRAW: 128m -> 192m
        val _ = drawNode.performClick()
        composeRule.waitForIdle()
        assertEquals(192f, host.drawDistanceMeters.value, 0.5f)
        val _ = drawNode.assertTextContains("192 m")

        // 2. Tap QUALITY: advances preset via applyGraphicsPreset
        val _ = qualityNode.performClick()
        composeRule.waitForIdle()
        assertEquals(GraphicsPreset.MID_HIGH.drawDistanceMeters, host.drawDistanceMeters.value, 0.5f)
        val _ = qualityNode.assertTextContains("Mid-High")

        // 3. Tap FPS: AUTO -> 24 FPS
        val _ = fpsNode.performClick()
        composeRule.waitForIdle()
        assertEquals(FrameRateCap.FPS_24, host.frameRateCap.value)
        val _ = fpsNode.assertTextContains("24 FPS")

        // 4. Tap SHADOWS: cycles shadow detail
        val beforeShadow = host.shadowDetail.value
        val _ = shadowsNode.performClick()
        composeRule.waitForIdle()
        assertEquals((beforeShadow + 1) % 3, host.shadowDetail.value)

        // 5. Tap BATTERY: false -> true
        val _ = batteryNode.performClick()
        composeRule.waitForIdle()
        assertTrue(host.batterySaverEnabled.value)
        val _ = batteryNode.assertTextContains("Saver Mode")

        // 6. External updates (e.g. from QuickPrefsDrawer or Settings) reflect immediately
        host.setDrawDistanceMeters(256f)
        host.setFrameRateCap(FrameRateCap.FPS_60)
        host.setShadowDetail(0)
        host.setBatterySaverEnabled(false)
        composeRule.waitForIdle()

        val _ = drawNode.assertTextContains("256 m")
        val _ = fpsNode.assertTextContains("60 FPS")
        val _ = shadowsNode.assertTextContains("Disabled")
        val _ = batteryNode.assertTextContains("Full Power")

        // 7. Switching to ADVANCED verbosity restores terse technical labels and tokens immediately
        host.setTelemetryVerbosity(TelemetryVerbosity.ADVANCED)
        host.setBatterySaverEnabled(true)
        composeRule.waitForIdle()

        val _ = drawNode.assertTextContains("DRAW")
        val _ = qualityNode.assertTextContains("QUALITY")
        val _ = fpsNode.assertTextContains("FPS")
        val _ = shadowsNode.assertTextContains("OFF")
        val _ = batteryNode.assertTextContains("SAVER")
        val _ = drawNode.assertContentDescriptionContains("Draw distance", substring = true)
        val _ = fpsNode.assertContentDescriptionContains("Frame rate cap", substring = true)

        host.setBatterySaverEnabled(false)
        composeRule.waitForIdle()
        val _ = batteryNode.assertTextContains("FULL")
    }

    @Test
    fun compactLandscapeClampsGfxReadoutStripWhenVerticalClearanceIsTight() {
        val host = createTestHost("inline_gfx_compact_landscape_test")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")

        // 720x360dp landscape with top bar + top-center banner (126dp) and 78dp bottom clearance leaves 148dp (< 176dp).
        val availableClearance = computeWorldInlineAvailableVerticalClearance(
            viewportHeightDp = 360.dp,
            topClearanceDp = 126.dp,
            inlineBottomPaddingDp = 78.dp,
        )
        assertTrue(hasWorldInlineOverlayVerticalClearance(availableClearance))
        assertFalse(canShowWorldInlineGfxReadoutStrip(availableClearance))

        composeRule.setContent {
            val selections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
            val worldSubView = selections[ScreenSubViewRegistry.SCREEN_WORLD] ?: "cam"
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldInlineSubViewOverlayHost(
                    host = host,
                    worldSubView = worldSubView,
                    camMode = CameraMode.ORBIT,
                    onSnapFront = {},
                    onSelectOrbit = {},
                    onSelectMouselook = {},
                    showGfxReadoutStrip = canShowWorldInlineGfxReadoutStrip(availableClearance),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_inline_subview_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_inline_subview_gfx").assertIsSelected()
        composeRule.onNodeWithTag("world_inline_gfx_strip").assertDoesNotExist()
    }

    @Test
    fun hudClusterVisibilityTogglePersistsInlineCamGfxAndPreservesSubViewSelection() {
        val host = createTestHost("inline_visibility_toggle_test")
        assertFalse(host.hudClusterVisibility.value.showInlineCamGfxOverlay)
        assertFalse(host.prefs.hudShowInlineCamGfxOverlay)

        // Select GFX sub-view before toggling visibility off and on.
        host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")

        composeRule.setContent {
            val visibility by host.hudClusterVisibility.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    HudOverlayLayoutControls(
                        settings = HudOverlayLayoutSettings.DEFAULT,
                        onGlobalScaleChange = {},
                        onHorizontalPaddingChange = {},
                        onTopPaddingChange = {},
                        onBottomPaddingChange = {},
                        onSelectPreset = {},
                        onReset = {},
                        tagPrefix = "test_hud",
                        visibility = visibility,
                        onTopEssentialsBarVisibleChange = host::setHudTopEssentialsBarVisible,
                        onMovementPadVisibleChange = host::setHudMovementPadVisible,
                        onActionClusterVisibleChange = host::setHudActionClusterVisible,
                        onBottomChatBarVisibleChange = host::setHudBottomChatBarVisible,
                        onMiniMapVisibleChange = host::setMiniMapVisible,
                        onPerformanceOverlaysVisibleChange = host::setPerformanceOverlaysVisible,
                        onInlineCamGfxOverlayVisibleChange = host::setHudInlineCamGfxOverlayVisible,
                        onShowAllClusters = host::showAllHudClusters,
                    )
                }
            }
        }

        val toggle = composeRule.onNodeWithTag("test_hud_toggle_inline_cam_gfx")
        val _ = toggle.performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertTrue(host.hudClusterVisibility.value.showInlineCamGfxOverlay)
        assertTrue(host.prefs.hudShowInlineCamGfxOverlay)
        assertEquals("gfx", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_WORLD))

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertFalse(host.hudClusterVisibility.value.showInlineCamGfxOverlay)
        assertFalse(host.prefs.hudShowInlineCamGfxOverlay)
        assertEquals("gfx", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_WORLD))
    }

    @Test
    fun lcarsGfxReadoutTilesMeetTouchTargetsAndTriggerCallbacks() {
        var drawClicks = 0
        var qualityClicks = 0
        var fpsClicks = 0
        var shadowClicks = 0
        var batteryClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = LayoutPacks.LCARS,
            ) {
                WorldInlineSubViewOverlay(
                    worldSubView = "gfx",
                    camMode = CameraMode.ORBIT,
                    drawDistanceMeters = 128f,
                    qualityPreset = GraphicsPreset.MID,
                    frameRateCap = FrameRateCap.AUTO,
                    shadowDetail = 1,
                    batterySaverEnabled = false,
                    onSelectSubView = {},
                    onSnapFront = {},
                    onSelectOrbit = {},
                    onSelectMouselook = {},
                    onCycleDrawDistance = { drawClicks++ },
                    onCycleQuality = { qualityClicks++ },
                    onCycleFrameRateCap = { fpsClicks++ },
                    onCycleShadowDetail = { shadowClicks++ },
                    onToggleBatterySaver = { batteryClicks++ },
                )
            }
        }

        val drawNode = composeRule.onNodeWithTag("world_inline_gfx_draw")
        val qualityNode = composeRule.onNodeWithTag("world_inline_gfx_quality")
        val fpsNode = composeRule.onNodeWithTag("world_inline_gfx_fps")
        val shadowsNode = composeRule.onNodeWithTag("world_inline_gfx_shadows")
        val batteryNode = composeRule.onNodeWithTag("world_inline_gfx_battery")

        for (node in listOf(drawNode, qualityNode, fpsNode, shadowsNode, batteryNode)) {
            val _ = node
                .assertIsDisplayed()
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .performClick()
        }
        composeRule.waitForIdle()

        assertEquals(1, drawClicks)
        assertEquals(1, qualityClicks)
        assertEquals(1, fpsClicks)
        assertEquals(1, shadowClicks)
        assertEquals(1, batteryClicks)
    }
}
