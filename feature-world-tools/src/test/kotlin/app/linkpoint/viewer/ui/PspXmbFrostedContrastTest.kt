package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM WCAG 2.2 AA contrast verification for PSP XMB frosted card tokens
 * (`textButtonContent`, `chipInactiveContent`, and `PSP_XMB_FROSTED` profile avatar border)
 * across all 64 canonical palettes in both frosted (`glassEnabled = true`) and opaque
 * (`glassEnabled = false`) modes.
 */
class PspXmbFrostedContrastTest {

    private companion object {
        const val CONTRAST_EPSILON = 0.01
        const val PSP_XMB_BAR_GLASS_ALPHA = 0.82f
        const val PSP_XMB_BAR_REFRACTION = 0.95f
        const val PSP_XMB_ACTIVE_HALO_ALPHA = 0.24f
    }

    private fun pspXmbFrostedChromeEnvelope(
        look: ResolvedLook,
        baseSurface: Color,
        extra: LinkpointColors,
    ): List<Color> {
        val overlaidTint = if (look.paletteOverlayEnabled) {
            applyLiquidGlassOverlayTint(
                tint = baseSurface,
                overlayColor = look.paletteOverlayColor,
                overlayOpacity = look.paletteOverlayOpacity,
                overlayBlendMode = look.paletteOverlayBlendMode,
            )
        } else {
            baseSurface
        }
        val resolvedTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = overlaidTint,
            alpha = PSP_XMB_BAR_GLASS_ALPHA,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = PSP_XMB_BAR_REFRACTION,
        )
        return ColorContrast.liquidGlassCompositeEnvelope(
            tint = resolvedTint,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = PSP_XMB_BAR_REFRACTION,
        )
    }

    private fun pspXmbFrostedCardEnvelope(
        cardSurface: Color,
        highlight: Color,
        isLight: Boolean,
    ): List<Color> {
        val tint = ColorContrast.resolveLiquidGlassTint(
            baseTint = cardSurface,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        )
        return ColorContrast.liquidGlassCompositeEnvelope(
            tint = tint,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        )
    }

    private fun assertMinContrast(
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1",
            ratio >= minRatio - CONTRAST_EPSILON,
        )
    }

    @Test
    fun pspXmbTextButtonAndInactiveChipContent_meetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("noir", "emerald")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB)
            val look = LookResolver.resolve(LayoutPacks.PSP_XMB, scheme, extra)
            assertEquals(SurfaceTreatment.FROSTED, look.surfaceTreatment)

            val envelope = pspXmbFrostedCardEnvelope(
                cardSurface = look.cardSurface,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            assertEquals(4, envelope.size)

            // textButtonContent >= 4.5:1 against opaque cardSurface and frostedCardEnvelope
            assertMinContrast(
                "${palette.key} PSP_XMB textButtonContent vs opaque cardSurface",
                look.textButtonContent,
                look.cardSurface,
                ColorContrast.WCAG_AA_TEXT,
            )
            envelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} PSP_XMB textButtonContent vs frostedCardEnvelope[$idx]",
                    look.textButtonContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // chipInactiveContent >= 4.5:1 against chipInactiveContainer, opaque cardSurface, and frostedCardEnvelope
            assertMinContrast(
                "${palette.key} PSP_XMB chipInactiveContent vs chipInactiveContainer",
                look.chipInactiveContent,
                look.chipInactiveContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} PSP_XMB chipInactiveContent vs opaque cardSurface",
                look.chipInactiveContent,
                look.cardSurface,
                ColorContrast.WCAG_AA_TEXT,
            )
            envelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} PSP_XMB chipInactiveContent vs frostedCardEnvelope[$idx]",
                    look.chipInactiveContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun pspXmbProfileAvatarBorder_meetsWcagAaChromeContrastInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("cyber_ice", "noir", "emerald")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB)
            val look = LookResolver.resolve(LayoutPacks.PSP_XMB, scheme, extra)
            assertEquals(PreviewCardChrome.PSP_XMB_FROSTED, look.previewCardChrome)

            val avatarBorder = resolveMoreProfileAvatarBorder(look = look, colorScheme = scheme)
            assertNotNull("${palette.key} PSP_XMB_FROSTED avatarBorder must not be null", avatarBorder)
            assertEquals(
                "${palette.key} PSP_XMB_FROSTED avatarBorder must reuse look.cardBorder",
                look.cardBorder,
                avatarBorder,
            )

            val borderColor = (avatarBorder!!.brush as SolidColor).value
            val opaqueChrome = resolveMoreHubChromeConfig(
                layout = LayoutPacks.PSP_XMB,
                look = look,
                glassEnabled = false,
            )
            assertMinContrast(
                "${palette.key} PSP_XMB_FROSTED avatarBorder vs opaque profileSurfaceColor",
                borderColor,
                opaqueChrome.profileSurfaceColor,
                ColorContrast.WCAG_AA_CHROME,
            )

            val frostedEnvelope = pspXmbFrostedCardEnvelope(
                cardSurface = look.cardSurface,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            frostedEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} PSP_XMB_FROSTED avatarBorder vs frostedCardEnvelope[$idx]",
                    borderColor,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun resolveMoreProfileAvatarBorder_fallsBackToLiquidGlassRimBorderAndPreservesNonFrostedLayouts() {
        val palette = Palettes.ALL.first()
        val pspScheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB)
        val pspExtra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB)
        val pspLookWithoutCardBorder = LookResolver.resolve(LayoutPacks.PSP_XMB, pspScheme, pspExtra)
            .copy(cardBorder = null)
        assertEquals(
            BorderStroke(1.dp, pspLookWithoutCardBorder.liquidGlassRimBorder),
            resolveMoreProfileAvatarBorder(look = pspLookWithoutCardBorder, colorScheme = pspScheme),
        )

        val aquaScheme = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA)
        val aquaExtra = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA)
        val aquaLook = LookResolver.resolve(LayoutPacks.MAC_AQUA, aquaScheme, aquaExtra)
        assertEquals(PreviewCardChrome.MAC_AQUA_PINSTRIPE, aquaLook.previewCardChrome)
        assertEquals(
            BorderStroke(1.dp, aquaScheme.outlineVariant),
            resolveMoreProfileAvatarBorder(look = aquaLook, colorScheme = aquaScheme),
        )

        val skeuoScheme = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        val skeuoExtra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
        val skeuoLook = LookResolver.resolve(LayoutPacks.SKEUOMORPH, skeuoScheme, skeuoExtra)
        assertEquals(PreviewCardChrome.SKEUOMORPH_TACTILE, skeuoLook.previewCardChrome)
        assertEquals(
            BorderStroke(1.dp, skeuoScheme.outlineVariant),
            resolveMoreProfileAvatarBorder(look = skeuoLook, colorScheme = skeuoScheme),
        )
    }

    @Test
    fun pspXmbShellChromeColors_meetWcagAaAcrossAll64PalettesInFrostedAndOpaqueModes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("emerald", "stargate_atlantis", "noir", "cyber_ice")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PSP_XMB)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.PSP_XMB)
            val look = LookResolver.resolve(LayoutPacks.PSP_XMB, scheme, extra, palette.effects)
            assertEquals(SurfaceTreatment.FROSTED, look.surfaceTreatment)

            val frostedColors = resolvePspXmbChromeColors(
                look = look,
                colorScheme = scheme,
                glassEnabled = true,
            )
            assertEquals(look.liquidGlassForeground, frostedColors.primaryForeground)
            assertEquals(look.liquidGlassSecondaryForeground, frostedColors.secondaryForeground)
            assertEquals(look.liquidGlassAccentForeground, frostedColors.accentForeground)

            val barEnvelope = pspXmbFrostedChromeEnvelope(
                look = look,
                baseSurface = scheme.surfaceContainerHigh,
                extra = extra,
            )
            assertEquals(4, barEnvelope.size)

            val activeHaloOverlay = scheme.primary.copy(alpha = PSP_XMB_ACTIVE_HALO_ALPHA)
            barEnvelope.forEachIndexed { idx, bg ->
                val prefix = "${palette.key} PSP_XMB frosted barEnvelope[$idx]"
                assertMinContrast(
                    "$prefix primaryForeground",
                    frostedColors.primaryForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$prefix secondaryForeground",
                    frostedColors.secondaryForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$prefix header subtitle (accentForeground)",
                    frostedColors.accentForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$prefix active icon/underline/dot (accentForeground)",
                    frostedColors.accentForeground,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )

                val haloBackground = ColorContrast.compositeOver(activeHaloOverlay, bg)
                assertMinContrast(
                    "$prefix active icon over 0.24f halo",
                    frostedColors.accentForeground,
                    haloBackground,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            val railEnvelope = pspXmbFrostedChromeEnvelope(
                look = look,
                baseSurface = scheme.surfaceContainerLow,
                extra = extra,
            )
            assertEquals(4, railEnvelope.size)
            railEnvelope.forEachIndexed { idx, bg ->
                val prefix = "${palette.key} PSP_XMB frosted railEnvelope[$idx] (surfaceContainerLow)"
                assertMinContrast(
                    "$prefix primaryForeground (merged rail overflow icon)",
                    frostedColors.primaryForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$prefix secondaryForeground",
                    frostedColors.secondaryForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "$prefix accentForeground",
                    frostedColors.accentForeground,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            val opaqueColors = resolvePspXmbChromeColors(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
            )
            assertEquals(scheme.onSurface, opaqueColors.primaryForeground)
            assertEquals(scheme.onSurfaceVariant, opaqueColors.secondaryForeground)
            assertEquals(scheme.primary, opaqueColors.accentForeground)

            val opaqueBarSurface = scheme.surfaceContainerLow.copy(alpha = 1f)
            assertMinContrast(
                "${palette.key} PSP_XMB opaque primaryForeground",
                opaqueColors.primaryForeground,
                opaqueBarSurface,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} PSP_XMB opaque secondaryForeground",
                opaqueColors.secondaryForeground,
                opaqueBarSurface,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} PSP_XMB opaque accentForeground (subtitle/active)",
                opaqueColors.accentForeground,
                opaqueBarSurface,
                ColorContrast.WCAG_AA_CHROME,
            )
            val opaqueHaloBackground = ColorContrast.compositeOver(activeHaloOverlay, opaqueBarSurface)
            assertMinContrast(
                "${palette.key} PSP_XMB opaque active icon over 0.24f halo",
                opaqueColors.accentForeground,
                opaqueHaloBackground,
                ColorContrast.WCAG_AA_CHROME,
            )

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun pspXmbOpaqueOverflowChevronTint_meetsWcagAaChromeAgainstSurfaceContainerLowAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val divergingPalettes = setOf("retro_os", "metro_zune", "metro_cyan")
        var checkedDiverging = 0

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val scheme = buildLinkpointColorScheme(
                    palette = palette,
                    layout = LayoutPacks.PSP_XMB,
                    highContrast = highContrast,
                )
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = LayoutPacks.PSP_XMB,
                    scheme = scheme,
                    highContrast = highContrast,
                )
                val look = LookResolver.resolve(
                    layout = LayoutPacks.PSP_XMB,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    highContrast = highContrast,
                )
                assertEquals(
                    if (highContrast) SurfaceTreatment.STANDARD else SurfaceTreatment.FROSTED,
                    look.surfaceTreatment,
                )

                val chevronTint = resolveAdaptiveNavOverflowChevronTint(
                    colorScheme = scheme,
                    look = look,
                    surfaceTreatment = look.surfaceTreatment,
                    fadeColor = scheme.surfaceContainerLow,
                    glassEnabled = false,
                )
                val modeLabel = if (highContrast) "High Contrast" else "standard"
                assertMinContrast(
                    "${palette.key} ($modeLabel) PSP_XMB opaque overflow chevron vs surfaceContainerLow",
                    chevronTint,
                    scheme.surfaceContainerLow.copy(alpha = 1f),
                    ColorContrast.chromeFloor(highContrast),
                )
            }

            if (palette.key in divergingPalettes) {
                checkedDiverging++
            }
        }

        assertEquals(divergingPalettes.size, checkedDiverging)
    }

    @Test
    fun pspXmbHighContrastShellRuleWidthAndOpaqueHeaderDivider_meet45To1ContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(
            0.75.dp,
            resolveShellRuleWidth(LayoutPacks.PSP_XMB.borderWidth, fallback = 0.75.dp),
        )

        for (palette in Palettes.ALL) {
            val stdScheme = buildLinkpointColorScheme(
                palette = palette,
                layout = LayoutPacks.PSP_XMB,
                highContrast = false,
            )
            val stdExtra = buildLinkpointExtraColors(
                palette = palette,
                layout = LayoutPacks.PSP_XMB,
                scheme = stdScheme,
                highContrast = false,
            )
            val stdLook = LookResolver.resolve(
                layout = LayoutPacks.PSP_XMB,
                colorScheme = stdScheme,
                extra = stdExtra,
                paletteEffects = palette.effects,
                highContrast = false,
            )
            val hcScheme = buildLinkpointColorScheme(
                palette = palette,
                layout = LayoutPacks.PSP_XMB,
                highContrast = true,
            )
            val hcExtra = buildLinkpointExtraColors(
                palette = palette,
                layout = LayoutPacks.PSP_XMB,
                scheme = hcScheme,
                highContrast = true,
            )
            val hcLook = LookResolver.resolve(
                layout = LayoutPacks.PSP_XMB,
                colorScheme = hcScheme,
                extra = hcExtra,
                paletteEffects = palette.effects,
                highContrast = true,
            )

            assertEquals(
                "${palette.key} PSP_XMB standard rule width must stay 0.75.dp",
                0.75.dp,
                resolveShellRuleWidth(LayoutPacks.PSP_XMB.borderWidth, fallback = 0.75.dp),
            )
            assertEquals(
                "${palette.key} PSP_XMB High Contrast controlBorderWidth must be 2.dp",
                2.dp,
                hcLook.controlBorderWidth,
            )
            assertEquals(
                "${palette.key} PSP_XMB High Contrast rule width must scale to 2.dp",
                2.dp,
                resolveHighContrastShellRuleWidth(
                    layoutBorderWidth = LayoutPacks.PSP_XMB.borderWidth,
                    controlBorderWidth = hcLook.controlBorderWidth,
                    fallback = 0.75.dp,
                ),
            )
            assertEquals(
                "${palette.key} PSP_XMB standard controlBorderWidth must stay 1.dp",
                1.dp,
                stdLook.controlBorderWidth,
            )
            assertEquals(
                "${palette.key} PSP_XMB High Contrast headerDividerColor must be opaque",
                1f,
                hcLook.headerDividerColor.alpha,
                0.001f,
            )
            assertMinContrast(
                "${palette.key} PSP_XMB High Contrast headerDividerColor vs surfaceContainerLow",
                hcLook.headerDividerColor,
                hcScheme.surfaceContainerLow.copy(alpha = 1f),
                ColorContrast.chromeFloor(highContrast = true),
            )
        }
    }

    @Test
    fun pspXmbActiveTabHaloAndIcon_meetTextContrastFloorAcrossAll64PalettesInStandardAndHighContrastModes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf("liquid_glass", "solarpunk", "emerald", "noir", "cyber_ice")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val scheme = buildLinkpointColorScheme(
                    palette = palette,
                    layout = LayoutPacks.PSP_XMB,
                    highContrast = highContrast,
                )
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = LayoutPacks.PSP_XMB,
                    scheme = scheme,
                    highContrast = highContrast,
                )
                val look = LookResolver.resolve(
                    layout = LayoutPacks.PSP_XMB,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    highContrast = highContrast,
                )
                val textFloor = ColorContrast.textFloor(highContrast)
                val modeLabel = if (highContrast) "High Contrast" else "standard"
                val opaqueBarSurface = scheme.surfaceContainerLow.copy(alpha = 1f)
                val frostedRailEnvelope = pspXmbFrostedChromeEnvelope(
                    look = look,
                    baseSurface = scheme.surfaceContainerLow,
                    extra = extra,
                )

                for (glassEnabled in listOf(false, true)) {
                    val chromeColors = resolvePspXmbChromeColors(
                        look = look,
                        colorScheme = scheme,
                        glassEnabled = glassEnabled,
                    )
                    val glassLabel = if (glassEnabled) "glass" else "opaque"
                    val compositedOpaqueHalo = ColorContrast.compositeOver(
                        chromeColors.activeHaloColor,
                        opaqueBarSurface,
                    )
                    assertMinContrast(
                        "${palette.key} ($modeLabel, $glassLabel) PSP_XMB activeIconForeground vs composited activeHaloColor over surfaceContainerLow",
                        chromeColors.activeIconForeground,
                        compositedOpaqueHalo,
                        textFloor,
                    )

                    if (glassEnabled && !highContrast) {
                        frostedRailEnvelope.forEachIndexed { idx, frostedBg ->
                            val compositedFrostedHalo = ColorContrast.compositeOver(
                                chromeColors.activeHaloColor,
                                frostedBg,
                            )
                            assertMinContrast(
                                "${palette.key} ($modeLabel, $glassLabel) PSP_XMB activeIconForeground vs composited activeHaloColor over frostedRailEnvelope[$idx]",
                                chromeColors.activeIconForeground,
                                compositedFrostedHalo,
                                textFloor,
                            )
                        }
                    }
                }
            }

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }
}
