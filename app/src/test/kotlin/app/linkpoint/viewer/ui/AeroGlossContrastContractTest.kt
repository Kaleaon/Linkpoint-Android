package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.HudChipBorderColorRole
import app.linkpoint.viewer.theme.HudChipInactiveColorRole
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.ui.components.LiquidGlassShaderSources
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.calibrateThemedButtonColors
import app.linkpoint.viewer.ui.components.calibrateThemedIconButtonColors
import app.linkpoint.viewer.ui.components.hudChipActiveBorderColor
import app.linkpoint.viewer.ui.components.hudChipBorder
import app.linkpoint.viewer.ui.components.hudChipBorderColor
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.hudSurfaceColors
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlContentColor
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroOuterRimColor
import app.linkpoint.viewer.ui.components.resolveGlossedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveHudChipBorderPolicy
import app.linkpoint.viewer.ui.components.resolveHudChipGlossCornerRadii
import app.linkpoint.viewer.ui.components.resolveHudOverlayBadgeColors
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderBorderColor
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderColors
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderShape
import app.linkpoint.viewer.ui.components.resolveThemedAccordionHeaderSurfaceContainerColor
import app.linkpoint.viewer.ui.components.resolveThemedButtonGlossStyle
import app.linkpoint.viewer.ui.components.resolveThemedCardSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedFilledTonalIconButtonColors
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceBackdropPolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveThemedTabColors
import app.linkpoint.viewer.ui.components.resolveThemedTabRowStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertTrue(
            "FRUTIGER_AERO_GLOSS_AGSL must return premultiplied RGBA matching Skia SRC_OVER rules",
            agsl.contains("return half4(clamp(rgb, 0.0, 1.0) * uBase.a, uBase.a);"),
        )
        assertFalse(
            "FRUTIGER_AERO_GLOSS_AGSL must not return unpremultiplied RGBA",
            agsl.contains("return half4(clamp(rgb, 0.0, 1.0), uBase.a);"),
        )
    }

    @Test
    fun glossPackSetCoversFrutigerAero() {
        assertEquals(64, Palettes.ALL.size)
        val paletteKeys = Palettes.ALL.map { it.key }.toSet()
        assertTrue("aero palette must be present", "aero" in paletteKeys)
        assertTrue("aero_aurora palette must be present", "aero_aurora" in paletteKeys)
        assertTrue("aurora palette must be present", "aurora" in paletteKeys)

        val navChromes = glossPacks.map { it.navChrome }.toSet()
        assertEquals(
            "SurfaceTreatment.GLOSS must cover FRUTIGER_AERO",
            setOf(NavChrome.FRUTIGER_AERO),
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
                val modalHeaderSubtitleGlossed = ColorContrast.contrastRatio(
                    modal.panelStyle.headerSubtitleColor,
                    expectedGlossedRef,
                )
                val modalHeaderSubtitleBase = ColorContrast.contrastRatio(
                    modal.panelStyle.headerSubtitleColor,
                    cs.surfaceContainerHigh,
                )
                if (modalHeaderSubtitleGlossed < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag modal headerSubtitle vs glossed ref ${"%.2f".format(modalHeaderSubtitleGlossed)}:1 < 4.5:1"
                }
                if (modalHeaderSubtitleBase < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag modal headerSubtitle vs base surfaceContainerHigh ${"%.2f".format(modalHeaderSubtitleBase)}:1 < 4.5:1"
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
        assertEquals(
            "Frutiger Aero pack must declare 0.96sp header letter spacing",
            0.96f,
            aeroPack.headerLetterSpacing,
            0.0001f,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val shell = resolveFrutigerAeroShellContrastColors(cs, extra.specularHighlight)

            val standardTextChecks = listOf(
                "activeTab vs glossed primaryContainer" to ColorContrast.contrastRatio(shell.activeTabForeground, shell.activeTabGlossSurface),
                "activeTab vs base primaryContainer" to ColorContrast.contrastRatio(shell.activeTabForeground, cs.primaryContainer),
                "inactiveTab vs glossed surfaceContainerHigh" to ColorContrast.contrastRatio(shell.inactiveTabForeground, shell.barGlossSurface),
                "inactiveTab vs base surfaceContainerHigh" to ColorContrast.contrastRatio(shell.inactiveTabForeground, cs.surfaceContainerHigh),
                "headerTitle vs glossed surfaceContainerHigh" to ColorContrast.contrastRatio(shell.headerTitleColor, shell.barGlossSurface),
                "headerTitle vs base surfaceContainerHigh" to ColorContrast.contrastRatio(shell.headerTitleColor, cs.surfaceContainerHigh),
                "headerSubtitle vs glossed surfaceContainerHigh" to ColorContrast.contrastRatio(shell.headerSubtitleColor, shell.barGlossSurface),
                "headerSubtitle vs base surfaceContainerHigh" to ColorContrast.contrastRatio(shell.headerSubtitleColor, cs.surfaceContainerHigh),
            )
            for ((label, ratio) in standardTextChecks) {
                if (ratio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "${palette.key} [std] $label: ${"%.2f".format(ratio)}:1 < 4.5:1"
                }
            }

            val standardChromeChecks = listOf(
                "activeDockUnderline vs glossed primaryContainer" to ColorContrast.contrastRatio(shell.activeDockUnderlineColor, shell.activeTabGlossSurface),
                "activeDockUnderline vs base primaryContainer" to ColorContrast.contrastRatio(shell.activeDockUnderlineColor, cs.primaryContainer),
                "headerIconTint vs glossed surfaceContainerHigh" to ColorContrast.contrastRatio(shell.headerIconTint, shell.barGlossSurface),
                "headerIconTint vs base surfaceContainerHigh" to ColorContrast.contrastRatio(shell.headerIconTint, cs.surfaceContainerHigh),
                "railDivider vs glossed surfaceContainerHigh" to ColorContrast.contrastRatio(shell.railDividerColor, shell.barGlossSurface),
                "railDivider vs base surfaceContainerHigh" to ColorContrast.contrastRatio(shell.railDividerColor, cs.surfaceContainerHigh),
            )
            for ((label, ratio) in standardChromeChecks) {
                if (ratio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "${palette.key} [std] $label: ${"%.2f".format(ratio)}:1 < 3.0:1"
                }
            }

            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            assertEquals(
                "${palette.key} high-contrast must downgrade SurfaceTreatment.GLOSS to STANDARD",
                SurfaceTreatment.STANDARD,
                hcLook.surfaceTreatment,
            )
            val hcEffectiveGlass = hcLook.surfaceTreatment == SurfaceTreatment.GLOSS
            assertFalse("${palette.key} high-contrast effectiveGlassEnabled must be false", hcEffectiveGlass)
            val hcBarBase = resolveFrutigerAeroChromeBase(hcCs.surfaceContainerHigh, 0.88f, hcEffectiveGlass)
            val hcActiveTabBase = resolveFrutigerAeroChromeBase(hcCs.primaryContainer, 0.86f, hcEffectiveGlass)
            assertEquals(
                "${palette.key} high-contrast bar chrome base must collapse to opaque",
                1f,
                hcBarBase.alpha,
                0.0001f,
            )
            assertEquals(
                "${palette.key} high-contrast active tab base must collapse to opaque",
                1f,
                hcActiveTabBase.alpha,
                0.0001f,
            )

            val hcShell = resolveFrutigerAeroShellContrastColors(
                colorScheme = hcCs,
                specularHighlight = hcExtra.specularHighlight,
                minTextContrast = hcLook.textFloor,
                minChromeContrast = hcLook.chromeFloor,
            )
            // High-contrast mode downgrades GLOSS -> STANDARD (no specular gloss pass), verifying >= 7.0:1 against opaque base
            val hcTextChecks = listOf(
                "activeTab vs base primaryContainer" to ColorContrast.contrastRatio(hcShell.activeTabForeground, hcCs.primaryContainer),
                "inactiveTab vs base surfaceContainerHigh" to ColorContrast.contrastRatio(hcShell.inactiveTabForeground, hcCs.surfaceContainerHigh),
                "headerTitle vs base surfaceContainerHigh" to ColorContrast.contrastRatio(hcShell.headerTitleColor, hcCs.surfaceContainerHigh),
                "headerSubtitle vs base surfaceContainerHigh" to ColorContrast.contrastRatio(hcShell.headerSubtitleColor, hcCs.surfaceContainerHigh),
            )
            for ((label, ratio) in hcTextChecks) {
                if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - 0.01) {
                    failures += "${palette.key} [hc] $label: ${"%.2f".format(ratio)}:1 < 7.0:1"
                }
            }

            val hcGlossColors = resolveFrutigerAeroGlossColors(hcCs, hcExtra)
            val hcBarOuterRim = resolveFrutigerAeroOuterRimColor(
                base = hcBarBase,
                accent = hcGlossColors.accent,
                minRatio = hcLook.chromeFloor,
            )
            val hcActiveTabOuterRim = resolveFrutigerAeroOuterRimColor(
                base = hcActiveTabBase,
                accent = hcGlossColors.accent,
                minRatio = hcLook.chromeFloor,
            )
            val hcChromeChecks = listOf(
                "activeDockUnderline vs base primaryContainer" to ColorContrast.contrastRatio(hcShell.activeDockUnderlineColor, hcCs.primaryContainer),
                "headerIconTint vs base surfaceContainerHigh" to ColorContrast.contrastRatio(hcShell.headerIconTint, hcCs.surfaceContainerHigh),
                "railDivider vs base surfaceContainerHigh" to ColorContrast.contrastRatio(hcShell.railDividerColor, hcCs.surfaceContainerHigh),
                "barOuterRim vs base surfaceContainerHigh" to ColorContrast.contrastRatio(hcBarOuterRim, hcBarBase),
                "activeTabOuterRim vs base primaryContainer" to ColorContrast.contrastRatio(hcActiveTabOuterRim, hcActiveTabBase),
            )
            for ((label, ratio) in hcChromeChecks) {
                if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME - 0.01) {
                    failures += "${palette.key} [hc] $label: ${"%.2f".format(ratio)}:1 < 4.5:1"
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

                // Exercise live resolveFrutigerAeroGlossColors(cs) directly instead of a local proxy
                val liveGloss = resolveFrutigerAeroGlossColors(cs)
                assertEquals("$tag accent must bind cs.secondary", cs.secondary, liveGloss.accent)
                assertEquals(
                    "$tag highlight must match ColorContrast.specularHighlightFor(cs)",
                    ColorContrast.specularHighlightFor(cs),
                    liveGloss.highlight,
                )
                if (ColorContrast.relativeLuminance(cs.surface) > 0.35) {
                    assertTrue(
                        "$tag light palette gloss highlight must stay bright and never invert to dark onSurface",
                        liveGloss.highlight != cs.onSurface &&
                            ColorContrast.relativeLuminance(liveGloss.highlight) > ColorContrast.relativeLuminance(cs.onSurface),
                    )
                }

                // Verify outer rim contrast contract holds against full opaque gloss envelope
                val outerRim = resolveFrutigerAeroOuterRimColor(
                    base = look.cardContrastSurface,
                    accent = liveGloss.accent,
                    highlight = liveGloss.highlight,
                )
                val cardEnvelope = ColorContrast.aeroGlossCompositeEnvelope(
                    base = look.cardContrastSurface,
                    highlight = liveGloss.highlight,
                    alpha = 1f,
                )
                for (surface in cardEnvelope) {
                    val outerRimRatio = ColorContrast.contrastRatio(outerRim, surface)
                    if (outerRimRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                        failures += "$tag outerRim vs cardEnvelope ${"%.2f".format(outerRimRatio)}:1 < 3.0:1"
                        break
                    }
                }

                // Verify cardBorder, panelBorder, and viewportOverlayBorder against gloss envelopes
                val specularCardEnvelope = ColorContrast.aeroGlossCompositeEnvelope(
                    base = look.cardContrastSurface,
                    highlight = ColorContrast.specularHighlightFor(cs, extra),
                    alpha = 1f,
                )
                val cardBorderColor = (look.cardBorder?.brush as? SolidColor)?.value
                if (cardBorderColor != null) {
                    val minCardBorderRatio = specularCardEnvelope.minOf {
                        ColorContrast.contrastRatio(cardBorderColor, it)
                    }
                    if (minCardBorderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                        failures += "$tag cardBorder vs glossCardEnvelope ${"%.2f".format(minCardBorderRatio)}:1 < 3.0:1"
                    }
                }
                val panelEnvelope = ColorContrast.aeroGlossCompositeEnvelope(
                    base = look.panelSurface,
                    highlight = ColorContrast.specularHighlightFor(cs, extra),
                    alpha = look.panelSurface.alpha,
                )
                val panelBorderColor = (look.panelBorder?.brush as? SolidColor)?.value
                if (panelBorderColor == null) {
                    failures += "$tag panelBorder must be non-null SolidColor for GLOSS"
                } else {
                    val minPanelBorderRatio = panelEnvelope.minOf {
                        ColorContrast.contrastRatio(panelBorderColor, it)
                    }
                    if (minPanelBorderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                        failures += "$tag panelBorder vs panelEnvelope ${"%.2f".format(minPanelBorderRatio)}:1 < 3.0:1"
                    }
                }
                val viewportOverlayBorderColor = (look.viewportOverlayBorder?.brush as? SolidColor)?.value
                if (viewportOverlayBorderColor == null) {
                    failures += "$tag viewportOverlayBorder must be non-null SolidColor for GLOSS"
                } else {
                    val minOverlayBorderRatio = panelEnvelope.minOf {
                        ColorContrast.contrastRatio(viewportOverlayBorderColor, it)
                    }
                    if (minOverlayBorderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                        failures += "$tag viewportOverlayBorder vs panelEnvelope ${"%.2f".format(minOverlayBorderRatio)}:1 < 3.0:1"
                    }
                }

                // Primary & tonal buttons against live shader highlight and extra.specularHighlight
                for ((highlightName, hl) in listOf("live" to liveGloss.highlight, "specular" to extra.specularHighlight)) {
                    val glossPrimary = ColorContrast.aeroGlossCompositedSurface(look.primaryButtonContainer, hl)
                    val primaryGlossedRatio = ColorContrast.contrastRatio(look.primaryButtonContent, glossPrimary)
                    val primaryBaseRatio = ColorContrast.contrastRatio(look.primaryButtonContent, look.primaryButtonContainer)
                    if (primaryGlossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag primaryButton($highlightName) vs glossed ${"%.2f".format(primaryGlossedRatio)}:1 < 4.5:1"
                    }
                    if (primaryBaseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag primaryButton($highlightName) vs base ${"%.2f".format(primaryBaseRatio)}:1 < 4.5:1"
                    }

                    val glossTonal = ColorContrast.aeroGlossCompositedSurface(look.tonalButtonContainer, hl)
                    val tonalGlossedRatio = ColorContrast.contrastRatio(look.tonalButtonContent, glossTonal)
                    val tonalBaseRatio = ColorContrast.contrastRatio(look.tonalButtonContent, look.tonalButtonContainer)
                    if (tonalGlossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag tonalButton($highlightName) vs glossed ${"%.2f".format(tonalGlossedRatio)}:1 < 4.5:1"
                    }
                    if (tonalBaseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag tonalButton($highlightName) vs base ${"%.2f".format(tonalBaseRatio)}:1 < 4.5:1"
                    }
                }

                // Outlined buttons, text buttons, chips, and segmented controls under live gloss compositing
                val glossCard = ColorContrast.aeroGlossCompositedSurface(look.cardContrastSurface, liveGloss.highlight)
                val glossSurface = ColorContrast.aeroGlossCompositedSurface(cs.surface, liveGloss.highlight)
                val outlinedBorderGlossed = ColorContrast.contrastRatio(look.outlinedButtonBorder, glossCard)
                val outlinedBorderBase = ColorContrast.contrastRatio(look.outlinedButtonBorder, look.cardContrastSurface)
                if (outlinedBorderGlossed < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$tag outlinedButtonBorder vs glossed card ${"%.2f".format(outlinedBorderGlossed)}:1 < 3.0:1"
                }
                if (outlinedBorderBase < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$tag outlinedButtonBorder vs base card ${"%.2f".format(outlinedBorderBase)}:1 < 3.0:1"
                }
                val outlinedFgGlossed = ColorContrast.contrastRatio(look.outlinedButtonContent, glossCard)
                val outlinedFgBase = ColorContrast.contrastRatio(look.outlinedButtonContent, look.cardContrastSurface)
                if (outlinedFgGlossed < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag outlinedButtonContent vs glossed card ${"%.2f".format(outlinedFgGlossed)}:1 < 4.5:1"
                }
                if (outlinedFgBase < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag outlinedButtonContent vs base card ${"%.2f".format(outlinedFgBase)}:1 < 4.5:1"
                }
                val textBtnCardGlossed = ColorContrast.contrastRatio(look.textButtonContent, glossCard)
                val textBtnCardBase = ColorContrast.contrastRatio(look.textButtonContent, look.cardContrastSurface)
                val textBtnSurfGlossed = ColorContrast.contrastRatio(look.textButtonContent, glossSurface)
                val textBtnSurfBase = ColorContrast.contrastRatio(look.textButtonContent, cs.surface)
                if (textBtnCardGlossed < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag textButtonContent vs glossed card ${"%.2f".format(textBtnCardGlossed)}:1 < 4.5:1"
                }
                if (textBtnCardBase < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag textButtonContent vs base card ${"%.2f".format(textBtnCardBase)}:1 < 4.5:1"
                }
                if (textBtnSurfGlossed < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag textButtonContent vs glossed surface ${"%.2f".format(textBtnSurfGlossed)}:1 < 4.5:1"
                }
                if (textBtnSurfBase < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag textButtonContent vs base surface ${"%.2f".format(textBtnSurfBase)}:1 < 4.5:1"
                }

                val glossChipActive = ColorContrast.aeroGlossCompositedSurface(look.chipActiveContainer, liveGloss.highlight)
                val chipActiveGlossed = ColorContrast.contrastRatio(look.chipActiveContent, glossChipActive)
                val chipActiveBase = ColorContrast.contrastRatio(look.chipActiveContent, look.chipActiveContainer)
                if (chipActiveGlossed < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag chipActiveContent vs glossed ${"%.2f".format(chipActiveGlossed)}:1 < 4.5:1"
                }
                if (chipActiveBase < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag chipActiveContent vs base ${"%.2f".format(chipActiveBase)}:1 < 4.5:1"
                }

                val glossChipInactive = ColorContrast.aeroGlossCompositedSurface(look.chipInactiveContainer, liveGloss.highlight)
                val chipInactiveGlossed = ColorContrast.contrastRatio(look.chipInactiveContent, glossChipInactive)
                val chipInactiveBase = ColorContrast.contrastRatio(look.chipInactiveContent, look.chipInactiveContainer)
                if (chipInactiveGlossed < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag chipInactiveContent vs glossed ${"%.2f".format(chipInactiveGlossed)}:1 < 4.5:1"
                }
                if (chipInactiveBase < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag chipInactiveContent vs base ${"%.2f".format(chipInactiveBase)}:1 < 4.5:1"
                }
                val chipBorderGlossed = ColorContrast.contrastRatio(look.chipBorderColor, glossChipInactive)
                val chipBorderBase = ColorContrast.contrastRatio(look.chipBorderColor, look.chipInactiveContainer)
                if (chipBorderGlossed < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$tag chipBorder vs glossed ${"%.2f".format(chipBorderGlossed)}:1 < 3.0:1"
                }
                if (chipBorderBase < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$tag chipBorder vs base ${"%.2f".format(chipBorderBase)}:1 < 3.0:1"
                }

                val segActiveRefBg = if (look.segActiveContainer == Color.Transparent) cs.surface else look.segActiveContainer
                val glossSegActive = ColorContrast.aeroGlossCompositedSurface(segActiveRefBg, liveGloss.highlight)
                val segActiveGlossed = ColorContrast.contrastRatio(look.segActiveContent, glossSegActive)
                val segActiveBase = ColorContrast.contrastRatio(look.segActiveContent, segActiveRefBg)
                if (segActiveGlossed < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag segActiveContent vs glossed ${"%.2f".format(segActiveGlossed)}:1 < 4.5:1"
                }
                if (segActiveBase < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag segActiveContent vs base ${"%.2f".format(segActiveBase)}:1 < 4.5:1"
                }

                val segInactiveRefBg = if (look.segInactiveContainer == Color.Transparent) cs.surface else look.segInactiveContainer
                val glossSegInactive = ColorContrast.aeroGlossCompositedSurface(segInactiveRefBg, liveGloss.highlight)
                val segInactiveGlossed = ColorContrast.contrastRatio(look.segInactiveContent, glossSegInactive)
                val segInactiveBase = ColorContrast.contrastRatio(look.segInactiveContent, segInactiveRefBg)
                if (segInactiveGlossed < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag segInactiveContent vs glossed ${"%.2f".format(segInactiveGlossed)}:1 < 4.5:1"
                }
                if (segInactiveBase < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag segInactiveContent vs base ${"%.2f".format(segInactiveBase)}:1 < 4.5:1"
                }

                // LookResolver card content under peak gloss
                val cardRatio = ColorContrast.contrastRatio(look.cardContentColor, glossCard)
                if (cardRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag cardContent vs glossed card ${"%.2f".format(cardRatio)}:1 < 4.5:1"
                }

                // ThemedSurface across all roles under live peak gloss
                for (role in ThemedSurfaceRole.entries) {
                    val style = resolveThemedSurfaceStyle(look = look, colorScheme = cs, role = role)
                    val baseBg = if (style.containerColor == Color.Transparent) {
                        cs.surface
                    } else {
                        style.containerColor.copy(alpha = 1f)
                    }
                    val glossRoleSurface = ColorContrast.aeroGlossCompositedSurface(baseBg, liveGloss.highlight)
                    val roleGlossedRatio = ColorContrast.contrastRatio(style.contentColor, glossRoleSurface)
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

    @Test
    fun desktopAeroBarsAndTaskbarControlsPassWcagAaAcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val gloss = resolveFrutigerAeroGlossColors(cs, extra)

            if (ColorContrast.relativeLuminance(cs.surface) > 0.35) {
                assertTrue(
                    "${palette.key} desktop Aero bar highlight must stay bright and never use dark onSurface",
                    gloss.highlight != cs.onSurface &&
                        ColorContrast.relativeLuminance(gloss.highlight) > ColorContrast.relativeLuminance(cs.onSurface),
                )
            }

            // DesktopMenuBar & DesktopTaskbar gloss contrast colors
            val barContrast = resolveFrutigerAeroShellContrastColors(cs, gloss.highlight)
            val barChecks = listOf(
                "barHeader vs glossed" to ColorContrast.contrastRatio(barContrast.headerTitleColor, barContrast.barGlossSurface),
                "barHeader vs base" to ColorContrast.contrastRatio(barContrast.headerTitleColor, cs.surfaceContainerHigh),
                "barSecondary vs glossed" to ColorContrast.contrastRatio(barContrast.inactiveTabForeground, barContrast.barGlossSurface),
                "barSecondary vs base" to ColorContrast.contrastRatio(barContrast.inactiveTabForeground, cs.surfaceContainerHigh),
                "menuExpanded vs glossed" to ColorContrast.contrastRatio(barContrast.activeTabForeground, barContrast.activeTabGlossSurface),
                "menuExpanded vs base" to ColorContrast.contrastRatio(barContrast.activeTabForeground, cs.primaryContainer),
            )
            for ((label, ratio) in barChecks) {
                if (ratio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "${palette.key} $label: ${"%.2f".format(ratio)}:1 < 4.5:1"
                }
            }

            // DesktopTaskbarWindowPill (focused, unfocused, minimized) & DesktopTaskbarToggleButton (active, inactive)
            val controlStates = listOf(
                Triple("pillFocused", cs.primaryContainer, cs.onPrimaryContainer to cs.onSurface),
                Triple("pillUnfocused", cs.surfaceContainerHigh, cs.onSurface to cs.onBackground),
                Triple("pillMinimized", cs.surfaceContainerLow, cs.onSurfaceVariant to cs.onSurface),
                Triple("toggleActive", cs.primaryContainer, cs.onPrimaryContainer to cs.onSurface),
                Triple("toggleInactive", cs.surfaceContainerHigh, cs.onSurface to cs.onBackground),
            )
            val standardLook = LookResolver.resolve(aeroPack, cs, extra, highContrast = false)
            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val highContrastLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            val hcControlStates = listOf(
                Triple("pillFocused", hcCs.primaryContainer, hcCs.onPrimaryContainer to hcCs.onSurface),
                Triple("pillUnfocused", hcCs.surfaceContainerHigh, hcCs.onSurface to hcCs.onBackground),
                Triple("pillMinimized", hcCs.surfaceContainerLow, hcCs.onSurfaceVariant to hcCs.onSurface),
                Triple("toggleActive", hcCs.primaryContainer, hcCs.onPrimaryContainer to hcCs.onSurface),
                Triple("toggleInactive", hcCs.surfaceContainerHigh, hcCs.onSurface to hcCs.onBackground),
            )
            for ((stateName, container, fgPair) in controlStates) {
                val contentColor = resolveDesktopTaskbarControlContentColor(
                    containerColor = container,
                    preferredContentColor = fgPair.first,
                    alternateContentColor = fgPair.second,
                    colorScheme = cs,
                    extra = extra,
                    applyGlossTreatment = true,
                    minRatio = standardLook.textFloor,
                )
                val glossedContainer = ColorContrast.aeroGlossCompositedSurface(container, gloss.highlight)
                val glossedRatio = ColorContrast.contrastRatio(contentColor, glossedContainer)
                val baseRatio = ColorContrast.contrastRatio(contentColor, container)
                if (glossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "${palette.key} $stateName vs glossed: ${"%.2f".format(glossedRatio)}:1 < 4.5:1"
                }
                if (baseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "${palette.key} $stateName vs base: ${"%.2f".format(baseRatio)}:1 < 4.5:1"
                }
            }
            for ((stateName, container, fgPair) in hcControlStates) {
                // High-contrast mode downgrades GLOSS -> STANDARD (applyGlossTreatment = false) and enforces 7.0:1
                val hcContentColor = resolveDesktopTaskbarControlContentColor(
                    containerColor = container,
                    preferredContentColor = fgPair.first,
                    alternateContentColor = fgPair.second,
                    colorScheme = hcCs,
                    extra = hcExtra,
                    applyGlossTreatment = false,
                    minRatio = highContrastLook.textFloor,
                )
                val hcBaseRatio = ColorContrast.contrastRatio(hcContentColor, container)
                if (hcBaseRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - 0.01) {
                    failures += "${palette.key} $stateName highContrast vs base: ${"%.2f".format(hcBaseRatio)}:1 < 7.0:1"
                }
            }
        }

        assertTrue(
            "Desktop Aero bar & taskbar control WCAG AA contrast failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun canvasHudOverlaysPassWcagAaAndOpaqueFallbackAcrossAll64PalettesUnderFrutigerAero() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val look = LookResolver.resolve(aeroPack, cs, extra)
            val tag = "${palette.key}×${aeroPack.key}"

            for (glassEnabled in listOf(true, false)) {
                val modeTag = "$tag(glass=$glassEnabled)"

                // 1. ViewportHoverTooltipOverlay frame style
                val tooltipStyle = resolveViewportHoverTooltipFrameStyle(
                    layout = aeroPack,
                    look = look,
                    colorScheme = cs,
                    extraColors = extra,
                    glassEnabled = glassEnabled,
                )
                assertTrue("$modeTag tooltip must enable Aero gloss", tooltipStyle.useAeroGloss)
                if (!glassEnabled) {
                    assertEquals("$modeTag tooltip opaque fallback alpha", 1f, tooltipStyle.fillColor.alpha, 0.0001f)
                }
                val tooltipGlossed = ColorContrast.aeroGlossCompositedSurface(
                    tooltipStyle.fillColor,
                    tooltipStyle.aeroHighlight,
                )
                val tooltipBaseRatio = ColorContrast.contrastRatio(tooltipStyle.textColor, tooltipStyle.fillColor.copy(alpha = 1f))
                val tooltipGlossedRatio = ColorContrast.contrastRatio(tooltipStyle.textColor, tooltipGlossed)
                val tooltipBorderRatio = ColorContrast.contrastRatio(tooltipStyle.borderColor, tooltipStyle.fillColor.copy(alpha = 1f))
                if (tooltipBaseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$modeTag tooltip text vs base ${"%.2f".format(tooltipBaseRatio)}:1 < 4.5:1"
                }
                if (tooltipGlossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$modeTag tooltip text vs glossed ${"%.2f".format(tooltipGlossedRatio)}:1 < 4.5:1"
                }
                if (tooltipBorderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$modeTag tooltip border ${"%.2f".format(tooltipBorderRatio)}:1 < 3.0:1"
                }

                // 2. ProjectedWorldLabelOverlay frame style + nameplate text
                val labelStyle = resolveProjectedWorldLabelFrameStyle(
                    layout = aeroPack,
                    look = look,
                    colorScheme = cs,
                    extraColors = extra,
                    glassEnabled = glassEnabled,
                )
                assertTrue("$modeTag projected label must enable Aero gloss", labelStyle.useAeroGloss)
                if (!glassEnabled) {
                    assertEquals("$modeTag nameplate opaque fallback alpha", 1f, labelStyle.nameplateFill.alpha, 0.0001f)
                    assertEquals("$modeTag hover pill opaque fallback alpha", 1f, labelStyle.hoverFill.alpha, 0.0001f)
                }
                val labelBorderRatio = ColorContrast.contrastRatio(
                    labelStyle.borderColor,
                    labelStyle.nameplateFill.copy(alpha = 1f),
                )
                if (labelBorderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$modeTag nameplate border ${"%.2f".format(labelBorderRatio)}:1 < 3.0:1"
                }
                val nameplateText = resolveNameplateTextColor(
                    rawColor = cs.onSurface,
                    pillFill = labelStyle.nameplateFill,
                    aeroHighlight = labelStyle.aeroHighlight,
                )
                val nameplateBgBlack = ColorContrast.compositeOver(labelStyle.nameplateFill, Color.Black)
                val nameplateBgWhite = ColorContrast.compositeOver(labelStyle.nameplateFill, Color.White)
                val nameplateGlossedBlack = ColorContrast.aeroGlossCompositedSurface(nameplateBgBlack, labelStyle.aeroHighlight)
                val nameplateGlossedWhite = ColorContrast.aeroGlossCompositedSurface(nameplateBgWhite, labelStyle.aeroHighlight)
                for ((bgName, bg) in listOf(
                    "baseBlack" to nameplateBgBlack,
                    "baseWhite" to nameplateBgWhite,
                    "glossedBlack" to nameplateGlossedBlack,
                    "glossedWhite" to nameplateGlossedWhite,
                )) {
                    val ratio = ColorContrast.contrastRatio(nameplateText, bg)
                    if (ratio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$modeTag nameplate text vs $bgName ${"%.2f".format(ratio)}:1 < 4.5:1"
                    }
                }

                // 3. WorldRadialPieMenu slice colors
                val pieColors = resolveRadialPieSliceColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    glassEnabled = glassEnabled,
                )
                if (!glassEnabled) {
                    assertEquals("$modeTag pie active opaque fallback", 1f, pieColors.activeFill.alpha, 0.0001f)
                    assertEquals("$modeTag pie inactive opaque fallback", 1f, pieColors.inactiveFill.alpha, 0.0001f)
                    assertEquals("$modeTag pie disabled opaque fallback", 1f, pieColors.disabledFill.alpha, 0.0001f)
                }
                val pieGloss = resolveFrutigerAeroGlossColors(cs, extra)
                val activeGlossed = ColorContrast.aeroGlossCompositedSurface(pieColors.activeFill, pieGloss.highlight)
                val inactiveGlossed = ColorContrast.aeroGlossCompositedSurface(pieColors.inactiveFill, pieGloss.highlight)
                val pieTextChecks = listOf(
                    "pieActive vs base" to ColorContrast.contrastRatio(pieColors.activeText, pieColors.activeFill.copy(alpha = 1f)),
                    "pieActive vs glossed" to ColorContrast.contrastRatio(pieColors.activeText, activeGlossed),
                    "pieInactive vs base" to ColorContrast.contrastRatio(pieColors.inactiveText, pieColors.inactiveFill.copy(alpha = 1f)),
                    "pieInactive vs glossed" to ColorContrast.contrastRatio(pieColors.inactiveText, inactiveGlossed),
                )
                for ((name, ratio) in pieTextChecks) {
                    if (ratio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$modeTag $name ${"%.2f".format(ratio)}:1 < 4.5:1"
                    }
                }
                val pieRimChecks = listOf(
                    "pieActiveStroke" to ColorContrast.contrastRatio(pieColors.activeStroke, pieColors.activeFill.copy(alpha = 1f)),
                    "pieInactiveStroke" to ColorContrast.contrastRatio(pieColors.inactiveStroke, pieColors.inactiveFill.copy(alpha = 1f)),
                )
                for ((name, ratio) in pieRimChecks) {
                    if (ratio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                        failures += "$modeTag $name ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                // 4. VirtualTouchJoystick opaque fallback & halo contrast
                val joystickColors = resolveJoystickContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    isPressed = false,
                    isRunDetent = false,
                    opaqueBaseFill = !glassEnabled,
                )
                if (!glassEnabled) {
                    assertEquals("$modeTag joystick opaque fallback", 1f, joystickColors.baseFill.alpha, 0.0001f)
                }
                val joystickHaloRatio = ColorContrast.contrastRatio(joystickColors.outerBorder, joystickColors.outerHalo)
                if (joystickHaloRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$modeTag joystick outerBorder vs outerHalo ${"%.2f".format(joystickHaloRatio)}:1 < 3.0:1"
                }
            }

            // 5. SoundRadarOverlay Aero ring & cardinal tick contrast
            val radarColors = resolveSoundRadarContrastColors(cs, extra)
            val radarHalo = radarColors.aeroTickHalo.copy(alpha = 1f)
            val radarChecks = listOf(
                "radar aeroFrontTick" to ColorContrast.contrastRatio(radarColors.aeroFrontTick, radarHalo),
                "radar aeroSideTick" to ColorContrast.contrastRatio(radarColors.aeroSideTick, radarHalo),
                "radar aeroRingRim" to ColorContrast.contrastRatio(radarColors.aeroRingRim, radarHalo),
            )
            for ((name, ratio) in radarChecks) {
                if (ratio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "$tag $name ${"%.2f".format(ratio)}:1 < 3.0:1"
                }
            }
        }

        assertTrue(
            "Canvas HUD overlay Aero gloss WCAG AA contrast failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun all171AeroPalettePairsPassWcagAaForRawCanonicalAndRuntimeResolvedTokens() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val targetKeys = listOf("aero", "aero_aurora", "aurora")
        val rawFailures = mutableListOf<String>()
        val runtimeFailures = mutableListOf<String>()
        var rawChecked = 0
        var runtimeChecked = 0

        fun auditPaletteSet(
            tag: String,
            highlight: Color,
            accent: Color,
            surfaces: List<Pair<String, Color>>,
            foregrounds: List<Triple<String, Color, Double>>,
            containerPairs: List<Triple<String, Color, Color>>,
            failures: MutableList<String>,
        ): Int {
            var checked = 0
            for ((fgName, fgColor, minRatio) in foregrounds) {
                for ((surfName, surfColor) in surfaces) {
                    val surfLum = ColorContrast.relativeLuminance(surfColor)
                    val upperSurface = ColorContrast.aeroGlossCompositedSurface(surfColor, highlight)
                    val bottomSurface = ColorContrast.blend(
                        surfColor,
                        accent,
                        ColorContrast.aeroGlossBottomPeak(surfLum),
                    )
                    for ((mode, bgColor) in listOf("base" to surfColor, "upper" to upperSurface, "bottom" to bottomSurface)) {
                        checked += 1
                        val ratio = ColorContrast.contrastRatio(fgColor, bgColor)
                        if (ratio < minRatio) {
                            failures += "$tag $fgName on $surfName.$mode: ${"%.2f".format(ratio)}:1 < $minRatio:1"
                        }
                    }
                }
            }
            for ((pairName, fgColor, containerColor) in containerPairs) {
                checked += 1
                val containerLum = ColorContrast.relativeLuminance(containerColor)
                val upperContainer = ColorContrast.aeroGlossCompositedSurface(containerColor, highlight)
                val bottomContainer = ColorContrast.blend(
                    containerColor,
                    accent,
                    ColorContrast.aeroGlossBottomPeak(containerLum),
                )
                for ((mode, bgColor) in listOf("base" to containerColor, "upper" to upperContainer, "bottom" to bottomContainer)) {
                    val ratio = ColorContrast.contrastRatio(fgColor, bgColor)
                    if (ratio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag $pairName.$mode: ${"%.2f".format(ratio)}:1 < 4.5:1"
                    }
                }
            }
            return checked
        }

        for (key in targetKeys) {
            val palette = Palettes.byKey(key)
            assertEquals("Expected canonical palette '$key'", key, palette.key)
            fun rawColor(token: String): Color = Color(palette.c.getValue(token))

            val rawInk = rawColor("ink")
            val rawHighlight = if (palette.light) {
                ColorContrast.blend(Color.White, rawInk, 0.18f)
            } else {
                ColorContrast.blend(rawInk, Color.White, 0.65f)
            }
            val rawSec = rawColor("sec")
            rawChecked += auditPaletteSet(
                tag = "raw:$key",
                highlight = rawHighlight,
                accent = rawSec,
                surfaces = listOf(
                    "bg" to rawColor("bg"),
                    "surf" to rawColor("surf"),
                    "surf2" to rawColor("surf2"),
                ),
                foregrounds = listOf(
                    Triple("ink", rawInk, ColorContrast.WCAG_AA_TEXT),
                    Triple("ink2", rawColor("ink2"), ColorContrast.WCAG_AA_TEXT),
                    Triple("muted", rawColor("muted"), ColorContrast.WCAG_AA_TEXT),
                    Triple("pri", rawColor("pri"), ColorContrast.WCAG_AA_TEXT),
                    Triple("sec", rawSec, ColorContrast.WCAG_AA_TEXT),
                    Triple("outv", rawColor("outv"), ColorContrast.WCAG_AA_CHROME),
                ),
                containerPairs = listOf(
                    Triple("onpri/pri", rawColor("onpri"), rawColor("pri")),
                    Triple("onsec/sec", rawColor("onsec"), rawSec),
                    Triple("onpriC/priC", rawColor("onpriC"), rawColor("priC")),
                ),
                failures = rawFailures,
            )

            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack, cs)
            val runtimeHighlight = ColorContrast.specularHighlightFor(cs, extra)
            runtimeChecked += auditPaletteSet(
                tag = "runtime:$key",
                highlight = runtimeHighlight,
                accent = cs.secondary,
                surfaces = listOf(
                    "bg" to cs.background,
                    "surf" to cs.surface,
                    "surf2" to cs.surfaceContainerHigh,
                ),
                foregrounds = listOf(
                    Triple("onSurface", cs.onSurface, ColorContrast.WCAG_AA_TEXT),
                    Triple("onSurfaceVariant", cs.onSurfaceVariant, ColorContrast.WCAG_AA_TEXT),
                    Triple("mutedOnSurface", extra.mutedOnSurface, ColorContrast.WCAG_AA_TEXT),
                    Triple("primary", cs.primary, ColorContrast.WCAG_AA_TEXT),
                    Triple("secondary", cs.secondary, ColorContrast.WCAG_AA_TEXT),
                    Triple("outlineVariant", cs.outlineVariant, ColorContrast.WCAG_AA_CHROME),
                ),
                containerPairs = listOf(
                    Triple("onPrimary/primary", cs.onPrimary, cs.primary),
                    Triple("onSecondary/secondary", cs.onSecondary, cs.secondary),
                    Triple("onPrimaryContainer/primaryContainer", cs.onPrimaryContainer, cs.primaryContainer),
                ),
                failures = runtimeFailures,
            )
        }

        assertEquals("Raw Aero contrast audit must cover all 171 pairs (3 palettes × 57 pairs)", 171, rawChecked)
        assertEquals("Runtime Aero contrast audit must cover all 171 pairs (3 palettes × 57 pairs)", 171, runtimeChecked)
        assertTrue(
            "Raw canonical Aero WCAG AA contrast failures:\n" + rawFailures.joinToString("\n"),
            rawFailures.isEmpty(),
        )
        assertTrue(
            "Runtime-resolved Aero WCAG AA contrast failures:\n" + runtimeFailures.joinToString("\n"),
            runtimeFailures.isEmpty(),
        )
    }

    @Test
    fun buttonAndSurfaceGlossHelpersUnifySpecularHighlightAndClampTopEdgeAlpha() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra)
                val expectedHighlight = ColorContrast.specularHighlightFor(cs, extra)
                val expectedSchemeHighlight = ColorContrast.specularHighlightFor(cs)
                val tag = "${palette.key}×${pack.key}"

                assertEquals(
                    "$tag specularHighlightFor(cs, extra) must align with specularHighlightFor(cs)",
                    expectedSchemeHighlight,
                    expectedHighlight,
                )

                for (glossBase in listOf(look.primaryButtonContainer, look.tonalButtonContainer, cs.surfaceContainerHigh)) {
                    val baseLum = ColorContrast.relativeLuminance(glossBase)
                    val upperPeak = ColorContrast.aeroGlossUpperPeak(baseLum)

                    val enabledGloss = resolveThemedButtonGlossStyle(
                        glossBase = glossBase,
                        colorScheme = cs,
                        extra = extra,
                        glassEnabled = true,
                    )
                    val disabledGloss = resolveThemedButtonGlossStyle(
                        glossBase = glossBase,
                        colorScheme = cs,
                        extra = extra,
                        glassEnabled = false,
                    )

                    assertEquals("$tag button gloss highlight (glass=true)", expectedHighlight, enabledGloss.highlightColor)
                    assertEquals("$tag button gloss highlight (glass=false)", expectedHighlight, disabledGloss.highlightColor)
                    assertEquals("$tag button sheenPeak (glass=true)", upperPeak, enabledGloss.sheenPeak, 0.0001f)
                    assertEquals("$tag button sheenPeak (glass=false)", upperPeak * 0.75f, disabledGloss.sheenPeak, 0.0001f)
                    assertEquals(
                        "$tag button topEdgeAlpha must scale from aeroGlossUpperPeak (glass=true)",
                        (upperPeak * 1.8f).coerceAtMost(ColorContrast.AERO_GLOSS_LIGHT_PEAK * 1.8f),
                        enabledGloss.topEdgeAlpha,
                        0.0001f,
                    )
                    assertEquals(
                        "$tag button topEdgeAlpha must scale from aeroGlossUpperPeak (glass=false)",
                        (upperPeak * 0.75f * 1.8f).coerceAtMost(ColorContrast.AERO_GLOSS_LIGHT_PEAK * 1.8f),
                        disabledGloss.topEdgeAlpha,
                        0.0001f,
                    )
                    assertTrue(
                        "$tag topEdgeAlpha must stay below fixed 0.42f washout cap (got ${enabledGloss.topEdgeAlpha})",
                        enabledGloss.topEdgeAlpha < 0.40f,
                    )
                    assertTrue(
                        "$tag glass-disabled topEdgeAlpha must be strictly lower than glass-enabled",
                        disabledGloss.topEdgeAlpha < enabledGloss.topEdgeAlpha,
                    )
                }

                // Calibrated filled buttons must pass >= 4.5:1 against both base and specularHighlightFor glossed surface
                for ((variant, container, preferredFg) in listOf(
                    Triple(ThemedButtonVariant.PRIMARY, look.primaryButtonContainer, look.primaryButtonContent),
                    Triple(ThemedButtonVariant.TONAL, look.tonalButtonContainer, look.tonalButtonContent),
                )) {
                    val calibrated = calibrateThemedButtonColors(
                        colors = ButtonColors(
                            containerColor = container,
                            contentColor = preferredFg,
                            disabledContainerColor = Color.Unspecified,
                            disabledContentColor = Color.Unspecified,
                        ),
                        variant = variant,
                        look = look,
                        colorScheme = cs,
                    )
                    val glossed = ColorContrast.aeroGlossCompositedSurface(container, expectedSchemeHighlight)
                    val glossedRatio = ColorContrast.contrastRatio(calibrated.contentColor, glossed)
                    val baseRatio = ColorContrast.contrastRatio(calibrated.contentColor, container)
                    if (glossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag calibrateThemedButtonColors($variant) vs glossed ${"%.2f".format(glossedRatio)}:1 < 4.5:1"
                    }
                    if (baseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag calibrateThemedButtonColors($variant) vs base ${"%.2f".format(baseRatio)}:1 < 4.5:1"
                    }
                }

                // resolveThemedSurfaceStyle must match bestOnGlossedColor with ColorContrast.specularHighlightFor(cs)
                for (role in ThemedSurfaceRole.entries) {
                    val style = resolveThemedSurfaceStyle(look = look, colorScheme = cs, role = role)
                    if (style.containerColor != Color.Transparent) {
                        val baseBg = style.containerColor.copy(alpha = 1f)
                        val expectedContent = ColorContrast.bestOnGlossedColor(
                            base = baseBg,
                            highlight = expectedSchemeHighlight,
                            preferred = if (role == ThemedSurfaceRole.CARD) look.cardContentColor else cs.onSurface,
                            alternate = cs.onBackground,
                            minRatio = ColorContrast.WCAG_AA_TEXT,
                        )
                        assertEquals(
                            "$tag resolveThemedSurfaceStyle($role) must evaluate gloss contrast with specularHighlightFor",
                            expectedContent,
                            style.contentColor,
                        )
                    }
                }
            }
        }

        assertTrue(
            "Unified button/surface gloss highlight contract failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun glossTabRowAndFilledTonalIconButtonPassWcagAaAcrossAll64Palettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra)
                val highlight = ColorContrast.specularHighlightFor(cs, extra)
                val tag = "${palette.key}×${pack.key}"

                // 1. resolveThemedTabRowStyle
                val tabRowStyle = resolveThemedTabRowStyle(look)
                val tabBase = tabRowStyle.containerColor.copy(alpha = 1f)
                val tabGlossed = ColorContrast.aeroGlossCompositedSurface(tabBase, highlight)
                val tabChecks = listOf(
                    Triple("tabRow.content vs base", tabRowStyle.contentColor, tabBase to ColorContrast.WCAG_AA_TEXT),
                    Triple("tabRow.content vs glossed", tabRowStyle.contentColor, tabGlossed to ColorContrast.WCAG_AA_TEXT),
                    Triple("tabRow.unselected vs base", tabRowStyle.unselectedContentColor, tabBase to ColorContrast.WCAG_AA_TEXT),
                    Triple("tabRow.unselected vs glossed", tabRowStyle.unselectedContentColor, tabGlossed to ColorContrast.WCAG_AA_TEXT),
                    Triple("tabRow.divider vs base", tabRowStyle.dividerColor, tabBase to ColorContrast.WCAG_AA_CHROME),
                    Triple("tabRow.divider vs glossed", tabRowStyle.dividerColor, tabGlossed to ColorContrast.WCAG_AA_CHROME),
                )
                for ((label, fg, bgAndMin) in tabChecks) {
                    val ratio = ColorContrast.contrastRatio(fg, bgAndMin.first)
                    if (ratio < bgAndMin.second - 0.01) {
                        failures += "$tag $label ${"%.2f".format(ratio)}:1 < ${bgAndMin.second}:1"
                    }
                }

                // 2. resolveThemedFilledTonalIconButtonColors (default tonal icon button)
                val defaultTonal = resolveThemedFilledTonalIconButtonColors(look, cs)
                val defaultTonalBase = defaultTonal.containerColor.copy(alpha = 1f)
                val defaultTonalGlossed = ColorContrast.aeroGlossCompositedSurface(defaultTonalBase, highlight)
                val defaultTonalBaseRatio = ColorContrast.contrastRatio(defaultTonal.contentColor, defaultTonalBase)
                val defaultTonalGlossedRatio = ColorContrast.contrastRatio(defaultTonal.contentColor, defaultTonalGlossed)
                if (defaultTonalBaseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag defaultTonalIconButton vs base ${"%.2f".format(defaultTonalBaseRatio)}:1 < 4.5:1"
                }
                if (defaultTonalGlossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag defaultTonalIconButton vs glossed ${"%.2f".format(defaultTonalGlossedRatio)}:1 < 4.5:1"
                }

                // 3. calibrateThemedIconButtonColors (custom filled tonal icon buttons)
                for ((name, container, content) in listOf(
                    Triple("primaryContainer", cs.primaryContainer, cs.onPrimaryContainer),
                    Triple("errorContainer", cs.errorContainer, cs.onErrorContainer),
                    Triple("secondaryContainer", cs.secondaryContainer, cs.onSecondaryContainer),
                )) {
                    val calibrated = calibrateThemedIconButtonColors(
                        colors = IconButtonColors(
                            containerColor = container,
                            contentColor = content,
                            disabledContainerColor = Color.Unspecified,
                            disabledContentColor = Color.Unspecified,
                        ),
                        isFilledTonal = true,
                        look = look,
                        colorScheme = cs,
                    )
                    val customBase = calibrated.containerColor.copy(alpha = 1f)
                    val customGlossed = ColorContrast.aeroGlossCompositedSurface(customBase, highlight)
                    val customBaseRatio = ColorContrast.contrastRatio(calibrated.contentColor, customBase)
                    val customGlossedRatio = ColorContrast.contrastRatio(calibrated.contentColor, customGlossed)
                    if (customBaseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag calibrateThemedIconButtonColors($name) vs base ${"%.2f".format(customBaseRatio)}:1 < 4.5:1"
                    }
                    if (customGlossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag calibrateThemedIconButtonColors($name) vs glossed ${"%.2f".format(customGlossedRatio)}:1 < 4.5:1"
                    }
                }
            }
        }

        assertTrue(
            "Gloss tab row & filled tonal icon button WCAG AA contrast failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun aeroLoginHeaderSnackbarAndLoginCardPolicyPassWcagAaAndZeroShadowAcrossAll64Palettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val highlight = ColorContrast.specularHighlightFor(cs)
                val tag = "${palette.key}×${pack.key}"

                // 1. LoginHeaderStyle.FRUTIGER_AERO_GLOSS label must pass >= 4.5:1 against raw & glossed primaryContainer
                val headerLabelColor = resolveAeroLoginHeaderLabelColor(cs)
                val glossedHeaderBg = ColorContrast.aeroGlossCompositedSurface(cs.primaryContainer, highlight)
                val headerBaseRatio = ColorContrast.contrastRatio(headerLabelColor, cs.primaryContainer)
                val headerGlossedRatio = ColorContrast.contrastRatio(headerLabelColor, glossedHeaderBg)
                if (headerBaseRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag login header vs base primaryContainer ${"%.2f".format(headerBaseRatio)}:1 < 4.5:1"
                }
                if (headerGlossedRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures += "$tag login header vs glossed primaryContainer ${"%.2f".format(headerGlossedRatio)}:1 < 4.5:1"
                }

                // 2. LinkpointSnackbarStyle under GLOSS must pass >= 4.5:1 for content/action and >= 3.0:1 for border
                val snackbar = resolveLinkpointSnackbarStyle(look, cs)
                val glossedSnackbarBg = ColorContrast.aeroGlossCompositedSurface(snackbar.containerColor, highlight)
                for ((bgName, bg) in listOf("base" to snackbar.containerColor, "glossed" to glossedSnackbarBg)) {
                    val contentRatio = ColorContrast.contrastRatio(snackbar.contentColor, bg)
                    if (contentRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag snackbar content vs $bgName ${"%.2f".format(contentRatio)}:1 < 4.5:1"
                    }
                    val actionRatio = ColorContrast.contrastRatio(snackbar.actionContentColor, bg)
                    if (actionRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag snackbar action vs $bgName ${"%.2f".format(actionRatio)}:1 < 4.5:1"
                    }
                    val borderColor = (snackbar.border?.brush as? SolidColor)?.value
                    if (borderColor != null) {
                        val borderRatio = ColorContrast.contrastRatio(borderColor, bg)
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag snackbar border vs $bgName ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                        }
                    }
                }

                // 3. CardStyle.GLOSS login card routed through ThemedSurface zeroes elevation when glassEnabled=true
                val (_, glassOnPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.CARD,
                    shape = look.cardShape,
                    containerColor = cs.surfaceContainerHigh,
                    contentColor = look.cardContentColor,
                    border = null,
                    useDefaultBorder = false,
                    shadowElevation = look.cardElevation,
                )
                assertTrue("$tag CardStyle.GLOSS glassEnabled=true must use shader backdrop", glassOnPolicy.useShaderBackdrop)
                assertEquals("$tag CardStyle.GLOSS glassEnabled=true tonalElevation", 0.dp, glassOnPolicy.tonalElevation)
                assertEquals("$tag CardStyle.GLOSS glassEnabled=true shadowElevation", 0.dp, glassOnPolicy.shadowElevation)

                val (_, glassOffPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    shape = look.cardShape,
                    containerColor = cs.surfaceContainerHigh,
                    contentColor = look.cardContentColor,
                    border = look.cardBorder,
                    useDefaultBorder = false,
                    shadowElevation = look.cardElevation,
                )
                assertFalse("$tag CardStyle.GLOSS glassEnabled=false must not use shader backdrop", glassOffPolicy.useShaderBackdrop)
                assertEquals("$tag CardStyle.GLOSS glassEnabled=false shadowElevation", look.cardElevation, glassOffPolicy.shadowElevation)
            }
        }

        assertTrue(
            "Aero login header/snackbar gloss contrast contract failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun frutigerAeroHudChipRolesContrastAndSingleBorderHoldAcrossAll64Palettes() {
        val aeroChrome = LookResolver.hudChipChromeFor(NavChrome.FRUTIGER_AERO)
        assertEquals(
            "FRUTIGER_AERO must map inactive HUD chips to GLOSS_ON_SURFACE_ON_CONTAINER_HIGH",
            HudChipInactiveColorRole.GLOSS_ON_SURFACE_ON_CONTAINER_HIGH,
            aeroChrome.inactiveColorRole,
        )
        assertEquals(
            "FRUTIGER_AERO must map HUD chip borders to GLOSS_ACCENT_WHEN_ACTIVE",
            HudChipBorderColorRole.GLOSS_ACCENT_WHEN_ACTIVE,
            aeroChrome.borderColorRole,
        )
        assertEquals(2.dp, aeroChrome.activeCueThickness)

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val highlight = ColorContrast.specularHighlightFor(cs, extra)
                val glossedInactiveBg = ColorContrast.aeroGlossCompositedSurface(cs.surfaceContainerHigh, highlight)
                val accents = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "error" to cs.error,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                    "info" to extra.info,
                    "badge" to extra.badge,
                )

                for (glassEnabled in listOf(true, false)) {
                    for (passExtra in listOf(extra, null)) {
                        val extraTag = if (passExtra != null) "extra" else "nullExtra"
                        val tag = "${palette.key}×${pack.key}(glass=$glassEnabled,$extraTag)"

                        // Inactive foreground contrast against raw & glossed surfaceContainerHigh
                        val (inactiveFg, inactiveBg) = hudChipColors(
                            active = false,
                            accent = cs.primary,
                            navChrome = pack.navChrome,
                            colorScheme = cs,
                            extra = passExtra,
                            glassEnabled = glassEnabled,
                        )
                        assertEquals("$tag inactive bg must be surfaceContainerHigh", cs.surfaceContainerHigh, inactiveBg)
                        val inactiveRawRatio = ColorContrast.contrastRatio(inactiveFg, cs.surfaceContainerHigh)
                        val inactiveGlossRatio = ColorContrast.contrastRatio(inactiveFg, glossedInactiveBg)
                        if (inactiveRawRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag inactive fg vs raw ${"%.2f".format(inactiveRawRatio)}:1 < 4.5:1"
                        }
                        if (inactiveGlossRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag inactive fg vs glossed ${"%.2f".format(inactiveGlossRatio)}:1 < 4.5:1"
                        }

                        // Inactive border contrast against raw surfaces & glossed surfaceContainerHigh
                        val inactiveBorderColor = hudChipBorderColor(
                            active = false,
                            accent = cs.primary,
                            navChrome = pack.navChrome,
                            colorScheme = cs,
                            extra = passExtra,
                            glassEnabled = glassEnabled,
                        )
                        for ((surfName, surf) in listOf(
                            "background" to cs.background,
                            "surface" to cs.surface,
                            "surfaceContainerHigh" to cs.surfaceContainerHigh,
                            "glossedSurfaceContainerHigh" to glossedInactiveBg,
                        )) {
                            val ratio = ColorContrast.contrastRatio(inactiveBorderColor, surf)
                            if (ratio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                                failures += "$tag inactive border vs $surfName ${"%.2f".format(ratio)}:1 < 3.0:1"
                            }
                        }

                        // Single-border policy: FRUTIGER_AERO owns its border via Modifier.themedBorder
                        val inactiveStroke = hudChipBorder(
                            showStatefulActiveCue = false,
                            navChrome = pack.navChrome,
                            resolvedLook = look,
                            chipBorderColor = inactiveBorderColor,
                            activeCueColor = inactiveBorderColor,
                        )
                        val inactivePolicy = resolveHudChipBorderPolicy(pack, isActive = false, effectiveBorder = inactiveStroke)
                        if (inactivePolicy.modifierBorder == null) {
                            failures += "$tag inactive policy must keep modifierBorder as single border owner"
                        }

                        for ((accentName, accent) in accents) {
                            val opaqueAccent = accent.copy(alpha = 1f)
                            val glossedAccent = ColorContrast.aeroGlossCompositedSurface(opaqueAccent, highlight)

                            val (activeFg, activeBg) = hudChipColors(
                                active = true,
                                accent = accent,
                                navChrome = pack.navChrome,
                                colorScheme = cs,
                                extra = passExtra,
                                glassEnabled = glassEnabled,
                            )
                            assertEquals("$tag/$accentName active bg must be opaque accent", opaqueAccent, activeBg)
                            val activeRawRatio = ColorContrast.contrastRatio(activeFg, opaqueAccent)
                            val activeGlossRatio = ColorContrast.contrastRatio(activeFg, glossedAccent)
                            if (activeRawRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                                failures += "$tag/$accentName active fg vs raw ${"%.2f".format(activeRawRatio)}:1 < 4.5:1"
                            }
                            if (activeGlossRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                                failures += "$tag/$accentName active fg vs glossed ${"%.2f".format(activeGlossRatio)}:1 < 4.5:1"
                            }

                            val activeCue = hudChipActiveBorderColor(
                                accent = accent,
                                navChrome = pack.navChrome,
                                colorScheme = cs,
                                extra = passExtra,
                            )
                            val cueRawRatio = ColorContrast.contrastRatio(activeCue, opaqueAccent)
                            val cueGlossRatio = ColorContrast.contrastRatio(activeCue, glossedAccent)
                            if (cueRawRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                                failures += "$tag/$accentName activeCue vs raw ${"%.2f".format(cueRawRatio)}:1 < 4.5:1"
                            }
                            if (cueGlossRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                                failures += "$tag/$accentName activeCue vs glossed ${"%.2f".format(cueGlossRatio)}:1 < 4.5:1"
                            }

                            val activeBorderColor = hudChipBorderColor(
                                active = true,
                                accent = accent,
                                navChrome = pack.navChrome,
                                colorScheme = cs,
                                extra = passExtra,
                                glassEnabled = glassEnabled,
                            )
                            val activeBorderRawRatio = ColorContrast.contrastRatio(activeBorderColor, opaqueAccent)
                            val activeBorderGlossRatio = ColorContrast.contrastRatio(activeBorderColor, glossedAccent)
                            if (activeBorderRawRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                                failures += "$tag/$accentName active border vs raw ${"%.2f".format(activeBorderRawRatio)}:1 < 3.0:1"
                            }
                            if (activeBorderGlossRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                                failures += "$tag/$accentName active border vs glossed ${"%.2f".format(activeBorderGlossRatio)}:1 < 3.0:1"
                            }

                            val activeStroke = hudChipBorder(
                                showStatefulActiveCue = true,
                                navChrome = pack.navChrome,
                                resolvedLook = look,
                                chipBorderColor = activeBorderColor,
                                activeCueColor = activeCue,
                            )
                            val activePolicy = resolveHudChipBorderPolicy(pack, isActive = true, effectiveBorder = activeStroke)
                            if (activePolicy.modifierBorder == null) {
                                failures += "$tag/$accentName active policy must keep modifierBorder as single border owner"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Frutiger Aero HUD chip gloss contrast contract failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveHudChipGlossCornerRadiiDerivesExactCornersFromResolvedShape() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val palette = Palettes.ALL.first { it.key == "aero" }
        val cs = buildLinkpointColorScheme(palette, aeroPack)
        val extra = buildLinkpointExtraColors(palette, aeroPack)
        val look = LookResolver.resolve(aeroPack, cs, extra)

        assertEquals(
            SurfaceCornerRadii.Zero,
            resolveHudChipGlossCornerRadii(aeroPack, RectangleShape),
        )
        assertEquals(
            SurfaceCornerRadii(topStart = 12.dp, topEnd = 6.dp, bottomEnd = 0.dp, bottomStart = 8.dp),
            resolveHudChipGlossCornerRadii(
                aeroPack,
                RoundedCornerShape(topStart = 12.dp, topEnd = 6.dp, bottomEnd = 0.dp, bottomStart = 8.dp),
            ),
        )
        val circleRadii = resolveHudChipGlossCornerRadii(aeroPack, CircleShape)
        assertTrue(
            "CircleShape must derive pill-sized corner radii (>= 400.dp, got $circleRadii)",
            circleRadii.topStart >= 400.dp &&
                circleRadii.topEnd >= 400.dp &&
                circleRadii.bottomEnd >= 400.dp &&
                circleRadii.bottomStart >= 400.dp,
        )

        val desktopButtonShape = resolveDesktopCameraHudButtonShape(aeroPack, look.desktopAdaptation.cameraHud)
        val desktopRadii = resolveHudChipGlossCornerRadii(aeroPack, desktopButtonShape)
        assertEquals(
            "DesktopCameraHud buttonShape must derive exact corner radii instead of hardcoded 24.dp",
            SurfaceCornerRadii.all(look.desktopAdaptation.cameraHud.buttonRadius),
            desktopRadii,
        )
    }

    @Test
    fun frutigerAeroStartOrbPassesWcagAaUnderCalibratedGlossAcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            assertEquals(
                "${palette.key} high-contrast Start orb must downgrade SurfaceTreatment.GLOSS to STANDARD",
                SurfaceTreatment.STANDARD,
                hcLook.surfaceTreatment,
            )

            for (selected in listOf(true, false)) {
                for (glassEnabled in listOf(true, false)) {
                    val tag = "${palette.key}(selected=$selected,glass=$glassEnabled)"
                    val orb = resolveFrutigerAeroStartOrbColors(
                        colorScheme = cs,
                        specularHighlight = extra.specularHighlight,
                        selected = selected,
                        glassEnabled = glassEnabled,
                    )

                    if (orb.glossWeights.upperPeak !in 0.02f - 0.0001f..0.22f + 0.0001f) {
                        failures += "$tag upperPeak=${orb.glossWeights.upperPeak} out of [0.02, 0.22]"
                    }
                    if (!glassEnabled) {
                        assertEquals("$tag opaque fallback orbCoreColor alpha", 1f, orb.orbCoreColor.alpha, 0.0001f)
                        assertEquals("$tag opaque fallback effectiveBase alpha", 1f, orb.glossWeights.effectiveBase.alpha, 0.0001f)
                    }

                    val envelope = ColorContrast.aeroGlossCompositeEnvelope(
                        base = orb.glossWeights.effectiveBase,
                        highlight = orb.orbHighlight,
                        alpha = orb.glossWeights.effectiveBase.alpha,
                    )
                    val minIconRatio = envelope.minOf { ColorContrast.contrastRatio(orb.iconTint, it) }
                    val minRimRatio = envelope.minOf { ColorContrast.contrastRatio(orb.glossWeights.outerRimColor, it) }

                    if (minIconRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                        failures += "$tag iconTint vs aeroGlossCompositeEnvelope ${"%.2f".format(minIconRatio)}:1 < 4.5:1"
                    }
                    if (minRimRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                        failures += "$tag outerRimColor vs aeroGlossCompositeEnvelope ${"%.2f".format(minRimRatio)}:1 < 3.0:1"
                    }
                }

                val hcTag = "${palette.key}(selected=$selected,highContrast=true)"
                val hcOrb = resolveFrutigerAeroStartOrbColors(
                    colorScheme = hcCs,
                    specularHighlight = hcExtra.specularHighlight,
                    selected = selected,
                    glassEnabled = hcLook.surfaceTreatment == SurfaceTreatment.GLOSS,
                    minRatio = hcLook.textFloor,
                    minRimRatio = hcLook.chromeFloor,
                    highContrast = true,
                )
                assertEquals("$hcTag opaque fallback orbCoreColor alpha", 1f, hcOrb.orbCoreColor.alpha, 0.0001f)
                assertEquals("$hcTag opaque fallback effectiveBase alpha", 1f, hcOrb.glossWeights.effectiveBase.alpha, 0.0001f)
                assertEquals("$hcTag high-contrast upperPeak must be 0", 0f, hcOrb.glossWeights.upperPeak, 0.0001f)
                assertEquals("$hcTag high-contrast upperFloor must be 0", 0f, hcOrb.glossWeights.upperFloor, 0.0001f)
                assertEquals("$hcTag high-contrast bottomPeak must be 0", 0f, hcOrb.glossWeights.bottomPeak, 0.0001f)
                val hcOpaqueBase = hcOrb.glossWeights.effectiveBase.copy(alpha = 1f)
                val hcBaseRatio = ColorContrast.contrastRatio(hcOrb.iconTint, hcOpaqueBase)
                val hcRimRatio = ColorContrast.contrastRatio(hcOrb.glossWeights.outerRimColor, hcOpaqueBase)
                if (hcBaseRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - 0.01) {
                    failures += "$hcTag iconTint vs base ${"%.2f".format(hcBaseRatio)}:1 < 7.0:1"
                }
                if (hcRimRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME - 0.01) {
                    failures += "$hcTag outerRimColor vs base ${"%.2f".format(hcRimRatio)}:1 < 4.5:1"
                }
            }
        }

        assertTrue(
            "FrutigerAeroStartOrb calibrated gloss contrast failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun frutigerAeroRailTopBarAndDockOuterRimsPassCompositeEnvelopeAcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val gloss = resolveFrutigerAeroGlossColors(cs, extra)
            val chromeStates = listOf(
                "rail(0.86)" to resolveFrutigerAeroChromeBase(cs.surfaceContainerHigh, 0.86f, glassEnabled = true),
                "topBarOrDock(0.88)" to resolveFrutigerAeroChromeBase(cs.surfaceContainerHigh, 0.88f, glassEnabled = true),
                "activeRailPill(0.88)" to resolveFrutigerAeroChromeBase(cs.primaryContainer, 0.88f, glassEnabled = true),
                "railOpaque(1.0)" to resolveFrutigerAeroChromeBase(cs.surfaceContainerHigh, 0.86f, glassEnabled = false),
            )
            for ((label, base) in chromeStates) {
                val rim = resolveFrutigerAeroOuterRimColor(
                    base = base,
                    accent = gloss.accent,
                    minRatio = ColorContrast.WCAG_AA_CHROME,
                    highlight = gloss.highlight,
                )
                val envelope = ColorContrast.aeroGlossCompositeEnvelope(
                    base = base,
                    highlight = gloss.highlight,
                    alpha = base.alpha,
                )
                val minRatio = envelope.minOf { ColorContrast.contrastRatio(rim, it) }
                if (minRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures += "${palette.key} $label outerRim vs aeroGlossCompositeEnvelope ${"%.2f".format(minRatio)}:1 < 3.0:1"
                }
            }
        }

        assertTrue(
            "Frutiger Aero rail/topBar/dock outer rim contrast failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun translucentGlossNearbyChatToastsPassWcagAaAcrossAll64PalettesAndBothGlossPaths() {
        val failures = mutableListOf<String>()
        val aeroPaletteKeys = setOf("aero", "aero_aurora", "aurora")
        val expectedAlphas = listOf(0.88f, 0.80f, 0.72f)
        val backdrops = listOf("black" to ColorContrast.BLACK, "white" to ColorContrast.WHITE)

        for (pack in glossPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val opaqueBase = look.panelSurface.copy(alpha = 1f)
                val highlight = ColorContrast.specularHighlightFor(cs, extra).copy(alpha = 1f)
                val upperPeak = ColorContrast.aeroGlossUpperPeak(ColorContrast.relativeLuminance(opaqueBase))
                val agslGlossedOpaque = ColorContrast.aeroGlossCompositedSurface(opaqueBase, highlight)

                for (glassEnabled in listOf(true, false)) {
                    val toastColors = resolveNearbyChatToastColors(
                        colorScheme = cs,
                        look = look,
                        extra = extra,
                        glassEnabled = glassEnabled,
                    )

                    expectedAlphas.forEachIndexed { age, requestedAlpha ->
                        val baseAlpha = resolveNearbyChatToastSurfaceAlpha(
                            pack = pack,
                            look = look,
                            ageFromNewest = age,
                        )
                        assertEquals(
                            "${palette.key}×${pack.key} age=$age standard toast alpha",
                            requestedAlpha,
                            baseAlpha,
                            0.0001f,
                        )
                        val requestedContainer = look.panelSurface.copy(alpha = baseAlpha)
                        val resolvedContainer = resolveNearbyChatToastGlossContainerColor(
                            containerColor = requestedContainer,
                            colorScheme = cs,
                            extra = extra,
                        )
                        if (palette.key in aeroPaletteKeys) {
                            assertEquals(
                                "${palette.key}×${pack.key} age=$age must preserve Aero fade alpha without lift",
                                requestedContainer.alpha,
                                resolvedContainer.alpha,
                                0.0001f,
                            )
                        }
                        val effectiveAlpha = if (glassEnabled) resolvedContainer.alpha else 1f
                        for ((backdropName, backdrop) in backdrops) {
                            val unglossedSurface = if (effectiveAlpha < 1f) {
                                ColorContrast.compositeOver(opaqueBase.copy(alpha = effectiveAlpha), backdrop)
                            } else {
                                opaqueBase
                            }
                            val agslSurface = if (effectiveAlpha < 1f) {
                                ColorContrast.compositeOver(agslGlossedOpaque.copy(alpha = effectiveAlpha), backdrop)
                            } else {
                                agslGlossedOpaque
                            }
                            val canvasSurface = ColorContrast.compositeOver(
                                highlight.copy(alpha = upperPeak),
                                unglossedSurface,
                            )
                            val tag = "${palette.key}×${pack.key}(glass=$glassEnabled,age=$age,alpha=${"%.2f".format(effectiveAlpha)},bg=$backdropName)"
                            for ((pathName, surface) in listOf(
                                "unglossed" to unglossedSurface,
                                "agsl" to agslSurface,
                                "canvas" to canvasSurface,
                            )) {
                                val bodyRatio = ColorContrast.contrastRatio(toastColors.body, surface)
                                if (bodyRatio < ColorContrast.WCAG_AA_TEXT) {
                                    failures += "$tag $pathName body ${"%.2f".format(bodyRatio)}:1 < 4.5:1"
                                }
                                val senderRatio = ColorContrast.contrastRatio(toastColors.sender, surface)
                                if (senderRatio < ColorContrast.WCAG_AA_TEXT) {
                                    failures += "$tag $pathName sender ${"%.2f".format(senderRatio)}:1 < 4.5:1"
                                }
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Translucent glossy nearby chat toast contrast contract failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun frutigerAeroHudOverlaysMeetHighContrastFloorsAcrossAll64Palettes() {
        val textFloor = 7.0
        val chromeFloor = 4.5
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, pack, scheme = cs)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = true)
                val highlight = ColorContrast.specularHighlightFor(cs, extra)

                for (glassEnabled in listOf(true, false)) {
                    val tag = "${palette.key}×${pack.key}(glass=$glassEnabled)"

                    // 1. WorldRadialPieMenu active/inactive/disabled slices under high contrast
                    val pieColors = resolveRadialPieSliceColors(
                        colorScheme = cs,
                        extra = extra,
                        look = look,
                        glassEnabled = glassEnabled,
                        highContrast = true,
                    )
                    val activeBase = pieColors.activeFill.copy(alpha = 1f)
                    val activeGlossed = ColorContrast.aeroGlossCompositedSurface(activeBase, highlight)
                    val inactiveBase = pieColors.inactiveFill.copy(alpha = 1f)
                    val inactiveGlossed = ColorContrast.aeroGlossCompositedSurface(inactiveBase, highlight)
                    val disabledBase = pieColors.disabledFill.copy(alpha = 1f)
                    val disabledGlossed = ColorContrast.aeroGlossCompositedSurface(disabledBase, highlight)

                    val pieChromeChecks = listOf(
                        "pie.activeStroke vs activeBase" to ColorContrast.contrastRatio(pieColors.activeStroke, activeBase),
                        "pie.inactiveStroke vs inactiveBase" to ColorContrast.contrastRatio(pieColors.inactiveStroke, inactiveBase),
                    )
                    for ((label, ratio) in pieChromeChecks) {
                        if (ratio < chromeFloor - epsilon) {
                            failures += "$tag $label ${"%.2f".format(ratio)}:1 < 4.5:1"
                        }
                    }
                    val pieTextChecks = listOf(
                        "pie.activeText vs activeBase" to ColorContrast.contrastRatio(pieColors.activeText, activeBase),
                        "pie.activeText vs activeGlossed" to ColorContrast.contrastRatio(pieColors.activeText, activeGlossed),
                        "pie.inactiveText vs inactiveBase" to ColorContrast.contrastRatio(pieColors.inactiveText, inactiveBase),
                        "pie.inactiveText vs inactiveGlossed" to ColorContrast.contrastRatio(pieColors.inactiveText, inactiveGlossed),
                        "pie.disabledText vs disabledBase" to ColorContrast.contrastRatio(pieColors.disabledText, disabledBase),
                        "pie.disabledText vs disabledGlossed" to ColorContrast.contrastRatio(pieColors.disabledText, disabledGlossed),
                    )
                    for ((label, ratio) in pieTextChecks) {
                        if (ratio < textFloor - epsilon) {
                            failures += "$tag $label ${"%.2f".format(ratio)}:1 < 7.0:1"
                        }
                    }

                    // 2. SoundRadarOverlay caption pills under high contrast
                    val pillColors = resolveSoundRadarCaptionPillContrastColors(
                        colorScheme = cs,
                        extra = extra,
                        look = look,
                        glassEnabled = glassEnabled,
                        highContrast = true,
                    )
                    val pillBase = pillColors.fill.copy(alpha = 1f)
                    val pillGlossed = ColorContrast.aeroGlossCompositedSurface(pillBase, highlight)
                    val pillSurfaces = listOf("pillBase" to pillBase, "pillGlossed" to pillGlossed)
                    for ((surfName, bg) in pillSurfaces) {
                        for ((slot, fg) in listOf(
                            "pill.speakerText" to pillColors.speakerText,
                            "pill.distanceText" to pillColors.distanceText,
                            "pill.captionText" to pillColors.captionText,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < textFloor - epsilon) {
                                failures += "$tag $slot vs $surfName ${"%.2f".format(ratio)}:1 < 7.0:1"
                            }
                        }
                        for ((slot, fg) in listOf(
                            "pill.borderLive" to pillColors.borderLive,
                            "pill.borderRecent" to pillColors.borderRecent,
                            "pill.chevron" to pillColors.chevron,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < chromeFloor - epsilon) {
                                failures += "$tag $slot vs $surfName ${"%.2f".format(ratio)}:1 < 4.5:1"
                            }
                        }
                    }

                    // 3. WorldChatBar & NearbyChatOverlayStrip under high contrast
                    val chatColors = resolveWorldChatBarContentColors(
                        colorScheme = cs,
                        look = look,
                        extra = extra,
                        glassEnabled = glassEnabled,
                        highContrast = true,
                    )
                    val toastColors = resolveNearbyChatToastColors(
                        colorScheme = cs,
                        look = look,
                        extra = extra,
                        glassEnabled = glassEnabled,
                        highContrast = true,
                    )
                    val chatPillBase = resolveWorldChatBarGlossSurfaceColor(
                        base = cs.surfaceContainerHigh.copy(alpha = 1f),
                        colorScheme = cs,
                        extra = extra,
                        highContrast = true,
                    )
                    val chatPanelBase = resolveWorldChatBarGlossSurfaceColor(
                        base = look.panelSurface.copy(alpha = 1f),
                        colorScheme = cs,
                        extra = extra,
                        highContrast = true,
                    )
                    val chatEnvelope = listOf(
                        "pillBase" to chatPillBase,
                        "panelBase" to chatPanelBase,
                        "pillGlossed" to ColorContrast.aeroGlossCompositedSurface(chatPillBase, highlight),
                        "panelGlossed" to ColorContrast.aeroGlossCompositedSurface(chatPanelBase, highlight),
                    )
                    for ((surfName, bg) in chatEnvelope) {
                        for ((slot, fg) in listOf(
                            "chat.inputText" to chatColors.inputText,
                            "chat.placeholder" to chatColors.placeholder,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < textFloor - epsilon) {
                                failures += "$tag $slot vs $surfName ${"%.2f".format(ratio)}:1 < 7.0:1"
                            }
                        }
                        for ((slot, fg) in listOf(
                            "chat.cursor" to chatColors.cursor,
                            "chat.activeIcon" to chatColors.activeIcon,
                            "chat.inactiveIcon" to chatColors.inactiveIcon,
                            "chat.listeningIcon" to chatColors.listeningIcon,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < chromeFloor - epsilon) {
                                failures += "$tag $slot vs $surfName ${"%.2f".format(ratio)}:1 < 4.5:1"
                            }
                        }
                    }
                    val toastEnvelope = resolveNearbyChatToastGlossEnvelope(
                        colorScheme = cs,
                        look = look,
                        extra = extra,
                        highContrast = true,
                    )
                    toastEnvelope.forEachIndexed { idx, bg ->
                        for ((slot, fg) in listOf(
                            "toast.body" to toastColors.body,
                            "toast.sender" to toastColors.sender,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < textFloor - epsilon) {
                                failures += "$tag $slot vs toastEnvelope[$idx] ${"%.2f".format(ratio)}:1 < 7.0:1"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Frutiger Aero HUD high-contrast contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun aeroLoginHeaderLabelColorPassesHighContrast7To1AndStandard45To1AcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val failures = mutableListOf<String>()
        val epsilon = 0.01

        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val highlight = ColorContrast.specularHighlightFor(cs)
                val tag = "${palette.key}×${pack.key}"

                // Standard mode (highContrast = false): GLOSS treatment, >= 4.5:1 against raw & glossed primaryContainer
                val standardLook = LookResolver.resolve(pack, cs, extra, highContrast = false)
                assertEquals("$tag standard surfaceTreatment", SurfaceTreatment.GLOSS, standardLook.surfaceTreatment)
                assertEquals("$tag standard textFloor", ColorContrast.WCAG_AA_TEXT, standardLook.textFloor, 0.0)
                val standardLabel = resolveAeroLoginHeaderLabelColor(
                    colorScheme = cs,
                    surfaceTreatment = standardLook.surfaceTreatment,
                    minRatio = standardLook.textFloor,
                )
                assertEquals(
                    "$tag default parameters must match standard GLOSS/WCAG_AA_TEXT resolution",
                    resolveAeroLoginHeaderLabelColor(cs),
                    standardLabel,
                )
                val glossedBg = ColorContrast.aeroGlossCompositedSurface(cs.primaryContainer, highlight)
                val stdBaseRatio = ColorContrast.contrastRatio(standardLabel, cs.primaryContainer)
                val stdGlossRatio = ColorContrast.contrastRatio(standardLabel, glossedBg)
                if (stdBaseRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag standard login header vs base ${"%.2f".format(stdBaseRatio)}:1 < 4.5:1"
                }
                if (stdGlossRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag standard login header vs glossed ${"%.2f".format(stdGlossRatio)}:1 < 4.5:1"
                }

                // High-contrast mode (highContrast = true): downgraded to STANDARD opaque fill, >= 7.0:1
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
                assertEquals("$tag highContrast surfaceTreatment", SurfaceTreatment.STANDARD, hcLook.surfaceTreatment)
                assertEquals("$tag highContrast textFloor", ColorContrast.WCAG_HIGH_CONTRAST_TEXT, hcLook.textFloor, 0.0)
                val hcLabel = resolveAeroLoginHeaderLabelColor(
                    colorScheme = hcCs,
                    surfaceTreatment = hcLook.surfaceTreatment,
                    minRatio = hcLook.textFloor,
                )
                val hcBaseRatio = ColorContrast.contrastRatio(hcLabel, hcCs.primaryContainer)
                if (hcBaseRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                    failures += "$tag highContrast login header vs opaque primaryContainer ${"%.2f".format(hcBaseRatio)}:1 < 7.0:1"
                }
            }
        }

        assertTrue(
            "Aero login header contrast contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun aeroTabColorsAndSinglePassGlossPassStandard45To1AndHighContrast7To1AcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val failures = mutableListOf<String>()
        val epsilon = 0.01

        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val highlight = ColorContrast.specularHighlightFor(cs, extra)
                val tag = "${palette.key}×${pack.key}"

                // 1. Standard Frutiger Aero mode (4.5:1 text, 3.0:1 chrome)
                val stdLook = LookResolver.resolve(pack, cs, extra, highContrast = false)
                val stdRowStyle = resolveThemedTabRowStyle(look = stdLook, colorScheme = cs)
                val glossedRow = ColorContrast.aeroGlossCompositedSurface(stdRowStyle.containerColor, highlight)
                val glossedSelected = ColorContrast.aeroGlossCompositedSurface(cs.primaryContainer, highlight)

                // Nested inside glossed ThemedTabRow: single-pass ownership disables tab gloss and supplies active tint + rim
                val nestedTab = resolveThemedTabColors(
                    look = stdLook,
                    colorScheme = cs,
                    selectedContentColor = stdRowStyle.contentColor,
                    unselectedContentColor = cs.onSurfaceVariant,
                    tabRowContainerColor = stdRowStyle.containerColor,
                    selectedContainerColor = cs.primaryContainer,
                    inAeroGlossHost = true,
                    specularHighlight = highlight,
                    selected = true,
                    enabled = true,
                )
                assertFalse("$tag nested selected tab must not stack a second Aero gloss pass", nestedTab.applyAeroTabGloss)
                assertNotNull("$tag nested selected tab must provide a non-gloss active tint", nestedTab.selectedAeroTintColor)
                assertNotNull("$tag nested selected tab must provide a calibrated active rim", nestedTab.selectedAeroRimColor)
                val nestedSelRatio = ColorContrast.contrastRatio(nestedTab.selectedContentColor, cs.primaryContainer)
                if (nestedSelRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag std nested selected vs primaryContainer ${"%.2f".format(nestedSelRatio)}:1 < 4.5:1"
                }
                val nestedUnselBaseRatio = ColorContrast.contrastRatio(nestedTab.unselectedContentColor, stdRowStyle.containerColor)
                val nestedUnselGlossRatio = ColorContrast.contrastRatio(nestedTab.unselectedContentColor, glossedRow)
                if (nestedUnselBaseRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag std custom unselected vs row base ${"%.2f".format(nestedUnselBaseRatio)}:1 < 4.5:1"
                }
                if (nestedUnselGlossRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag std custom unselected vs row gloss ${"%.2f".format(nestedUnselGlossRatio)}:1 < 4.5:1"
                }
                val rimColor = nestedTab.selectedAeroRimColor!!
                val rimVsSelected = ColorContrast.contrastRatio(rimColor, cs.primaryContainer)
                val rimVsRow = ColorContrast.contrastRatio(rimColor, glossedRow)
                val selectedVsRow = ColorContrast.contrastRatio(cs.primaryContainer, glossedRow)
                val rimClearsBothSides =
                    rimVsSelected >= ColorContrast.WCAG_AA_CHROME - epsilon &&
                        rimVsRow >= ColorContrast.WCAG_AA_CHROME - epsilon
                val pillBoundaryClearsChrome =
                    selectedVsRow >= ColorContrast.WCAG_AA_CHROME - epsilon &&
                        maxOf(rimVsSelected, rimVsRow) >= ColorContrast.WCAG_AA_CHROME - epsilon
                if (!rimClearsBothSides && !pillBoundaryClearsChrome) {
                    failures += "$tag std active rim contrast (${"%.2f".format(rimVsSelected)}:1 / ${"%.2f".format(rimVsRow)}:1, pill=${"%.2f".format(selectedVsRow)}:1) < 3.0:1"
                }

                // Standalone / transparent row: selected tab owns the single Aero gloss pass
                val standaloneTab = resolveThemedTabColors(
                    look = stdLook,
                    colorScheme = cs,
                    selectedContentColor = stdRowStyle.contentColor,
                    unselectedContentColor = cs.onSurfaceVariant,
                    tabRowContainerColor = Color.Transparent,
                    selectedContainerColor = cs.primaryContainer,
                    inAeroGlossHost = false,
                    specularHighlight = highlight,
                    selected = true,
                    enabled = true,
                )
                assertTrue("$tag standalone selected tab must own Aero gloss pass", standaloneTab.applyAeroTabGloss)
                assertNull("$tag standalone selected tab must not use non-gloss tint", standaloneTab.selectedAeroTintColor)
                val standaloneSelBase = ColorContrast.contrastRatio(standaloneTab.selectedContentColor, cs.primaryContainer)
                val standaloneSelGloss = ColorContrast.contrastRatio(standaloneTab.selectedContentColor, glossedSelected)
                if (standaloneSelBase < ColorContrast.WCAG_AA_TEXT - epsilon || standaloneSelGloss < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag std standalone selected vs glossed primaryContainer (${"%.2f".format(standaloneSelBase)}:1 / ${"%.2f".format(standaloneSelGloss)}:1) < 4.5:1"
                }

                // 2. High-contrast mode (7.0:1 text, gloss downgraded to STANDARD)
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
                val hcRowStyle = resolveThemedTabRowStyle(look = hcLook, colorScheme = hcCs)
                val hcTab = resolveThemedTabColors(
                    look = hcLook,
                    colorScheme = hcCs,
                    selectedContentColor = hcCs.onSurface,
                    unselectedContentColor = hcCs.onSurfaceVariant,
                    tabRowContainerColor = hcRowStyle.containerColor,
                    selectedContainerColor = hcCs.primaryContainer,
                    inAeroGlossHost = false,
                    specularHighlight = ColorContrast.specularHighlightFor(hcCs, hcExtra),
                    selected = true,
                    enabled = true,
                )
                assertFalse("$tag high-contrast tab must not apply Aero gloss", hcTab.applyAeroTabGloss)
                assertNull("$tag high-contrast tab must not apply Aero active tint", hcTab.selectedAeroTintColor)
                val hcSelRatio = ColorContrast.contrastRatio(hcTab.selectedContentColor, hcRowStyle.containerColor)
                val hcUnselRatio = ColorContrast.contrastRatio(hcTab.unselectedContentColor, hcRowStyle.containerColor)
                if (hcSelRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                    failures += "$tag hc selected vs row ${"%.2f".format(hcSelRatio)}:1 < 7.0:1"
                }
                if (hcUnselRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                    failures += "$tag hc custom unselected vs row ${"%.2f".format(hcUnselRatio)}:1 < 7.0:1"
                }
            }
        }

        assertTrue(
            "Aero tab contrast & single-pass gloss contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun accordionHeadersPassAeroGlossAndHighContrastFloorsAndRouteAeroRimAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        val epsilon = 0.01

        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                // 1. Standard Frutiger Aero gloss mode
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
                val highlight = ColorContrast.specularHighlightFor(cs, extra)
                val liveGloss = resolveFrutigerAeroGlossColors(cs)

                for (isDanger in listOf(false, true)) {
                    val tag = "${palette.key}×${pack.key}(std,danger=$isDanger)"
                    val headerColors = resolveThemedAccordionHeaderColors(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = false,
                        specularHighlight = highlight,
                    )
                    val surfaceContainer = resolveThemedAccordionHeaderSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        isDanger = isDanger,
                        highContrast = false,
                    )
                    val borderColor = resolveThemedAccordionHeaderBorderColor(
                        isDanger = isDanger,
                        colorScheme = cs,
                    )
                    if (isDanger) {
                        assertEquals("$tag danger borderColor must be cs.error", cs.error, borderColor)
                    } else {
                        assertNull("$tag non-danger borderColor must be null", borderColor)
                    }
                    assertEquals("$tag gloss surface container must be opaque", 1f, surfaceContainer.alpha, 0.0001f)

                    val (_, surfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        shape = resolveThemedAccordionHeaderShape(look, look.tileShape),
                        containerColor = surfaceContainer,
                        borderColor = borderColor,
                    )
                    assertTrue("$tag must activate Aero shader backdrop", surfacePolicy.useShaderBackdrop)
                    assertNull("$tag surfaceBorder must be null so drawRim stays true", surfacePolicy.surfaceBorder)
                    if (isDanger) {
                        assertEquals("$tag danger must route cs.error to glossRimBorderColor", cs.error, surfacePolicy.glossRimBorderColor)
                    } else {
                        assertNull("$tag non-danger must leave glossRimBorderColor null", surfacePolicy.glossRimBorderColor)
                    }

                    val rimTint = surfacePolicy.glossRimBorderColor ?: liveGloss.accent
                    val outerRim = resolveFrutigerAeroOuterRimColor(
                        base = surfaceContainer,
                        accent = rimTint,
                        minRatio = look.chromeFloor,
                    )
                    val outerRimRatio = ColorContrast.contrastRatio(outerRim, surfaceContainer)
                    if (outerRimRatio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                        failures += "$tag outerRim vs base ${"%.2f".format(outerRimRatio)}:1 < 3.0:1"
                    }

                    val glossedBg = ColorContrast.aeroGlossCompositedSurface(surfaceContainer, highlight)
                    for ((bgLabel, bg) in listOf("base" to surfaceContainer, "glossed" to glossedBg)) {
                        for ((slot, fg) in listOf(
                            "title" to headerColors.titleColor,
                            "summary" to headerColors.summaryColor,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                                failures += "$tag $slot vs $bgLabel ${"%.2f".format(ratio)}:1 < 4.5:1"
                            }
                        }
                        for ((slot, fg) in listOf(
                            "accentIcon" to headerColors.accentTint,
                            "chevron" to headerColors.chevronTint,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                                failures += "$tag $slot vs $bgLabel ${"%.2f".format(ratio)}:1 < 3.0:1"
                            }
                        }
                    }
                }

                // 2. High-contrast mode (opaque fill, solid 2dp border, 7.0:1 text, 4.5:1 chrome)
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
                assertEquals(
                    "${palette.key}×${pack.key} high-contrast must downgrade GLOSS to STANDARD",
                    SurfaceTreatment.STANDARD,
                    hcLook.surfaceTreatment,
                )

                for (isDanger in listOf(false, true)) {
                    val tag = "${palette.key}×${pack.key}(hc,danger=$isDanger)"
                    val headerColors = resolveThemedAccordionHeaderColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        isDanger = isDanger,
                        highContrast = true,
                        specularHighlight = hcExtra.specularHighlight,
                    )
                    val surfaceContainer = resolveThemedAccordionHeaderSurfaceContainerColor(
                        look = hcLook,
                        colorScheme = hcCs,
                        isDanger = isDanger,
                        highContrast = true,
                    )
                    val borderColor = resolveThemedAccordionHeaderBorderColor(
                        isDanger = isDanger,
                        colorScheme = hcCs,
                    )
                    val (_, hcPolicy) = resolveThemedSurfacePolicy(
                        look = hcLook,
                        colorScheme = hcCs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        shape = resolveThemedAccordionHeaderShape(hcLook, hcLook.tileShape),
                        containerColor = surfaceContainer,
                        borderColor = borderColor,
                    )
                    assertFalse("$tag high-contrast must not activate shader backdrop", hcPolicy.useShaderBackdrop)
                    assertNull("$tag high-contrast must leave glossRimBorderColor null", hcPolicy.glossRimBorderColor)
                    assertNotNull("$tag high-contrast must keep solid surfaceBorder", hcPolicy.surfaceBorder)
                    assertTrue(
                        "$tag high-contrast border width must be >= 2.dp",
                        (hcPolicy.surfaceBorder?.width ?: 0.dp) >= 2.dp,
                    )

                    val opaqueBase = if (surfaceContainer.alpha < 1f) {
                        ColorContrast.compositeOver(surfaceContainer, hcCs.surfaceContainerHigh)
                    } else {
                        surfaceContainer.copy(alpha = 1f)
                    }
                    for ((slot, fg) in listOf(
                        "title" to headerColors.titleColor,
                        "summary" to headerColors.summaryColor,
                    )) {
                        val ratio = ColorContrast.contrastRatio(fg, opaqueBase)
                        if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                            failures += "$tag $slot vs opaqueBase ${"%.2f".format(ratio)}:1 < 7.0:1"
                        }
                    }
                    for ((slot, fg) in listOf(
                        "accentIcon" to headerColors.accentTint,
                        "chevron" to headerColors.chevronTint,
                    )) {
                        val ratio = ColorContrast.contrastRatio(fg, opaqueBase)
                        if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME - epsilon) {
                            failures += "$tag $slot vs opaqueBase ${"%.2f".format(ratio)}:1 < 4.5:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Accordion Aero gloss & high-contrast contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun hudOverlayBadgesPassWcagAaUnderAeroGlossAndHighContrastAcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            // 1. Standard Frutiger Aero wet-glass mode (4.5:1 text, 3.0:1 chrome over #000000/#FFFFFF + peak gloss)
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val look = LookResolver.resolve(aeroPack, cs, extra, highContrast = false)
            val highlight = ColorContrast.specularHighlightFor(cs, extra)

            val promptPill = resolveHudOverlayBadgeColors(
                look = look,
                colorScheme = cs,
                extra = extra,
                preferredContentColor = cs.onSurface,
                preferredBorderColor = cs.outlineVariant,
            )
            val standardCases = listOf(
                Triple(
                    "dofPointBBadge",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.onSurfaceVariant,
                        preferredBorderColor = cs.outlineVariant,
                    ),
                ),
                Triple(
                    "dofDistanceBadge",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = extra.warn,
                        preferredBorderColor = extra.warn,
                    ),
                ),
                Triple(
                    "dofTrackingChipActive",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = extra.warn,
                        preferredBorderColor = extra.warn,
                        containerTint = extra.warn,
                        containerTintAlpha = 0.22f,
                    ),
                ),
                Triple(
                    "dofTrackingChipInactive",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.onSurfaceVariant,
                        preferredBorderColor = cs.outlineVariant,
                    ),
                ),
                Triple("dofPromptPill", ThemedSurfaceRole.VIEWPORT_OVERLAY, promptPill),
                Triple(
                    "dofDoneButtonNested",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.onSurface,
                        preferredBorderColor = cs.outlineVariant,
                        containerTint = cs.onSurface,
                        containerTintAlpha = 0.14f,
                        parentContainerColor = promptPill.containerColor,
                    ),
                ),
                Triple(
                    "loupeZoomBadge",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.primary,
                    ),
                ),
                Triple(
                    "loupeActionPill",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.onSurface,
                    ),
                ),
                Triple(
                    "macroStripEmptyHint",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = look,
                        colorScheme = cs,
                        extra = extra,
                        preferredContentColor = cs.onSurfaceVariant,
                    ),
                ),
            )

            for ((name, role, colors) in standardCases) {
                val tag = "${palette.key}[std,$name]"
                if (colors.containerColor.alpha < HUD_OVERLAY_SURFACE_ALPHA - 0.005f) {
                    failures += "$tag container alpha ${colors.containerColor.alpha} < $HUD_OVERLAY_SURFACE_ALPHA"
                }
                val (_, policy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = role,
                    shape = look.badgeShape,
                    containerColor = colors.containerColor,
                    contentColor = colors.contentColor,
                    borderColor = colors.borderColor,
                )
                if (!policy.useShaderBackdrop) {
                    failures += "$tag must preserve Aero wet-glass shader backdrop"
                }

                val overBlack = ColorContrast.compositeOver(colors.containerColor, Color.Black)
                val overWhite = ColorContrast.compositeOver(colors.containerColor, Color.White)
                val opaqueBase = colors.containerColor.copy(alpha = 1f)
                val backdrops = buildList {
                    add("overBlack" to overBlack)
                    add("overWhite" to overWhite)
                    add("opaqueBase" to opaqueBase)
                    add("glossedBlack" to ColorContrast.aeroGlossCompositedSurface(overBlack, highlight))
                    add("glossedWhite" to ColorContrast.aeroGlossCompositedSurface(overWhite, highlight))
                    add("glossedOpaque" to ColorContrast.aeroGlossCompositedSurface(opaqueBase, highlight))
                    if (name == "dofDoneButtonNested") {
                        val parentBlack = ColorContrast.compositeOver(promptPill.containerColor, Color.Black)
                        val parentWhite = ColorContrast.compositeOver(promptPill.containerColor, Color.White)
                        val nestedBlack = ColorContrast.compositeOver(colors.containerColor, parentBlack)
                        val nestedWhite = ColorContrast.compositeOver(colors.containerColor, parentWhite)
                        add("nestedBlack" to nestedBlack)
                        add("nestedWhite" to nestedWhite)
                        add("nestedGlossedBlack" to ColorContrast.aeroGlossCompositedSurface(nestedBlack, highlight))
                        add("nestedGlossedWhite" to ColorContrast.aeroGlossCompositedSurface(nestedWhite, highlight))
                    }
                }
                for ((bgLabel, bg) in backdrops) {
                    val textRatio = ColorContrast.contrastRatio(colors.contentColor, bg)
                    if (textRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                        failures += "$tag text vs $bgLabel ${"%.2f".format(textRatio)}:1 < 4.5:1"
                    }
                }
                for ((bgLabel, bg) in listOf("overBlack" to overBlack, "overWhite" to overWhite)) {
                    val borderRatio = ColorContrast.compositedContrastRatio(colors.borderColor, bg)
                    if (borderRatio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                        failures += "$tag border vs $bgLabel ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                    }
                }
            }

            // 2. High Contrast mode (opaque fill, gloss disabled, 7.0:1 text, 4.5:1 border)
            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            assertEquals(
                "${palette.key} high-contrast must downgrade GLOSS to STANDARD",
                SurfaceTreatment.STANDARD,
                hcLook.surfaceTreatment,
            )

            val hcPromptPill = resolveHudOverlayBadgeColors(
                look = hcLook,
                colorScheme = hcCs,
                extra = hcExtra,
                preferredContentColor = hcCs.onSurface,
                preferredBorderColor = hcCs.outlineVariant,
            )
            val hcCases = listOf(
                Triple(
                    "dofPointBBadge",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcCs.onSurfaceVariant,
                        preferredBorderColor = hcCs.outlineVariant,
                    ),
                ),
                Triple(
                    "dofDistanceBadge",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcExtra.warn,
                        preferredBorderColor = hcExtra.warn,
                    ),
                ),
                Triple(
                    "dofTrackingChipActive",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcExtra.warn,
                        preferredBorderColor = hcExtra.warn,
                        containerTint = hcExtra.warn,
                        containerTintAlpha = 0.22f,
                    ),
                ),
                Triple(
                    "dofTrackingChipInactive",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcCs.onSurfaceVariant,
                        preferredBorderColor = hcCs.outlineVariant,
                    ),
                ),
                Triple("dofPromptPill", ThemedSurfaceRole.VIEWPORT_OVERLAY, hcPromptPill),
                Triple(
                    "dofDoneButtonNested",
                    ThemedSurfaceRole.BADGE,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcCs.onSurface,
                        preferredBorderColor = hcCs.outlineVariant,
                        containerTint = hcCs.onSurface,
                        containerTintAlpha = 0.14f,
                        parentContainerColor = hcPromptPill.containerColor,
                    ),
                ),
                Triple(
                    "loupeZoomBadge",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcCs.primary,
                    ),
                ),
                Triple(
                    "loupeActionPill",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcCs.onSurface,
                    ),
                ),
                Triple(
                    "macroStripEmptyHint",
                    ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    resolveHudOverlayBadgeColors(
                        look = hcLook,
                        colorScheme = hcCs,
                        extra = hcExtra,
                        preferredContentColor = hcCs.onSurfaceVariant,
                    ),
                ),
            )

            for ((name, role, colors) in hcCases) {
                val tag = "${palette.key}[hc,$name]"
                if (colors.containerColor.alpha < 1f - 0.0001f) {
                    failures += "$tag high-contrast container must be opaque (got alpha=${colors.containerColor.alpha})"
                }
                if (colors.borderColor.alpha < 1f - 0.0001f) {
                    failures += "$tag high-contrast border must be opaque (got alpha=${colors.borderColor.alpha})"
                }
                val (_, hcPolicy) = resolveThemedSurfacePolicy(
                    look = hcLook,
                    colorScheme = hcCs,
                    glassEnabled = true,
                    role = role,
                    shape = hcLook.badgeShape,
                    containerColor = colors.containerColor,
                    contentColor = colors.contentColor,
                    borderColor = colors.borderColor,
                )
                if (hcPolicy.useShaderBackdrop) {
                    failures += "$tag high-contrast must disable shader backdrop gloss"
                }
                if ((hcPolicy.surfaceBorder?.width ?: 0.dp) < 2.dp) {
                    failures += "$tag high-contrast must keep solid >= 2.dp border"
                }
                val opaqueBg = colors.containerColor.copy(alpha = 1f)
                val textRatio = ColorContrast.contrastRatio(colors.contentColor, opaqueBg)
                if (textRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                    failures += "$tag high-contrast text ${"%.2f".format(textRatio)}:1 < 7.0:1"
                }
                val borderRatio = ColorContrast.contrastRatio(colors.borderColor, opaqueBg)
                if (borderRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME - epsilon) {
                    failures += "$tag high-contrast border ${"%.2f".format(borderRatio)}:1 < 4.5:1"
                }
            }
        }

        assertTrue(
            "HUD overlay badge Aero gloss & high-contrast contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun glossedSurfaceTreatmentSpecPassesWcagAaAcrossAll64PalettesOnOpaqueAndTranslucentContainers() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        fun srgbOver(fg: Color, bg: Color, alpha: Float): Color = Color(
            red = bg.red + (fg.red - bg.red) * alpha,
            green = bg.green + (fg.green - bg.green) * alpha,
            blue = bg.blue + (fg.blue - bg.blue) * alpha,
            alpha = 1f,
        )

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val look = LookResolver.resolve(aeroPack, cs, extra)
            val highlight = ColorContrast.specularHighlightFor(cs, extra)
            val hudSurface = cs.hudOverlaySurface(look)

            val cases = listOf(
                Triple("surfaceContainerLow", cs.surfaceContainerLow, 1f),
                Triple("surfaceContainer", cs.surfaceContainer, 1f),
                Triple("surfaceContainerHigh", cs.surfaceContainerHigh, 1f),
                Triple("hudOverlaySurface(95%)", hudSurface, hudSurface.alpha),
            )

            for ((caseName, container, alpha) in cases) {
                val spec = resolveGlossedSurfaceTreatment(
                    resolvedContainer = container,
                    colorScheme = cs,
                    specularHighlight = highlight,
                    rawContentColor = cs.onSurface,
                    containerAlpha = alpha,
                    minTextContrast = look.textFloor,
                )
                val opaqueBase = container.copy(alpha = 1f)
                val agslPeak = ColorContrast.aeroGlossAgslCompositedSurface(opaqueBase, highlight)
                val oklabPeak = ColorContrast.aeroGlossCompositedSurface(opaqueBase, highlight)
                val backgrounds = buildList {
                    add("base" to opaqueBase)
                    add("agslPeak" to agslPeak)
                    add("oklabPeak" to oklabPeak)
                    if (alpha < 1f) {
                        add("agslPeakOverBlack(sRGB)" to srgbOver(agslPeak, ColorContrast.BLACK, alpha))
                        add("agslPeakOverWhite(sRGB)" to srgbOver(agslPeak, ColorContrast.WHITE, alpha))
                        add("oklabPeakOverBlack" to ColorContrast.compositeOver(oklabPeak.copy(alpha = alpha), ColorContrast.BLACK))
                        add("oklabPeakOverWhite" to ColorContrast.compositeOver(oklabPeak.copy(alpha = alpha), ColorContrast.WHITE))
                    }
                }
                val tokens = listOf(
                    "contentColor" to spec.contentColor,
                    "onSurface" to spec.onSurface,
                    "onSurfaceVariant" to spec.onSurfaceVariant,
                    "primary" to spec.primary,
                    "secondary" to spec.secondary,
                    "tertiary" to spec.tertiary,
                    "error" to spec.error,
                )
                for ((tokenName, fg) in tokens) {
                    for ((bgName, bg) in backgrounds) {
                        val ratio = ColorContrast.contrastRatio(fg, bg)
                        if (ratio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                            failures += "${palette.key}[$caseName] $tokenName vs $bgName: ${"%.2f".format(ratio)}:1 < 4.5:1"
                        }
                    }
                }
                val errHueDist = ColorContrast.hueDistance(
                    ColorContrast.toHsl(spec.error).h,
                    ColorContrast.toHsl(spec.primary).h,
                )
                val errLumDist = ColorContrast.contrastRatio(spec.error, spec.primary)
                if (
                    spec.error == spec.primary ||
                    (
                        errHueDist < ColorContrast.STATUS_ERR_PRIMARY_MIN_HUE_DEG &&
                            errLumDist < ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO
                        )
                ) {
                    failures += "${palette.key}[$caseName] error not distinct from primary (dHue=$errHueDist, lumRatio=${"%.2f".format(errLumDist)})"
                }
            }

            // High Contrast mode downgrades GLOSS -> STANDARD, keeps hudOverlaySurfaceAlpha == 1.0f, and holds >= 7.0:1
            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            if (hcLook.surfaceTreatment != SurfaceTreatment.STANDARD) {
                failures += "${palette.key}[hc] expected STANDARD surfaceTreatment, got ${hcLook.surfaceTreatment}"
            }
            if (hcLook.hudOverlaySurfaceAlpha < 1f - 0.0001f) {
                failures += "${palette.key}[hc] expected hudOverlaySurfaceAlpha == 1.0f, got ${hcLook.hudOverlaySurfaceAlpha}"
            }
            for ((bgName, bg) in listOf("surfaceContainer" to hcCs.surfaceContainer, "surfaceContainerHigh" to hcCs.surfaceContainerHigh)) {
                val hcTokens = listOf(
                    "onSurface" to hcCs.onSurface,
                    "onSurfaceVariant" to hcCs.onSurfaceVariant,
                    "primary" to hcCs.primary,
                    "secondary" to hcCs.secondary,
                    "tertiary" to hcCs.tertiary,
                    "error" to hcCs.error,
                )
                for ((tokenName, fg) in hcTokens) {
                    val ratio = ColorContrast.contrastRatio(fg, bg)
                    if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                        failures += "${palette.key}[hc,$bgName] $tokenName: ${"%.2f".format(ratio)}:1 < 7.0:1"
                    }
                }
            }
        }

        assertTrue(
            "GlossedSurfaceTreatmentSpec 64-palette contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun moreScreenResolversReturnGlossCalibratedSecondaryInkAcrossAll64Palettes() {
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack)
            val look = LookResolver.resolve(aeroPack, cs, extra)
            val highlight = ColorContrast.specularHighlightFor(cs, extra)

            val tileSubtitle = resolveMoreHubTileSubtitleColor(
                isFrosted = false,
                tileSurfaceColor = cs.surfaceContainer,
                sectionBaseColor = cs.surfaceContainerHigh,
                preferredSubtitleColor = cs.onSurfaceVariant,
                specularHighlight = highlight,
                isLight = extra.isLight,
                minTextContrast = look.textFloor,
                navChrome = NavChrome.FRUTIGER_AERO,
            )
            val tileTargets = listOf(
                "base" to cs.surfaceContainer,
                "agslPeak" to ColorContrast.aeroGlossAgslCompositedSurface(cs.surfaceContainer, highlight),
                "oklabPeak" to ColorContrast.aeroGlossCompositedSurface(cs.surfaceContainer, highlight),
            )
            for ((bgName, bg) in tileTargets) {
                val ratio = ColorContrast.contrastRatio(tileSubtitle, bg)
                if (ratio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "${palette.key}[tileSubtitle] vs $bgName: ${"%.2f".format(ratio)}:1 < 4.5:1"
                }
            }

            val profileSecondary = resolveMoreProfileSecondaryInk(
                isFrostedProfile = false,
                look = look,
                fallback = cs.onSurfaceVariant,
            )
            val profileTargets = listOf(
                "cardBase" to look.cardContrastSurface,
                "cardAgslPeak" to ColorContrast.aeroGlossAgslCompositedSurface(look.cardContrastSurface, look.specularHighlight),
                "cardOklabPeak" to ColorContrast.aeroGlossCompositedSurface(look.cardContrastSurface, look.specularHighlight),
                "panelBase" to look.panelSurface,
                "panelAgslPeak" to ColorContrast.aeroGlossAgslCompositedSurface(look.panelSurface, look.specularHighlight),
                "panelOklabPeak" to ColorContrast.aeroGlossCompositedSurface(look.panelSurface, look.specularHighlight),
            )
            for ((bgName, bg) in profileTargets) {
                val ratio = ColorContrast.contrastRatio(profileSecondary, bg)
                if (ratio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "${palette.key}[profileSecondary] vs $bgName: ${"%.2f".format(ratio)}:1 < 4.5:1"
                }
            }

            // High Contrast mode: profile secondary ink passes through at >= 7.0:1 and tile subtitle holds >= 7.0:1
            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            val hcTileSubtitle = resolveMoreHubTileSubtitleColor(
                isFrosted = false,
                tileSurfaceColor = hcCs.surfaceContainer,
                sectionBaseColor = hcCs.surfaceContainerHigh,
                preferredSubtitleColor = hcCs.onSurfaceVariant,
                specularHighlight = hcExtra.specularHighlight,
                isLight = hcExtra.isLight,
                minTextContrast = hcLook.textFloor,
                navChrome = NavChrome.FRUTIGER_AERO,
            )
            val hcTileRatio = ColorContrast.contrastRatio(hcTileSubtitle, hcCs.surfaceContainer)
            if (hcTileRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                failures += "${palette.key}[hc,tileSubtitle]: ${"%.2f".format(hcTileRatio)}:1 < 7.0:1"
            }
            val hcProfileSecondary = resolveMoreProfileSecondaryInk(
                isFrostedProfile = false,
                look = hcLook,
                fallback = hcCs.onSurfaceVariant,
            )
            if (hcProfileSecondary != hcCs.onSurfaceVariant) {
                failures += "${palette.key}[hc,profileSecondary] must pass through fallback in High Contrast mode"
            }
            val hcProfileRatio = ColorContrast.contrastRatio(hcProfileSecondary, hcLook.panelSurface)
            if (hcProfileRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                failures += "${palette.key}[hc,profileSecondary]: ${"%.2f".format(hcProfileRatio)}:1 < 7.0:1"
            }
        }

        assertTrue(
            "MoreScreenResolvers Aero gloss contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun nestedAeroGlossBackdropPolicyAndTabRowSuppressDoubleGlossAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val failures = mutableListOf<String>()
        val epsilon = 0.01

        for (palette in Palettes.ALL) {
            for (pack in glossPacks) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = false)
                val tag = "${palette.key}×${pack.key}"

                // 1. Standalone surface outside Aero gloss host owns shader backdrop
                val (_, outerPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.CARD,
                    inAeroGlossHost = false,
                )
                if (!outerPolicy.useShaderBackdrop || outerPolicy.surfaceColor != Color.Transparent) {
                    failures += "$tag outer surface must activate Aero gloss shader backdrop"
                }

                // 2. Neutral nested surface & card suppress second gloss pass, zero elevation, keep tonal inset + 1dp hairline border
                val (nestedStyle, nestedPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.TILE,
                    inAeroGlossHost = true,
                )
                val isLightRef = ColorContrast.relativeLuminance(nestedStyle.containerColor.copy(alpha = 1f)) >= 0.35
                val expectedInset = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = isLightRef)
                if (nestedPolicy.useShaderBackdrop) {
                    failures += "$tag nested surface must disable useShaderBackdrop"
                }
                if (nestedPolicy.tonalElevation != 0.dp || nestedPolicy.shadowElevation != 0.dp) {
                    failures += "$tag nested surface must zero elevations (tonal=${nestedPolicy.tonalElevation}, shadow=${nestedPolicy.shadowElevation})"
                }
                if (nestedPolicy.surfaceColor != expectedInset) {
                    failures += "$tag nested neutral surface must use tonal inset fill"
                }
                if (nestedPolicy.surfaceBorder?.width != 1.dp) {
                    failures += "$tag nested neutral surface must retain 1dp hairline border"
                }

                val nestedCardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    inAeroGlossHost = true,
                )
                if (nestedCardPolicy.useShaderBackdrop) {
                    failures += "$tag nested card must disable useShaderBackdrop"
                }
                if (nestedCardPolicy.tonalElevation != 0.dp || nestedCardPolicy.shadowElevation != 0.dp) {
                    failures += "$tag nested card must zero elevations"
                }
                if (nestedCardPolicy.surfaceBorder?.width != 1.dp) {
                    failures += "$tag nested card must retain 1dp hairline border"
                }

                // 3. Semantic banner action buttons (ShowFriendsOnlyHudBanner / WorldFrozenBanner) keep semantic fill and caller border without second gloss
                for ((toneName, tone) in listOf("PRIMARY" to ContainerTone.PRIMARY, "SECONDARY" to ContainerTone.SECONDARY)) {
                    val actionColors = cs.opaqueContainerColors(tone)
                    val callerBorder = BorderStroke(1.dp, cs.primary)
                    val (bannerActionStyle, bannerActionPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        containerColor = actionColors.container,
                        contentColor = actionColors.content,
                        border = callerBorder,
                        inAeroGlossHost = true,
                    )
                    if (bannerActionPolicy.useShaderBackdrop) {
                        failures += "$tag nested $toneName banner action must skip second gloss pass"
                    }
                    if (bannerActionPolicy.surfaceColor != actionColors.container) {
                        failures += "$tag nested $toneName banner action must preserve semantic container color"
                    }
                    if (bannerActionPolicy.surfaceBorder != bannerActionStyle.border || bannerActionPolicy.surfaceBorder?.width != 1.dp) {
                        failures += "$tag nested $toneName banner action must preserve caller border"
                    }
                    val actionTextRatio = ColorContrast.contrastRatio(actionColors.content, actionColors.container)
                    if (actionTextRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                        failures += "$tag nested $toneName banner action contrast ${"%.2f".format(actionTextRatio)}:1 < 4.5:1"
                    }
                }

                // 4. Nested ThemedTabRow inside an Aero gloss host uses tonal inset fill and passes 4.5:1 text / 3.0:1 chrome
                val nestedTabRow = resolveThemedTabRowStyle(
                    look = look,
                    inFrostedHost = false,
                    glassEnabled = true,
                    colorScheme = cs,
                    inAeroGlossHost = true,
                )
                val expectedTabInset = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = look.isLight)
                if (nestedTabRow.containerColor != expectedTabInset) {
                    failures += "$tag nested tab row must use tonal inset container color"
                }
                val hostBase = cs.surfaceContainerHigh.copy(alpha = 1f)
                val hostGlossed = ColorContrast.aeroGlossCompositedSurface(
                    base = hostBase,
                    highlight = look.specularHighlight,
                )
                val tabEnvelope = listOf(
                    hostBase,
                    hostGlossed,
                    ColorContrast.compositeOver(expectedTabInset, hostBase),
                    ColorContrast.compositeOver(expectedTabInset, hostGlossed),
                )
                for (bg in tabEnvelope) {
                    val contentRatio = ColorContrast.contrastRatio(nestedTabRow.contentColor, bg)
                    if (contentRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                        failures += "$tag nested tab row contentColor ${"%.2f".format(contentRatio)}:1 < 4.5:1"
                    }
                    val unselectedRatio = ColorContrast.contrastRatio(nestedTabRow.unselectedContentColor, bg)
                    if (unselectedRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                        failures += "$tag nested tab row unselectedContentColor ${"%.2f".format(unselectedRatio)}:1 < 4.5:1"
                    }
                    val dividerRatio = ColorContrast.contrastRatio(nestedTabRow.dividerColor, bg)
                    if (dividerRatio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                        failures += "$tag nested tab row dividerColor ${"%.2f".format(dividerRatio)}:1 < 3.0:1"
                    }
                }

                // 5. High-contrast mode resolves STANDARD treatment and passes 7.0:1 text / 4.5:1 chrome
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
                val hcTabRow = resolveThemedTabRowStyle(
                    look = hcLook,
                    inFrostedHost = false,
                    glassEnabled = true,
                    colorScheme = hcCs,
                    inAeroGlossHost = true,
                )
                val hcBg = hcTabRow.containerColor.copy(alpha = 1f)
                val hcContentRatio = ColorContrast.contrastRatio(hcTabRow.contentColor, hcBg)
                if (hcContentRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                    failures += "$tag high-contrast nested tab row contentColor ${"%.2f".format(hcContentRatio)}:1 < 7.0:1"
                }
                val hcUnselectedRatio = ColorContrast.contrastRatio(hcTabRow.unselectedContentColor, hcBg)
                if (hcUnselectedRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                    failures += "$tag high-contrast nested tab row unselectedContentColor ${"%.2f".format(hcUnselectedRatio)}:1 < 7.0:1"
                }
                val hcDividerRatio = ColorContrast.contrastRatio(hcTabRow.dividerColor, hcBg)
                if (hcDividerRatio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME - epsilon) {
                    failures += "$tag high-contrast nested tab row dividerColor ${"%.2f".format(hcDividerRatio)}:1 < 4.5:1"
                }
            }
        }

        // 6. Non-gloss packs (FROSTED, AQUA_PORCELAIN, BEVEL, STANDARD) are unaffected by inAeroGlossHost
        val samplePalette = Palettes.ALL.first()
        for (nonGlossPack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.MAC_AQUA, LayoutPacks.WIN95, LayoutPacks.DEFAULT)) {
            val cs = buildLinkpointColorScheme(samplePalette, nonGlossPack)
            val extra = buildLinkpointExtraColors(samplePalette, nonGlossPack, cs)
            val look = LookResolver.resolve(nonGlossPack, cs, extra)
            val baseline = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = look.surfaceTreatment,
                colorScheme = cs,
                glassEnabled = true,
                resolvedContainerColor = cs.surfaceContainerHigh,
                defaultBorder = look.cardBorder,
                inAeroGlossHost = false,
            )
            val withFlag = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = look.surfaceTreatment,
                colorScheme = cs,
                glassEnabled = true,
                resolvedContainerColor = cs.surfaceContainerHigh,
                defaultBorder = look.cardBorder,
                inAeroGlossHost = true,
            )
            assertEquals("${nonGlossPack.key} must be unaffected by inAeroGlossHost", baseline, withFlag)
        }

        assertTrue(
            "Nested Aero gloss backdrop & tab row contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
