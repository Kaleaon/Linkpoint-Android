package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.CornerRadius
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LeftRailWireframePreviewTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun outerCornerRadius_remainsSharpZeroAcrossDensities() {
        for (density in listOf(1f, 3f, 4f, 0f, -2f)) {
            assertEquals(
                CornerRadius(0f, 0f),
                wireframeOuterCornerRadius(NavChrome.LEFT_RAIL, density = density),
            )
        }
    }

    @Test
    fun geometry_scalesByDisplayDensityMirrorsForRtlAndThickensInHighContrast() {
        val tileSizesDp = listOf(48f to 32f, 64f to 48f, 72f to 48f)
        for ((widthDp, heightDp) in tileSizesDp) {
            val baseLtr = computeLeftRailWireframeGeometry(
                widthPx = widthDp,
                heightPx = heightDp,
                density = 1f,
                isRtl = false,
                highContrast = false,
            )
            for (density in listOf(1f, 3f, 4f)) {
                val widthPx = widthDp * density
                val heightPx = heightDp * density
                val ltr = computeLeftRailWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                    highContrast = false,
                )
                val ltrHighContrast = computeLeftRailWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                    highContrast = true,
                )
                val rtl = computeLeftRailWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = true,
                    highContrast = false,
                )
                val rtlHighContrast = computeLeftRailWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = true,
                    highContrast = true,
                )

                assertEquals(baseLtr.railTopLeft.x * density, ltr.railTopLeft.x, 0.01f)
                assertEquals(baseLtr.railTopLeft.y * density, ltr.railTopLeft.y, 0.01f)
                assertEquals(baseLtr.railSize.width * density, ltr.railSize.width, 0.01f)
                assertEquals(baseLtr.railSize.height * density, ltr.railSize.height, 0.01f)
                assertEquals(baseLtr.dividerX * density, ltr.dividerX, 0.01f)
                assertEquals(baseLtr.dividerTopY * density, ltr.dividerTopY, 0.01f)
                assertEquals(baseLtr.dividerBottomY * density, ltr.dividerBottomY, 0.01f)
                assertEquals(baseLtr.contentTopLeft.x * density, ltr.contentTopLeft.x, 0.01f)
                assertEquals(baseLtr.contentTopLeft.y * density, ltr.contentTopLeft.y, 0.01f)
                assertEquals(baseLtr.contentSize.width * density, ltr.contentSize.width, 0.01f)
                assertEquals(baseLtr.contentSize.height * density, ltr.contentSize.height, 0.01f)

                assertEquals(density, ltr.dividerStrokeWidth, 0.01f)
                assertEquals(2f * density, ltrHighContrast.dividerStrokeWidth, 0.01f)
                assertEquals(2f * density, rtlHighContrast.dividerStrokeWidth, 0.01f)
                assertTrue(
                    "High contrast divider stroke (${ltrHighContrast.dividerStrokeWidth}) must exceed standard (${ltr.dividerStrokeWidth})",
                    ltrHighContrast.dividerStrokeWidth > ltr.dividerStrokeWidth,
                )

                assertEquals(ltr.railSize.width, rtl.railSize.width, 0.01f)
                assertEquals(ltr.railSize.height, rtl.railSize.height, 0.01f)
                assertEquals(ltr.contentSize.width, rtl.contentSize.width, 0.01f)
                assertEquals(ltr.contentSize.height, rtl.contentSize.height, 0.01f)
                assertEquals(ltr.railTopLeft.y, rtl.railTopLeft.y, 0.01f)
                assertEquals(ltr.contentTopLeft.y, rtl.contentTopLeft.y, 0.01f)
                assertEquals(ltr.dividerTopY, rtl.dividerTopY, 0.01f)
                assertEquals(ltr.dividerBottomY, rtl.dividerBottomY, 0.01f)

                // RTL must horizontally mirror rail, divider, and content pane around canvas midpoint.
                assertEquals(widthPx - ltr.railTopLeft.x, rtl.railTopLeft.x + rtl.railSize.width, 0.01f)
                assertEquals(widthPx - ltr.dividerX, rtl.dividerX, 0.01f)
                assertEquals(widthPx - ltr.contentTopLeft.x, rtl.contentTopLeft.x + rtl.contentSize.width, 0.01f)
                assertTrue(
                    "LTR rail right edge must sit strictly left of divider, which sits left of content at ${density}x",
                    ltr.railTopLeft.x + ltr.railSize.width < ltr.dividerX &&
                        ltr.dividerX < ltr.contentTopLeft.x,
                )
                assertTrue(
                    "RTL content right edge must sit strictly left of divider, which sits left of right rail at ${density}x",
                    rtl.contentTopLeft.x + rtl.contentSize.width < rtl.dividerX &&
                        rtl.dividerX < rtl.railTopLeft.x,
                )
            }
        }
    }

    @Test
    fun colors_meetChromeFloorAcrossAll64CanonicalPalettes() {
        assertEquals(64, Palettes.ALL.size)
        val artDecoPack = LayoutPacks.RULE_RAIL
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, artDecoPack)
            for (selected in listOf(true, false)) {
                for (highContrast in listOf(false, true)) {
                    val colors = leftRailWireframeColors(
                        colorScheme = cs,
                        selected = selected,
                        frameBg = cs.background,
                        highContrast = highContrast,
                    )
                    val minFloor = ColorContrast.chromeFloor(highContrast)
                    val railRatio = ColorContrast.contrastRatio(colors.rail, cs.background)
                    val dividerRatio = ColorContrast.contrastRatio(colors.divider, cs.background)
                    assertTrue(
                        "rail contrast $railRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        railRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "divider contrast $dividerRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        dividerRatio >= minFloor - 0.01,
                    )
                }
            }
        }
    }

    @Test
    fun geometry_remainsBoundedAndNonNegativeForDegenerateBounds() {
        val edgeCases = listOf(
            Triple(0f, 0f, 3f),
            Triple(-10f, -5f, 4f),
            Triple(4f, 4f, 3f),
            Triple(10f, 10f, 3f),
            Triple(48f, 32f, 0f),
            Triple(48f, 32f, -2f),
        )
        for ((w, h, d) in edgeCases) {
            val safeW = w.coerceAtLeast(0f)
            val safeH = h.coerceAtLeast(0f)
            for (isRtl in listOf(false, true)) {
                for (highContrast in listOf(false, true)) {
                    val edge = computeLeftRailWireframeGeometry(
                        widthPx = w,
                        heightPx = h,
                        density = d,
                        isRtl = isRtl,
                        highContrast = highContrast,
                    )
                    assertTrue(edge.railSize.width >= 0f && edge.railSize.height >= 0f)
                    assertTrue(edge.contentSize.width >= 0f && edge.contentSize.height >= 0f)
                    assertTrue(edge.dividerStrokeWidth >= 0f && !edge.dividerStrokeWidth.isNaN())
                    assertTrue(edge.railTopLeft.x in 0f..safeW && edge.railTopLeft.y in 0f..safeH)
                    assertTrue(edge.contentTopLeft.x in 0f..safeW && edge.contentTopLeft.y in 0f..safeH)
                    assertTrue(edge.dividerX in 0f..safeW)
                    assertTrue(edge.dividerTopY in 0f..safeH && edge.dividerBottomY in 0f..safeH)
                }
            }
        }
    }
}
