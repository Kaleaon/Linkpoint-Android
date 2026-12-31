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

class PspXmbWireframePreviewTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun outerCornerRadius_scalesByDisplayDensityAndClampsNonPositive() {
        assertEquals(CornerRadius(8f, 8f), wireframeOuterCornerRadius(NavChrome.PSP_XMB))
        assertEquals(CornerRadius(8f, 8f), wireframeOuterCornerRadius(NavChrome.PSP_XMB, density = 1f))
        assertEquals(CornerRadius(24f, 24f), wireframeOuterCornerRadius(NavChrome.PSP_XMB, density = 3f))
        assertEquals(CornerRadius(32f, 32f), wireframeOuterCornerRadius(NavChrome.PSP_XMB, density = 4f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.PSP_XMB, density = 0f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.PSP_XMB, density = -2f))
    }

    @Test
    fun geometry_scalesByDisplayDensityAndThickensWaveInHighContrast() {
        val tileSizesDp = listOf(48f to 32f, 64f to 48f, 72f to 48f)
        for ((widthDp, heightDp) in tileSizesDp) {
            val base = computePspXmbWireframeGeometry(
                widthPx = widthDp,
                heightPx = heightDp,
                density = 1f,
                highContrast = false,
            )
            for (density in listOf(1f, 3f, 4f)) {
                val widthPx = widthDp * density
                val heightPx = heightDp * density
                val standard = computePspXmbWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    highContrast = false,
                )
                val highContrast = computePspXmbWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    highContrast = true,
                )

                assertEquals(base.waveStart.x * density, standard.waveStart.x, 0.01f)
                assertEquals(base.waveStart.y * density, standard.waveStart.y, 0.01f)
                assertEquals(base.waveControl1.x * density, standard.waveControl1.x, 0.01f)
                assertEquals(base.waveControl1.y * density, standard.waveControl1.y, 0.01f)
                assertEquals(base.waveControl2.x * density, standard.waveControl2.x, 0.01f)
                assertEquals(base.waveControl2.y * density, standard.waveControl2.y, 0.01f)
                assertEquals(base.waveEnd.x * density, standard.waveEnd.x, 0.01f)
                assertEquals(base.waveEnd.y * density, standard.waveEnd.y, 0.01f)
                assertEquals(2f * density, standard.waveStrokeWidth, 0.01f)
                assertEquals(3f * density, highContrast.waveStrokeWidth, 0.01f)
                assertTrue(highContrast.waveStrokeWidth > standard.waveStrokeWidth)

                assertEquals(5, standard.pivotDots.size)
                for (i in 0..4) {
                    assertEquals(i == 2, standard.pivotDots[i].isActive)
                    assertEquals(base.pivotDots[i].center.x * density, standard.pivotDots[i].center.x, 0.01f)
                    assertEquals(base.pivotDots[i].center.y * density, standard.pivotDots[i].center.y, 0.01f)
                    assertEquals(base.pivotDots[i].radius * density, standard.pivotDots[i].radius, 0.01f)
                }

                assertEquals(base.dockTopLeft.x * density, standard.dockTopLeft.x, 0.01f)
                assertEquals(base.dockTopLeft.y * density, standard.dockTopLeft.y, 0.01f)
                assertEquals(base.dockSize.width * density, standard.dockSize.width, 0.01f)
                assertEquals(base.dockSize.height * density, standard.dockSize.height, 0.01f)
                assertEquals(3f * density, standard.dockCornerRadius.x, 0.01f)
                assertEquals(3f * density, standard.dockCornerRadius.y, 0.01f)

                assertEquals(base.activePillTopLeft.x * density, standard.activePillTopLeft.x, 0.01f)
                assertEquals(base.activePillTopLeft.y * density, standard.activePillTopLeft.y, 0.01f)
                assertEquals(base.activePillSize.width * density, standard.activePillSize.width, 0.01f)
                assertEquals(base.activePillSize.height * density, standard.activePillSize.height, 0.01f)
                assertEquals(2f * density, standard.activePillCornerRadius.x, 0.01f)
                assertEquals(2f * density, standard.activePillCornerRadius.y, 0.01f)

                val dockCenterX = standard.dockTopLeft.x + standard.dockSize.width * 0.5f
                val pillCenterX = standard.activePillTopLeft.x + standard.activePillSize.width * 0.5f
                assertEquals(dockCenterX, pillCenterX, 0.01f)
            }
        }
    }

    @Test
    fun colors_meetChromeFloorAcrossAll64CanonicalPalettes() {
        assertEquals(64, Palettes.ALL.size)
        val pspPack = LayoutPacks.PSP_XMB
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pspPack)
            for (selected in listOf(true, false)) {
                for (highContrast in listOf(false, true)) {
                    val colors = pspXmbWireframeColors(
                        colorScheme = cs,
                        selected = selected,
                        frameBg = cs.background,
                        highContrast = highContrast,
                    )
                    val minFloor = ColorContrast.chromeFloor(highContrast)
                    val waveRatio = ColorContrast.contrastRatio(colors.wave, cs.background)
                    val activeDotRatio = ColorContrast.contrastRatio(colors.activeDot, cs.background)
                    val inactiveDotRatio = ColorContrast.contrastRatio(colors.inactiveDot, cs.background)
                    val dockRatio = ColorContrast.contrastRatio(colors.dock, cs.background)
                    val activePillRatio = ColorContrast.contrastRatio(colors.activePill, colors.dock)
                    assertTrue(
                        "wave contrast $waveRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        waveRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "activeDot contrast $activeDotRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        activeDotRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "inactiveDot contrast $inactiveDotRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        inactiveDotRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "dock contrast $dockRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        dockRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "activePill vs dock contrast $activePillRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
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
            for (highContrast in listOf(false, true)) {
                val edge = computePspXmbWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = d,
                    highContrast = highContrast,
                )
                assertTrue(edge.waveStrokeWidth >= 0f && !edge.waveStrokeWidth.isNaN())
                assertTrue(edge.waveStart.x in 0f..safeW && edge.waveStart.y in 0f..safeH)
                assertTrue(edge.waveControl1.x in 0f..safeW && edge.waveControl1.y in 0f..safeH)
                assertTrue(edge.waveControl2.x in 0f..safeW && edge.waveControl2.y in 0f..safeH)
                assertTrue(edge.waveEnd.x in 0f..safeW && edge.waveEnd.y in 0f..safeH)
                assertEquals(5, edge.pivotDots.size)
                for (dot in edge.pivotDots) {
                    assertTrue(dot.radius >= 0f && !dot.radius.isNaN())
                    assertTrue(dot.center.x in 0f..safeW && dot.center.y in 0f..safeH)
                }
                assertTrue(edge.dockSize.width >= 0f && edge.dockSize.height >= 0f)
                assertTrue(edge.activePillSize.width >= 0f && edge.activePillSize.height >= 0f)
                assertTrue(
                    edge.activePillTopLeft.x >= edge.dockTopLeft.x - 0.01f &&
                        edge.activePillTopLeft.x + edge.activePillSize.width <= edge.dockTopLeft.x + edge.dockSize.width + 0.01f,
                )
            }
        }
    }
}
