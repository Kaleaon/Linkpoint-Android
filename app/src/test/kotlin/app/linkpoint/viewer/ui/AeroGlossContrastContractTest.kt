package app.linkpoint.viewer.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.LiquidGlassShaderSources
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.hudSurfaceColors
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM WCAG 2.2 AA contrast contract tests for Frutiger Aero and Mac Aqua
 * (`SurfaceTreatment.GLOSS`) surfaces under luminance-clamped peak specular gloss compositing
 * across all 64 canonical palettes (including `aero`, `aero_aurora`, and `aurora`).
 */
class AeroGlossContrastContractTest {

    private val glossPacks = LayoutPacks.ALL.filter {
        LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.GLOSS
    }

    @Test
    fun glossPeakClampingAndShaderUniformContractHold() {
        // Dark surfaces cap at <= 0.14; mid-tone surfaces dip to 0.02; light surfaces cap at <= 0.22
        assertEquals(ColorContrast.AERO_GLOSS_DARK_PEAK, ColorContrast.aeroGlossUpperPeak(0.0), 0.0001f)
        assertEquals(ColorContrast.AERO_GLOSS_DARK_PEAK, ColorContrast.aeroGlossUpperPeak(0.04), 0.0001f)
        assertEquals(ColorContrast.AERO_GLOSS_MID_PEAK, ColorContrast.aeroGlossUpperPeak(0.14), 0.0001f)
        assertEquals(ColorContrast.AERO_GLOSS_MID_PEAK, ColorContrast.aeroGlossUpperPeak(0.20), 0.0001f)
        assertEquals(ColorContrast.AERO_GLOSS_LIGHT_PEAK, ColorContrast.aeroGlossUpperPeak(0.50), 0.0001f)
        assertEquals(ColorContrast.AERO_GLOSS_LIGHT_PEAK, ColorContrast.aeroGlossUpperPeak(1.0), 0.0001f)

        var prevBottom = ColorContrast.aeroGlossBottomPeak(0.0)
        for (i in 0..100) {
            val lum = i / 100.0
            val upper = ColorContrast.aeroGlossUpperPeak(lum)
            val bottom = ColorContrast.aeroGlossBottomPeak(lum)
            if (lum <= 0.20) {
                assertTrue("dark/mid upperPeak must stay <= 0.14f at lum=$lum (got $upper)", upper <= 0.14f + 0.0001f)
            }
            assertTrue("upperPeak must stay in [0.02f, 0.22f] at lum=$lum (got $upper)", upper in 0.02f - 0.0001f..0.22f + 0.0001f)
            assertTrue("bottomPeak must be monotonically non-decreasing at lum=$lum", bottom >= prevBottom - 0.0001f)
            assertTrue("bottomPeak must stay <= 0.16f at lum=$lum", bottom <= 0.16f + 0.0001f)
            prevBottom = bottom
        }

        // Preserve four-uniform AGSL contract and luminance-clamped mix blending
        val agsl = LiquidGlassShaderSources.FRUTIGER_AERO_GLOSS_AGSL
        val declaredUniforms = Regex("""uniform\s+\w+\s+(\w+)\s*;""")
            .findAll(agsl)
            .map { it.groupValues[1] }
            .toList()
        assertEquals(
            "FRUTIGER_AERO_GLOSS_AGSL must preserve the exact 4-uniform contract",
            listOf("uResolution", "uBase", "uAccent", "uHighlight"),
            declaredUniforms,
        )
        assertTrue("FRUTIGER_AERO_GLOSS_AGSL must blend via mix()", agsl.contains("mix(uBase.rgb, uHighlight.rgb"))
        assertFalse(
            "FRUTIGER_AERO_GLOSS_AGSL must not use fixed 0.34 additive specular washout",
            agsl.contains("0.34") || agsl.contains("+ uHighlight.rgb"),
        )
    }

    @Test
    fun glossPackSetCoversFrutigerAeroAndMacAqua() {
        assertEquals(64, Palettes.ALL.size)
        val paletteKeys = Palettes.ALL.map { it.key }.toSet()
        assertTrue("aero palette must be present", "aero" in paletteKeys)
        assertTrue("aero_aurora palette must be present", "aero_aurora" in paletteKeys)
        assertTrue("aurora palette must be present", "aurora" in paletteKeys)

        val navChromes = glossPacks.map { it.navChrome }.toSet()
        assertEquals(
            "SurfaceTreatment.GLOSS must cover exactly FRUTIGER_AERO and MAC_AQUA",
            setOf(NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA),
            navChromes,
        )
    }

    @Test
    fun hudSurfaceColorsAndModalChromeTokensPassWcagAaUnderPeakGlossAcrossAll64Palettes() {
        val typo = Typography()
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val expectedGlossedRef = ColorContrast.aeroGlossCompositedSurface(
                    base = cs.surfaceContainerHigh,
                    highlight = extra.specularHighlight,
                )
                val tag = "${palette.key}×${pack.key}"

                // 1. hudSurfaceColors must use gloss-composited surfaceContainerHigh
                val (hudFg, hudRefBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                )
                assertEquals(
                    "$tag hudSurfaceColors refBg must equal gloss-composited surfaceContainerHigh",
                    expectedGlossedRef,
                    hudRefBg,
                )
                val hudGlossedRatio = ColorContrast.contrastRatio(hudFg, expectedGlossedRef)
                val hudBaseRatio = ColorContrast.contrastRatio(hudFg, cs.surfaceContainerHigh)
                if (hudGlossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag HUD fg vs glossed surfaceContainerHigh ${"%.2f".format(hudGlossedRatio)}:1 < 4.5:1"
                }
                if (hudBaseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag HUD fg vs base surfaceContainerHigh ${"%.2f".format(hudBaseRatio)}:1 < 4.5:1"
                }

                // 2. modalChromeTokens must use gloss-composited surfaceContainerHigh
                val modal = modalChromeTokens(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                )
                assertEquals(
                    "$tag modalChromeTokens opaqueSurfaceRef must equal gloss-composited surfaceContainerHigh",
                    expectedGlossedRef,
                    modal.opaqueSurfaceRef,
                )
                val modalTextGlossed = ColorContrast.contrastRatio(modal.contentColor, expectedGlossedRef)
                val modalTextBase = ColorContrast.contrastRatio(modal.contentColor, cs.surfaceContainerHigh)
                if (modalTextGlossed < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag modal content vs glossed ref ${"%.2f".format(modalTextGlossed)}:1 < 4.5:1"
                }
                if (modalTextBase < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag modal content vs base surfaceContainerHigh ${"%.2f".format(modalTextBase)}:1 < 4.5:1"
                }
                val modalSubtitle = ColorContrast.contrastRatio(modal.subtitleColor, modal.subtitleBackgroundRef)
                if (modalSubtitle < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag modal subtitle ${"%.2f".format(modalSubtitle)}:1 < 4.5:1"
                }
                val modalDismiss = ColorContrast.contrastRatio(modal.dismissContent, expectedGlossedRef)
                if (modalDismiss < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag modal dismiss ${"%.2f".format(modalDismiss)}:1 < 4.5:1"
                }
                val modalBorder = ColorContrast.contrastRatio(modal.borderColor, expectedGlossedRef)
                if (modalBorder < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$tag modal border ${"%.2f".format(modalBorder)}:1 < 3.0:1"
                }
                val modalDragHandle = ColorContrast.contrastRatio(modal.dragHandleColor, expectedGlossedRef)
                if (modalDragHandle < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$tag modal dragHandle ${"%.2f".format(modalDragHandle)}:1 < 3.0:1"
                }
            }
        }

        assertTrue(
            "HUD & modal gloss contrast contract failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun frutigerAeroShellTabsAndHeaderPassWcagAaUnderPeakGlossAcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val shell = resolveFrutigerAeroShellContrastColors(cs, extra.specularHighlight)

            val checks = listOf(
                "activeTab vs glossed primaryContainer" to ColorContrast.contrastRatio(shell.activeTabForeground, shell.activeTabGlossSurface),
                "activeTab vs base primaryContainer" to ColorContrast.contrastRatio(shell.activeTabForeground, cs.primaryContainer),
                "inactiveTab vs glossed surfaceContainerHigh" to ColorContrast.contrastRatio(shell.inactiveTabForeground, shell.barGlossSurface),
                "inactiveTab vs base surfaceContainerHigh" to ColorContrast.contrastRatio(shell.inactiveTabForeground, cs.surfaceContainerHigh),
                "headerTitle vs glossed surfaceContainerHigh" to ColorContrast.contrastRatio(shell.headerTitleColor, shell.barGlossSurface),
                "headerTitle vs base surfaceContainerHigh" to ColorContrast.contrastRatio(shell.headerTitleColor, cs.surfaceContainerHigh),
            )
            for ((label, ratio) in checks) {
                if (ratio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "${palette.key} $label: ${"%.2f".format(ratio)}:1 < 4.5:1"
                }
            }
        }

        assertTrue(
            "FrutigerAeroShell tab/header gloss contrast failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun glossyButtonsCardsAndThemedSurfacesPassWcagAaUnderPeakGlossAcrossAll64Palettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val tag = "${palette.key}×${pack.key}"

                // Primary & tonal buttons against both specularHighlight and surfaceContainerLowest/onSurface
                val controlHighlight = if (ColorContrast.relativeLuminance(cs.surface) > 0.35) {
                    cs.surfaceContainerLowest
                } else {
                    cs.onSurface
                }

                for ((highlightName, hl) in listOf("specular" to extra.specularHighlight, "control" to controlHighlight)) {
                    val glossPrimary = ColorContrast.aeroGlossCompositedSurface(look.primaryButtonContainer, hl)
                    val primaryFg = ColorContrast.bestOnGlossedColor(
                        base = look.primaryButtonContainer,
                        highlight = hl,
                        preferred = look.primaryButtonContent,
                        alternate = cs.onSurface,
                        minRatio = ColorContrast.WCAG_AA_TEXT,
                    )
                    val primaryGlossedRatio = ColorContrast.contrastRatio(primaryFg, glossPrimary)
                    val primaryBaseRatio = ColorContrast.contrastRatio(primaryFg, look.primaryButtonContainer)
                    if (primaryGlossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag primaryButton($highlightName) vs glossed ${"%.2f".format(primaryGlossedRatio)}:1 < 4.5:1"
                    }
                    if (primaryBaseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag primaryButton($highlightName) vs base ${"%.2f".format(primaryBaseRatio)}:1 < 4.5:1"
                    }

                    val glossTonal = ColorContrast.aeroGlossCompositedSurface(look.tonalButtonContainer, hl)
                    val tonalFg = ColorContrast.bestOnGlossedColor(
                        base = look.tonalButtonContainer,
                        highlight = hl,
                        preferred = look.tonalButtonContent,
                        alternate = cs.onSurface,
                        minRatio = ColorContrast.WCAG_AA_TEXT,
                    )
                    val tonalGlossedRatio = ColorContrast.contrastRatio(tonalFg, glossTonal)
                    val tonalBaseRatio = ColorContrast.contrastRatio(tonalFg, look.tonalButtonContainer)
                    if (tonalGlossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag tonalButton($highlightName) vs glossed ${"%.2f".format(tonalGlossedRatio)}:1 < 4.5:1"
                    }
                    if (tonalBaseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag tonalButton($highlightName) vs base ${"%.2f".format(tonalBaseRatio)}:1 < 4.5:1"
                    }
                }

                // LookResolver card content & card border under peak gloss
                val glossCard = ColorContrast.aeroGlossCompositedSurface(look.cardContrastSurface, extra.specularHighlight)
                val cardRatio = ColorContrast.contrastRatio(look.cardContentColor, glossCard)
                if (cardRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag cardContent vs glossed card ${"%.2f".format(cardRatio)}:1 < 4.5:1"
                }

                // ThemedSurface across all roles under peak gloss
                for (role in ThemedSurfaceRole.entries) {
                    val style = resolveThemedSurfaceStyle(look = look, colorScheme = cs, role = role)
                    val baseBg = if (style.containerColor == Color.Transparent) {
                        cs.surface
                    } else {
                        style.containerColor.copy(alpha = 1f)
                    }
                    val glossSurface = ColorContrast.aeroGlossCompositedSurface(baseBg, controlHighlight)
                    val roleGlossedRatio = ColorContrast.contrastRatio(style.contentColor, glossSurface)
                    val roleBaseRatio = ColorContrast.contrastRatio(style.contentColor, baseBg)
                    if (roleGlossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag ThemedSurface($role) vs glossed ${"%.2f".format(roleGlossedRatio)}:1 < 4.5:1"
                    }
                    if (roleBaseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag ThemedSurface($role) vs base ${"%.2f".format(roleBaseRatio)}:1 < 4.5:1"
                    }
                }
            }
        }

        assertTrue(
            "Glossy buttons/cards/surfaces WCAG AA contrast failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
