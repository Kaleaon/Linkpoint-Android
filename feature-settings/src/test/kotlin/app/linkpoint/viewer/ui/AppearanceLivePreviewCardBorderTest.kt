package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceBackdropPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AppearanceLivePreviewCardBorderTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun polishedGlassInnerPreviewRoutesToFrostedInsetRimWhenGlassEnabled() {
        val palette = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED)
        val look = LookResolver.resolve(LayoutPacks.POLISHED, cs, extra)

        assertEquals(PreviewCardChrome.LIQUID_GLASS, look.previewCardChrome)

        val innerContainer = previewCardInnerContainerColor(
            useEditorialInkRules = false,
            colorScheme = cs,
            previewCardChrome = look.previewCardChrome,
            highContrast = look.highContrast,
        )
        val innerBorder = previewCardInnerBorder(
            useEditorialInkRules = false,
            previewLook = look,
            colorScheme = cs,
            glassEnabled = true,
        )
        assertNull(innerBorder)

        val policy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = look.surfaceTreatment,
            colorScheme = cs,
            glassEnabled = true,
            resolvedContainerColor = innerContainer,
            defaultBorder = look.cardBorder,
            callerBorder = innerBorder,
            useDefaultBorder = true,
            inFrostedHost = true,
            highContrast = false,
            chromeProfile = look.chromeProfile,
        )
        val rimBorder = requireNotNull(policy.surfaceBorder)
        assertEquals(1.dp, rimBorder.width)
    }

    @Test
    fun polishedGlassOffAndHighContrastEnforceControlBorderWidthAndOpaqueSurface() {
        val palette = Palettes.byKey("ink")

        // Glass disabled in standard contrast falls back to solid controlBorderWidth stroke
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED)
        val look = LookResolver.resolve(LayoutPacks.POLISHED, cs, extra)
        val glassOffBorder = requireNotNull(
            previewCardInnerBorder(
                useEditorialInkRules = false,
                previewLook = look,
                colorScheme = cs,
                glassEnabled = false,
            ),
        )
        assertEquals(look.controlBorderWidth, glassOffBorder.width)

        // High Contrast promotes inner container to opaque surfaceBright and enforces >= 2.dp border
        val hcCs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED, highContrast = true)
        val hcLook = LookResolver.resolve(LayoutPacks.POLISHED, hcCs, hcExtra, highContrast = true)

        val hcContainer = previewCardInnerContainerColor(
            useEditorialInkRules = false,
            colorScheme = hcCs,
            previewCardChrome = hcLook.previewCardChrome,
            highContrast = true,
        )
        assertEquals(hcCs.surfaceBright, hcContainer)
        assertEquals(1f, hcContainer.alpha, 0.0001f)

        for (glassEnabled in listOf(true, false)) {
            val hcBorder = requireNotNull(
                previewCardInnerBorder(
                    useEditorialInkRules = false,
                    previewLook = hcLook,
                    colorScheme = hcCs,
                    glassEnabled = glassEnabled,
                ),
            )
            assertEquals(hcLook.controlBorderWidth, hcBorder.width)
            assertTrue(
                "Expected High Contrast Polished border >= 2.dp (glassEnabled=$glassEnabled), got ${hcBorder.width}",
                hcBorder.width >= 2.dp,
            )
            val borderColor = (hcBorder.brush as SolidColor).value
            assertTrue(
                "Expected High Contrast border contrast >= 4.5:1 against opaque surfaceBright",
                ColorContrast.compositedContrastRatio(borderColor, hcContainer) >= 4.5,
            )
        }
    }

    @Test
    fun defaultLayoutUsesControlBorderWidthAndOpaqueHighContrastContainer() {
        val palette = Palettes.byKey("ink")

        val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
        val look = LookResolver.resolve(LayoutPacks.DEFAULT, cs, extra)

        assertEquals(
            cs.surfaceBright.copy(alpha = 0.85f),
            previewCardInnerContainerColor(
                useEditorialInkRules = false,
                colorScheme = cs,
                previewCardChrome = look.previewCardChrome,
            ),
        )
        val stdBorder = requireNotNull(
            previewCardInnerBorder(
                useEditorialInkRules = false,
                previewLook = look,
                colorScheme = cs,
            ),
        )
        assertEquals(look.controlBorderWidth, stdBorder.width)

        val hcCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, highContrast = true)
        val hcLook = LookResolver.resolve(LayoutPacks.DEFAULT, hcCs, hcExtra, highContrast = true)
        val hcContainer = previewCardInnerContainerColor(
            useEditorialInkRules = false,
            colorScheme = hcCs,
            previewCardChrome = hcLook.previewCardChrome,
            highContrast = true,
        )
        assertEquals(hcCs.surfaceBright, hcContainer)
        assertEquals(1f, hcContainer.alpha, 0.0001f)

        val hcBorder = requireNotNull(
            previewCardInnerBorder(
                useEditorialInkRules = false,
                previewLook = hcLook,
                colorScheme = hcCs,
            ),
        )
        assertEquals(hcLook.controlBorderWidth, hcBorder.width)
        assertTrue(hcBorder.width >= 2.dp)
        val borderColor = (hcBorder.brush as SolidColor).value
        assertTrue(ColorContrast.compositedContrastRatio(borderColor, hcContainer) >= 4.5)
    }

    @Test
    fun editorialSwissAndBrutalistInnerRulesRemainUnchanged() {
        val palette = Palettes.byKey("ink")

        val pressCs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val pressLook = LookResolver.resolve(LayoutPacks.PRESS, pressCs, buildLinkpointExtraColors(palette, LayoutPacks.PRESS))
        assertEquals(Color.Transparent, previewCardInnerContainerColor(useEditorialInkRules = true, colorScheme = pressCs))
        assertNull(previewCardInnerBorder(useEditorialInkRules = true, previewLook = pressLook, colorScheme = pressCs))

        val swissCs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
        val swissLook = LookResolver.resolve(LayoutPacks.SWISS, swissCs, buildLinkpointExtraColors(palette, LayoutPacks.SWISS))
        assertEquals(Color.Transparent, previewCardInnerContainerColor(useEditorialInkRules = true, colorScheme = swissCs))
        assertNull(previewCardInnerBorder(useEditorialInkRules = true, previewLook = swissLook, colorScheme = swissCs))

        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST))
        assertEquals(
            brutalistCs.surfaceContainer,
            previewCardInnerContainerColor(
                useEditorialInkRules = false,
                colorScheme = brutalistCs,
                previewCardChrome = brutalistLook.previewCardChrome,
            ),
        )
        val brutalistBorder = previewCardInnerBorder(
            useEditorialInkRules = false,
            previewLook = brutalistLook,
            colorScheme = brutalistCs,
        )
        assertNotNull(brutalistBorder)
        assertEquals(brutalistLook.controlBorderWidth, brutalistBorder!!.width)
    }
}
