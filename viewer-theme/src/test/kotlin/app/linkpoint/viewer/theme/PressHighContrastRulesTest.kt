package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.resolveEtchedDividerColors
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.resolveHighContrastShellRuleWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM regression tests verifying Press editorial layout rules scale to High Contrast
 * thickness (`>= 2.dp`) and `4.5:1` chrome contrast floors while preserving standard-mode
 * hairline aesthetics.
 */
class PressHighContrastRulesTest {

    @Test
    fun pressCardBottomRuleWidthScalesInHighContrastAndPreservesStandardHairline() {
        val press = LayoutPacks.PRESS
        val palettes = listOf(
            Palettes.byKey("material_design_light"),
            Palettes.byKey("material_design_dark"),
        )
        for (palette in palettes) {
            val stdCs = buildLinkpointColorScheme(palette, press, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, press, stdCs, highContrast = false)
            val stdLook = LookResolver.resolve(press, stdCs, stdExtra, highContrast = false)
            assertEquals("Standard Press cardBottomRuleWidth must stay 1.dp", 1.dp, stdLook.cardBottomRuleWidth)

            val hcCs = buildLinkpointColorScheme(palette, press, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, press, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(press, hcCs, hcExtra, highContrast = true)
            assertTrue(
                "High Contrast Press cardBottomRuleWidth (${hcLook.cardBottomRuleWidth}) must be >= 2.dp",
                hcLook.cardBottomRuleWidth >= 2.dp,
            )
            assertEquals(
                "High Contrast Press cardBottomRuleWidth must match panelBorder width",
                hcLook.panelBorder?.width,
                hcLook.cardBottomRuleWidth,
            )
        }
    }

    @Test
    fun resolveThemedDividerStyleHonorsLookHighContrastForEditorialAndSubtleDividers() {
        val press = LayoutPacks.PRESS
        val palettes = listOf(
            Palettes.byKey("material_design_light"),
            Palettes.byKey("material_design_dark"),
        )
        for (palette in palettes) {
            val stdCs = buildLinkpointColorScheme(palette, press, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, press, stdCs, highContrast = false)
            val stdLook = LookResolver.resolve(press, stdCs, stdExtra, highContrast = false)

            val stdDouble = resolveThemedDividerStyle(
                look = stdLook,
                style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                surfaceColor = stdCs.surface,
            )
            assertEquals(1.5.dp, stdDouble.thickness)
            assertEquals(0.5.dp, stdDouble.secondaryThickness)

            val stdSubtle = resolveThemedDividerStyle(
                look = stdLook,
                style = ThemedDividerStyle.SUBTLE,
                surfaceColor = stdCs.surface,
            )
            assertEquals(0.5.dp, stdSubtle.thickness)
            assertEquals(0.5.dp, stdSubtle.secondaryThickness)

            val hcCs = buildLinkpointColorScheme(palette, press, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, press, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(press, hcCs, hcExtra, highContrast = true)

            // Default highContrast = false must still honor look.highContrast == true
            val hcDouble = resolveThemedDividerStyle(
                look = hcLook,
                style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                surfaceColor = hcCs.surface,
            )
            assertTrue("HC DOUBLE_EDITORIAL primary thickness must be >= 2.dp", hcDouble.thickness >= 2.dp)
            assertTrue("HC DOUBLE_EDITORIAL secondary thickness must be >= 2.dp", hcDouble.secondaryThickness >= 2.dp)
            assertEquals(hcLook.controlBorderWidth, hcDouble.secondaryThickness)
            assertTrue(
                "HC DOUBLE_EDITORIAL primary color must meet 4.5:1 contrast",
                ColorContrast.contrastRatio(hcDouble.color, hcCs.surface) >= 4.5 - 0.01,
            )
            assertTrue(
                "HC DOUBLE_EDITORIAL secondary color must meet 4.5:1 contrast",
                ColorContrast.contrastRatio(hcDouble.secondaryColor, hcCs.surface) >= 4.5 - 0.01,
            )

            val hcSubtle = resolveThemedDividerStyle(
                look = hcLook,
                style = ThemedDividerStyle.SUBTLE,
                surfaceColor = hcCs.surface,
            )
            assertEquals(hcLook.controlBorderWidth, hcSubtle.thickness)
            assertTrue("HC SUBTLE thickness must be >= 2.dp", hcSubtle.thickness >= 2.dp)
            assertTrue(
                "HC SUBTLE color must meet 4.5:1 contrast",
                ColorContrast.contrastRatio(hcSubtle.color, hcCs.surface) >= 4.5 - 0.01,
            )

            // Explicit highContrast = true on a standard look must also enforce >= 2.dp and 4.5:1
            val explicitHcSubtle = resolveThemedDividerStyle(
                look = stdLook,
                style = ThemedDividerStyle.SUBTLE,
                surfaceColor = stdCs.surface,
                highContrast = true,
            )
            assertTrue("Explicit HC SUBTLE thickness must be >= 2.dp", explicitHcSubtle.thickness >= 2.dp)
            assertTrue(
                "Explicit HC SUBTLE color must meet 4.5:1 contrast",
                ColorContrast.contrastRatio(explicitHcSubtle.color, stdCs.surface) >= 4.5 - 0.01,
            )
        }
    }

    @Test
    fun resolveSegmentedTextHairlineWidthScalesForPressInHighContrast() {
        val press = LayoutPacks.PRESS
        val palette = Palettes.byKey("material_design_dark")
        val stdCs = buildLinkpointColorScheme(palette, press, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, press, stdCs, highContrast = false)
        val stdLook = LookResolver.resolve(press, stdCs, stdExtra, highContrast = false)
        assertEquals(1.dp, resolveSegmentedTextHairlineWidth(stdLook))

        val hcCs = buildLinkpointColorScheme(palette, press, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, press, hcCs, highContrast = true)
        val hcLook = LookResolver.resolve(press, hcCs, hcExtra, highContrast = true)
        assertTrue(
            "HC segmented text hairline width must be >= 2.dp",
            resolveSegmentedTextHairlineWidth(hcLook) >= 2.dp,
        )
    }

    @Test
    fun resolveHighContrastShellRuleWidthAndSingleDividerScaleInHighContrastForPressAndMetro() {
        val palettes = listOf(
            Palettes.byKey("material_design_light"),
            Palettes.byKey("material_design_dark"),
        )
        for (pack in listOf(LayoutPacks.PRESS, LayoutPacks.METRO)) {
            for (palette in palettes) {
                val stdCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val stdExtra = buildLinkpointExtraColors(palette, pack, stdCs, highContrast = false)
                val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, highContrast = false)

                assertEquals(
                    "${pack.key} standard shell rule width must stay 1.dp",
                    1.dp,
                    resolveHighContrastShellRuleWidth(pack.borderWidth, stdLook.controlBorderWidth),
                )
                val stdSingle = resolveThemedDividerStyle(
                    look = stdLook,
                    style = ThemedDividerStyle.SINGLE,
                    surfaceColor = stdCs.surface,
                )
                assertEquals(
                    "${pack.key} standard SINGLE divider thickness must stay 1.dp",
                    1.dp,
                    stdSingle.thickness,
                )

                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)

                val hcRuleWidth = resolveHighContrastShellRuleWidth(pack.borderWidth, hcLook.controlBorderWidth)
                assertTrue(
                    "${pack.key} High Contrast shell rule width ($hcRuleWidth) must be >= 2.dp",
                    hcRuleWidth >= 2.dp,
                )
                assertEquals(
                    "${pack.key} High Contrast shell rule width must match controlBorderWidth",
                    hcLook.controlBorderWidth,
                    hcRuleWidth,
                )

                val hcSingle = resolveThemedDividerStyle(
                    look = hcLook,
                    style = ThemedDividerStyle.SINGLE,
                    surfaceColor = hcCs.surface,
                )
                assertTrue(
                    "${pack.key} High Contrast SINGLE divider thickness (${hcSingle.thickness}) must be >= 2.dp",
                    hcSingle.thickness >= 2.dp,
                )
                assertTrue(
                    "${pack.key} High Contrast SINGLE divider color must meet 4.5:1 contrast",
                    ColorContrast.contrastRatio(hcSingle.color, hcCs.surface) >= 4.5 - 0.01,
                )

                if (pack == LayoutPacks.PRESS) {
                    assertEquals("Standard Press cardShape must be RectangleShape", RectangleShape, stdLook.cardShape)
                    assertEquals("High Contrast Press cardShape must be RectangleShape", RectangleShape, hcLook.cardShape)
                }
            }
        }
    }

    @Test
    fun retroBevelDividersDisableEtchedBevelInHighContrastAndCalibrateStandardEdges() {
        val palettes = listOf(
            Palettes.byKey("winamp_classic"),
            Palettes.byKey("retro_os"),
            Palettes.byKey("material_design_light"),
            Palettes.byKey("material_design_dark"),
        )
        for (pack in listOf(LayoutPacks.WINAMP, LayoutPacks.WIN95)) {
            for (palette in palettes) {
                val stdCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val stdExtra = buildLinkpointExtraColors(palette, pack, stdCs, highContrast = false)
                val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, highContrast = false)

                val stdSingle = resolveThemedDividerStyle(stdLook, style = ThemedDividerStyle.SINGLE)
                assertTrue("${pack.key}/${palette.key} standard SINGLE must use etched bevel", stdSingle.isEtchedBevel)

                val etched = resolveEtchedDividerColors(
                    isLight = stdExtra.isLight,
                    colorScheme = stdCs,
                    specularHighlight = stdExtra.specularHighlight,
                )
                val primaryEdge = if (stdExtra.isLight) etched.outerDark else etched.outerLight
                val elevatedSurfaces = listOf(
                    "surface" to stdCs.surface,
                    "surfaceContainer" to stdCs.surfaceContainer,
                    "surfaceContainerHigh" to stdCs.surfaceContainerHigh,
                    "surfaceContainerHighest" to stdCs.surfaceContainerHighest,
                )
                for ((surfaceName, surface) in elevatedSurfaces) {
                    val ratio = ColorContrast.contrastRatio(primaryEdge.compositeOver(surface), surface)
                    assertTrue(
                        "${pack.key}/${palette.key} etched primary edge on $surfaceName must meet 3.0:1, got $ratio",
                        ratio >= ColorContrast.WCAG_AA_CHROME - 0.01,
                    )
                }

                // Explicit highContrast = true on a standard look must disable etched bevel and hit 4.5:1
                val explicitHc = resolveThemedDividerStyle(
                    look = stdLook,
                    style = ThemedDividerStyle.SINGLE,
                    surfaceColor = stdCs.surfaceContainerHighest,
                    highContrast = true,
                )
                assertFalse("${pack.key}/${palette.key} explicit HC SINGLE must disable etched bevel", explicitHc.isEtchedBevel)
                assertTrue("${pack.key}/${palette.key} explicit HC thickness must be >= 2.dp", explicitHc.thickness >= 2.dp)
                assertTrue(
                    "${pack.key}/${palette.key} explicit HC color must meet 4.5:1",
                    ColorContrast.contrastRatio(explicitHc.color, stdCs.surfaceContainerHighest) >= 4.5 - 0.01,
                )

                // look.highContrast = true with default parameter must also disable etched bevel and hit 4.5:1
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
                val lookHc = resolveThemedDividerStyle(
                    look = hcLook,
                    style = ThemedDividerStyle.SINGLE,
                    surfaceColor = hcCs.surfaceContainerHighest,
                )
                assertFalse("${pack.key}/${palette.key} look HC SINGLE must disable etched bevel", lookHc.isEtchedBevel)
                assertTrue("${pack.key}/${palette.key} look HC thickness must be >= 2.dp", lookHc.thickness >= 2.dp)
                assertTrue(
                    "${pack.key}/${palette.key} look HC color must meet 4.5:1",
                    ColorContrast.contrastRatio(lookHc.color, hcCs.surfaceContainerHighest) >= 4.5 - 0.01,
                )
            }
        }
    }

    @Test
    fun pressTileSurfaceIsTransparentInStandardModeAndOpaqueSurfaceInHighContrastAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val press = LayoutPacks.PRESS
        for (palette in Palettes.ALL) {
            val stdCs = buildLinkpointColorScheme(palette, press, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, press, stdCs, highContrast = false)
            val stdLook = LookResolver.resolve(press, stdCs, stdExtra, highContrast = false)
            assertEquals(
                "${palette.key} standard Press tileSurface must be Color.Transparent",
                Color.Transparent,
                stdLook.tileSurface,
            )
            assertEquals(
                "${palette.key} standard Press cardBottomRuleWidth must stay 1.dp",
                1.dp,
                stdLook.cardBottomRuleWidth,
            )

            val hcCs = buildLinkpointColorScheme(palette, press, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, press, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(press, hcCs, hcExtra, highContrast = true)
            assertEquals(
                "${palette.key} High Contrast Press tileSurface must fall back to opaque surface",
                hcCs.surface.copy(alpha = 1f),
                hcLook.tileSurface,
            )
            assertTrue(
                "${palette.key} High Contrast Press cardBottomRuleWidth (${hcLook.cardBottomRuleWidth}) must be >= 2.dp",
                hcLook.cardBottomRuleWidth >= 2.dp,
            )
        }

        // Verify non-Press layout packs preserve their opaque tileSurface behavior.
        val samplePalette = Palettes.byKey("material_design_dark")
        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.METRO, LayoutPacks.BRUTALIST, LayoutPacks.LIQUID_GLASS)) {
            val cs = buildLinkpointColorScheme(samplePalette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(samplePalette, pack, cs, highContrast = false)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
            assertTrue(
                "Non-Press pack ${pack.key} tileSurface must remain opaque",
                look.tileSurface != Color.Transparent && look.tileSurface.alpha == 1f,
            )
        }
    }
}
