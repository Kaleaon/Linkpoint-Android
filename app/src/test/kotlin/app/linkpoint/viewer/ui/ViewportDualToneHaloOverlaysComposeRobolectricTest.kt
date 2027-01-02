package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadarCrosshairStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.world.shared.ProjectedPointAtBeam
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import android.graphics.Canvas as AndroidCanvas
import androidx.compose.ui.graphics.Canvas as ComposeCanvas

/**
 * Compose Robolectric pixel and contrast verification for the four dual-tone halo viewport and
 * radar overlays:
 * 1. [ProjectedPointAtBeamOverlay]
 * 2. [SoundRadarOverlay] edit-preview safe lanes (rounded and chamfered)
 * 3. [Hud2dSnapGridOverlay] collision deflection ghost frame and deflected outer snap ring
 * 4. [drawMinimapRadarChrome] (`TOP_PIVOT_PRIMARY`, `ART_DECO`, `STANDARD_OUTLINE` crosshairs)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewportDualToneHaloOverlaysComposeRobolectricTest {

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

    private fun maxContrastAgainstBackdropInRegion(
        bitmap: Bitmap,
        backdrop: Color,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): Double {
        val x0 = left.coerceIn(0, bitmap.width - 1)
        val x1 = right.coerceIn(x0, bitmap.width - 1)
        val y0 = top.coerceIn(0, bitmap.height - 1)
        val y1 = bottom.coerceIn(y0, bitmap.height - 1)
        var maxRatio = 1.0
        for (y in y0..y1) {
            for (x in x0..x1) {
                val pixel = Color(bitmap.getPixel(x, y))
                val ratio = ColorContrast.contrastRatio(pixel, backdrop)
                if (ratio > maxRatio) {
                    maxRatio = ratio
                }
            }
        }
        return maxRatio
    }

    @Test
    fun projectedPointAtBeamOverlayMeetsContrastOverBlackAndWhiteInStandardAndHighContrast() {
        val palette = Palettes.ALL.first()
        val beams = MutableStateFlow(
            listOf(
                ProjectedPointAtBeam(
                    sourceId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
                    targetId = UUID.fromString("00000000-0000-0000-0000-000000000002"),
                    colorArgb = 0xFF000000.toInt(),
                    sourceScreenX = 40f,
                    sourceScreenY = 120f,
                    targetScreenX = 200f,
                    targetScreenY = 120f,
                    pointAtType = 1,
                    distanceMeters = 5f,
                    isSelf = true,
                ),
            ),
        )
        var backdrop by mutableStateOf(ColorContrast.BLACK)
        var highContrast by mutableStateOf(false)
        lateinit var rootView: View

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.DEFAULT,
                highContrastOverride = highContrast,
            ) {
                rootView = LocalView.current
                Box(
                    modifier = Modifier
                        .size(260.dp, 240.dp)
                        .background(backdrop),
                ) {
                    ProjectedPointAtBeamOverlay(
                        beamsFlow = beams,
                        visible = true,
                    )
                }
            }
        }

        for (hc in listOf(false, true)) {
            val minRatio = ColorContrast.chromeFloor(hc)
            for ((name, bg) in listOf("black" to ColorContrast.BLACK, "white" to ColorContrast.WHITE)) {
                composeRule.runOnUiThread {
                    highContrast = hc
                    backdrop = bg
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("world_pointat_beam_overlay").assertIsDisplayed()
                val bmp = captureViewBitmap(rootView)

                val beamContrast = maxContrastAgainstBackdropInRegion(bmp, bg, 100, 100, 140, 140)
                val targetRingContrast = maxContrastAgainstBackdropInRegion(bmp, bg, 180, 95, 225, 145)
                assertTrue(
                    "PointAt beam over $name (hc=$hc): max contrast ($beamContrast) must be >= $minRatio",
                    beamContrast >= minRatio - 0.1,
                )
                assertTrue(
                    "PointAt target rings over $name (hc=$hc): max contrast ($targetRingContrast) must be >= $minRatio",
                    targetRingContrast >= minRatio - 0.1,
                )
            }
        }
    }

    @Test
    fun soundRadarEditPreviewSafeLanesMeetContrastOverBlackAndWhiteForRoundedAndChamferedPacks() {
        val blipsFlow = MutableStateFlow<List<SoundRadarBlip>>(emptyList())
        var backdrop by mutableStateOf(ColorContrast.BLACK)
        var highContrast by mutableStateOf(false)
        var layout by mutableStateOf(LayoutPacks.DEFAULT)
        lateinit var rootView: View
        var observedStrokeContrast = 0.0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layout,
                highContrastOverride = highContrast,
            ) {
                rootView = LocalView.current
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                val radarColors = resolveSoundRadarContrastColors(
                    colorScheme = cs,
                    extra = lp,
                    reducedMotion = false,
                    highContrast = look.highContrast,
                )
                val lanePair = resolveSoundRadarEditPreviewLaneStrokeColors(
                    colorScheme = cs,
                    guideRingActive = radarColors.guideRingActive,
                    look = look,
                    extra = lp,
                )
                val haloOverBg = ColorContrast.compositeOver(lanePair.halo, backdrop)
                val strokeOverHalo = ColorContrast.compositeOver(lanePair.stroke, haloOverBg)
                observedStrokeContrast = ColorContrast.contrastRatio(strokeOverHalo, haloOverBg)

                Box(
                    modifier = Modifier
                        .size(360.dp, 520.dp)
                        .background(backdrop),
                ) {
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 40.dp,
                        hudBottomClearance = 40.dp,
                        showRadarRing = false,
                        editPreviewMode = true,
                    )
                }
            }
        }

        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.CYBERPUNK)) {
            for (hc in listOf(false, true)) {
                val minRatio = ColorContrast.chromeFloor(hc)
                for ((name, bg) in listOf("black" to ColorContrast.BLACK, "white" to ColorContrast.WHITE)) {
                    composeRule.runOnUiThread {
                        layout = pack
                        highContrast = hc
                        backdrop = bg
                    }
                    composeRule.waitForIdle()
                    val _ = composeRule.onNodeWithTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG).assertIsDisplayed()
                    assertTrue(
                        "SoundRadar lane stroke vs halo (${pack.key}, $name, hc=$hc): $observedStrokeContrast < $minRatio",
                        observedStrokeContrast >= minRatio - 0.05,
                    )
                    val bmp = captureViewBitmap(rootView)
                    val laneContrast = maxContrastAgainstBackdropInRegion(
                        bitmap = bmp,
                        backdrop = bg,
                        left = 0,
                        top = 40,
                        right = bmp.width - 1,
                        bottom = bmp.height - 40,
                    )
                    assertTrue(
                        "SoundRadar edit-preview lane pixels (${pack.key}, $name, hc=$hc): $laneContrast < $minRatio",
                        laneContrast >= minRatio - 0.1,
                    )
                }
            }
        }
    }

    @Test
    fun hud2dSnapGridDeflectedGhostAndOuterRingMeetContrastOverBlackAndWhite() {
        val deflectedGuide = Hud2dActiveDragGuide(
            clusterId = Hud2dClusterId.MINIMAP,
            snappedPosition = Hud2dClusterPosition(0.65f, 0.55f),
            clusterWidthDp = 96f,
            clusterHeightDp = 96f,
            previewBounds = HudRect(left = 180f, top = 160f, right = 276f, bottom = 256f),
            wasDeflected = true,
            rawBounds = HudRect(left = 48f, top = 160f, right = 144f, bottom = 256f),
        )
        var backdrop by mutableStateOf(ColorContrast.BLACK)
        var highContrast by mutableStateOf(false)
        lateinit var rootView: View

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
                highContrastOverride = highContrast,
            ) {
                rootView = LocalView.current
                Box(
                    modifier = Modifier
                        .size(360.dp, 420.dp)
                        .background(backdrop),
                ) {
                    Hud2dSnapGridOverlay(
                        layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                        activeDragGuide = deflectedGuide,
                    )
                }
            }
        }

        for (hc in listOf(false, true)) {
            val minRatio = ColorContrast.chromeFloor(hc)
            for ((name, bg) in listOf("black" to ColorContrast.BLACK, "white" to ColorContrast.WHITE)) {
                composeRule.runOnUiThread {
                    highContrast = hc
                    backdrop = bg
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("world_hud_2d_snap_grid_guide").assertIsDisplayed()
                val bmp = captureViewBitmap(rootView)

                val ghostContrast = maxContrastAgainstBackdropInRegion(bmp, bg, 36, 148, 156, 268)
                val ringContrast = maxContrastAgainstBackdropInRegion(bmp, bg, 160, 140, 204, 184)
                assertTrue(
                    "Hud2dSnapGrid raw ghost over $name (hc=$hc): $ghostContrast < $minRatio",
                    ghostContrast >= minRatio - 0.1,
                )
                assertTrue(
                    "Hud2dSnapGrid deflected snap ring over $name (hc=$hc): $ringContrast < $minRatio",
                    ringContrast >= minRatio - 0.1,
                )
            }
        }
    }

    @Test
    fun minimapCrosshairDualToneHaloDrawsWiderHaloBehindCoreAndMeetsContrastOverBlackAndWhite() {
        val representativePacks = LayoutPacks.ALL.groupBy {
            LookResolver.radarChromeProfileFor(it.navChrome).crosshairStyle
        }
        val palette = Palettes.ALL.first()
        val targetStyles = listOf(
            RadarCrosshairStyle.TOP_PIVOT_PRIMARY,
            RadarCrosshairStyle.ART_DECO,
            RadarCrosshairStyle.STANDARD_OUTLINE,
        )

        for (style in targetStyles) {
            val pack = requireNotNull(representativePacks[style]?.firstOrNull())
            for (hc in listOf(false, true)) {
                val minRatio = ColorContrast.chromeFloor(hc)
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = hc)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = hc)
                val tokens = resolveMinimapRadarChromeTokens(
                    navChrome = pack.navChrome,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = hc,
                )

                // Verify wider halo-behind-core band and High Contrast thickening on transparent canvas
                val transparentImage = ImageBitmap(120, 120)
                val transparentCanvas = ComposeCanvas(transparentImage)
                CanvasDrawScope().draw(
                    density = Density(2f),
                    layoutDirection = LayoutDirection.Ltr,
                    canvas = transparentCanvas,
                    size = Size(120f, 120f),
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
                val transparentBmp = transparentImage.asAndroidBitmap()
                val sampleX = 30
                val centerY = 60
                var nonTransparentPx = 0
                for (y in (centerY - 8)..(centerY + 8)) {
                    if ((transparentBmp.getPixel(sampleX, y) ushr 24) != 0) {
                        nonTransparentPx++
                    }
                }
                val expectedMinBandPx = if (hc) 6 else 4
                assertTrue(
                    "$style (hc=$hc): expected wider halo+core band (>= ${expectedMinBandPx}px), got $nonTransparentPx",
                    nonTransparentPx >= expectedMinBandPx,
                )

                for ((name, bg) in listOf("black" to ColorContrast.BLACK, "white" to ColorContrast.WHITE)) {
                    val sizePx = 120
                    val image = ImageBitmap(sizePx, sizePx)
                    val canvas = ComposeCanvas(image)
                    CanvasDrawScope().draw(
                        density = Density(2f),
                        layoutDirection = LayoutDirection.Ltr,
                        canvas = canvas,
                        size = Size(sizePx.toFloat(), sizePx.toFloat()),
                    ) {
                        drawRect(color = bg)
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
                    val bmp = image.asAndroidBitmap()

                    val bandContrast = maxContrastAgainstBackdropInRegion(
                        bitmap = bmp,
                        backdrop = bg,
                        left = sampleX,
                        top = centerY - 5,
                        right = sampleX,
                        bottom = centerY + 5,
                    )
                    assertTrue(
                        "$style over $name (hc=$hc): crosshair band contrast ($bandContrast) < $minRatio",
                        bandContrast >= minRatio - 0.1,
                    )
                }
            }
        }
    }
}
