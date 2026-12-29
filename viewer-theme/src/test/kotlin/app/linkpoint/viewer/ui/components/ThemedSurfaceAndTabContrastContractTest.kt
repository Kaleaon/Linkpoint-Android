package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM 64-palette contract tests for [resolveThemedSurfaceStyle] and [resolveThemedTabColors]
 * verifying [ResolvedLook.textFloor] / [ResolvedLook.chromeFloor] enforcement in both standard and
 * high-contrast modes plus single-pass Frutiger Aero gloss ownership.
 */
class ThemedSurfaceAndTabContrastContractTest {

    @Test
    fun resolveThemedSurfaceStyleHonorsLookTextFloorAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val packs = listOf(LayoutPacks.DEFAULT, LayoutPacks.FRUTIGER_AERO, LayoutPacks.LIQUID_GLASS, LayoutPacks.METRO)
        val nonCardRoles = listOf(
            ThemedSurfaceRole.VIEWPORT_OVERLAY,
            ThemedSurfaceRole.PANEL,
            ThemedSurfaceRole.TILE,
            ThemedSurfaceRole.BADGE,
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in packs) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val expectedFloor = look.textFloor
                    val tag = "${palette.key}×${pack.key}(hc=$highContrast)"

                    for (role in nonCardRoles) {
                        val style = resolveThemedSurfaceStyle(look = look, colorScheme = cs, role = role)
                        val contrastBg = when {
                            style.containerColor == Color.Transparent -> cs.surface
                            style.containerColor.alpha < 1f -> style.containerColor.compositeOver(cs.surface)
                            else -> style.containerColor
                        }
                        val ratio = ColorContrast.contrastRatio(style.contentColor, contrastBg)
                        if (ratio < expectedFloor - epsilon) {
                            failures += "$tag role=$role ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }

                    for ((label, customContainer) in listOf(
                        "primaryContainer" to cs.primaryContainer,
                        "surfaceContainerHigh" to cs.surfaceContainerHigh,
                    )) {
                        val style = resolveThemedSurfaceStyle(
                            look = look,
                            colorScheme = cs,
                            role = ThemedSurfaceRole.CARD,
                            containerColor = customContainer,
                            allowNeutralCardFillNormalization = false,
                        )
                        val contrastBg = if (style.containerColor.alpha < 1f) {
                            style.containerColor.compositeOver(cs.surface)
                        } else {
                            style.containerColor
                        }
                        val ratio = ColorContrast.contrastRatio(style.contentColor, contrastBg)
                        if (ratio < expectedFloor - epsilon) {
                            failures += "$tag customCard($label) ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "resolveThemedSurfaceStyle look.textFloor failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedTabColorsHonorsLookFloorsAndSinglePassAeroGlossAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack, cs)
            val highlight = ColorContrast.specularHighlightFor(cs, extra)

            // Standard Aero mode (4.5:1 text, 3.0:1 chrome)
            val stdLook = LookResolver.resolve(aeroPack, cs, extra, highContrast = false)
            val stdRow = resolveThemedTabRowStyle(look = stdLook, colorScheme = cs)
            val glossedRow = ColorContrast.aeroGlossCompositedSurface(stdRow.containerColor, highlight)
            val glossedSelected = ColorContrast.aeroGlossCompositedSurface(cs.primaryContainer, highlight)

            val nested = resolveThemedTabColors(
                look = stdLook,
                colorScheme = cs,
                selectedContentColor = stdRow.contentColor,
                unselectedContentColor = cs.onSurfaceVariant,
                tabRowContainerColor = stdRow.containerColor,
                selectedContainerColor = cs.primaryContainer,
                inAeroGlossHost = true,
                specularHighlight = highlight,
                selected = true,
                enabled = true,
            )
            assertFalse("${palette.key} nested selected tab must not apply second gloss", nested.applyAeroTabGloss)
            assertNotNull("${palette.key} nested selected tab must supply active tint", nested.selectedAeroTintColor)
            assertNotNull("${palette.key} nested selected tab must supply active rim", nested.selectedAeroRimColor)

            val nestedSelRatio = ColorContrast.contrastRatio(nested.selectedContentColor, cs.primaryContainer)
            val nestedUnselBase = ColorContrast.contrastRatio(nested.unselectedContentColor, stdRow.containerColor)
            val nestedUnselGloss = ColorContrast.contrastRatio(nested.unselectedContentColor, glossedRow)
            if (nestedSelRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                failures += "${palette.key} std nested selected ${"%.2f".format(nestedSelRatio)}:1 < 4.5:1"
            }
            if (nestedUnselBase < ColorContrast.WCAG_AA_TEXT - epsilon || nestedUnselGloss < ColorContrast.WCAG_AA_TEXT - epsilon) {
                failures += "${palette.key} std custom unselected (${"%.2f".format(nestedUnselBase)}:1 / ${"%.2f".format(nestedUnselGloss)}:1) < 4.5:1"
            }

            val standalone = resolveThemedTabColors(
                look = stdLook,
                colorScheme = cs,
                selectedContentColor = stdRow.contentColor,
                unselectedContentColor = cs.onSurfaceVariant,
                tabRowContainerColor = Color.Transparent,
                selectedContainerColor = cs.primaryContainer,
                inAeroGlossHost = false,
                specularHighlight = highlight,
                selected = true,
                enabled = true,
            )
            assertTrue("${palette.key} standalone selected tab must apply Aero gloss", standalone.applyAeroTabGloss)
            assertNull("${palette.key} standalone selected tab must not apply non-gloss tint", standalone.selectedAeroTintColor)
            val standaloneSelGloss = ColorContrast.contrastRatio(standalone.selectedContentColor, glossedSelected)
            if (standaloneSelGloss < ColorContrast.WCAG_AA_TEXT - epsilon) {
                failures += "${palette.key} std standalone selected gloss ${"%.2f".format(standaloneSelGloss)}:1 < 4.5:1"
            }

            // High-contrast mode (7.0:1 text, gloss downgraded to STANDARD)
            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            val hcRow = resolveThemedTabRowStyle(look = hcLook, colorScheme = hcCs)
            val hcTab = resolveThemedTabColors(
                look = hcLook,
                colorScheme = hcCs,
                selectedContentColor = hcCs.onSurface,
                unselectedContentColor = hcCs.onSurfaceVariant,
                tabRowContainerColor = hcRow.containerColor,
                selectedContainerColor = hcCs.primaryContainer,
                inAeroGlossHost = false,
                specularHighlight = ColorContrast.specularHighlightFor(hcCs, hcExtra),
                selected = true,
                enabled = true,
            )
            assertFalse("${palette.key} hc tab must not apply gloss", hcTab.applyAeroTabGloss)
            assertNull("${palette.key} hc tab must not apply Aero tint", hcTab.selectedAeroTintColor)
            val hcSelRatio = ColorContrast.contrastRatio(hcTab.selectedContentColor, hcRow.containerColor)
            val hcUnselRatio = ColorContrast.contrastRatio(hcTab.unselectedContentColor, hcRow.containerColor)
            if (hcSelRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                failures += "${palette.key} hc selected ${"%.2f".format(hcSelRatio)}:1 < 7.0:1"
            }
            if (hcUnselRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                failures += "${palette.key} hc custom unselected ${"%.2f".format(hcUnselRatio)}:1 < 7.0:1"
            }
        }

        assertTrue(
            "resolveThemedTabColors failures (${failures.size}):\n" + failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
