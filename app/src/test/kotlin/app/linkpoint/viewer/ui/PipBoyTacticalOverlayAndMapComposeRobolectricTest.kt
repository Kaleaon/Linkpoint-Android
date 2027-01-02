package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.rememberEffectiveHighContrast
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_TERRAIN_SCRIM_ALPHA
import app.linkpoint.viewer.ui.components.PipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.PipBoyTelemetryColors
import app.linkpoint.viewer.ui.components.pipBoyMapBackdropColor
import app.linkpoint.viewer.ui.components.pipBoyMapTerrainScrimColor
import app.linkpoint.viewer.ui.components.pipBoyTelemetryColors
import app.linkpoint.viewer.ui.components.rememberPipBoyBracketStrokeWidth
import app.linkpoint.viewer.ui.components.rememberPipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.rememberPipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.rememberPipBoyTelemetryColors
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.ProjectedLookAtCrosshair
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.PI

/**
 * Behavioral Robolectric Compose UI and WCAG 2.1 AA contrast tests for shared Pip-Boy tactical
 * reticle, tactical framing, and phosphor map scrim primitives across [SoundRadarOverlay],
 * [WorldTouchCockpit], and [MapScreen] (World Map and Mini-Map sub-views).
 */
@RunWith(RobolectricTestRunner::class)
class PipBoyTacticalOverlayAndMapComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pipBoyMapBackdropAndScrimHelpersSwapWaterAndReuseSharedAlpha() {
        val bg = Color(0xFF0A140B)
        val defaultScrim = Color(0x55000000)

        assertEquals(bg, pipBoyMapBackdropColor(isPipBoy = true, background = bg))
        assertEquals(Color(MapTiles.WATER_COLOR), pipBoyMapBackdropColor(isPipBoy = false, background = bg))

        assertEquals(
            bg.copy(alpha = PIP_BOY_TERRAIN_SCRIM_ALPHA),
            pipBoyMapTerrainScrimColor(isPipBoy = true, background = bg, defaultScrimColor = defaultScrim),
        )
        assertEquals(
            defaultScrim,
            pipBoyMapTerrainScrimColor(isPipBoy = false, background = bg, defaultScrimColor = defaultScrim),
        )
        assertEquals(
            Color.Transparent,
            pipBoyMapTerrainScrimColor(isPipBoy = false, background = bg),
        )

        val lightBg = Color(0xFFF5F2E6)
        assertEquals(
            lightBg.copy(alpha = PIP_BOY_LIGHT_TERRAIN_SCRIM_ALPHA),
            pipBoyMapTerrainScrimColor(isPipBoy = true, background = lightBg, defaultScrimColor = defaultScrim),
        )
    }

    @Test
    fun pipBoySoundRadarTicksAndTacticalAccentsMeetWcagAaAcrossAllPalettes() {
        assertTrue(
            "Expected both light and dark palettes",
            Palettes.ALL.any { it.light } && Palettes.ALL.any { !it.light },
        )
        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val csMode = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val lpMode = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, scheme = csMode, highContrast = highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val radarColors = resolveSoundRadarContrastColors(csMode, lpMode, highContrast = highContrast)
                for ((backdropName, backdrop) in listOf("BLACK" to ColorContrast.BLACK, "WHITE" to ColorContrast.WHITE)) {
                    val compositedHalo = ColorContrast.compositeOver(radarColors.pipBoyTickHalo, backdrop)
                    val cardinalComposited = ColorContrast.compositeOver(radarColors.pipBoyCardinalTick, compositedHalo)
                    val minorComposited = ColorContrast.compositeOver(radarColors.pipBoyMinorTick, compositedHalo)
                    val cardinalRatio = ColorContrast.contrastRatio(cardinalComposited, compositedHalo)
                    val minorRatio = ColorContrast.contrastRatio(minorComposited, compositedHalo)
                    assertTrue(
                        "SoundRadar Pip-Boy cardinal tick contrast ${"%.2f".format(cardinalRatio)}:1 < $chromeFloor:1 " +
                            "for palette=${palette.key} highContrast=$highContrast backdrop=$backdropName",
                        cardinalRatio >= chromeFloor,
                    )
                    assertTrue(
                        "SoundRadar Pip-Boy minor tick contrast ${"%.2f".format(minorRatio)}:1 < $chromeFloor:1 " +
                            "for palette=${palette.key} highContrast=$highContrast backdrop=$backdropName",
                        minorRatio >= chromeFloor,
                    )
                }
            }

            val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
            val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp)

            for (bg in listOf(cs.background, cs.surfaceContainerLow, look.viewportOverlaySurface)) {
                val opaqueBg = bg.copy(alpha = 1f)
                val accent = resolvePipBoyTacticalAccentColor(
                    accentColor = cs.primary,
                    surfaceBackground = opaqueBg,
                    highContrast = false,
                )
                assertTrue(
                    "Pip-Boy tactical accent contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(accent, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
            }

            val runtimeTokens = resolvePipBoyRuntimeContrastTokens(
                colorScheme = cs,
                isLight = lp.isLight,
                trackOutline = lp.trackOutline,
                highContrast = false,
            )
            val scopeHalo = runtimeTokens.scopeHalo.copy(alpha = 1f)
            assertTrue(
                "Pip-Boy map scope minor tick contrast < 3.0:1 for palette=${palette.key}",
                ColorContrast.contrastRatio(runtimeTokens.scopeMinorTick, scopeHalo) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Pip-Boy map scope crosshair contrast < 3.0:1 for palette=${palette.key}",
                ColorContrast.contrastRatio(runtimeTokens.scopeCrosshair, scopeHalo) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun soundRadarOverlayRendersPipBoyCompassReticleAndPreservesFootprintAndPassthrough() {
        var layout by mutableStateOf(LayoutPacks.PIP_BOY)
        var viewportClicks = 0
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:1",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = 0f,
                    elevationRad = (PI / 3.0).toFloat(),
                    distanceMeters = 6f,
                    intensity = 0.85f,
                    label = "Vault Radio",
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("pipboy_underlying_viewport")
                            .clickable { viewportClicks++ },
                    )
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val pipBoyBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("pipboy_underlying_viewport").performClick()
        assertEquals(1, viewportClicks)

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals("Outer radar footprint width must match across packs", defaultBounds.width, pipBoyBounds.width)
        assertEquals("Outer radar footprint height must match across packs", defaultBounds.height, pipBoyBounds.height)
    }

    @Test
    fun worldTouchCockpitRendersPipBoyTelemetryRuleOnlyInPipBoyAndPreservesControls() {
        val cameraRig = CameraRig()
        var layout by mutableStateOf(LayoutPacks.PIP_BOY)
        var exitClicks = 0
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "RobCo Terminal Display",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = { exitClicks++ },
                    chatContent = { Text("Chat") },
                    radarContent = { Text("Radar") },
                    inventoryContent = { Text("Inventory") },
                    phototoolsContent = { Text("Phototools") },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_pipboy_telemetry_rule").assertIsDisplayed()
        composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_exit_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, exitClicks)

        // Switching to Default removes Pip-Boy telemetry rule while keeping cockpit intact
        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_touch_cockpit_pipboy_telemetry_rule").assertDoesNotExist()
        composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_trackpad_surface").assertIsDisplayed()

        // Switching to Stargate shows Stargate accent and keeps Pip-Boy telemetry rule absent
        composeRule.runOnUiThread { layout = LayoutPacks.STARGATE }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_touch_cockpit_pipboy_telemetry_rule").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertIsDisplayed()
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun worldMapScreenAppliesPipBoyPhosphorScrimOnlyInPipBoyLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val regionField = app.host.session.javaClass.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(app.host.session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Ahern",
            access = 13,
            handle = MapTiles.regionHandle(1000, 1000),
            waterHeight = 20f,
        )
        var layout by mutableStateOf(LayoutPacks.PIP_BOY)
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    MapScreen(host = app.host)
                }
            }
        }
        repeat(3) { composeRule.mainClock.advanceTimeByFrame() }

        val _ = composeRule.onNodeWithTag("world_map_canvas").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_map_pipboy_scrim").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_center_reticle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_jump_grid_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        repeat(3) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val _ = composeRule.onNodeWithTag("world_map_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("world_map_pipboy_scrim").assertDoesNotExist()
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun miniMapSubViewAppliesPipBoyPhosphorScrimOnlyInPipBoyAndPreservesTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRlvaEnabled(false)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "mini")
        val regionField = host.session.javaClass.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(host.session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Vault 101",
            access = 13,
            handle = MapTiles.regionHandle(1000, 1000),
            waterHeight = 20f,
        )
        var layout by mutableStateOf(LayoutPacks.PIP_BOY)
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    MapScreen(host = host)
                }
            }
        }
        repeat(3) { composeRule.mainClock.advanceTimeByFrame() }

        val _ = composeRule.onNodeWithTag("map_mini_view").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_map_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("map_mini_canvas").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_map_pipboy_scrim").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_recenter")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        repeat(3) {
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }

        val _ = composeRule.onNodeWithTag("world_map_canvas").assertIsDisplayed()
        composeRule.onNodeWithTag("world_map_pipboy_scrim").assertDoesNotExist()
    }

    @Test
    fun pipBoyWorldCenterReticleRendersInNormalAndHighContrastModes() {
        var highContrast by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.size(160.dp)) {
                    WorldCenterReticleVisual()
                }
            }
        }

        val normalBounds = composeRule.onNodeWithTag("world_mouselook_reticle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(20.dp.value, normalBounds.width.value, 1f)
        assertEquals(20.dp.value, normalBounds.height.value, 1f)

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()

        val hcBounds = composeRule.onNodeWithTag("world_mouselook_reticle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(20.dp.value, hcBounds.width.value, 1f)
        assertEquals(20.dp.value, hcBounds.height.value, 1f)

        for (paletteKey in listOf("pipboy_green", "pipboy_amber", "pipboy_blue", "pipboy_white", "pipboy_manual")) {
            val palette = Palettes.byKey(paletteKey)
            for (hc in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = hc)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, cs, highContrast = hc)
                val dual = resolveViewportDualToneStrokeColors(
                    strokeColor = cs.primary,
                    preferredHalo = lp.reticleHalo,
                    alternateHalo = cs.onSurface,
                    highContrast = hc,
                )
                val minRatio = ColorContrast.chromeFloor(hc)
                for (backdrop in listOf(ColorContrast.BLACK, ColorContrast.WHITE)) {
                    val haloOverBg = ColorContrast.compositeOver(dual.halo, backdrop)
                    val strokeOverHalo = ColorContrast.compositeOver(dual.stroke, haloOverBg)
                    assertTrue(
                        "$paletteKey(hc=$hc) mouselook reticle stroke vs halo contrast < $minRatio",
                        ColorContrast.contrastRatio(strokeOverHalo, haloOverBg) >= minRatio,
                    )
                }
            }
        }
    }

    @Test
    fun pipBoyStylusHoverReticleRendersForNormalHighContrastAndHudTargetStates() {
        var highContrast by mutableStateOf(false)
        var hoverState by mutableStateOf(
            StylusHoverState(
                xPx = 120f,
                yPx = 140f,
                targetLabel = "Vault Console",
                isHudTarget = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_amber"),
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.size(320.dp, 240.dp)) {
                    StylusHoverReticleOverlay(
                        hoverState = hoverState,
                        visible = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("stylus_hover_reticle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("stylus_hover_label").assertIsDisplayed()

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stylus_hover_reticle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("stylus_hover_label").assertIsDisplayed()

        composeRule.runOnUiThread {
            hoverState = StylusHoverState(
                xPx = 180f,
                yPx = 120f,
                targetLabel = "HUD Radar Button",
                isHudTarget = true,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stylus_hover_reticle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("stylus_hover_label").assertIsDisplayed()

        for (paletteKey in listOf("pipboy_green", "pipboy_amber", "pipboy_blue", "pipboy_white", "pipboy_manual")) {
            val palette = Palettes.byKey(paletteKey)
            for (hc in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = hc)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, cs, highContrast = hc)
                val minRatio = ColorContrast.chromeFloor(hc)
                for (isHudTarget in listOf(false, true)) {
                    val reticleColor = if (isHudTarget) cs.tertiary else cs.primary
                    val haloColor = resolveStylusReticleHaloColor(reticleColor, lp, cs, highContrast = hc)
                    for (backdrop in listOf(ColorContrast.BLACK, ColorContrast.WHITE)) {
                        val haloOverBg = ColorContrast.compositeOver(haloColor, backdrop)
                        val strokeOverHalo = ColorContrast.compositeOver(reticleColor, haloOverBg)
                        assertTrue(
                            "$paletteKey(hc=$hc,hud=$isHudTarget) stylus reticle contrast < $minRatio",
                            ColorContrast.contrastRatio(strokeOverHalo, haloOverBg) >= minRatio,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun pipBoyProjectedLookAtCrosshairOverlayRendersInNormalAndHighContrastModes() {
        val crosshairs = MutableStateFlow(
            listOf(
                ProjectedLookAtCrosshair(
                    sourceId = java.util.UUID.fromString("00000000-0000-0000-0000-000000000101"),
                    displayName = "Vault Dweller",
                    colorArgb = 0xFF33FF66.toInt(),
                    screenX = 160f,
                    screenY = 120f,
                    sourceScreenX = 80f,
                    sourceScreenY = 60f,
                    distanceMeters = 4.5f,
                ),
            ),
        )
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.size(320.dp, 240.dp)) {
                    ProjectedLookAtCrosshairOverlay(
                        crosshairsFlow = crosshairs,
                        visible = true,
                        allowAvatarNames = true,
                        showLines = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_lookat_crosshair_overlay").assertIsDisplayed()

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_lookat_crosshair_overlay").assertIsDisplayed()
    }

    @Test
    fun pipBoyHighContrastHelpersMergeLocalAndLookFlagsIndependently() {
        val palette = Palettes.byKey("pipboy_green")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = false)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, cs, highContrast = false)
        val standardLook = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = false)
        val hcLook = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = true)
        val lowContrastAccent = ColorContrast.blend(cs.background, cs.primary, 0.35f)

        var localFlag by mutableStateOf(false)
        var lookHighContrast by mutableStateOf(false)
        var resolvedEffectiveHc = false
        var resolvedAccent = Color.Unspecified
        var resolvedTokens: PipBoyRuntimeContrastTokens? = null
        var resolvedTelemetry: PipBoyTelemetryColors? = null
        var resolvedBracketWidth = 0.dp

        composeRule.setContent {
            val activeLook = if (lookHighContrast) hcLook else standardLook
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = false,
            ) {
                CompositionLocalProvider(
                    LocalHighContrastEnabled provides localFlag,
                    LocalLinkpointLook provides activeLook,
                ) {
                    resolvedEffectiveHc = rememberEffectiveHighContrast(activeLook)
                    resolvedAccent = rememberPipBoyTacticalAccentColor(
                        accentColor = lowContrastAccent,
                        surfaceBackground = cs.background,
                        look = activeLook,
                    )
                    resolvedTokens = rememberPipBoyRuntimeContrastTokens(
                        colorScheme = cs,
                        isLight = lp.isLight,
                        trackOutline = lp.trackOutline,
                        look = activeLook,
                    )
                    resolvedTelemetry = rememberPipBoyTelemetryColors(
                        colorScheme = cs,
                        accentColor = lowContrastAccent,
                        surfaceBackground = activeLook.viewportOverlaySurface,
                        look = activeLook,
                    )
                    resolvedBracketWidth = rememberPipBoyBracketStrokeWidth(
                        baseWidth = 1.5.dp,
                        look = activeLook,
                    )
                }
            }
        }

        val scenarios = listOf(
            Triple(false, false, false),
            Triple(true, false, true),
            Triple(false, true, true),
            Triple(true, true, true),
        )
        for ((localHc, lookHc, expectedEffective) in scenarios) {
            composeRule.runOnUiThread {
                localFlag = localHc
                lookHighContrast = lookHc
            }
            composeRule.waitForIdle()

            val tag = "local=$localHc,look=$lookHc"
            assertEquals("$tag effectiveHighContrast", expectedEffective, resolvedEffectiveHc)
            val expectedFloor = ColorContrast.chromeFloor(expectedEffective)
            val activeLook = if (lookHc) hcLook else standardLook

            assertEquals(
                "$tag tactical accent must match pure resolver",
                resolvePipBoyTacticalAccentColor(lowContrastAccent, cs.background, highContrast = expectedEffective),
                resolvedAccent,
            )
            assertTrue(
                "$tag accent contrast must be >= $expectedFloor:1",
                ColorContrast.contrastRatio(resolvedAccent, cs.background.copy(alpha = 1f)) >= expectedFloor,
            )

            val tokens = resolvedTokens
            assertNotNull("$tag runtime tokens must be resolved", tokens)
            assertEquals(
                "$tag runtime tokens must match pure resolver",
                resolvePipBoyRuntimeContrastTokens(cs, lp.isLight, lp.trackOutline, highContrast = expectedEffective),
                tokens,
            )
            assertTrue(
                "$tag composerBorder contrast must be >= $expectedFloor:1",
                ColorContrast.contrastRatio(tokens!!.composerBorder, cs.background.copy(alpha = 1f)) >= expectedFloor,
            )
            assertTrue(
                "$tag sectionDivider contrast must be >= $expectedFloor:1",
                ColorContrast.contrastRatio(tokens.sectionDivider, cs.surface.copy(alpha = 1f)) >= expectedFloor,
            )

            val telemetry = resolvedTelemetry
            assertNotNull("$tag telemetry colors must be resolved", telemetry)
            assertEquals(
                "$tag telemetry colors must match pure resolver",
                pipBoyTelemetryColors(cs, lowContrastAccent, activeLook.viewportOverlaySurface, highContrast = expectedEffective),
                telemetry,
            )
            val telemetryBg = ColorContrast.compositeOver(activeLook.viewportOverlaySurface, cs.surface.copy(alpha = 1f))
            assertTrue(
                "$tag telemetry border contrast must be >= $expectedFloor:1",
                ColorContrast.contrastRatio(telemetry!!.border, telemetryBg) >= expectedFloor,
            )
            assertTrue(
                "$tag telemetry empty segment contrast must be >= $expectedFloor:1",
                ColorContrast.contrastRatio(telemetry.segmentEmpty, telemetryBg) >= expectedFloor,
            )

            if (expectedEffective) {
                assertTrue("$tag bracket stroke width must be >= 2.dp", resolvedBracketWidth >= 2.dp)
            } else {
                assertFalse("Standard mode must keep effectiveHighContrast=false", resolvedEffectiveHc)
                assertEquals("$tag standard bracket stroke width must stay 1.5.dp", 1.5.dp, resolvedBracketWidth)
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun pipBoySixSurfacesRenderUnderIndependentLocalAndLookHighContrastFlags() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRlvaEnabled(false)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")
        val regionField = host.session.javaClass.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(host.session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Vault 101",
            access = 13,
            handle = MapTiles.regionHandle(1000, 1000),
            waterHeight = 20f,
        )

        val palette = Palettes.byKey("pipboy_green")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = false)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, cs, highContrast = false)
        val standardLook = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = false)
        val hcLook = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = true)
        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "RobCo Terminal",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )

        var localHc by mutableStateOf(false)
        var lookHc by mutableStateOf(false)
        var activeSurface by mutableStateOf(0)
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            val activeLook = if (lookHc) hcLook else standardLook
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.PIP_BOY,
                    highContrastOverride = false,
                ) {
                    CompositionLocalProvider(
                        LocalHighContrastEnabled provides localHc,
                        LocalLinkpointLook provides activeLook,
                    ) {
                        when (activeSurface) {
                            0 -> WorldTouchCockpit(
                                presentationState = presentationState,
                                cameraRig = cameraRig,
                                bodyYawRadiansProvider = { 0f },
                                onToggleShowWornHuds = {},
                                onExitTheaterMode = {},
                                chatContent = { Text("Chat") },
                                radarContent = { Text("Radar") },
                                inventoryContent = { Text("Inventory") },
                                phototoolsContent = { Text("Phototools") },
                            )

                            1 -> MapScreen(host = host)

                            2 -> WorldPerformanceMonitorOverlay(
                                stats = WorldStats(fps = 45, targetFps = 60, frameTimeMs = 22.2f),
                                vramBudgetMb = 512,
                                preloadTelemetry = PredictivePreloadTelemetry(),
                                diagnosticHudEnabled = false,
                                onDisableOverlay = {},
                            )

                            3 -> PipBoyInventoryInspectorPane(
                                target = null,
                                inv = InventoryState(),
                                host = host,
                                wornWearables = emptyMap(),
                                wornAttachmentIds = emptySet(),
                                isConnected = true,
                                isOutfitSwapBusy = false,
                                mutationBusy = false,
                                isWidePane = true,
                                expanded = true,
                                onToggleExpanded = {},
                                onOpenFolder = {},
                                onOpenItem = {},
                                onTeleportLandmark = {},
                                onAttachPicker = {},
                                onWearFolderOutfit = { _, _ -> },
                                onRemoveFolderOutfit = {},
                                onOpenMoreSheet = {},
                                onOutfitNotice = {},
                                onOutfitError = {},
                            )

                            else -> Composer(
                                host = host,
                                text = "",
                                onText = {},
                                hint = "Say something...",
                                dictationKey = ChatDraftKey.Local,
                                isLocalChat = true,
                                onSend = {},
                            )
                        }
                    }
                }
            }
        }

        val surfaceTags = listOf(
            0 to listOf("world_touch_cockpit", "world_touch_cockpit_trackpad_surface"),
            1 to listOf("world_map_canvas", "world_map_pipboy_scrim"),
            2 to listOf("world_performance_monitor_overlay"),
            3 to listOf("inventory_pipboy_inspector_pane"),
            4 to listOf("chat_composer_bar"),
        )
        val flagCombinations = listOf(
            false to false,
            true to false,
            false to true,
        )

        for ((surfaceIndex, expectedTags) in surfaceTags) {
            for ((localFlag, lookFlag) in flagCombinations) {
                composeRule.runOnUiThread {
                    activeSurface = surfaceIndex
                    localHc = localFlag
                    lookHc = lookFlag
                }
                repeat(3) {
                    androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                    composeRule.mainClock.advanceTimeByFrame()
                }
                for (tag in expectedTags) {
                    val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed()
                }
            }
        }
    }
}
