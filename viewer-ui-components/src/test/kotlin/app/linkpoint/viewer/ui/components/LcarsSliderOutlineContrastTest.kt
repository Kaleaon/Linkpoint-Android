package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LcarsSliderOutlineContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun enabledLcarsSliderOutlineMeetsChromeFloorAcrossAllPalettesAndModes() {
        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val colorScheme = buildLinkpointColorScheme(
                    palette = palette,
                    layout = LayoutPacks.LCARS,
                    highContrast = highContrast,
                )
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = LayoutPacks.LCARS,
                    scheme = colorScheme,
                    highContrast = highContrast,
                )
                val resolved = LookResolver.resolve(
                    LayoutPacks.LCARS,
                    colorScheme,
                    extra,
                    highContrast = highContrast,
                )
                val stateTokens = ThemedControlStateTokens.resolve(
                    look = resolved,
                    colorScheme = colorScheme,
                    trackFill = extra.trackFill,
                    highContrast = highContrast,
                )
                val ctx = "${palette.key} highContrast=$highContrast"

                val trackOutlineOnHighest = ColorContrast.contrastRatio(
                    extra.trackOutline,
                    colorScheme.surfaceContainerHighest,
                )
                assertTrue(
                    "trackOutline contrast ($trackOutlineOnHighest) over surfaceContainerHighest must be >= $chromeFloor for $ctx",
                    trackOutlineOnHighest >= chromeFloor,
                )

                val enabledColors = resolveLcarsSliderColors(
                    look = resolved,
                    colorScheme = colorScheme,
                    trackFill = extra.trackFill,
                    trackOutline = extra.trackOutline,
                    stateTokens = stateTokens,
                    enabled = true,
                    highContrast = highContrast,
                )
                assertEquals("Enabled thumbFill changed for $ctx", colorScheme.primary, enabledColors.thumbFill)
                assertEquals("Enabled thumbBorder changed for $ctx", colorScheme.background, enabledColors.thumbBorder)
                assertEquals("Enabled filledSegmentFill changed for $ctx", colorScheme.primary, enabledColors.filledSegmentFill)
                assertEquals("Enabled unfilledSegmentFill changed for $ctx", extra.trackFill, enabledColors.unfilledSegmentFill)
                assertEquals(
                    "Enabled unfilledSegmentOutline must be opaque for $ctx",
                    1f,
                    enabledColors.unfilledSegmentOutline.alpha,
                    0.0001f,
                )

                val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
                val opaqueOverSurface: (Color) -> Color = { color ->
                    if (color.alpha < 1f) {
                        ColorContrast.blend(surfaceOpaque, color, color.alpha)
                    } else {
                        color.copy(alpha = 1f)
                    }
                }
                val surfaceEnvelope = listOf(
                    "cardSurface" to opaqueOverSurface(resolved.cardSurface),
                    "background" to opaqueOverSurface(colorScheme.background),
                    "surface" to surfaceOpaque,
                    "surfaceContainer" to opaqueOverSurface(colorScheme.surfaceContainer),
                    "surfaceContainerHigh" to opaqueOverSurface(colorScheme.surfaceContainerHigh),
                    "surfaceContainerHighest" to opaqueOverSurface(colorScheme.surfaceContainerHighest),
                )
                val cardSurfaceOpaque = surfaceEnvelope.first().second
                val enabledUnfilledFillOpaque = if (enabledColors.unfilledSegmentFill.alpha < 1f) {
                    ColorContrast.blend(
                        cardSurfaceOpaque,
                        enabledColors.unfilledSegmentFill,
                        enabledColors.unfilledSegmentFill.alpha,
                    )
                } else {
                    enabledColors.unfilledSegmentFill.copy(alpha = 1f)
                }

                val outlineVsFillRatio = ColorContrast.contrastRatio(
                    enabledColors.unfilledSegmentOutline,
                    enabledUnfilledFillOpaque,
                )
                assertTrue(
                    "Enabled unfilledSegmentOutline contrast ($outlineVsFillRatio) over unfilledSegmentFill must be >= $chromeFloor for $ctx",
                    outlineVsFillRatio >= chromeFloor,
                )
                for ((surfaceName, surfaceColor) in surfaceEnvelope) {
                    val outlineVsSurfaceRatio = ColorContrast.contrastRatio(
                        enabledColors.unfilledSegmentOutline,
                        surfaceColor,
                    )
                    assertTrue(
                        "Enabled unfilledSegmentOutline contrast ($outlineVsSurfaceRatio) over $surfaceName must be >= $chromeFloor for $ctx",
                        outlineVsSurfaceRatio >= chromeFloor,
                    )
                }
            }
        }
    }

    @Test
    fun enabledLcarsSliderOutlineClampsTranslucentOutlineAndCustomCardSurface() {
        val palette = Palettes.ALL.first()
        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val colorScheme = buildLinkpointColorScheme(
                palette = palette,
                layout = LayoutPacks.LCARS,
                highContrast = highContrast,
            )
            val extra = buildLinkpointExtraColors(
                palette = palette,
                layout = LayoutPacks.LCARS,
                scheme = colorScheme,
                highContrast = highContrast,
            )
            val baseLook = LookResolver.resolve(
                LayoutPacks.LCARS,
                colorScheme,
                extra,
                highContrast = highContrast,
            )
            val customLook = baseLook.copy(
                cardSurface = colorScheme.surfaceContainerHighest.copy(alpha = 0.85f),
            )
            val stateTokens = ThemedControlStateTokens.resolve(
                look = customLook,
                colorScheme = colorScheme,
                trackFill = extra.trackFill,
                highContrast = highContrast,
            )
            val translucentTrackFill = colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
            val lowContrastTranslucentOutline = colorScheme.surfaceContainerHighest.copy(alpha = 0.35f)

            val enabledColors = resolveLcarsSliderColors(
                look = customLook,
                colorScheme = colorScheme,
                trackFill = translucentTrackFill,
                trackOutline = lowContrastTranslucentOutline,
                stateTokens = stateTokens,
                enabled = true,
                highContrast = highContrast,
            )

            assertEquals(1f, enabledColors.unfilledSegmentOutline.alpha, 0.0001f)
            val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
            val cardSurfaceOpaque = ColorContrast.blend(
                surfaceOpaque,
                customLook.cardSurface,
                customLook.cardSurface.alpha,
            )
            val fillOpaque = ColorContrast.blend(
                cardSurfaceOpaque,
                translucentTrackFill,
                translucentTrackFill.alpha,
            )
            assertTrue(
                ColorContrast.contrastRatio(enabledColors.unfilledSegmentOutline, fillOpaque) >= chromeFloor,
            )
            assertTrue(
                ColorContrast.contrastRatio(enabledColors.unfilledSegmentOutline, cardSurfaceOpaque) >= chromeFloor,
            )
            assertTrue(
                ColorContrast.contrastRatio(
                    enabledColors.unfilledSegmentOutline,
                    colorScheme.surfaceContainerHighest.copy(alpha = 1f),
                ) >= chromeFloor,
            )
        }
    }
}
