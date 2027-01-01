package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.CornerRadius
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SkeuomorphWireframePreviewTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun outerCornerRadius_scalesByDisplayDensityAndClampsNonPositive() {
        assertEquals(CornerRadius(9f, 9f), wireframeOuterCornerRadius(NavChrome.SKEUOMORPH))
        assertEquals(CornerRadius(9f, 9f), wireframeOuterCornerRadius(NavChrome.SKEUOMORPH, density = 1f))
        assertEquals(CornerRadius(27f, 27f), wireframeOuterCornerRadius(NavChrome.SKEUOMORPH, density = 3f))
        assertEquals(CornerRadius(36f, 36f), wireframeOuterCornerRadius(NavChrome.SKEUOMORPH, density = 4f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.SKEUOMORPH, density = 0f))
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.SKEUOMORPH, density = -2f))
    }

    @Test
    fun geometry_scalesByDisplayDensityRoundsSegmentsAndMirrorsActiveSegmentInRtl() {
        val tileSizesDp = listOf(48f to 32f, 72f to 48f)
        for ((widthDp, heightDp) in tileSizesDp) {
            val baseLtr = computeSkeuomorphWireframeGeometry(
                widthPx = widthDp,
                heightPx = heightDp,
                density = 1f,
                isRtl = false,
                highContrast = false,
            )
            for (density in listOf(1f, 3f, 4f)) {
                val widthPx = widthDp * density
                val heightPx = heightDp * density
                val ltr = computeSkeuomorphWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                    highContrast = false,
                )
                val rtl = computeSkeuomorphWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = true,
                    highContrast = false,
                )
                val highContrast = computeSkeuomorphWireframeGeometry(
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    isRtl = false,
                    highContrast = true,
                )

                assertEquals(baseLtr.headerTopLeft.x * density, ltr.headerTopLeft.x, 0.01f)
                assertEquals(baseLtr.headerTopLeft.y * density, ltr.headerTopLeft.y, 0.01f)
                assertEquals(baseLtr.headerSize.width * density, ltr.headerSize.width, 0.01f)
                assertEquals(baseLtr.headerSize.height * density, ltr.headerSize.height, 0.01f)
                assertEquals(4f * density, ltr.headerCornerRadius.x, 0.01f)
                assertEquals(4f * density, ltr.headerCornerRadius.y, 0.01f)

                assertEquals(baseLtr.contentTopLeft.x * density, ltr.contentTopLeft.x, 0.01f)
                assertEquals(baseLtr.contentTopLeft.y * density, ltr.contentTopLeft.y, 0.01f)
                assertEquals(baseLtr.contentSize.width * density, ltr.contentSize.width, 0.01f)
                assertEquals(baseLtr.contentSize.height * density, ltr.contentSize.height, 0.01f)
                assertEquals(5f * density, ltr.contentCornerRadius.x, 0.01f)
                assertEquals(5f * density, ltr.contentCornerRadius.y, 0.01f)

                assertEquals(baseLtr.dockTopLeft.x * density, ltr.dockTopLeft.x, 0.01f)
                assertEquals(baseLtr.dockTopLeft.y * density, ltr.dockTopLeft.y, 0.01f)
                assertEquals(baseLtr.dockSize.width * density, ltr.dockSize.width, 0.01f)
                assertEquals(baseLtr.dockSize.height * density, ltr.dockSize.height, 0.01f)
                assertEquals(4f * density, ltr.dockCornerRadius.x, 0.01f)
                assertEquals(4f * density, ltr.dockCornerRadius.y, 0.01f)

                assertEquals(baseLtr.segmentStartX * density, ltr.segmentStartX, 0.01f)
                assertEquals(baseLtr.segmentTop * density, ltr.segmentTop, 0.01f)
                assertEquals(baseLtr.segmentWidth * density, ltr.segmentWidth, 0.01f)
                assertEquals(baseLtr.segmentHeight * density, ltr.segmentHeight, 0.01f)
                assertEquals(baseLtr.segmentGap * density, ltr.segmentGap, 0.01f)
                assertEquals(2f * density, ltr.segmentCornerRadius.x, 0.01f)
                assertEquals(2f * density, ltr.segmentCornerRadius.y, 0.01f)
                assertTrue(ltr.segmentCornerRadius.x > 0f && ltr.segmentCornerRadius.y > 0f)

                assertEquals(0, ltr.activeSegmentIndex)
                assertEquals(2, rtl.activeSegmentIndex)
                assertTrue(highContrast.bevelStrokeWidth > ltr.bevelStrokeWidth)

                for (i in 0..2) {
                    val segPos = ltr.segmentTopLeft(i)
                    assertTrue(segPos.x >= ltr.dockTopLeft.x - 0.01f)
                    assertTrue(segPos.x + ltr.segmentWidth <= ltr.dockTopLeft.x + ltr.dockSize.width + 0.01f)
                    assertTrue(segPos.y >= ltr.dockTopLeft.y - 0.01f)
                    assertTrue(segPos.y + ltr.segmentHeight <= ltr.dockTopLeft.y + ltr.dockSize.height + 0.01f)
                }
            }
        }
    }

    @Test
    fun colors_meetChromeFloorAcrossAll64CanonicalPalettes() {
        assertEquals(64, Palettes.ALL.size)
        val skeuoPack = LayoutPacks.SKEUOMORPH
        for (palette in Palettes.ALL) {
            for (selected in listOf(true, false)) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, skeuoPack, highContrast = highContrast)
                    val colors = skeuomorphWireframeColors(
                        colorScheme = cs,
                        selected = selected,
                        frameBg = cs.background,
                        highContrast = highContrast,
                    )
                    val minFloor = ColorContrast.chromeFloor(highContrast)
                    val headerRatio = ColorContrast.contrastRatio(colors.header, cs.background)
                    val contentRatio = ColorContrast.contrastRatio(colors.contentSurface, cs.background)
                    val dockRatio = ColorContrast.contrastRatio(colors.dock, cs.background)
                    val activeSegRatio = ColorContrast.contrastRatio(colors.activeSegment, colors.dock)
                    val inactiveSegRatio = ColorContrast.contrastRatio(colors.inactiveSegment, colors.dock)
                    val highlightRatio = ColorContrast.contrastRatio(colors.bevelHighlight, colors.header)
                    val shadowRatio = ColorContrast.contrastRatio(colors.bevelShadow, colors.dock)

                    assertTrue(
                        "header contrast $headerRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        headerRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "contentSurface contrast $contentRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        contentRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "dock contrast $dockRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        dockRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "activeSegment vs dock contrast $activeSegRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        activeSegRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "inactiveSegment vs dock contrast $inactiveSegRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        inactiveSegRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "bevelHighlight vs header contrast $highlightRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        highlightRatio >= minFloor - 0.01,
                    )
                    assertTrue(
                        "bevelShadow vs dock contrast $shadowRatio < $minFloor for ${palette.key} (selected=$selected, hc=$highContrast)",
                        shadowRatio >= minFloor - 0.01,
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
                    val edge = computeSkeuomorphWireframeGeometry(
                        widthPx = w,
                        heightPx = h,
                        density = d,
                        isRtl = isRtl,
                        highContrast = highContrast,
                    )
                    assertTrue(edge.headerSize.width >= 0f && edge.headerSize.height >= 0f)
                    assertTrue(edge.contentSize.width >= 0f && edge.contentSize.height >= 0f)
                    assertTrue(edge.dockSize.width >= 0f && edge.dockSize.height >= 0f)
                    assertTrue(edge.segmentWidth >= 0f && edge.segmentHeight >= 0f)
                    assertTrue(edge.bevelStrokeWidth >= 0f && !edge.bevelStrokeWidth.isNaN())
                    assertTrue(edge.headerTopLeft.x in 0f..safeW && edge.headerTopLeft.y in 0f..safeH)
                    assertTrue(edge.contentTopLeft.x in 0f..safeW && edge.contentTopLeft.y in 0f..safeH)
                    assertTrue(edge.dockTopLeft.x in 0f..safeW && edge.dockTopLeft.y in 0f..safeH)
                }
            }
        }
    }

    @Test
    fun pickerContainerAndTileBevelPolarityMatchSkeuomorphContract() {
        val palette = Palettes.byKey("ink")
        for (highContrast in listOf(false, true)) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH, highContrast = highContrast)
            val pickerColor = resolveLayoutPackPickerContainerColor(LayoutPacks.SKEUOMORPH, cs)
            assertEquals(cs.surfaceContainer, pickerColor)
            assertEquals(1f, pickerColor.alpha, 0.0001f)
        }

        assertFalse(resolveLayoutPackPickerContainerBevelRaised(LayoutPacks.SKEUOMORPH))
        assertTrue(resolveLayoutPackPickerContainerBevelRaised(LayoutPacks.DEFAULT))
        assertTrue(resolveLayoutPackPickerContainerBevelRaised(LayoutPacks.BRUTALIST))
        assertTrue(resolveLayoutPackPickerContainerBevelRaised(LayoutPacks.POLISHED))

        assertFalse(resolveLayoutPackTileBevelRaised(selected = true))
        assertTrue(resolveLayoutPackTileBevelRaised(selected = false))
    }
}
