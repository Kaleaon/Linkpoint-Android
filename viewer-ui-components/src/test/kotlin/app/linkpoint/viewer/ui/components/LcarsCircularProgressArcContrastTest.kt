package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import kotlin.math.PI

class LcarsCircularProgressArcContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun lcarsCircularProgressArcsMeetChromeFloorAcrossAllPalettesAccentsAndModes() {
        assertEquals(64, Palettes.ALL.size)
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
                val resolvedLook = LookResolver.resolve(
                    LayoutPacks.LCARS,
                    colorScheme,
                    extra,
                    highContrast = highContrast,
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
                    "cardSurface" to opaqueOverSurface(resolvedLook.cardSurface),
                    "background" to opaqueOverSurface(colorScheme.background),
                    "surface" to surfaceOpaque,
                    "surfaceContainer" to opaqueOverSurface(colorScheme.surfaceContainer),
                    "surfaceContainerHigh" to opaqueOverSurface(colorScheme.surfaceContainerHigh),
                    "surfaceContainerHighest" to opaqueOverSurface(colorScheme.surfaceContainerHighest),
                )
                val accents = listOf(
                    "primary" to colorScheme.primary,
                    "secondary" to colorScheme.secondary,
                    "tertiary" to colorScheme.tertiary,
                )

                for ((accentName, accentColor) in accents) {
                    val ctx = "${palette.key} accent=$accentName highContrast=$highContrast"
                    val colors = resolveSkinProgressColors(
                        colorScheme = colorScheme,
                        specularHighlight = extra.specularHighlight,
                        color = accentColor,
                        trackColor = extra.trackFill,
                        borderColor = extra.trackOutline,
                        highContrast = highContrast,
                        glassEnabled = false,
                    )
                    val arcStyle = resolveSegmentedPillsCircularArcStyle(
                        colors = colors,
                        strokePx = 12f,
                        borderWidthPx = if (highContrast) 4.5f else 3f,
                        ringRadius = 48f,
                        strokeCap = resolveThemedCircularProgressStrokeCap(resolvedLook),
                    )

                    val activeVsInactiveFill = ColorContrast.contrastRatio(
                        arcStyle.activeArcFill,
                        arcStyle.inactiveArcFill,
                    )
                    assertTrue(
                        "activeArcFill vs inactiveArcFill contrast ($activeVsInactiveFill) must be >= $chromeFloor for $ctx",
                        activeVsInactiveFill >= chromeFloor,
                    )

                    val outlineVsInactiveFill = ColorContrast.contrastRatio(
                        arcStyle.inactiveArcOutline,
                        arcStyle.inactiveArcFill,
                    )
                    assertTrue(
                        "inactiveArcOutline vs inactiveArcFill contrast ($outlineVsInactiveFill) must be >= $chromeFloor for $ctx",
                        outlineVsInactiveFill >= chromeFloor,
                    )

                    for ((surfaceName, surfaceColor) in surfaceEnvelope) {
                        val outlineVsSurface = ColorContrast.contrastRatio(
                            arcStyle.inactiveArcOutline,
                            surfaceColor,
                        )
                        assertTrue(
                            "inactiveArcOutline vs $surfaceName contrast ($outlineVsSurface) must be >= $chromeFloor for $ctx",
                            outlineVsSurface >= chromeFloor,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun narrowStrokeClampsOutlineAndPreservesRecessedInnerCore() {
        val colors = SkinProgressColors(
            trackFill = Color.Black,
            trackBorder = Color.White,
            activeFill = Color.Yellow,
            inactiveSegmentFill = Color.DarkGray,
            specularHighlight = Color.Transparent,
        )
        // Narrow 2.dp equivalent stroke (e.g. 6px at 3x density) with a thick 6px border request.
        val narrowStrokePx = 6f
        val style = resolveSegmentedPillsCircularArcStyle(
            colors = colors,
            strokePx = narrowStrokePx,
            borderWidthPx = 6f,
            ringRadius = 30f,
            strokeCap = StrokeCap.Round,
        )
        assertEquals(narrowStrokePx * 0.28f, style.outlineStrokePx, 0.001f)
        assertEquals(narrowStrokePx * 0.44f, style.innerFillStrokePx, 0.001f)
        assertEquals(0f, style.innerFillAngleInsetDegrees, 0.001f)
    }

    @Test
    fun buttStrokeCapInsetsInnerFillAngleByOutlineOverRingRadiusRadians() {
        val colors = SkinProgressColors(
            trackFill = Color.Black,
            trackBorder = Color.White,
            activeFill = Color.Yellow,
            inactiveSegmentFill = Color.DarkGray,
            specularHighlight = Color.Transparent,
        )
        val strokePx = 12f
        val borderWidthPx = 3f
        val ringRadius = 40f
        val buttStyle = resolveSegmentedPillsCircularArcStyle(
            colors = colors,
            strokePx = strokePx,
            borderWidthPx = borderWidthPx,
            ringRadius = ringRadius,
            strokeCap = StrokeCap.Butt,
        )
        val expectedInsetDegrees = (borderWidthPx / ringRadius) * (180f / PI.toFloat())
        assertEquals(borderWidthPx, buttStyle.outlineStrokePx, 0.001f)
        assertEquals(strokePx - 2f * borderWidthPx, buttStyle.innerFillStrokePx, 0.001f)
        assertEquals(expectedInsetDegrees, buttStyle.innerFillAngleInsetDegrees, 0.001f)

        val roundStyle = resolveSegmentedPillsCircularArcStyle(
            colors = colors,
            strokePx = strokePx,
            borderWidthPx = borderWidthPx,
            ringRadius = ringRadius,
            strokeCap = StrokeCap.Round,
        )
        assertEquals(0f, roundStyle.innerFillAngleInsetDegrees, 0.001f)
    }

    @Test
    fun nonFiniteAndZeroStrokeInputsAreClampedSafely() {
        val colors = SkinProgressColors(
            trackFill = Color.Black,
            trackBorder = Color.White,
            activeFill = Color.Yellow,
            inactiveSegmentFill = Color.DarkGray,
            specularHighlight = Color.Transparent,
        )
        val invalidStyle = resolveSegmentedPillsCircularArcStyle(
            colors = colors,
            strokePx = Float.NaN,
            borderWidthPx = Float.POSITIVE_INFINITY,
            ringRadius = -10f,
            strokeCap = StrokeCap.Butt,
        )
        assertEquals(0f, invalidStyle.outlineStrokePx, 0.001f)
        assertEquals(0f, invalidStyle.innerFillStrokePx, 0.001f)
        assertEquals(0f, invalidStyle.innerFillAngleInsetDegrees, 0.001f)
    }
}
