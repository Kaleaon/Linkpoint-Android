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

class M3ExpressiveWireframePreviewTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun outerCornerRadius_scalesByDisplayDensityAndClampsNonPositive() {
        assertEquals(CornerRadius(9f, 9f), wireframeOuterCornerRadius(NavChrome.M3_EXPRESSIVE))
        assertEquals(CornerRadius(9f, 9f), wireframeOuterCornerRadius(NavChrome.M3_EXPRESSIVE, density = 1f))
        assertEquals(CornerRadius(27f, 27f), wireframeOuterCornerRadius(NavChrome.M3_EXPRESSIVE, density = 3f))
        assertEquals(CornerRadius(36f, 36f), wireframeOuterCornerRadius(NavChrome.M3_EXPRESSIVE, density = 4f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.M3_EXPRESSIVE, density = 0f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.M3_EXPRESSIVE, density = -2f))
    }

    @Test
    fun geometry_scalesByDisplayDensityAndMirrorsActivePillInRtl() {
        val tileSizesDp = listOf(48f to 32f, 64f to 48f, 72f to 48f)
        for ((widthDp, heightDp) in tileSizesDp) {
            val baseLtr = computeM3ExpressiveWireframeGeometry(
                widthPx = widthDp,
                heightPx = heightDp,
                density = 1f,
                isRtl = false,
            )
            // Verify 1x baseline proportions match original layout
            assertEquals(2f, baseLtr.viewportTopLeft.x, 0.01f)
            assertEquals(3f, baseLtr.viewportTopLeft.y, 0.01f)
            assertEquals(widthDp - 4f, baseLtr.viewportSize.width, 0.01f)
            assertEquals(heightDp - 11f, baseLtr.viewportSize.height, 0.01f)
            assertEquals(6f, baseLtr.viewportCornerRadius.x, 0.01f)
            assertEquals(6f, baseLtr.viewportCornerRadius.y, 0.01f)

            assertEquals(2f, baseLtr.bottomBarTopLeft.x, 0.01f)
            assertEquals(heightDp - 7f, baseLtr.bottomBarTopLeft.y, 0.01f)
            assertEquals(widthDp - 4f, baseLtr.bottomBarSize.width, 0.01f)
            assertEquals(5f, baseLtr.bottomBarSize.height, 0.01f)

            assertEquals(widthDp * 0.16f, baseLtr.activePillTopLeft.x, 0.01f)
            assertEquals(heightDp - 6f, baseLtr.activePillTopLeft.y, 0.01f)
            assertEquals(widthDp * 0.28f, baseLtr.activePillSize.width, 0.01f)
            assertEquals(3.5f, baseLtr.activePillSize.height, 0.01f)

            for (density in listOf(1f, 3f, 4f)) {
                val widthPx = widthDp * density
                val heightPx = heightDp * density
                val ltr = computeM3ExpressiveWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                )
                val rtl = computeM3ExpressiveWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = true,
                )

                assertEquals(baseLtr.viewportTopLeft.x * density, ltr.viewportTopLeft.x, 0.01f)
                assertEquals(baseLtr.viewportTopLeft.y * density, ltr.viewportTopLeft.y, 0.01f)
                assertEquals(baseLtr.viewportSize.width * density, ltr.viewportSize.width, 0.01f)
                assertEquals(baseLtr.viewportSize.height * density, ltr.viewportSize.height, 0.01f)
                assertEquals(6f * density, ltr.viewportCornerRadius.x, 0.01f)
                assertEquals(6f * density, ltr.viewportCornerRadius.y, 0.01f)

                assertEquals(baseLtr.bottomBarTopLeft.x * density, ltr.bottomBarTopLeft.x, 0.01f)
                assertEquals(baseLtr.bottomBarTopLeft.y * density, ltr.bottomBarTopLeft.y, 0.01f)
                assertEquals(baseLtr.bottomBarSize.width * density, ltr.bottomBarSize.width, 0.01f)
                assertEquals(5f * density, ltr.bottomBarSize.height, 0.01f)

                assertEquals(baseLtr.activePillTopLeft.x * density, ltr.activePillTopLeft.x, 0.01f)
                assertEquals(baseLtr.activePillTopLeft.y * density, ltr.activePillTopLeft.y, 0.01f)
                assertEquals(baseLtr.activePillSize.width * density, ltr.activePillSize.width, 0.01f)
                assertEquals(3.5f * density, ltr.activePillSize.height, 0.01f)
                assertEquals(baseLtr.activePillCornerRadius.x * density, ltr.activePillCornerRadius.x, 0.01f)
                assertEquals(baseLtr.activePillCornerRadius.y * density, ltr.activePillCornerRadius.y, 0.01f)
                assertTrue(ltr.activePillCornerRadius.x > 0f && ltr.activePillCornerRadius.y > 0f)

                // RTL mirrors the pill horizontally across the canvas while keeping viewport & bar identical
                assertEquals(ltr.viewportTopLeft, rtl.viewportTopLeft)
                assertEquals(ltr.viewportSize, rtl.viewportSize)
                assertEquals(ltr.bottomBarTopLeft, rtl.bottomBarTopLeft)
                assertEquals(ltr.bottomBarSize, rtl.bottomBarSize)
                assertEquals(ltr.activePillSize, rtl.activePillSize)
                assertEquals(ltr.activePillTopLeft.y, rtl.activePillTopLeft.y, 0.01f)
                assertEquals(
                    widthPx - ltr.activePillTopLeft.x - ltr.activePillSize.width,
                    rtl.activePillTopLeft.x,
                    0.01f,
                )
                assertTrue(rtl.activePillTopLeft.x > ltr.activePillTopLeft.x)

                // Both LTR and RTL pills remain strictly inside bottom bar bounds
                for (geom in listOf(ltr, rtl)) {
                    assertTrue(geom.activePillTopLeft.x >= geom.bottomBarTopLeft.x - 0.01f)
                    assertTrue(
                        geom.activePillTopLeft.x + geom.activePillSize.width <=
                            geom.bottomBarTopLeft.x + geom.bottomBarSize.width + 0.01f,
                    )
                    assertTrue(geom.activePillTopLeft.y >= geom.bottomBarTopLeft.y - 0.01f)
                    assertTrue(
                        geom.activePillTopLeft.y + geom.activePillSize.height <=
                            geom.bottomBarTopLeft.y + geom.bottomBarSize.height + 0.01f,
                    )
                }
            }
        }
    }

    @Test
    fun colors_meetChromeFloorAcrossAll64CanonicalPalettes() {
        assertEquals(64, Palettes.ALL.size)
        val m3Pack = LayoutPacks.M3_EXPRESSIVE
        for (palette in Palettes.ALL) {
            for (selected in listOf(true, false)) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, m3Pack, highContrast = highContrast)
                    val colors = m3ExpressiveWireframeColors(
                        colorScheme = cs,
                        selected = selected,
                        frameBg = cs.background,
                        highContrast = highContrast,
                    )
                    val minFloor = ColorContrast.chromeFloor(highContrast)
                    val viewportRatio = ColorContrast.contrastRatio(colors.viewport, cs.background)
                    val bottomBarRatio = ColorContrast.contrastRatio(colors.bottomBar, cs.background)
                    val activePillRatio = ColorContrast.contrastRatio(colors.activePill, colors.bottomBar)

                    assertTrue(
                        "viewport contrast $viewportRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        viewportRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "bottomBar contrast $bottomBarRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        bottomBarRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "activePill vs bottomBar contrast $activePillRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        activePillRatio >= minFloor - 0.01,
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
                val edge = computeM3ExpressiveWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = d,
                    isRtl = isRtl,
                )
                assertTrue(edge.viewportSize.width >= 0f && edge.viewportSize.height >= 0f)
                assertTrue(edge.bottomBarSize.width >= 0f && edge.bottomBarSize.height >= 0f)
                assertTrue(edge.activePillSize.width >= 0f && edge.activePillSize.height >= 0f)
                assertTrue(edge.viewportCornerRadius.x >= 0f && edge.viewportCornerRadius.y >= 0f)
                assertTrue(edge.activePillCornerRadius.x >= 0f && edge.activePillCornerRadius.y >= 0f)
                assertTrue(edge.viewportTopLeft.x in 0f..safeW && edge.viewportTopLeft.y in 0f..safeH)
                assertTrue(edge.bottomBarTopLeft.x in 0f..safeW && edge.bottomBarTopLeft.y in 0f..safeH)
                assertTrue(edge.activePillTopLeft.x in 0f..safeW && edge.activePillTopLeft.y in 0f..safeH)
                assertTrue(edge.viewportTopLeft.y + edge.viewportSize.height <= edge.bottomBarTopLeft.y + 0.01f)
                assertTrue(edge.bottomBarTopLeft.y + edge.bottomBarSize.height <= safeH + 0.01f)
                assertTrue(
                    edge.activePillTopLeft.x >= edge.bottomBarTopLeft.x - 0.01f &&
                        edge.activePillTopLeft.x + edge.activePillSize.width <=
                        edge.bottomBarTopLeft.x + edge.bottomBarSize.width + 0.01f,
                )
            }
        }
    }
}
