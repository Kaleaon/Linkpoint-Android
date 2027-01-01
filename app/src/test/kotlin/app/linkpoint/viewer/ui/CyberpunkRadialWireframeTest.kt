package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadialHudCenterReticleStyle
import app.linkpoint.viewer.theme.RadialHudPerimeterStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class CyberpunkRadialWireframeTest {

    @Test
    fun radialHudOctagonGeometryIsGatedStrictlyOnNavChromeCyberpunkNotCardStyleChamfer() {
        val cyberpunkProfile = LookResolver.radialHudChromeProfileFor(NavChrome.CYBERPUNK)
        assertTrue(cyberpunkProfile.useOctagonGeometry)
        assertEquals(RadialHudPerimeterStyle.CYBERPUNK_OCTAGON, cyberpunkProfile.perimeterStyle)
        assertEquals(RadialHudCenterReticleStyle.CYBERPUNK_OCTAGON, cyberpunkProfile.centerReticleStyle)
        for (chrome in NavChrome.entries) {
            if (chrome == NavChrome.CYBERPUNK) continue
            assertFalse(
                "Only NavChrome.CYBERPUNK may enable useOctagonGeometry, got true for $chrome",
                LookResolver.radialHudChromeProfileFor(chrome).useOctagonGeometry,
            )
        }

        // Explicitly confirm Stargate shares CardStyle.CHAMFER yet keeps useOctagonGeometry = false.
        assertEquals(CardStyle.CHAMFER, LayoutPacks.STARGATE.look.card)
        assertEquals(CardStyle.CHAMFER, LayoutPacks.CYBERPUNK.look.card)
        val palette = Palettes.ALL.first()
        val stargateLook = LookResolver.resolve(
            LayoutPacks.STARGATE,
            buildLinkpointColorScheme(palette, LayoutPacks.STARGATE),
            buildLinkpointExtraColors(palette, LayoutPacks.STARGATE),
        )
        assertFalse(stargateLook.radialHudChrome.useOctagonGeometry)
    }

    @Test
    fun cyberpunkOctagonVerticesFormRegularFlatCardinalOctagonAtRequestedRadius() {
        val center = Offset(120f, 80f)
        val radius = 50f
        val vertices = List(CYBERPUNK_OCTAGON_SIDES) { i ->
            cyberpunkOctagonVertex(center = center, radius = radius, index = i)
        }

        for ((i, v) in vertices.withIndex()) {
            val dist = hypot(v.x - center.x, v.y - center.y)
            assertEquals("Vertex $i must lie on circumradius $radius", radius, dist, 1e-3f)
        }
        // Wrapping index 8 matches vertex 0
        assertEquals(vertices[0], cyberpunkOctagonVertex(center = center, radius = radius, index = 8))

        // Edges 0->1 (bottom), 2->3 (left), 4->5 (top), 6->7 (right) are axis-aligned flat faces
        // Note: startAngleDeg = 22.5 -> v0=(+22.5), v1=(+67.5), v2=(+112.5), v3=(+157.5)...
        // So v1->v2 is flat bottom (equal y), v3->v4 is flat left (equal x),
        // v5->v6 is flat top (equal y), v7->v0 is flat right (equal x).
        assertEquals("Bottom edge must be horizontal", vertices[1].y, vertices[2].y, 1e-3f)
        assertEquals("Left edge must be vertical", vertices[3].x, vertices[4].x, 1e-3f)
        assertEquals("Top edge must be horizontal", vertices[5].y, vertices[6].y, 1e-3f)
        assertEquals("Right edge must be vertical", vertices[7].x, vertices[0].x, 1e-3f)

        // All 8 edge lengths must be equal
        val expectedEdgeLen = hypot(vertices[1].x - vertices[0].x, vertices[1].y - vertices[0].y)
        for (i in 0 until CYBERPUNK_OCTAGON_SIDES) {
            val a = vertices[i]
            val b = vertices[(i + 1) % CYBERPUNK_OCTAGON_SIDES]
            val len = hypot(b.x - a.x, b.y - a.y)
            assertTrue(
                "Edge $i length ($len) must match expected ($expectedEdgeLen)",
                abs(len - expectedEdgeLen) < 1e-3f,
            )
        }
    }

    @Test
    fun resolveCyberpunkRadialColorsMeetsStandardAndHighContrastFloorsAcrossAllPalettes() {
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val expectedChrome = if (highContrast) 4.5 else ColorContrast.WCAG_AA_CHROME
            val expectedText = if (highContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
            val mode = if (highContrast) "HC" else "STD"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
                val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra, highContrast = highContrast)
                val colors = resolveCyberpunkRadialColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    highContrast = highContrast,
                )

                val inactiveBackdrops = listOf(
                    colors.inactiveFill.copy(alpha = 1f),
                    ColorContrast.compositeOver(colors.inactiveFill, ColorContrast.BLACK),
                    ColorContrast.compositeOver(colors.inactiveFill, ColorContrast.WHITE),
                )
                val activeBackdrops = listOf(
                    colors.activeFill.copy(alpha = 1f),
                    ColorContrast.compositeOver(colors.activeFill, ColorContrast.BLACK),
                    ColorContrast.compositeOver(colors.activeFill, ColorContrast.WHITE),
                )

                for ((idx, bg) in activeBackdrops.withIndex()) {
                    val strokeRatio = ColorContrast.contrastRatio(colors.activeStroke, bg)
                    if (strokeRatio < expectedChrome - 0.01) {
                        failures += "$mode/${palette.key} activeStroke[$idx]=${"%.2f".format(strokeRatio)} < $expectedChrome"
                    }
                    val textRatio = ColorContrast.contrastRatio(colors.activeText, bg)
                    if (textRatio < expectedText - 0.01) {
                        failures += "$mode/${palette.key} activeText[$idx]=${"%.2f".format(textRatio)} < $expectedText"
                    }
                }
                for ((idx, bg) in inactiveBackdrops.withIndex()) {
                    val strokeRatio = ColorContrast.contrastRatio(colors.inactiveStroke, bg)
                    if (strokeRatio < expectedChrome - 0.01) {
                        failures += "$mode/${palette.key} inactiveStroke[$idx]=${"%.2f".format(strokeRatio)} < $expectedChrome"
                    }
                    val perimeterRatio = ColorContrast.contrastRatio(colors.perimeterStroke, bg)
                    if (perimeterRatio < expectedChrome - 0.01) {
                        failures += "$mode/${palette.key} perimeterStroke[$idx]=${"%.2f".format(perimeterRatio)} < $expectedChrome"
                    }
                    val textRatio = ColorContrast.contrastRatio(colors.inactiveText, bg)
                    if (textRatio < expectedText - 0.01) {
                        failures += "$mode/${palette.key} inactiveText[$idx]=${"%.2f".format(textRatio)} < $expectedText"
                    }
                }
                val haloRatio = ColorContrast.contrastRatio(colors.haloColor, colors.perimeterStroke)
                if (haloRatio < expectedChrome - 0.01) {
                    failures += "$mode/${palette.key} haloRatio=${"%.2f".format(haloRatio)} < $expectedChrome"
                }
            }
        }

        assertTrue(
            "Cyberpunk radial color contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
