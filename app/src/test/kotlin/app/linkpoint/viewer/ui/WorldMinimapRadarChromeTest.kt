package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AltitudeRelation
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapRelationshipKind
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.MiniMapZoom
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ColorVisionMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadarCrosshairStyle
import app.linkpoint.viewer.theme.RadarPerimeterStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import android.graphics.Canvas as AndroidCanvas
import androidx.compose.ui.graphics.Canvas as ComposeCanvas

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldMinimapRadarChromeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun captureViewBitmap(view: View): Bitmap {
        lateinit var bitmap: Bitmap
        composeRule.runOnUiThread {
            val w = view.width.coerceAtLeast(1)
            val h = view.height.coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = AndroidCanvas(bmp)
            view.draw(canvas)
            bitmap = bmp
        }
        return bitmap
    }

    @Test
    fun all21NavChromePacksResolveMinimapTokensThroughLookResolver() {
        val palette = Palettes.ALL.first()
        val seenChromes = mutableSetOf<NavChrome>()
        for (pack in LayoutPacks.ALL) {
            seenChromes += pack.navChrome
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val expectedProfile = LookResolver.radarChromeProfileFor(pack.navChrome)
            val tokens = resolveMinimapRadarChromeTokens(
                navChrome = pack.navChrome,
                colorScheme = cs,
                extra = extra,
            )

            assertEquals(expectedProfile, tokens.radarProfile)
            assertEquals(pack.navChrome, tokens.navChrome)

            if (expectedProfile.perimeterStyle == RadarPerimeterStyle.STARGATE_CHEVRONS) {
                assertNotNull("Expected Stargate tick colors for ${pack.key}", tokens.stargateTickColors)
            } else {
                assertNull("Unexpected Stargate tick colors for ${pack.key}", tokens.stargateTickColors)
            }

            if (expectedProfile.crosshairStyle == RadarCrosshairStyle.STARGATE_RETICLE) {
                assertNotNull("Expected Stargate reticle colors for ${pack.key}", tokens.stargateReticleColors)
            } else {
                assertNull("Unexpected Stargate reticle colors for ${pack.key}", tokens.stargateReticleColors)
            }

            if (expectedProfile.perimeterStyle == RadarPerimeterStyle.CYBERPUNK_CHAMFER) {
                assertNotNull("Expected Cyberpunk radar colors for ${pack.key}", tokens.cyberpunkRadarColors)
            } else {
                assertNull("Unexpected Cyberpunk radar colors for ${pack.key}", tokens.cyberpunkRadarColors)
            }

            if (expectedProfile.perimeterStyle == RadarPerimeterStyle.ART_DECO_PERIMETER) {
                assertNotNull("Expected Art Deco radar colors for ${pack.key}", tokens.artDecoRadarColors)
            } else {
                assertNull("Unexpected Art Deco radar colors for ${pack.key}", tokens.artDecoRadarColors)
            }

            if (expectedProfile.perimeterStyle == RadarPerimeterStyle.PIP_BOY_SCOPE) {
                assertNotNull("Expected Pip-Boy tokens for ${pack.key}", tokens.pipBoyTokens)
            } else {
                assertNull("Unexpected Pip-Boy tokens for ${pack.key}", tokens.pipBoyTokens)
            }

            if (expectedProfile.perimeterStyle == RadarPerimeterStyle.ORBITAL_DUAL_RING) {
                assertNotNull("Expected Orbital dual-ring colors for ${pack.key}", tokens.orbitalDualRingColors)
            } else {
                assertNull("Unexpected Orbital dual-ring colors for ${pack.key}", tokens.orbitalDualRingColors)
            }
        }
        assertEquals(NavChrome.entries.toSet(), seenChromes)
    }

    @Test
    fun stargateMinimapChevronsAndReticleMeetWcagAaContrastAcrossAllPalettesAndHighContrast() {
        for (highContrast in listOf(false, true)) {
            val minRatio = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
                val tokens = resolveMinimapRadarChromeTokens(
                    navChrome = NavChrome.STARGATE_COMMAND,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )

                val tickColors = requireNotNull(tokens.stargateTickColors)
                assertEquals(
                    "Stargate chevron halo must be opaque for ${palette.key} (highContrast=$highContrast)",
                    1f,
                    tickColors.halo.alpha,
                    0.0001f,
                )
                val primaryTickRatio = ColorContrast.contrastRatio(tickColors.primaryTick, tickColors.halo)
                val secondaryTickRatio = ColorContrast.contrastRatio(tickColors.secondaryTick, tickColors.halo)
                assertTrue(
                    "Primary chevron contrast $primaryTickRatio < $minRatio for ${palette.key} (highContrast=$highContrast)",
                    primaryTickRatio >= minRatio,
                )
                assertTrue(
                    "Secondary chevron contrast $secondaryTickRatio < $minRatio for ${palette.key} (highContrast=$highContrast)",
                    secondaryTickRatio >= minRatio,
                )

                val reticleColors = requireNotNull(tokens.stargateReticleColors)
                assertEquals(
                    "Stargate reticle halo must be opaque for ${palette.key} (highContrast=$highContrast)",
                    1f,
                    reticleColors.halo.alpha,
                    0.0001f,
                )
                val reticleRatio = ColorContrast.contrastRatio(reticleColors.stroke, reticleColors.halo)
                assertTrue(
                    "Stargate reticle contrast $reticleRatio < $minRatio for ${palette.key} (highContrast=$highContrast)",
                    reticleRatio >= minRatio,
                )
            }
        }
    }

    @Test
    fun cyberpunkMinimapChromeMeetsWcagAaContrastAcrossAllPalettesAndHighContrast() {
        for (highContrast in listOf(false, true)) {
            val minRatio = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
                val tokens = resolveMinimapRadarChromeTokens(
                    navChrome = NavChrome.CYBERPUNK,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )

                val cyberpunkColors = requireNotNull(tokens.cyberpunkRadarColors)
                val halo = requireNotNull(cyberpunkColors.halo) {
                    "Expected opaque Cyberpunk minimap halo for ${palette.key} (highContrast=$highContrast)"
                }
                assertEquals(
                    "Cyberpunk minimap halo must be opaque for ${palette.key} (highContrast=$highContrast)",
                    1f,
                    halo.alpha,
                    0.0001f,
                )

                val crosshairRatio = ColorContrast.contrastRatio(cyberpunkColors.crosshair, halo)
                val perimeterRatio = ColorContrast.contrastRatio(cyberpunkColors.perimeter, halo)
                val cardinalTickRatio = ColorContrast.contrastRatio(cyberpunkColors.cardinalTick, halo)
                val diagonalTickRatio = ColorContrast.contrastRatio(cyberpunkColors.diagonalTick, halo)

                assertTrue(
                    "Cyberpunk crosshair contrast $crosshairRatio < $minRatio for ${palette.key} (highContrast=$highContrast)",
                    crosshairRatio >= minRatio,
                )
                assertTrue(
                    "Cyberpunk perimeter contrast $perimeterRatio < $minRatio for ${palette.key} (highContrast=$highContrast)",
                    perimeterRatio >= minRatio,
                )
                assertTrue(
                    "Cyberpunk cardinal tick contrast $cardinalTickRatio < $minRatio for ${palette.key} (highContrast=$highContrast)",
                    cardinalTickRatio >= minRatio,
                )
                assertTrue(
                    "Cyberpunk diagonal tick contrast $diagonalTickRatio < $minRatio for ${palette.key} (highContrast=$highContrast)",
                    diagonalTickRatio >= minRatio,
                )
            }
        }
    }

    @Test
    fun orbitalMinimapDualRingMeetsWcagAaContrastAcrossAllPalettesAndHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        for (highContrast in listOf(false, true)) {
            val minRatio = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
                val tokens = resolveMinimapRadarChromeTokens(
                    navChrome = NavChrome.ORBITAL_HUD,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )

                val orbitalColors = requireNotNull(tokens.orbitalDualRingColors) {
                    "Expected Orbital dual-ring colors for ${palette.key} (highContrast=$highContrast)"
                }
                assertEquals(
                    "Orbital dual-ring halo must be opaque for ${palette.key} (highContrast=$highContrast)",
                    1f,
                    orbitalColors.halo.alpha,
                    0.0001f,
                )
                assertEquals(
                    "Orbital dual-ring innerRing must be opaque for ${palette.key} (highContrast=$highContrast)",
                    1f,
                    orbitalColors.innerRing.alpha,
                    0.0001f,
                )
                assertEquals(
                    "Orbital dual-ring outerRing must be opaque for ${palette.key} (highContrast=$highContrast)",
                    1f,
                    orbitalColors.outerRing.alpha,
                    0.0001f,
                )

                val innerVsHalo = ColorContrast.contrastRatio(orbitalColors.innerRing, orbitalColors.halo)
                val outerVsHalo = ColorContrast.contrastRatio(orbitalColors.outerRing, orbitalColors.halo)
                assertTrue(
                    "Orbital inner ring vs halo contrast $innerVsHalo < $minRatio for ${palette.key} (highContrast=$highContrast)",
                    innerVsHalo >= minRatio,
                )
                assertTrue(
                    "Orbital outer ring vs halo contrast $outerVsHalo < $minRatio for ${palette.key} (highContrast=$highContrast)",
                    outerVsHalo >= minRatio,
                )

                val backdrops = listOf(
                    "surfaceContainerLow" to cs.surfaceContainerLow.copy(alpha = 1f),
                    "black3DTile" to ColorContrast.BLACK,
                    "white3DTile" to ColorContrast.WHITE,
                )
                for ((label, bg) in backdrops) {
                    val haloVsBg = ColorContrast.contrastRatio(orbitalColors.halo, bg)
                    val innerEffective = maxOf(haloVsBg, ColorContrast.contrastRatio(orbitalColors.innerRing, bg))
                    val outerEffective = maxOf(haloVsBg, ColorContrast.contrastRatio(orbitalColors.outerRing, bg))
                    assertTrue(
                        "Orbital inner ring effective contrast $innerEffective < $minRatio vs $label for ${palette.key} (highContrast=$highContrast)",
                        innerEffective >= minRatio,
                    )
                    assertTrue(
                        "Orbital outer ring effective contrast $outerEffective < $minRatio vs $label for ${palette.key} (highContrast=$highContrast)",
                        outerEffective >= minRatio,
                    )
                }
            }
        }
    }

    @Test
    fun minimapPerimeterRadiusKeepsTicksInsideCanvasBoundsAtStandardAndCompactSizes() {
        val canvasSizesDp = listOf(160f, 140f, 96f)
        val densities = listOf(1f, 1.5f, 2f, 2.625f, 3f)
        for (sizeDp in canvasSizesDp) {
            for (density in densities) {
                val sizePx = sizeDp * density
                val halfSpan = sizePx * 0.5f
                val radius = minimapPerimeterRadiusPx(sizePx, sizePx, density)
                assertTrue("Expected positive perimeter radius for ${sizeDp}dp @ ${density}x", radius > 0f)

                val stargateOuterReach = radius + 4f + (3.2f + 2f * density) * 0.5f
                assertTrue(
                    "Stargate chevron reach $stargateOuterReach must stay within halfSpan $halfSpan (${sizeDp}dp @ ${density}x)",
                    stargateOuterReach < halfSpan,
                )

                val artDecoOuterReach = radius + 5f
                assertTrue(
                    "Art Deco tick reach $artDecoOuterReach must stay within halfSpan $halfSpan (${sizeDp}dp @ ${density}x)",
                    artDecoOuterReach < halfSpan,
                )

                val cyberpunkOuterReach = radius + 4f + (2.2f + 2f * density) * 0.5f
                assertTrue(
                    "Cyberpunk tick reach $cyberpunkOuterReach must stay within halfSpan $halfSpan (${sizeDp}dp @ ${density}x)",
                    cyberpunkOuterReach < halfSpan,
                )

                val orbitalOuterReach = radius + 3f + (1.25f + 2f * density) * 0.5f
                assertTrue(
                    "Orbital dual ring reach $orbitalOuterReach must stay within halfSpan $halfSpan (${sizeDp}dp @ ${density}x)",
                    orbitalOuterReach < halfSpan,
                )
            }
        }
        assertEquals(0f, minimapPerimeterRadiusPx(0f, 140f, 2f), 0.0001f)
    }

    @Test
    fun stargateMinimapPreservesZeroRecompositionDrawPhaseContract() {
        val probe = MinimapPerfProbe()
        val agentPosFlow = MutableStateFlow<Vec3?>(Vec3(128.0f, 128.0f, 25.0f))
        val cameraYawFlow = MutableStateFlow(0f)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            val agentPosState = agentPosFlow.collectAsStateWithLifecycle()
            val selfPosState = remember(agentPosState) {
                derivedStateOf { agentPosState.value ?: Vec3(128f, 128f, 25f) }
            }
            val cameraYawState = cameraYawFlow.collectAsStateWithLifecycle()
            val nearbyAvatarsState = remember { mutableStateOf(emptyList<app.linkpoint.core.model.NearbyAvatar>()) }
            LinkpointTheme(palette = Palettes.byKey("midnight"), layout = LayoutPacks.STARGATE) {
                CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true, rotateWithCamera = true),
                        selfPosState = selfPosState,
                        selfId = null,
                        cameraYawRadState = cameraYawState,
                        nearbyAvatarsState = nearbyAvatarsState,
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_canvas").assertIsDisplayed()
        val view = checkNotNull(hostView)
        val initialBmp = captureViewBitmap(view)
        initialBmp.recycle()

        val initialOverlayCompositions = probe.overlayCompositions
        val initialHeaderCompositions = probe.headerCompositions
        val initialMenuCompositions = probe.menuCompositions
        val initialBottomChipsCompositions = probe.bottomChipsCompositions
        val initialRadarDraws = probe.radarCanvasDraws
        assertTrue("Stargate minimap canvas must draw on mount", initialRadarDraws >= 1)

        for (i in 1..30) {
            val subMeterOffset = ((i % 20) - 10) * 0.02f
            composeRule.runOnUiThread {
                cameraYawFlow.value = i * 0.12f
                agentPosFlow.value = Vec3(128.0f + subMeterOffset, 128.0f - subMeterOffset, 25.0f)
            }
            composeRule.waitForIdle()
            val frameBmp = captureViewBitmap(view)
            frameBmp.recycle()
        }

        assertEquals(
            "Stargate minimap overlay must not recompose during live yaw/sub-meter updates",
            0,
            probe.overlayCompositions - initialOverlayCompositions,
        )
        assertEquals(
            "Stargate minimap header must not recompose during live yaw/sub-meter updates",
            0,
            probe.headerCompositions - initialHeaderCompositions,
        )
        assertEquals(
            "Stargate minimap menu must not recompose during live yaw/sub-meter updates",
            0,
            probe.menuCompositions - initialMenuCompositions,
        )
        assertEquals(
            "Stargate minimap bottom chips must not recompose during live yaw/sub-meter updates",
            0,
            probe.bottomChipsCompositions - initialBottomChipsCompositions,
        )
        assertTrue(
            "Stargate minimap canvas must redraw during live yaw/sub-meter updates",
            probe.radarCanvasDraws > initialRadarDraws,
        )
    }

    @Test
    fun cyberpunkMinimapPreservesZeroRecompositionDrawPhaseContract() {
        val probe = MinimapPerfProbe()
        val agentPosFlow = MutableStateFlow<Vec3?>(Vec3(128.0f, 128.0f, 25.0f))
        val cameraYawFlow = MutableStateFlow(0f)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            val agentPosState = agentPosFlow.collectAsStateWithLifecycle()
            val selfPosState = remember(agentPosState) {
                derivedStateOf { agentPosState.value ?: Vec3(128f, 128f, 25f) }
            }
            val cameraYawState = cameraYawFlow.collectAsStateWithLifecycle()
            val nearbyAvatarsState = remember { mutableStateOf(emptyList<app.linkpoint.core.model.NearbyAvatar>()) }
            LinkpointTheme(palette = Palettes.byKey("midnight"), layout = LayoutPacks.CYBERPUNK) {
                CompositionLocalProvider(LocalMinimapPerfProbe provides probe) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true, rotateWithCamera = true),
                        selfPosState = selfPosState,
                        selfId = null,
                        cameraYawRadState = cameraYawState,
                        nearbyAvatarsState = nearbyAvatarsState,
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_canvas").assertIsDisplayed()
        val view = checkNotNull(hostView)
        val initialBmp = captureViewBitmap(view)
        initialBmp.recycle()

        val initialOverlayCompositions = probe.overlayCompositions
        val initialHeaderCompositions = probe.headerCompositions
        val initialMenuCompositions = probe.menuCompositions
        val initialBottomChipsCompositions = probe.bottomChipsCompositions
        val initialRadarDraws = probe.radarCanvasDraws
        assertTrue("Cyberpunk minimap canvas must draw on mount", initialRadarDraws >= 1)

        for (i in 1..30) {
            val subMeterOffset = ((i % 20) - 10) * 0.02f
            composeRule.runOnUiThread {
                cameraYawFlow.value = i * 0.12f
                agentPosFlow.value = Vec3(128.0f + subMeterOffset, 128.0f - subMeterOffset, 25.0f)
            }
            composeRule.waitForIdle()
            val frameBmp = captureViewBitmap(view)
            frameBmp.recycle()
        }

        assertEquals(
            "Cyberpunk minimap overlay must not recompose during live yaw/sub-meter updates",
            0,
            probe.overlayCompositions - initialOverlayCompositions,
        )
        assertEquals(
            "Cyberpunk minimap header must not recompose during live yaw/sub-meter updates",
            0,
            probe.headerCompositions - initialHeaderCompositions,
        )
        assertEquals(
            "Cyberpunk minimap menu must not recompose during live yaw/sub-meter updates",
            0,
            probe.menuCompositions - initialMenuCompositions,
        )
        assertEquals(
            "Cyberpunk minimap bottom chips must not recompose during live yaw/sub-meter updates",
            0,
            probe.bottomChipsCompositions - initialBottomChipsCompositions,
        )
        assertTrue(
            "Cyberpunk minimap canvas must redraw during live yaw/sub-meter updates",
            probe.radarCanvasDraws > initialRadarDraws,
        )
    }

    @Test
    fun worldMinimapRendersAcrossLayoutPacksInStandardAndCompactModes() {
        val packs = listOf(
            LayoutPacks.STARGATE,
            LayoutPacks.PIP_BOY,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.METRO,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.ORBITAL,
            LayoutPacks.WIN95,
            LayoutPacks.DEFAULT,
        )
        var activePack by mutableStateOf(packs.first())
        var compactMode by mutableStateOf(false)
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            val selfPosState = remember { mutableStateOf(Vec3(128f, 128f, 25f)) }
            val cameraYawState = remember { mutableFloatStateOf(0f) }
            val nearbyAvatarsState = remember { mutableStateOf(emptyList<app.linkpoint.core.model.NearbyAvatar>()) }
            LinkpointTheme(palette = Palettes.byKey("midnight"), layout = activePack) {
                WorldMinimapOverlay(
                    state = MiniMapState(visible = true, showChatRings = true),
                    selfPosState = selfPosState,
                    selfId = null,
                    cameraYawRadState = cameraYawState,
                    nearbyAvatarsState = nearbyAvatarsState,
                    rlvaCanShowMinimap = true,
                    rlvaCanShowLocation = true,
                    compact = compactMode,
                    onTapWalk = { _, _ -> },
                    onLongPressTeleport = { _, _ -> },
                    onCycleZoom = {},
                    onToggleRotate = {},
                    onClose = {},
                )
            }
        }

        val view = checkNotNull(hostView)
        for (pack in packs) {
            for (compact in listOf(false, true)) {
                composeRule.runOnIdle {
                    activePack = pack
                    compactMode = compact
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("minimap_canvas").assertIsDisplayed()
                val bmp = captureViewBitmap(view)
                assertTrue("Expected non-empty rendered bitmap for ${pack.key} (compact=$compact)", bmp.width > 0 && bmp.height > 0)
                bmp.recycle()
            }
        }
    }

    @Test
    fun cyberpunkMinimapCrosshairStrokeScalesByDensityAndClampsTo2DpInHighContrast() {
        val palette = Palettes.byKey("vaporwave")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
        val standardTokens = resolveMinimapRadarChromeTokens(
            navChrome = NavChrome.CYBERPUNK,
            colorScheme = cs,
            extra = extra,
            highContrast = false,
        )
        val highContrastTokens = resolveMinimapRadarChromeTokens(
            navChrome = NavChrome.CYBERPUNK,
            colorScheme = cs,
            extra = extra,
            highContrast = true,
        )

        assertEquals(1.dp, standardTokens.cyberpunkCrosshairStrokeWidth)
        assertEquals(2.dp, highContrastTokens.cyberpunkCrosshairStrokeWidth)

        fun measureCrosshairBandPx(
            tokens: MinimapRadarChromeTokens,
            density: Float,
        ): Int {
            val sizePx = 120
            val image = ImageBitmap(sizePx, sizePx)
            val canvas = ComposeCanvas(image)
            CanvasDrawScope().draw(
                density = Density(density),
                layoutDirection = LayoutDirection.Ltr,
                canvas = canvas,
                size = Size(sizePx.toFloat(), sizePx.toFloat()),
            ) {
                drawMinimapRadarChrome(
                    tokens = tokens,
                    primary = cs.primary,
                    secondary = cs.secondary,
                    trackOutline = extra.trackOutline,
                    reticleHalo = extra.reticleHalo,
                    specularHighlight = extra.specularHighlight,
                    radarSurfaceColor = cs.surfaceContainerLow,
                )
            }
            val bitmap = image.asAndroidBitmap()
            val sampleX = sizePx / 4
            var nonTransparent = 0
            for (y in 0 until sizePx) {
                if ((bitmap.getPixel(sampleX, y) ushr 24) != 0) {
                    nonTransparent++
                }
            }
            assertTrue(
                "Expected visible crosshair pixels at x=$sampleX (density=$density)",
                nonTransparent > 0,
            )
            if (tokens.cyberpunkCrosshairStrokeWidth.value * density >= 2f) {
                val centerColor = bitmap.getPixel(sampleX, sizePx / 2)
                assertEquals(
                    "Expected center pixel to match Cyberpunk crosshair color at density=$density",
                    requireNotNull(tokens.cyberpunkRadarColors).crosshair.toArgb(),
                    centerColor,
                )
            }
            return nonTransparent
        }

        val standard1x = measureCrosshairBandPx(standardTokens, density = 1f)
        val standard3x = measureCrosshairBandPx(standardTokens, density = 3f)
        val highContrast3x = measureCrosshairBandPx(highContrastTokens, density = 3f)

        assertTrue(
            "Expected Cyberpunk crosshair to scale with display density (1x=$standard1x, 3x=$standard3x)",
            standard3x > standard1x,
        )
        assertTrue(
            "Expected Cyberpunk crosshair to thicken in High Contrast mode (standard3x=$standard3x, hc3x=$highContrast3x)",
            highContrast3x > standard3x,
        )
    }

    @Test
    fun brutalistMinimapRadarChromeResolvesOpaqueSubtlePrimaryTint() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, highContrast = false)

        val brutalistTokens = resolveMinimapRadarChromeTokens(
            navChrome = LayoutPacks.BRUTALIST.navChrome,
            colorScheme = cs,
            extra = extra,
            highContrast = false,
            brutalist = true,
        )
        assertEquals(
            "Brutalist minimap subtlePrimaryTint must be opaque",
            1f,
            brutalistTokens.subtlePrimaryTint.alpha,
            0.0001f,
        )

        val standardCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = false)
        val standardExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, highContrast = false)
        val standardTokens = resolveMinimapRadarChromeTokens(
            navChrome = LayoutPacks.DEFAULT.navChrome,
            colorScheme = standardCs,
            extra = standardExtra,
            highContrast = false,
            brutalist = false,
        )
        assertTrue(
            "Non-Brutalist minimap subtlePrimaryTint must remain translucent (got ${standardTokens.subtlePrimaryTint.alpha})",
            standardTokens.subtlePrimaryTint.alpha > 0f && standardTokens.subtlePrimaryTint.alpha < 1f,
        )
    }

    @Test
    fun drawMiniMapAvatarPipsUsesResolvedPipColorForBlockedSquareCrossCaretAndSelectionRing() {
        val palette = Palettes.byKey("pipboy_amber")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = true)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, scheme = cs, highContrast = true)
        val haloColor = cs.background.copy(alpha = 1f)
        val rawBlockedColor = cs.outlineVariant
        val pipId = UUID.fromString("00000000-0000-0000-0000-0000000000b2")
        val pip = MiniMapAvatarPip(
            id = pipId,
            name = "Blocked Resident",
            x = 128f,
            y = 128f,
            z = 35f,
            altitude = AltitudeRelation.ABOVE,
            relationship = MiniMapRelationshipKind.BLOCKED,
        )
        val chromeFloor = ColorContrast.chromeFloor(highContrast = true)
        val expectedPipColor = resolveMiniMapPipColor(
            pip = pip,
            friendColor = extra.ok,
            blockedColor = rawBlockedColor,
            residentColor = cs.secondary,
            haloColor = haloColor,
            colorVisionMode = ColorVisionMode.DEUTERANOPIA,
            chromeFloor = chromeFloor,
        )
        assertNotEquals(
            "pipboy_amber HC DEUTERANOPIA blocked pip must remap and clamp away from raw outlineVariant",
            rawBlockedColor.toArgb(),
            expectedPipColor.toArgb(),
        )

        val sizePx = 64
        val image = ImageBitmap(sizePx, sizePx)
        val canvas = ComposeCanvas(image)
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = canvas,
            size = Size(sizePx.toFloat(), sizePx.toFloat()),
        ) {
            drawMiniMapAvatarPips(
                pips = listOf(pip),
                selectedId = pipId,
                viewCenterX = 128f,
                viewCenterY = 128f,
                zoom = MiniMapZoom.STANDARD_128M,
                rotateWithCamera = false,
                cameraYawRad = 0f,
                friendColor = extra.ok,
                blockedColor = rawBlockedColor,
                residentColor = cs.secondary,
                haloColor = haloColor,
                scratchPipHaloPath = Path(),
                scratchPipFillPath = Path(),
                colorVisionMode = ColorVisionMode.DEUTERANOPIA,
                chromeFloor = chromeFloor,
            )
        }
        val bitmap = image.asAndroidBitmap()
        val cx = sizePx / 2
        val cy = sizePx / 2
        val expectedArgb = expectedPipColor.toArgb()
        val rawArgb = rawBlockedColor.toArgb()

        fun colorDistance(a: Int, b: Int): Int {
            val dr = kotlin.math.abs(((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF))
            val dg = kotlin.math.abs(((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF))
            val db = kotlin.math.abs((a and 0xFF) - (b and 0xFF))
            return dr + dg + db
        }

        val crossPixel = bitmap.getPixel(cx, cy)
        val squarePixel = bitmap.getPixel(cx - 5, cy)
        val ringPixel = bitmap.getPixel(cx + 11, cy)
        val haloArgb = haloColor.toArgb()
        assertTrue("X-cross center must use resolved pipColor", colorDistance(crossPixel, expectedArgb) <= 6)
        assertTrue(
            "Blocked square outline must be closer to resolved pipColor than raw blockedColor",
            colorDistance(squarePixel, expectedArgb) < colorDistance(squarePixel, rawArgb) &&
                squarePixel != haloArgb,
        )
        assertTrue("Selection ring must use resolved pipColor", colorDistance(ringPixel, expectedArgb) <= 6)
        assertTrue(
            "X-cross must be closer to resolved pipColor than raw blockedColor",
            colorDistance(crossPixel, expectedArgb) < colorDistance(crossPixel, rawArgb),
        )
        val caretHasExpectedColor = (-1..1).any { dy ->
            val px = bitmap.getPixel(cx, cy - 11 + dy)
            px != 0 && px != haloArgb && colorDistance(px, expectedArgb) < colorDistance(px, rawArgb)
        }
        assertTrue("Altitude caret must use resolved pipColor", caretHasExpectedColor)
    }
}
