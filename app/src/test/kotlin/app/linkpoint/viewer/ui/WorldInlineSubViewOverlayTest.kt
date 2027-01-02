package app.linkpoint.viewer.ui

import android.content.Context
import android.os.PowerManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BudgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.math.roundToInt

/**
 * Behavioral unit and Robolectric Compose UI tests for [WorldInlineSubViewOverlay] and
 * [WorldInlineSubViewOverlayHost], verifying CAM/GFX sub-view switching, camera preset actions,
 * five live tap-to-cycle GFX readouts, reactivity to external [ViewerHost] updates, minimum
 * touch targets, and visibility gating.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldInlineSubViewOverlayTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createTestHost(
        prefsName: String,
        tier: DeviceTier = DeviceTier.STANDARD,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rawPrefs = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = rawPrefs.edit().clear().commit()
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = SecretStore(rawPrefs, alias = "${prefsName}_key") { key }
        val prefs = Prefs(sp = rawPrefs, deviceTierDefaults = DeviceTierDefaults.forTier(tier), secrets = store)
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

        // Promoted world controls affect displayInlineGraphicsPreset and nextInlineGraphicsPreset.
        val boundaryWithHighPromotedWorld = GraphicsPreset.MID.toSnapshot().copy(
            drawDistanceMeters = 150f,
            maxDrawnObjects = 1150,
            lodFactor = 1.375f,
            bounceLightLevel = 0,
            adaptiveExposure = true,
            vramBudgetMb = 288,
            anisotropyLevel = 8f,
            terrainTriplanarEnabled = true,
            volumetricCloudsEnabled = true,
            softShadowPcssEnabled = true,
            effectsBudgetTier = EffectsBudgetTier.ULTRA,
        )
        val boundaryWithLowPromotedWorld = boundaryWithHighPromotedWorld.copy(
            anisotropyLevel = 0f,
            terrainTriplanarEnabled = false,
            volumetricCloudsEnabled = false,
            softShadowPcssEnabled = false,
            effectsBudgetTier = EffectsBudgetTier.LOW,
        )
        val highPromotedTier = displayInlineGraphicsPreset(boundaryWithHighPromotedWorld)
        val lowPromotedTier = displayInlineGraphicsPreset(boundaryWithLowPromotedWorld)
        assertTrue(
            "Enabling promoted world features should score higher than disabling them ($highPromotedTier vs $lowPromotedTier)",
            highPromotedTier.level > lowPromotedTier.level,
        )
        assertEquals(
            GraphicsPreset.entries[(highPromotedTier.ordinal + 1) % GraphicsPreset.entries.size],
            nextInlineGraphicsPreset(boundaryWithHighPromotedWorld),
        )
        assertEquals(
            GraphicsPreset.entries[(lowPromotedTier.ordinal + 1) % GraphicsPreset.entries.size],
            nextInlineGraphicsPreset(boundaryWithLowPromotedWorld),
        )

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
    fun compactLandscapeRendersSingleRowCompactGfxStripWhenVerticalClearanceIsTight() {
        val host = createTestHost("inline_gfx_compact_landscape_test")
        host.applyGraphicsPreset(GraphicsPreset.MID)
        host.setDrawDistanceMeters(128f)
        host.setFrameRateCap(FrameRateCap.AUTO)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")

        // 720x360dp landscape with top bar + top-center banner (126dp) and 78dp bottom clearance leaves 148dp (112dp..175dp).
        val availableClearance = computeWorldInlineAvailableVerticalClearance(
            viewportHeightDp = 360.dp,
            topClearanceDp = 126.dp,
            inlineBottomPaddingDp = 78.dp,
        )
        assertTrue(hasWorldInlineOverlayVerticalClearance(availableClearance))
        assertFalse(canShowWorldInlineGfxReadoutStrip(availableClearance))
        assertEquals(WorldInlineGfxStripMode.COMPACT_ROW, resolveWorldInlineGfxStripMode(availableClearance))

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
                    gfxStripMode = resolveWorldInlineGfxStripMode(availableClearance),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_inline_subview_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_inline_subview_gfx").assertIsSelected()
        val _ = composeRule.onNodeWithTag("world_inline_gfx_strip").assertIsDisplayed()

        // Single compact row renders Draw Distance, Quality, and FPS tiles with >= 48dp touch targets.
        val drawNode = composeRule.onNodeWithTag("world_inline_gfx_draw")
        val qualityNode = composeRule.onNodeWithTag("world_inline_gfx_quality")
        val fpsNode = composeRule.onNodeWithTag("world_inline_gfx_fps")
        for (node in listOf(drawNode, qualityNode, fpsNode)) {
            val _ = node
                .assertIsDisplayed()
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        }
        // Second row (Shadows, Battery) is omitted in COMPACT_ROW mode.
        composeRule.onNodeWithTag("world_inline_gfx_shadows").assertDoesNotExist()
        composeRule.onNodeWithTag("world_inline_gfx_battery").assertDoesNotExist()

        // Compact tiles remain interactive.
        val _ = drawNode.performClick()
        val _ = fpsNode.performClick()
        composeRule.waitForIdle()
        assertEquals(192f, host.drawDistanceMeters.value, 0.5f)
        assertEquals(FrameRateCap.FPS_24, host.frameRateCap.value)
    }

    @Test
    fun hiddenGfxStripModeHidesGfxTabAndFallsBackToCamRow() {
        val host = createTestHost("inline_gfx_hidden_fallback_test")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")
        assertEquals(WorldInlineGfxStripMode.HIDDEN, resolveWorldInlineGfxStripMode(100.dp))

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
                    gfxStripMode = WorldInlineGfxStripMode.HIDDEN,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_inline_subview_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_inline_subview_cam")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        composeRule.onNodeWithTag("world_inline_subview_gfx").assertDoesNotExist()
        composeRule.onNodeWithTag("world_inline_gfx_strip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_inline_cam_row").assertIsDisplayed()
    }

    @Test
    fun topClearanceAccountsForActiveTopBannersAndExpandedMinimapHeight() {
        val collapsedMinimap = computeMinimapBudget(
            viewportWidthDp = 720.dp,
            availableHeightDp = 90.dp,
        )
        assertTrue(collapsedMinimap.collapsedToPill)

        val expandedMinimap = computeMinimapBudget(
            viewportWidthDp = 720.dp,
            availableHeightDp = 260.dp,
        )
        assertFalse(expandedMinimap.collapsedToPill)
        assertTrue(expandedMinimap.totalHeightDp > HUD_MINIMAP_COLLAPSED_PILL_HEIGHT)

        // Landscape phone: active top banner alone increases top clearance above hudTopClearance.
        val bannerOnlyTop = resolveWorldInlineTopClearance(
            hudTopClearance = 64.dp,
            minimapTopClearance = 64.dp,
            activeTopBannerHeightDp = 52.dp,
            minimapVisible = false,
        )
        assertEquals(64.dp + 52.dp + HUD_SLOT_VERTICAL_GUTTER, bannerOnlyTop)

        // Expanded minimap reserves its full budget height rather than collapsed pill height.
        val expandedMinimapTop = resolveWorldInlineTopClearance(
            hudTopClearance = 64.dp,
            minimapTopClearance = 64.dp,
            activeTopBannerHeightDp = 0.dp,
            minimapVisible = true,
            minimapHeightDp = expandedMinimap.totalHeightDp,
        )
        assertEquals(64.dp + expandedMinimap.totalHeightDp + HUD_SLOT_VERTICAL_GUTTER, expandedMinimapTop)

        // Expanded minimap reduces available clearance on a 410dp viewport from FULL to COMPACT_ROW or HIDDEN.
        val collapsedClearance = computeWorldInlineAvailableVerticalClearance(
            viewportHeightDp = 410.dp,
            topClearanceDp = resolveWorldInlineTopClearance(
                hudTopClearance = 64.dp,
                minimapTopClearance = 64.dp,
                minimapVisible = true,
                minimapHeightDp = collapsedMinimap.totalHeightDp,
            ),
            inlineBottomPaddingDp = 96.dp,
        )
        val expandedClearance = computeWorldInlineAvailableVerticalClearance(
            viewportHeightDp = 410.dp,
            topClearanceDp = expandedMinimapTop,
            inlineBottomPaddingDp = 96.dp,
        )
        assertEquals(WorldInlineGfxStripMode.FULL, resolveWorldInlineGfxStripMode(collapsedClearance))
        assertTrue(expandedClearance < collapsedClearance)
        assertFalse(resolveWorldInlineGfxStripMode(expandedClearance) == WorldInlineGfxStripMode.FULL)
    }

    @Test
    fun bottomPaddingUsesMeasuredOrScaledMacroStripHeight() {
        // Scaled above 1.0x before measurement -> reserves scaled macro strip height + vertical gutter.
        val scaledHeight = resolveWorldInlineMacroStripHeightDp(
            measuredMacroStripHeightDp = Dp.Unspecified,
            macroStripScale = 1.35f,
        )
        assertEquals(HUD_MACRO_STRIP_HEIGHT.value * 1.35f, scaledHeight.value, 0.01f)
        val scaledBottom = resolveWorldInlineSubViewBottomPadding(
            baseBottomCenterPadding = 96.dp,
            isSeated = false,
            hudMacroStripVisible = true,
            macroStripBottomPadding = 86.dp,
            macroStripHeight = scaledHeight,
        )
        assertEquals(86.dp + scaledHeight + HUD_SLOT_VERTICAL_GUTTER, scaledBottom)

        // Measured taller than 56dp takes precedence over scale fallback.
        val measuredHeight = resolveWorldInlineMacroStripHeightDp(
            measuredMacroStripHeightDp = 84.dp,
            macroStripScale = 1.0f,
        )
        assertEquals(84.dp, measuredHeight)
        val measuredBottom = resolveWorldInlineSubViewBottomPadding(
            baseBottomCenterPadding = 96.dp,
            isSeated = false,
            hudMacroStripVisible = true,
            macroStripBottomPadding = 86.dp,
            macroStripHeight = measuredHeight,
        )
        assertEquals(86.dp + 84.dp + HUD_SLOT_VERTICAL_GUTTER, measuredBottom)
    }

    @Test
    fun inlineOverlayBoundsActAsFixed2dObstaclePreventingCustomClusterOverlap() {
        // Fallback bounds use WORLD_INLINE_STRIP_MAX_WIDTH and active mode height (FULL=176dp, COMPACT_ROW=112dp).
        val fullFallbackBounds = computeWorldInlineSubViewBounds(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            bottomPaddingDp = 80.dp,
            worldSubView = "gfx",
            gfxStripMode = WorldInlineGfxStripMode.FULL,
        )
        assertEquals(WORLD_INLINE_STRIP_MAX_WIDTH.value, fullFallbackBounds.width, 0.01f)
        assertEquals(WORLD_INLINE_GFX_HEIGHT.value, fullFallbackBounds.height, 0.01f)

        val compactFallbackBounds = computeWorldInlineSubViewBounds(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            bottomPaddingDp = 80.dp,
            worldSubView = "gfx",
            gfxStripMode = WorldInlineGfxStripMode.COMPACT_ROW,
        )
        assertEquals(WORLD_INLINE_CAM_HEIGHT.value, compactFallbackBounds.height, 0.01f)

        // Measured bounds override fallback dimensions.
        val measuredBounds = computeWorldInlineSubViewBounds(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            bottomPaddingDp = 80.dp,
            worldSubView = "cam",
            gfxStripMode = WorldInlineGfxStripMode.COMPACT_ROW,
            measuredWidthDp = 280.dp,
            measuredHeightDp = 116.dp,
        )
        assertEquals(280f, measuredBounds.width, 0.01f)
        assertEquals(116f, measuredBounds.height, 0.01f)

        // Placing a custom 2D cluster directly over the inline overlay at bottom-center moves it clear.
        val placements = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = 840f,
            viewportHeightDp = 480f,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.PERF_LAG,
                    widthDp = 160f,
                    heightDp = 64f,
                    customPosition = Hud2dClusterPosition(x = 0.5f, y = 0.72f),
                ),
            ),
            fixedObstacles = listOf(measuredBounds),
        )
        val resolvedPerfBounds = placements[Hud2dClusterId.PERF_LAG]!!.bounds
        assertFalse(
            "Custom 2D cluster $resolvedPerfBounds must not overlap inline overlay obstacle $measuredBounds",
            resolvedPerfBounds.overlaps(measuredBounds),
        )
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

    @Test
    fun tabletopInlineClearanceAndBottomPaddingClampAgainstLowerPaneHeight() {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460),
            isSeparating = true,
        )
        val tabletopPanes = resolveWorldHudFoldableSafePaneMetrics(
            posture = tabletopPosture,
            viewportWidthDp = 720.dp,
            viewportHeightDp = 900.dp,
            density = 1f,
        )
        assertTrue(tabletopPanes.isTabletopConstrained)

        val effectiveHeight = resolveWorldInlineEffectiveViewportHeightDp(
            viewportHeightDp = 900.dp,
            foldableSafePanes = tabletopPanes,
        )
        assertEquals(tabletopPanes.bottomPaneHeightDp, effectiveHeight)

        val effectiveTopClearance = resolveWorldInlineEffectiveTopClearanceDp(
            topClearanceDp = 160.dp,
            foldableSafePanes = tabletopPanes,
        )
        assertEquals(0.dp, effectiveTopClearance)

        val clamped = clampTabletopOverlayBottomPaddingDp(
            bottomPaddingDp = 420.dp,
            paneHeightDp = tabletopPanes.bottomPaneHeightDp,
            isTabletopConstrained = true,
        )
        assertEquals((tabletopPanes.bottomPaneHeightDp - HUD_MIN_TOUCH_TARGET).coerceAtLeast(0.dp), clamped)

        val flatPanes = WorldHudFoldableSafePaneMetrics.unconstrained(720.dp, 900.dp)
        assertEquals(900.dp, resolveWorldInlineEffectiveViewportHeightDp(900.dp, flatPanes))
        assertEquals(160.dp, resolveWorldInlineEffectiveTopClearanceDp(160.dp, flatPanes))
        assertEquals(
            420.dp,
            clampTabletopOverlayBottomPaddingDp(
                bottomPaddingDp = 420.dp,
                paneHeightDp = 900.dp,
                isTabletopConstrained = false,
            ),
        )
    }

    @Test
    fun fontScaleLargeTypeAndHudScaleExpandInlineClearanceThresholdsAndFallbackHeights() {
        // Baseline 1.0x fontScale and 1.0x hudScale preserves 112dp / 176dp / 120dp thresholds.
        assertEquals(WORLD_INLINE_CAM_HEIGHT, resolveWorldInlineCamRequiredHeightDp())
        assertEquals(WORLD_INLINE_GFX_HEIGHT, resolveWorldInlineGfxFullRequiredHeightDp())
        assertEquals(120.dp, resolveWorldInlineSafeBottomReserveDp())
        assertEquals(WorldInlineGfxStripMode.FULL, resolveWorldInlineGfxStripMode(176.dp))
        assertTrue(hasWorldInlineOverlayVerticalClearance(112.dp))

        // At 1.3x, 1.5x, and 2.0x fontScale, FULL GFX clearance expands above 176dp and downgrades cleanly.
        val full13 = resolveWorldInlineGfxFullRequiredHeightDp(fontScale = 1.3f)
        val full15 = resolveWorldInlineGfxFullRequiredHeightDp(fontScale = 1.5f)
        val full20 = resolveWorldInlineGfxFullRequiredHeightDp(fontScale = 2.0f)
        assertTrue("1.3x full threshold ($full13) must exceed 176dp", full13 > WORLD_INLINE_GFX_HEIGHT)
        assertTrue("1.5x full threshold ($full15) must exceed 1.3x ($full13)", full15 > full13)
        assertTrue("2.0x full threshold ($full20) must exceed 1.5x ($full15)", full20 > full15)

        val cam13 = resolveWorldInlineCamRequiredHeightDp(fontScale = 1.3f)
        val cam15 = resolveWorldInlineCamRequiredHeightDp(fontScale = 1.5f)
        val cam20 = resolveWorldInlineCamRequiredHeightDp(fontScale = 2.0f)
        assertTrue("1.3x CAM threshold ($cam13) must exceed 112dp", cam13 > WORLD_INLINE_CAM_HEIGHT)
        assertTrue("1.5x CAM threshold ($cam15) must exceed 1.3x ($cam13)", cam15 > cam13)
        assertTrue("2.0x CAM threshold ($cam20) must exceed 1.5x ($cam15)", cam20 > cam15)

        // Old fixed thresholds (176dp and 112dp) must downgrade at 1.3x, 1.5x, and 2.0x fontScale.
        for (fontScale in listOf(1.3f, 1.5f, 2.0f)) {
            assertEquals(
                WorldInlineGfxStripMode.COMPACT_ROW,
                resolveWorldInlineGfxStripMode(availableVerticalClearanceDp = 176.dp, fontScale = fontScale),
            )
            assertFalse(
                hasWorldInlineOverlayVerticalClearance(availableVerticalClearanceDp = 112.dp, fontScale = fontScale),
            )
            assertEquals(
                WorldInlineGfxStripMode.HIDDEN,
                resolveWorldInlineGfxStripMode(availableVerticalClearanceDp = 112.dp, fontScale = fontScale),
            )
        }

        // largeTypeEnabled raises required clearance even at 1.0x system fontScale.
        assertTrue(
            resolveWorldInlineGfxFullRequiredHeightDp(fontScale = 1.0f, largeTypeEnabled = true) > WORLD_INLINE_GFX_HEIGHT,
        )
        assertTrue(
            resolveWorldInlineSafeBottomReserveDp(fontScale = 1.0f, largeTypeEnabled = true) > 120.dp,
        )

        // Scaling actionClusterScale to 1.40x expands clearance thresholds, safe bottom reserve, fallback height, and bounds.
        val scaledCam = resolveWorldInlineCamRequiredHeightDp(hudScale = 1.40f)
        val scaledFull = resolveWorldInlineGfxFullRequiredHeightDp(hudScale = 1.40f)
        assertTrue("1.40x CAM threshold ($scaledCam) must exceed 112dp", scaledCam > WORLD_INLINE_CAM_HEIGHT)
        assertTrue("1.40x FULL threshold ($scaledFull) must exceed 176dp", scaledFull > WORLD_INLINE_GFX_HEIGHT)
        assertEquals(
            scaledFull,
            resolveWorldInlineFallbackHeightDp(
                worldSubView = "gfx",
                gfxStripMode = WorldInlineGfxStripMode.FULL,
                hudScale = 1.40f,
            ),
        )
        assertEquals(
            full20,
            resolveWorldInlineFallbackHeightDp(
                worldSubView = "gfx",
                gfxStripMode = WorldInlineGfxStripMode.FULL,
                fontScale = 2.0f,
            ),
        )
        assertTrue(resolveWorldInlineSafeBottomReserveDp(hudScale = 1.40f) > 120.dp)

        val scaledBounds = computeWorldInlineSubViewBounds(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            bottomPaddingDp = 80.dp,
            worldSubView = "gfx",
            gfxStripMode = WorldInlineGfxStripMode.FULL,
            hudScale = 1.40f,
            fontScale = 1.5f,
        )
        assertTrue("Scaled obstacle width must exceed base 336dp", scaledBounds.width > WORLD_INLINE_STRIP_MAX_WIDTH.value)
        assertTrue("Scaled obstacle height must exceed base 176dp", scaledBounds.height > WORLD_INLINE_GFX_HEIGHT.value)
    }

    @Test
    fun inlineOverlayScalesTouchTargetsAndGfxTileTypographyAcrossHudScales() {
        var currentScale by mutableFloatStateOf(0.75f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldInlineSubViewOverlay(
                    worldSubView = "gfx",
                    camMode = CameraMode.ORBIT,
                    drawDistanceMeters = 128f,
                    qualityPreset = GraphicsPreset.MID,
                    frameRateCap = FrameRateCap.FPS_60,
                    shadowDetail = 1,
                    batterySaverEnabled = false,
                    onSelectSubView = {},
                    onSnapFront = {},
                    onSelectOrbit = {},
                    onSelectMouselook = {},
                    onCycleDrawDistance = {},
                    onCycleQuality = {},
                    onCycleFrameRateCap = {},
                    onCycleShadowDetail = {},
                    onToggleBatterySaver = {},
                    hudScale = currentScale,
                )
            }
        }

        fun readTileTextSizes(tag: String): List<Float> {
            val root = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            fun collect(node: SemanticsNode) {
                val _ = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
                for (child in node.children) {
                    collect(child)
                }
            }
            collect(root)
            return results.map { it.layoutInput.style.fontSize.value }
        }

        composeRule.waitForIdle()
        val camChip075 = composeRule.onNodeWithTag("world_inline_subview_cam").getUnclippedBoundsInRoot()
        val drawTile075 = composeRule.onNodeWithTag("world_inline_gfx_draw").getUnclippedBoundsInRoot()
        val sizes075 = readTileTextSizes("world_inline_gfx_draw")
        assertTrue("0.75x CAM chip must preserve 48dp floor", camChip075.height >= 48.dp)
        assertTrue("0.75x GFX tile must preserve 48dp floor", drawTile075.height >= 48.dp)
        assertTrue("GFX tile must expose both label and value text layouts", sizes075.size >= 2)

        currentScale = 1.0f
        composeRule.waitForIdle()
        val sizes100 = readTileTextSizes("world_inline_gfx_draw")

        currentScale = 1.40f
        composeRule.waitForIdle()
        val camChip140 = composeRule.onNodeWithTag("world_inline_subview_cam").getUnclippedBoundsInRoot()
        val drawTile140 = composeRule.onNodeWithTag("world_inline_gfx_draw").getUnclippedBoundsInRoot()
        val sizes140 = readTileTextSizes("world_inline_gfx_draw")

        assertTrue("1.40x CAM chip height (${camChip140.height}) must scale above 66dp", camChip140.height >= 66.dp)
        assertTrue("1.40x GFX tile height (${drawTile140.height}) must scale above 66dp", drawTile140.height >= 66.dp)
        assertTrue("Label fontSize must grow from 0.75x (${sizes075[0]}) to 1.0x (${sizes100[0]})", sizes075[0] < sizes100[0])
        assertTrue("Label fontSize must grow from 1.0x (${sizes100[0]}) to 1.40x (${sizes140[0]})", sizes100[0] < sizes140[0])
        assertTrue("Value fontSize must grow from 0.75x (${sizes075[1]}) to 1.0x (${sizes100[1]})", sizes075[1] < sizes100[1])
        assertTrue("Value fontSize must grow from 1.0x (${sizes100[1]}) to 1.40x (${sizes140[1]})", sizes100[1] < sizes140[1])
    }

    @Test
    fun inlineQualityCycleUsesWorldOnlyScopeAndPreservesCustomAvatarOverrides() {
        val host = createTestHost("inline_quality_world_only_scope_test")
        try {
            host.applyGraphicsPreset(GraphicsPreset.LOW)
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(275_000)
            host.setMaxNonImpostorAvatars(11)
            host.setAvatarPhysicsDetail(0.85f)

            // Canonical host snapshot flow reflects avatar overrides and previously omitted world flags immediately.
            assertEquals(11, host.graphicsQualitySnapshot.value.maxNonImpostorAvatars)
            assertEquals(false, host.graphicsQualitySnapshot.value.gpuSkinningEnabled)
            assertEquals(275_000, host.graphicsQualitySnapshot.value.maxAvatarComplexity)
            assertEquals(0.85f, host.graphicsQualitySnapshot.value.avatarPhysicsDetail, 0.001f)
            assertEquals(GraphicsPreset.LOW.pbrMaterialsEnabled, host.graphicsQualitySnapshot.value.pbrMaterialsEnabled)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.DEFAULT) {
                    WorldInlineSubViewOverlayHost(
                        host = host,
                        worldSubView = "gfx",
                        camMode = CameraMode.ORBIT,
                        onSnapFront = {},
                        onSelectOrbit = {},
                        onSelectMouselook = {},
                    )
                }
            }

            val qualityTile = composeRule.onNodeWithTag("world_inline_gfx_quality")
            val _ = qualityTile.assertTextContains("Low", substring = true)

            val _ = qualityTile.performClick()
            composeRule.waitForIdle()

            // World fields advanced from LOW to LOW_MID...
            assertEquals(GraphicsPreset.LOW_MID.drawDistanceMeters, host.drawDistanceMeters.value, 0.01f)
            assertEquals(GraphicsPreset.LOW_MID.maxDrawnObjects, host.maxDrawnObjects.value)
            assertEquals(GraphicsPreset.LOW_MID.pbrMaterialsEnabled, host.pbrMaterialsEnabled.value)
            val _ = qualityTile.assertTextContains("Low-Mid", substring = true)

            // ...while all 4 custom avatar overrides remained intact.
            assertFalse(host.gpuSkinningEnabled.value)
            assertEquals(275_000, host.maxAvatarComplexity.value)
            assertEquals(11, host.maxNonImpostorAvatars.value)
            assertEquals(0.85f, host.avatarPhysicsDetail.value, 0.001f)
            assertEquals(11, host.graphicsQualitySnapshot.value.maxNonImpostorAvatars)
        } finally {
            host.close()
        }
    }

    @Test
    fun purePolicyHelpersConstrainShadowCyclingAndEffectiveFpsTarget() {
        // Full capability: 0 -> 1 -> 2 -> 0
        assertEquals(1, nextInlineShadowDetail(0, sunMoonShadowEnabled = true, projectorsShadowEnabled = true))
        assertEquals(2, nextInlineShadowDetail(1, sunMoonShadowEnabled = true, projectorsShadowEnabled = true))
        assertEquals(0, nextInlineShadowDetail(2, sunMoonShadowEnabled = true, projectorsShadowEnabled = true))

        // Projectors disabled: cycles strictly between 0 and 1 (saved 2 clamps to effective 1 -> 0)
        assertEquals(1, nextInlineShadowDetail(0, sunMoonShadowEnabled = true, projectorsShadowEnabled = false))
        assertEquals(0, nextInlineShadowDetail(1, sunMoonShadowEnabled = true, projectorsShadowEnabled = false))
        assertEquals(0, nextInlineShadowDetail(2, sunMoonShadowEnabled = true, projectorsShadowEnabled = false))

        // Sun/Moon disabled: always resolves to 0
        assertEquals(0, nextInlineShadowDetail(0, sunMoonShadowEnabled = false, projectorsShadowEnabled = false))
        assertEquals(0, nextInlineShadowDetail(1, sunMoonShadowEnabled = false, projectorsShadowEnabled = false))
        assertEquals(0, nextInlineShadowDetail(2, sunMoonShadowEnabled = false, projectorsShadowEnabled = false))

        // Effective FPS target resolves live target only when clamped below explicit cap or AUTO is policy-capped
        assertEquals(30, resolveInlineEffectiveFpsTarget(FrameRateCap.FPS_60, liveTargetFps = 30, hasPolicyCap = true))
        assertEquals(30, resolveInlineEffectiveFpsTarget(FrameRateCap.AUTO, liveTargetFps = 30, hasPolicyCap = true))
        assertNull(resolveInlineEffectiveFpsTarget(FrameRateCap.AUTO, liveTargetFps = 60, hasPolicyCap = false))
        assertNull(resolveInlineEffectiveFpsTarget(FrameRateCap.FPS_60, liveTargetFps = 60, hasPolicyCap = false))
        assertNull(resolveInlineEffectiveFpsTarget(FrameRateCap.FPS_24, liveTargetFps = 24, hasPolicyCap = true))
    }

    @Test
    fun gfxShadowsTileRespectsCapabilityLocksAndConstrainedCycling() {
        val host = createTestHost("inline_gfx_shadows_policy_test")
        try {
            host.setShadowDetail(2)
            host.setBatterySaverEnabled(false)
            host.setTelemetryVerbosity(TelemetryVerbosity.SIMPLE)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldInlineSubViewOverlayHost(
                        host = host,
                        worldSubView = "gfx",
                        camMode = CameraMode.ORBIT,
                        onSnapFront = {},
                        onSelectOrbit = {},
                        onSelectMouselook = {},
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.runOnUiThread {
                host.renderBackendStatus.value = RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 2,
                    detectedGlesMinor = 0,
                )
            }
            composeRule.waitForIdle()

            val shadowsNode = composeRule.onNodeWithTag("world_inline_gfx_shadows")

            // 1. OpenGL ES 2.0 disables shadows, displays Disabled/OFF, and preserves saved pref.
            val _ = shadowsNode
                .assertIsDisplayed()
                .assertIsNotEnabled()
                .assertTextContains("Disabled")
                .assertContentDescriptionContains("ES 3.0+", substring = true)
            val _ = composeRule
                .onNodeWithTag("world_inline_gfx_shadows_policy_indicator", useUnmergedTree = true)
                .assertIsDisplayed()
            val _ = shadowsNode.performClick()
            composeRule.waitForIdle()
            assertEquals(2, host.shadowDetail.value)

            host.setTelemetryVerbosity(TelemetryVerbosity.ADVANCED)
            composeRule.waitForIdle()
            val _ = shadowsNode.assertTextContains("OFF")

            // 2. Filament + Constrained tier allows Sun/Moon only: effective 1, cycles 1 -> 0 -> 1.
            host.setTelemetryVerbosity(TelemetryVerbosity.SIMPLE)
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            )
            host.applyRuntimeDeviceTierReclassification(
                DeviceTier.CONSTRAINED,
                DeviceHardwareProfile(gpuRenderer = "PowerVR Rogue GE8320"),
            )
            composeRule.waitForIdle()

            val _ = shadowsNode
                .assertIsEnabled()
                .assertTextContains("Sun")
                .assertContentDescriptionContains("Constrained tier", substring = true)
            val _ = shadowsNode.performClick()
            composeRule.waitForIdle()
            assertEquals(0, host.shadowDetail.value)
            val _ = shadowsNode.assertTextContains("Disabled")

            val _ = shadowsNode.performClick()
            composeRule.waitForIdle()
            assertEquals(1, host.shadowDetail.value)
            val _ = shadowsNode.assertTextContains("Sun")

            val _ = shadowsNode.performClick()
            composeRule.waitForIdle()
            assertEquals(0, host.shadowDetail.value)

            // 3. Thermal protection disables shadows and preserves saved pref.
            host.applyRuntimeDeviceTierReclassification(
                DeviceTier.STANDARD,
                DeviceHardwareProfile(isLowRamDevice = false),
            )
            host.setShadowDetail(2)
            composeRule.runOnUiThread {
                host.displayPowerMonitor.setThermalOverrideForTesting(
                    DevicePowerDisplayMonitor.ThermalSensorOverride(
                        thermalThrottling = true,
                        thermalHeadroom = 0.95f,
                    ),
                )
                host.displayPowerMonitor.refresh()
            }
            composeRule.waitForIdle()

            val _ = shadowsNode
                .assertIsNotEnabled()
                .assertTextContains("Disabled")
                .assertContentDescriptionContains("Thermal limit", substring = true)
            val _ = shadowsNode.performClick()
            composeRule.waitForIdle()
            assertEquals(2, host.shadowDetail.value)
        } finally {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.displayPowerMonitor.refresh()
            host.close()
        }
    }

    @Test
    fun gfxBatteryTileLocksUnderSystemPowerSaveAndGameModeWithoutMutatingPreference() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val powerManager = app.getSystemService(PowerManager::class.java)!!
        val host = createTestHost("inline_gfx_battery_policy_test")
        try {
            host.setBatterySaverEnabled(false)
            host.setTelemetryVerbosity(TelemetryVerbosity.SIMPLE)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldInlineSubViewOverlayHost(
                        host = host,
                        worldSubView = "gfx",
                        camMode = CameraMode.ORBIT,
                        onSnapFront = {},
                        onSelectOrbit = {},
                        onSelectMouselook = {},
                    )
                }
            }

            val batteryNode = composeRule.onNodeWithTag("world_inline_gfx_battery")
            val _ = batteryNode
                .assertIsEnabled()
                .assertTextContains("Full Power")

            // 1. OS Power Save Mode enforces Saver Mode, disables tile, and preserves saved pref.
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(true)
            composeRule.runOnUiThread {
                host.displayPowerMonitor.refresh()
            }
            composeRule.waitForIdle()

            val _ = batteryNode
                .assertIsNotEnabled()
                .assertTextContains("Saver Mode")
                .assertContentDescriptionContains("OS Power Saver", substring = true)
            val _ = composeRule
                .onNodeWithTag("world_inline_gfx_battery_policy_indicator", useUnmergedTree = true)
                .assertIsDisplayed()
            val _ = batteryNode.performClick()
            composeRule.waitForIdle()
            assertFalse(host.batterySaverEnabled.value)

            host.setTelemetryVerbosity(TelemetryVerbosity.ADVANCED)
            composeRule.waitForIdle()
            val _ = batteryNode.assertTextContains("SAVER")

            // 2. Android Game Mode Battery enforces Saver Mode without mutating saved pref.
            host.setTelemetryVerbosity(TelemetryVerbosity.SIMPLE)
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
            composeRule.runOnUiThread {
                host.displayPowerMonitor.setGameModeOverrideForTesting(AndroidGameMode.BATTERY)
                host.displayPowerMonitor.refresh()
            }
            composeRule.waitForIdle()

            val _ = batteryNode
                .assertIsNotEnabled()
                .assertTextContains("Saver Mode")
                .assertContentDescriptionContains("Game Mode: Battery", substring = true)
            val _ = batteryNode.performClick()
            composeRule.waitForIdle()
            assertFalse(host.batterySaverEnabled.value)

            // 3. Clearing system overrides restores enabled Full Power state.
            composeRule.runOnUiThread {
                host.displayPowerMonitor.setGameModeOverrideForTesting(null)
                host.displayPowerMonitor.refresh()
            }
            composeRule.waitForIdle()
            val _ = batteryNode
                .assertIsEnabled()
                .assertTextContains("Full Power")
        } finally {
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
            host.displayPowerMonitor.setGameModeOverrideForTesting(null)
            host.displayPowerMonitor.refresh()
            host.close()
        }
    }

    @Test
    fun gfxDrawAndFpsTilesShowEffectiveRuntimeLimitsWhileCyclingSavedPreferences() {
        val host = createTestHost("inline_gfx_draw_fps_policy_test")
        try {
            host.setDrawDistanceMeters(128f)
            host.setFrameRateCap(FrameRateCap.FPS_60)
            host.setBatterySaverEnabled(false)
            host.setTelemetryVerbosity(TelemetryVerbosity.SIMPLE)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldInlineSubViewOverlayHost(
                        host = host,
                        worldSubView = "gfx",
                        camMode = CameraMode.ORBIT,
                        onSnapFront = {},
                        onSelectOrbit = {},
                        onSelectMouselook = {},
                    )
                }
            }

            val drawNode = composeRule.onNodeWithTag("world_inline_gfx_draw")
            val fpsNode = composeRule.onNodeWithTag("world_inline_gfx_fps")

            // 1. Activate CONSERVE governor tier -> DRAW shows scaled distance + cap indicator,
            // while tapping cycles the saved 128m preference to 192m.
            host.latestWorldStats.value = WorldStats(
                thermalGovernor = ThermalGovernorTelemetry(
                    budgetTier = "CONSERVE",
                    emaFrameTimeMs = 24.0f,
                    targetFrameTimeMs = 16.67f,
                    thermalPressure = "MODERATE",
                    thermalHeadroom = null,
                    thermalHeadroomTier = "MODERATE",
                    effectiveBatterySaver = false,
                    androidGameMode = "STANDARD",
                    preferPowerEfficiency = false,
                    gpuOverloaded = true,
                ),
            )
            composeRule.waitForIdle()

            val expectedScaledMeters = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
                userDrawDistanceMeters = 128f,
                drawDistanceScale = AdaptiveFrameGovernor.previewBudgetSnapshot(
                    tier = BudgetTier.CONSERVE,
                    deviceTier = host.deviceTierState.value,
                    degradationPriority = host.governorDegradationPriority.value,
                ).drawDistanceScale,
            ).roundToInt()
            assertTrue("CONSERVE governor must scale draw distance below 128 m", expectedScaledMeters < 128)

            val _ = drawNode
                .assertIsEnabled()
                .assertTextContains("$expectedScaledMeters m")
                .assertContentDescriptionContains("Governor: Conserve", substring = true)
            val _ = composeRule
                .onNodeWithTag("world_inline_gfx_draw_policy_indicator", useUnmergedTree = true)
                .assertIsDisplayed()

            val _ = drawNode.performClick()
            composeRule.waitForIdle()
            assertEquals(192f, host.drawDistanceMeters.value, 0.5f)

            // 2. Activate thermal protection -> FPS displays clamped 30 FPS + cap indicator,
            // while tapping cycles the saved FrameRateCap preference (FPS_60 -> AUTO).
            composeRule.runOnUiThread {
                host.displayPowerMonitor.setThermalOverrideForTesting(
                    DevicePowerDisplayMonitor.ThermalSensorOverride(
                        thermalThrottling = true,
                        thermalHeadroom = 0.95f,
                    ),
                )
                host.displayPowerMonitor.refresh()
            }
            composeRule.waitForIdle()

            val _ = fpsNode
                .assertIsEnabled()
                .assertTextContains("30 FPS")
                .assertContentDescriptionContains("Thermal limit", substring = true)
            val _ = composeRule
                .onNodeWithTag("world_inline_gfx_fps_policy_indicator", useUnmergedTree = true)
                .assertIsDisplayed()

            val _ = fpsNode.performClick()
            composeRule.waitForIdle()
            assertEquals(FrameRateCap.AUTO, host.frameRateCap.value)

            // Clearing thermal protection restores uncapped Auto readout without cap indicator.
            composeRule.runOnUiThread {
                host.displayPowerMonitor.setThermalOverrideForTesting(null)
                host.displayPowerMonitor.refresh()
            }
            composeRule.waitForIdle()
            val _ = fpsNode.assertTextContains("Auto")
            composeRule
                .onNodeWithTag("world_inline_gfx_fps_policy_indicator", useUnmergedTree = true)
                .assertDoesNotExist()
        } finally {
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.displayPowerMonitor.refresh()
            host.close()
        }
    }

    @Test
    fun gfxPolicyIndicatorsPreserveFullAndCompactLandscapeClearanceAndTouchTargets() {
        assertEquals(176.dp, WORLD_INLINE_GFX_HEIGHT)
        assertEquals(112.dp, WORLD_INLINE_CAM_HEIGHT)
        var currentMode by mutableStateOf(WorldInlineGfxStripMode.FULL)
        var policyActive by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldInlineSubViewOverlay(
                    worldSubView = "gfx",
                    camMode = CameraMode.ORBIT,
                    drawDistanceMeters = if (policyActive) 77f else 128f,
                    qualityPreset = GraphicsPreset.MID,
                    frameRateCap = FrameRateCap.FPS_60,
                    shadowDetail = if (policyActive) 0 else 1,
                    batterySaverEnabled = policyActive,
                    onSelectSubView = {},
                    onSnapFront = {},
                    onSelectOrbit = {},
                    onSelectMouselook = {},
                    onCycleDrawDistance = {},
                    onCycleQuality = {},
                    onCycleFrameRateCap = {},
                    onCycleShadowDetail = {},
                    onToggleBatterySaver = {},
                    gfxStripMode = currentMode,
                    drawPolicyBadgeLabel = if (policyActive) "Governor: Conserve" else null,
                    effectiveFpsTarget = if (policyActive) 30 else null,
                    fpsPolicyBadgeLabel = if (policyActive) "Thermal limit" else null,
                    shadowsEnabled = !policyActive,
                    shadowPolicyBadgeLabel = if (policyActive) "Thermal limit" else null,
                    batterySaverControlEnabled = !policyActive,
                    batteryPolicyBadgeLabel = if (policyActive) "OS Power Saver" else null,
                )
            }
        }

        composeRule.waitForIdle()
        val baselineFullBounds = composeRule.onNodeWithTag("world_inline_subview_overlay").getUnclippedBoundsInRoot()

        policyActive = true
        composeRule.waitForIdle()
        val policyFullBounds = composeRule.onNodeWithTag("world_inline_subview_overlay").getUnclippedBoundsInRoot()
        assertEquals(
            "Policy indicators must not expand FULL GFX strip height",
            baselineFullBounds.height,
            policyFullBounds.height,
        )
        for (tag in listOf(
            "world_inline_gfx_draw",
            "world_inline_gfx_quality",
            "world_inline_gfx_fps",
            "world_inline_gfx_shadows",
            "world_inline_gfx_battery",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        }

        currentMode = WorldInlineGfxStripMode.COMPACT_ROW
        policyActive = false
        composeRule.waitForIdle()
        val baselineCompactBounds = composeRule.onNodeWithTag("world_inline_subview_overlay").getUnclippedBoundsInRoot()

        policyActive = true
        composeRule.waitForIdle()
        val policyCompactBounds = composeRule.onNodeWithTag("world_inline_subview_overlay").getUnclippedBoundsInRoot()
        assertEquals(
            "Policy indicators must not expand COMPACT_ROW GFX strip height",
            baselineCompactBounds.height,
            policyCompactBounds.height,
        )
        assertTrue(
            "COMPACT_ROW height (${policyCompactBounds.height}) must remain shorter than FULL (${policyFullBounds.height})",
            policyCompactBounds.height < policyFullBounds.height,
        )
        for (tag in listOf("world_inline_gfx_draw", "world_inline_gfx_quality", "world_inline_gfx_fps")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        }
        composeRule.onNodeWithTag("world_inline_gfx_shadows").assertDoesNotExist()
        composeRule.onNodeWithTag("world_inline_gfx_battery").assertDoesNotExist()
    }

    @Test
    fun inlineGfxDrawDistanceChipShowsConstrainedTierCapAtFullGovernorWithoutMutatingPrefs() {
        val host = createTestHost("world_inline_gfx_constrained_draw_cap", tier = DeviceTier.CONSTRAINED)
        try {
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            )
            host.setBatterySaverEnabled(false)
            host.setDrawDistanceMeters(128f)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")
            host.latestWorldStats.value = WorldStats(
                thermalGovernor = ThermalGovernorTelemetry(
                    budgetTier = "FULL",
                    emaFrameTimeMs = 16.0f,
                    targetFrameTimeMs = 16.67f,
                    thermalPressure = "NONE",
                    thermalHeadroom = null,
                    thermalHeadroomTier = "NORMAL",
                    effectiveBatterySaver = false,
                    androidGameMode = "STANDARD",
                    preferPowerEfficiency = false,
                    gpuOverloaded = false,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldInlineSubViewOverlayHost(
                        host = host,
                        worldSubView = "gfx",
                        camMode = CameraMode.ORBIT,
                        onSnapFront = {},
                        onSelectOrbit = {},
                        onSelectMouselook = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val drawNode = composeRule.onNodeWithTag("world_inline_gfx_draw")
            val _ = drawNode
                .assertIsEnabled()
                .assertTextContains("64 m")
                .assertContentDescriptionContains("Constrained tier", substring = true)
            val _ = composeRule
                .onNodeWithTag("world_inline_gfx_draw_policy_indicator", useUnmergedTree = true)
                .assertIsDisplayed()

            // Stored user preference remains untouched at 128m.
            assertEquals(128f, host.drawDistanceMeters.value, 1e-3f)
        } finally {
            host.close()
        }
    }
}
