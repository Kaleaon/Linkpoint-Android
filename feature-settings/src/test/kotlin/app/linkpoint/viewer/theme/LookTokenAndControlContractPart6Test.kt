package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import app.linkpoint.viewer.ui.components.resolveFrostedControlSurface
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveNestedFrostedActiveChipBorderColor
import app.linkpoint.viewer.ui.components.resolveNestedFrostedInsetEnvelope
import app.linkpoint.viewer.ui.components.resolveParcelAudioBarFrostedSurface
import app.linkpoint.viewer.ui.components.resolveThemedCardAccentBarColor
import app.linkpoint.viewer.ui.components.resolveThemedCardSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedChipAccentLook
import app.linkpoint.viewer.ui.components.resolveThemedChipFrostedRimColor
import app.linkpoint.viewer.ui.components.resolveThemedOutlinedButtonBorder
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.previewCardBorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LookTokenAndControlContractPart6Test : LookTokenAndControlContractTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun frostedPacksMeetCompositeEnvelopeWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )

        fun frostedEnvelope(
            look: ResolvedLook,
            extra: LinkpointColors,
            baseSurface: Color,
            alpha: Float,
            refractionStrength: Float,
        ): List<Color> {
            val baseWithOverlay = if (look.paletteOverlayEnabled) {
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
                baseTint = baseWithOverlay,
                alpha = alpha,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
            return listOf(baseSurface.copy(alpha = 1f)) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = resolvedTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
        }

        for (pack in frostedPacks) {
            assertEquals("${pack.key} must resolve SurfaceTreatment.FROSTED", SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(pack))
            for (palette in Palettes.ALL) {
                val tag = "${palette.key} × ${pack.key}"
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects)

                val cardEnvelope = frostedEnvelope(
                    look = look,
                    extra = extra,
                    baseSurface = look.cardContrastSurface,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                )
                for (bg in cardEnvelope) {
                    assertMinContrast("$tag textButtonContent", look.textButtonContent, bg, ColorContrast.WCAG_AA_TEXT)
                }

                val chipEnvelope = frostedEnvelope(
                    look = look,
                    extra = extra,
                    baseSurface = look.chipInactiveContainer,
                    alpha = 0.76f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                ) + cardEnvelope
                for (bg in chipEnvelope) {
                    assertMinContrast("$tag chipInactiveContent", look.chipInactiveContent, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag chipBorderColor", look.chipBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }

                val segRefBg = if (look.segInactiveContainer == Color.Transparent) cs.surface else look.segInactiveContainer
                val segEnvelope = frostedEnvelope(
                    look = look,
                    extra = extra,
                    baseSurface = segRefBg,
                    alpha = 0.72f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                ) + cardEnvelope
                for (bg in segEnvelope) {
                    assertMinContrast("$tag segInactiveContent", look.segInactiveContent, bg, ColorContrast.WCAG_AA_TEXT)
                }

                val inputEnvelope = frostedEnvelope(
                    look = look,
                    extra = extra,
                    baseSurface = look.inputContainer,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                ) + cardEnvelope
                for (bg in inputEnvelope) {
                    assertMinContrast("$tag inputTextColor", look.inputTextColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag inputPlaceholderColor", look.inputPlaceholderColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag inputFocusedBorder", look.inputFocusedBorder, bg, ColorContrast.WCAG_AA_CHROME)
                    assertMinContrast("$tag inputUnfocusedBorder", look.inputUnfocusedBorder, bg, ColorContrast.WCAG_AA_CHROME)
                }

                // Verify frosted control surface tint, surface polarity, overlay-before-calibration,
                // foreground calibration, and rim border resolution across all frosted controls
                val controlSpecs = listOf(
                    Triple("textField", look.inputContainer, ColorContrast.LIQUID_GLASS_CARD_ALPHA),
                    Triple("chip", look.chipInactiveContainer, 0.76f),
                    Triple("tabRow", cs.surfaceContainerHigh, ColorContrast.LIQUID_GLASS_CARD_ALPHA),
                    Triple("tonalIconBtn", cs.secondaryContainer, 0.80f),
                    Triple("segBar", segRefBg, 0.72f),
                )
                for ((controlName, baseContainer, alpha) in controlSpecs) {
                    val spec = resolveFrostedControlSurface(
                        baseContainer = baseContainer,
                        alpha = alpha,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        rawBorderColor = cs.outlineVariant,
                        look = look,
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                    )
                    assertEquals("$tag $controlName pre-overlaid tint must equal effectiveTint", spec.tint, spec.effectiveTint)
                    assertEquals(
                        "$tag $controlName polarity must derive from baseContainer",
                        ColorContrast.isLightSurface(baseContainer),
                        spec.isLight,
                    )
                    for (bg in spec.compositeEnvelope) {
                        assertMinContrast("$tag $controlName rimBorder", spec.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                    }
                }

                // Selected ThemedChip: derives polarity from primary active container, calibrates foreground >= 4.5:1,
                // and routes enabled active frosted rim through frostedChipSurface.rimBorderColor >= look.chromeFloor
                val stateTokens = ThemedControlStateTokens.resolve(
                    look = look,
                    colorScheme = cs,
                    highContrast = false,
                )
                val selectedChipSpec = resolveFrostedControlSurface(
                    baseContainer = look.chipActiveContainer,
                    alpha = 0.88f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = look.chipBorderColor,
                    look = look,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                assertEquals(
                    "$tag selectedChip polarity must match ColorContrast.isLightSurface(chipActiveContainer)",
                    ColorContrast.isLightSurface(look.chipActiveContainer),
                    selectedChipSpec.isLight,
                )
                val selectedChipRim = resolveThemedChipFrostedRimColor(
                    frostedChipSurface = selectedChipSpec,
                    enabled = true,
                    isActiveVisual = true,
                    stateTokens = stateTokens,
                )
                assertEquals(
                    "$tag enabled active frosted chip must use calibrated rimBorderColor",
                    selectedChipSpec.rimBorderColor,
                    selectedChipRim,
                )
                assertEquals(
                    "$tag disabled active frosted chip must preserve chipDisabledSelectedBorderColor",
                    stateTokens.chipDisabledSelectedBorderColor,
                    resolveThemedChipFrostedRimColor(
                        frostedChipSurface = selectedChipSpec,
                        enabled = false,
                        isActiveVisual = true,
                        stateTokens = stateTokens,
                    ),
                )
                val selectedChipFg = selectedChipSpec.calibrateForeground(look.chipActiveContent)
                for (bg in selectedChipSpec.compositeEnvelope) {
                    assertMinContrast("$tag selectedChip fg", selectedChipFg, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag selectedChip rimBorder", selectedChipRim, bg, look.chromeFloor)
                }

                // Nested active frosted chip border meets look.chromeFloor against the nested inset envelope
                val nestedActiveBorder = resolveNestedFrostedActiveChipBorderColor(
                    look = look,
                    colorScheme = cs,
                    isLight = look.isLight,
                )
                val nestedActiveEnvelope = resolveNestedFrostedInsetEnvelope(
                    look = look,
                    colorScheme = cs,
                    isLight = look.isLight,
                    insetColor = look.chipActiveContainer.copy(alpha = 0.88f),
                )
                for (bg in nestedActiveEnvelope) {
                    assertMinContrast("$tag nestedActiveChip border", nestedActiveBorder, bg, look.chromeFloor)
                }

                // Custom accent active frosted chip via resolveThemedChipAccentLook also meets look.chromeFloor
                val accentLook = resolveThemedChipAccentLook(
                    look = look,
                    colorScheme = cs,
                    accent = cs.tertiary,
                )
                val accentChipSpec = resolveFrostedControlSurface(
                    baseContainer = accentLook.chipActiveContainer,
                    alpha = 0.88f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = accentLook.chipBorderColor,
                    look = accentLook,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                val accentChipRim = resolveThemedChipFrostedRimColor(
                    frostedChipSurface = accentChipSpec,
                    enabled = true,
                    isActiveVisual = true,
                    stateTokens = stateTokens,
                )
                for (bg in accentChipSpec.compositeEnvelope) {
                    assertMinContrast("$tag accent selectedChip rimBorder", accentChipRim, bg, accentLook.chromeFloor)
                }

                // High Contrast mode: active standalone & nested frosted chip rims honor look.chromeFloor (4.5:1)
                val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
                val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, palette.effects, highContrast = true)
                val hcStateTokens = ThemedControlStateTokens.resolve(
                    look = hcLook,
                    colorScheme = hcCs,
                    highContrast = true,
                )
                val hcSelectedChipSpec = resolveFrostedControlSurface(
                    baseContainer = hcLook.chipActiveContainer,
                    alpha = 0.88f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = hcLook.chipBorderColor,
                    look = hcLook,
                    highlight = hcExtra.specularHighlight,
                    isLight = hcExtra.isLight,
                )
                val hcSelectedChipRim = resolveThemedChipFrostedRimColor(
                    frostedChipSurface = hcSelectedChipSpec,
                    enabled = true,
                    isActiveVisual = true,
                    stateTokens = hcStateTokens,
                )
                assertEquals(
                    "$tag HC enabled active frosted chip must use calibrated rimBorderColor",
                    hcSelectedChipSpec.rimBorderColor,
                    hcSelectedChipRim,
                )
                for (bg in hcSelectedChipSpec.compositeEnvelope) {
                    assertMinContrast("$tag HC selectedChip rimBorder", hcSelectedChipRim, bg, hcLook.chromeFloor)
                }
                val hcNestedActiveBorder = resolveNestedFrostedActiveChipBorderColor(
                    look = hcLook,
                    colorScheme = hcCs,
                    isLight = hcLook.isLight,
                )
                val hcNestedActiveEnvelope = resolveNestedFrostedInsetEnvelope(
                    look = hcLook,
                    colorScheme = hcCs,
                    isLight = hcLook.isLight,
                    insetColor = hcLook.chipActiveContainer.copy(alpha = 0.88f),
                )
                for (bg in hcNestedActiveEnvelope) {
                    assertMinContrast("$tag HC nestedActiveChip border", hcNestedActiveBorder, bg, hcLook.chromeFloor)
                }

                // Inactive ThemedChip: text >= 4.5:1 and rim border >= 3.0:1
                val inactiveChipSpec = resolveFrostedControlSurface(
                    baseContainer = look.chipInactiveContainer,
                    alpha = 0.76f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = look.chipBorderColor,
                    look = look,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                assertEquals(
                    "$tag disabled inactive frosted chip must preserve chipDisabledBorderColor",
                    stateTokens.chipDisabledBorderColor,
                    resolveThemedChipFrostedRimColor(
                        frostedChipSurface = inactiveChipSpec,
                        enabled = false,
                        isActiveVisual = false,
                        stateTokens = stateTokens,
                    ),
                )
                val inactiveChipFg = inactiveChipSpec.calibrateForeground(look.chipInactiveContent)
                for (bg in inactiveChipSpec.compositeEnvelope) {
                    assertMinContrast("$tag inactiveChip fg", inactiveChipFg, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag inactiveChip rimBorder", inactiveChipSpec.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }

                // ThemedFilledTonalIconButton: calibrated onSecondaryContainer >= 4.5:1 and rim >= 3.0:1
                val tonalIconSpec = resolveFrostedControlSurface(
                    baseContainer = cs.secondaryContainer,
                    alpha = 0.80f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = cs.outlineVariant,
                    look = look,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                val tonalIconFg = tonalIconSpec.calibrateForeground(cs.onSecondaryContainer)
                for (bg in tonalIconSpec.compositeEnvelope) {
                    assertMinContrast("$tag tonalIconBtn fg", tonalIconFg, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag tonalIconBtn rimBorder", tonalIconSpec.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }

                // ThemedButton(OUTLINED): text >= 4.5:1 and rim border >= 3.0:1
                val outlinedBtnSpec = resolveFrostedControlSurface(
                    baseContainer = cs.surfaceContainerHigh,
                    alpha = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_ALPHA,
                    refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
                    rawBorderColor = look.outlinedButtonBorder,
                    look = look,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                val outlinedBtnFg = outlinedBtnSpec.calibrateForeground(look.outlinedButtonContent)
                for (bg in outlinedBtnSpec.compositeEnvelope) {
                    assertMinContrast("$tag outlinedBtn fg", outlinedBtnFg, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag outlinedBtn rimBorder", outlinedBtnSpec.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }

                // Elevated frosted surface (Modifier.themedSurfaceTreatment): cardContentColor, onSurface, onSurfaceVariant >= 4.5:1, rim >= 3.0:1
                val elevatedSurfaceSpec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = cs.surfaceContainerHigh,
                    isLight = extra.isLight,
                    colorScheme = cs,
                    frostedRimBorderColor = cs.outlineVariant,
                    rawContentColor = look.cardContentColor,
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
                for (bg in elevatedSurfaceSpec.compositeEnvelope) {
                    assertMinContrast("$tag elevatedSurface cardContentColor", elevatedSurfaceSpec.contentColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag elevatedSurface onSurface", elevatedSurfaceSpec.onSurface, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag elevatedSurface onSurfaceVariant", elevatedSurfaceSpec.onSurfaceVariant, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag elevatedSurface rimBorder", elevatedSurfaceSpec.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }

                // ParcelAudioBar: title >= 4.5:1, icons >= 4.5:1, and rim border >= 3.0:1
                val parcelAudioHighlight = if (extra.isLight) cs.surfaceContainerLowest else extra.specularHighlight
                val parcelAudioSpec = resolveParcelAudioBarFrostedSurface(
                    colorScheme = cs,
                    look = look,
                    highlight = parcelAudioHighlight,
                    isLight = extra.isLight,
                )
                for (bg in parcelAudioSpec.surface.compositeEnvelope) {
                    assertMinContrast("$tag parcelAudioBar title", parcelAudioSpec.titleColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag parcelAudioBar secondaryIcon", parcelAudioSpec.secondaryIconColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag parcelAudioBar liveIcon", parcelAudioSpec.liveIconColor, bg, ColorContrast.WCAG_AA_TEXT)
                    assertMinContrast("$tag parcelAudioBar rimBorder", parcelAudioSpec.surface.rimBorderColor, bg, ColorContrast.WCAG_AA_CHROME)
                }
            }
        }

        // MAC_AQUA must remain SurfaceTreatment.AQUA_PORCELAIN (excluded from frosted clamping)
        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, LookResolver.surfaceTreatmentFor(LayoutPacks.MAC_AQUA))
    }

    @Test
    fun artDecoRuleHeaderColorsUseWcagVerifiedAccentAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(HeadStyle.RULE, LayoutPacks.RULE_RAIL.look.head)

        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${LayoutPacks.RULE_RAIL.key}"
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL)
            val (headerFg, headerBg) = LookResolver.headerColorsFor(
                LayoutPacks.RULE_RAIL,
                cs.primary,
                cs,
                extra,
            )
            val expectedFg = ColorContrast.ensureMinContrast(
                cs.primary,
                cs.surfaceContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertEquals("$tag HeadStyle.RULE header bg must use surfaceContainer", cs.surfaceContainer, headerBg)
            assertEquals("$tag HeadStyle.RULE header fg must use WCAG-verified accent", expectedFg, headerFg)
            assertMinContrast("$tag HeadStyle.RULE header fg vs bg", headerFg, headerBg, ColorContrast.WCAG_AA_TEXT)

            val resolved = LookResolver.resolve(LayoutPacks.RULE_RAIL, cs, extra)
            assertEquals("$tag resolved headerBackground must match headerColorsFor", headerBg, resolved.headerBackground)
            assertEquals("$tag resolved headerForeground must match headerColorsFor", headerFg, resolved.headerForeground)
        }

        // Canonical Art Deco palette must keep raw gold tokens unaltered by contrast fallbacks.
        val decoPalette = Palettes.byKey("deco")
        val decoCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL)
        val decoExtra = buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL)
        val (decoHeaderFg, decoHeaderBg) = LookResolver.headerColorsFor(
            LayoutPacks.RULE_RAIL,
            decoCs.primary,
            decoCs,
            decoExtra,
        )
        assertEquals("paletteDeco header bg must be surfaceContainer", decoCs.surfaceContainer, decoHeaderBg)
        assertEquals("paletteDeco header fg must preserve raw primary gold", decoCs.primary, decoHeaderFg)
        assertEquals(
            "paletteDeco primary on surface must remain unaltered by WCAG AA guard",
            decoCs.primary,
            ColorContrast.ensureMinContrast(decoCs.primary, decoCs.surface, ColorContrast.WCAG_AA_TEXT),
        )
        assertEquals(
            "paletteDeco primary on surfaceContainerLow must remain unaltered by WCAG AA guard",
            decoCs.primary,
            ColorContrast.ensureMinContrast(decoCs.primary, decoCs.surfaceContainerLow, ColorContrast.WCAG_AA_TEXT),
        )
        assertEquals(
            "paletteDeco onPrimaryContainer on primaryContainer must remain unaltered by WCAG AA guard",
            decoCs.onPrimaryContainer,
            ColorContrast.bestOnColor(
                container = decoCs.primaryContainer,
                preferred = decoCs.onPrimaryContainer,
                alternate = decoCs.onSurface,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            ),
        )
    }

    @Test
    fun metroFlatCardAndTileBorderRoutingSuppressesBoxStrokesAndRoutesAccentBar() {
        val metro = LayoutPacks.METRO
        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${metro.key}"
            val cs = buildLinkpointColorScheme(palette, metro)
            val extra = buildLinkpointExtraColors(palette, metro)
            val look = LookResolver.resolve(metro, cs, extra)
            val solidBorder = look.borderStroke(cs.outlineVariant)
            val tintedBorderColor = cs.primary.copy(alpha = 0.55f)
            val gradientBorder = BorderStroke(1.dp, Brush.linearGradient(listOf(cs.primary, cs.secondary)))

            // 1. CARD and TILE suppress borderColor and SolidColor border when useDefaultBorder & allowRuleBorderRouting are true
            val cardWithBorderColor = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                borderColor = tintedBorderColor,
                useDefaultBorder = true,
            )
            val cardWithSolidBorder = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                border = solidBorder,
                useDefaultBorder = true,
            )
            assertNull("$tag Metro ThemedCard with borderColor must omit 4-sided border", cardWithBorderColor.surfaceBorder)
            assertNull("$tag Metro ThemedCard with SolidColor border must omit 4-sided border", cardWithSolidBorder.surfaceBorder)

            for (flatRole in listOf(ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE)) {
                val (restingStyle, restingPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    useDefaultBorder = true,
                )
                val directRestingStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = flatRole,
                    useDefaultBorder = true,
                )
                assertNull("$tag Metro $flatRole resting style.border must be null", restingStyle.border)
                assertNull("$tag Metro $flatRole resting surfaceBorder must be null", restingPolicy.surfaceBorder)
                assertNull("$tag Metro $flatRole direct resting style.border must be null", directRestingStyle.border)

                val (policyColorStyle, policyColorBackdrop) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    borderColor = tintedBorderColor,
                    useDefaultBorder = true,
                )
                val (policySolidStyle, policySolidBackdrop) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    border = solidBorder,
                    useDefaultBorder = true,
                )
                val directColorStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = flatRole,
                    borderColor = tintedBorderColor,
                    useDefaultBorder = true,
                )
                val directSolidStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = flatRole,
                    border = solidBorder,
                    useDefaultBorder = true,
                )
                assertNotNull("$tag Metro $flatRole resolveThemedSurfacePolicy(borderColor) style.border", policyColorStyle.border)
                assertEquals("$tag Metro $flatRole resolveThemedSurfacePolicy(borderColor) surfaceBorder", policyColorStyle.border, policyColorBackdrop.surfaceBorder)
                assertNotNull("$tag Metro $flatRole resolveThemedSurfacePolicy(border) style.border", policySolidStyle.border)
                assertEquals("$tag Metro $flatRole resolveThemedSurfacePolicy(border) surfaceBorder", policySolidStyle.border, policySolidBackdrop.surfaceBorder)
                assertNotNull("$tag Metro $flatRole resolveThemedSurfaceStyle(borderColor) border", directColorStyle.border)
                assertNotNull("$tag Metro $flatRole resolveThemedSurfaceStyle(border) border", directSolidStyle.border)

                // Opt-out flags preserve explicit borders on CARD and TILE
                val (_, noDefaultBorderPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    border = solidBorder,
                    useDefaultBorder = false,
                )
                val (_, noRoutingPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    border = solidBorder,
                    useDefaultBorder = true,
                    allowRuleBorderRouting = false,
                )
                val directNoDefaultStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = flatRole,
                    borderColor = tintedBorderColor,
                    useDefaultBorder = false,
                )
                val directNoRoutingStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = flatRole,
                    borderColor = tintedBorderColor,
                    useDefaultBorder = true,
                    allowRuleBorderRouting = false,
                )
                assertEquals("$tag Metro $flatRole useDefaultBorder=false preserves border", solidBorder, noDefaultBorderPolicy.surfaceBorder)
                assertEquals("$tag Metro $flatRole allowRuleBorderRouting=false preserves border", solidBorder, noRoutingPolicy.surfaceBorder)
                assertEquals("$tag Metro $flatRole direct useDefaultBorder=false preserves borderColor", look.borderStroke(tintedBorderColor), directNoDefaultStyle.border)
                assertEquals("$tag Metro $flatRole direct allowRuleBorderRouting=false preserves borderColor", look.borderStroke(tintedBorderColor), directNoRoutingStyle.border)

                // Non-SolidColor gradient brush borders are never silently dropped
                val (gradientStyle, gradientPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = flatRole,
                    border = gradientBorder,
                    useDefaultBorder = true,
                )
                assertEquals("$tag Metro $flatRole must preserve gradient style border", gradientBorder, gradientStyle.border)
                assertEquals("$tag Metro $flatRole must preserve gradient surfaceBorder", gradientBorder, gradientPolicy.surfaceBorder)
            }

            // 2. BADGE, PANEL, and VIEWPORT_OVERLAY preserve 4-sided caller borders (including HUD viewportOverlayBorder)
            for (preservedRole in listOf(ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY)) {
                val (colorStyle, colorPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = preservedRole,
                    borderColor = tintedBorderColor,
                    useDefaultBorder = true,
                )
                val (solidStyle, solidPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = preservedRole,
                    border = solidBorder,
                    useDefaultBorder = true,
                )
                // The policy resolves borderColor against the raw container
                // (clampOpaque = false, no explicit container), then the style
                // resolver contrast-clamps the resulting SolidColor stroke
                // against the composited container backdrop (clampOpaque =
                // true) — the same clamp the HUD overlay case below models.
                // For translucent containers (VIEWPORT_OVERLAY) that second
                // pass can raise alpha by a step (retro_os: 159 -> 160/255),
                // so the expectation must model both passes, not just one.
                fun contrastBackdrop(containerColor: Color): Color = when {
                    containerColor == Color.Transparent -> cs.surface
                    containerColor.alpha < 1f -> containerColor.compositeOver(cs.surface)
                    else -> containerColor
                }
                val policyTintedStroke = look.borderStroke(
                    color = tintedBorderColor,
                    containerColor = colorStyle.containerColor,
                    clampOpaque = false,
                )
                val expectedTintedStroke = BorderStroke(
                    policyTintedStroke.width,
                    look.resolveInteractiveBorderColor(
                        color = (policyTintedStroke.brush as SolidColor).value,
                        containerColor = contrastBackdrop(colorStyle.containerColor),
                        clampOpaque = true,
                    ),
                )
                val expectedSolidStroke = BorderStroke(
                    solidBorder.width,
                    look.resolveInteractiveBorderColor(
                        color = (solidBorder.brush as SolidColor).value,
                        containerColor = contrastBackdrop(solidStyle.containerColor),
                        clampOpaque = true,
                    ),
                )
                assertEquals("$tag Metro $preservedRole preserves borderColor style", expectedTintedStroke, colorStyle.border)
                assertEquals("$tag Metro $preservedRole preserves borderColor surfaceBorder", expectedTintedStroke, colorPolicy.surfaceBorder)
                assertEquals("$tag Metro $preservedRole preserves SolidColor style", expectedSolidStroke, solidStyle.border)
                assertEquals("$tag Metro $preservedRole preserves SolidColor surfaceBorder", expectedSolidStroke, solidPolicy.surfaceBorder)
                for ((resolved, containerColor) in listOf(
                    colorStyle.border to colorStyle.containerColor,
                    solidStyle.border to solidStyle.containerColor,
                )) {
                    val actualColor = (requireNotNull(resolved).brush as SolidColor).value
                    assertTrue(
                        "$tag Metro $preservedRole rendered border must meet 3.0:1 contrast",
                        ColorContrast.compositedContrastRatio(
                            actualColor,
                            contrastBackdrop(containerColor),
                        ) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }

            val overlayBorder = look.viewportOverlayBorder
            assertNotNull("$tag Metro viewportOverlayBorder must remain non-null for HUD overlays", overlayBorder)
            assertEquals("$tag Metro viewportOverlayBorder width must remain 1.dp", 1.dp, overlayBorder!!.width)
            val (_, hudPanelPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.PANEL,
                border = overlayBorder,
                useDefaultBorder = false,
            )
            assertEquals("$tag Metro HUD PANEL must preserve viewportOverlayBorder", overlayBorder, hudPanelPolicy.surfaceBorder)

            val (defaultOverlayStyle, defaultOverlayPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            )
            assertEquals("$tag Metro VIEWPORT_OVERLAY default containerColor must use viewportOverlaySurface", look.viewportOverlaySurface, defaultOverlayStyle.containerColor)
            assertEquals("$tag Metro VIEWPORT_OVERLAY default style.border must use viewportOverlayBorder", overlayBorder, defaultOverlayStyle.border)
            assertEquals("$tag Metro VIEWPORT_OVERLAY default policy.surfaceBorder must use viewportOverlayBorder", overlayBorder, defaultOverlayPolicy.surfaceBorder)

            val hudBorderColor = cs.hudOverlayBorderColor(look)
            val expectedHudStroke = look.borderStroke(hudBorderColor)
            val (explicitOverlayStyle, explicitOverlayPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                border = expectedHudStroke,
            )
            // Explicit SolidColor strokes are contrast-clamped against the
            // container (alpha raised minimally); width/hue routing preserved.
            val hudContrastBg = if (look.viewportOverlaySurface.alpha < 1f) {
                ColorContrast.compositeOver(look.viewportOverlaySurface, cs.surface)
            } else {
                look.viewportOverlaySurface
            }
            val clampedHudStroke = BorderStroke(
                expectedHudStroke.width,
                look.resolveInteractiveBorderColor(
                    color = hudBorderColor,
                    containerColor = hudContrastBg,
                    clampOpaque = true,
                ),
            )
            assertEquals("$tag Metro VIEWPORT_OVERLAY must preserve caller SolidColor hudOverlayBorderColor in style (contrast-clamped)", clampedHudStroke, explicitOverlayStyle.border)
            assertEquals("$tag Metro VIEWPORT_OVERLAY must preserve caller SolidColor hudOverlayBorderColor in policy (contrast-clamped)", clampedHudStroke, explicitOverlayPolicy.surfaceBorder)

            // 3. ThemedCard opt-outs and gradient border preservation
            val cardNoDefault = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                border = solidBorder,
                useDefaultBorder = false,
            )
            val cardNoRouting = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                borderColor = tintedBorderColor,
                useDefaultBorder = true,
                allowRuleBorderRouting = false,
            )
            val cardGradient = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                border = gradientBorder,
                useDefaultBorder = true,
            )
            assertEquals("$tag Metro ThemedCard useDefaultBorder=false preserves border", solidBorder, cardNoDefault.surfaceBorder)
            assertEquals("$tag Metro ThemedCard allowRuleBorderRouting=false preserves borderColor", look.borderStroke(tintedBorderColor), cardNoRouting.surfaceBorder)
            assertEquals("$tag Metro ThemedCard preserves gradient border", gradientBorder, cardGradient.surfaceBorder)

            // 4. ThemedCard 4dp accent bar routing under Metro
            assertEquals("$tag Metro cardAccentBarWidth must remain 4.dp", 4.dp, look.cardAccentBarWidth)
            assertEquals(
                "$tag Metro ThemedCard routes borderColor to accent bar when accentBarColor is null",
                tintedBorderColor,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    borderColor = tintedBorderColor,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard routes SolidColor border to accent bar when accentBarColor is null",
                cs.error,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    border = BorderStroke(1.dp, cs.error),
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard keeps explicit accentBarColor precedence over borderColor",
                cs.tertiary,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = cs.tertiary,
                    borderColor = tintedBorderColor,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard keeps explicit Color.Transparent accentBarColor opt-out",
                Color.Transparent,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = Color.Transparent,
                    borderColor = tintedBorderColor,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard ignores transparent borderColor for accent bar",
                look.cardAccentBarColor,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    borderColor = Color.Transparent,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard ignores gradient border for accent bar",
                look.cardAccentBarColor,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    border = gradientBorder,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard skips accent bar routing when useDefaultBorder=false",
                look.cardAccentBarColor,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    useDefaultBorder = false,
                    borderColor = tintedBorderColor,
                ),
            )
            assertEquals(
                "$tag Metro ThemedCard skips accent bar routing when allowRuleBorderRouting=false",
                look.cardAccentBarColor,
                resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    allowRuleBorderRouting = false,
                    borderColor = tintedBorderColor,
                ),
            )

            // 5. Outlined button border remains 1dp under Metro
            val stateTokens = ThemedControlStateTokens.resolve(look, cs)
            val outlinedBorder = resolveThemedOutlinedButtonBorder(
                enabled = true,
                isRetroBevel = false,
                look = look,
                stateTokens = stateTokens,
            )
            assertNotNull("$tag Metro outlined button must retain its 1dp border", outlinedBorder)
            assertEquals("$tag Metro outlined button border width must remain 1.dp", 1.dp, outlinedBorder!!.width)
        }

        // Non-FLAT pack (e.g., LCARS with CardStyle.CAP) must not route borderColor into cardAccentBarColor
        val palette = Palettes.ALL.first()
        val capCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
        val capExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS)
        val capLook = LookResolver.resolve(LayoutPacks.LCARS, capCs, capExtra)
        assertEquals(
            "Non-FLAT CardStyle.CAP must keep default cardAccentBarColor when accentBarColor is null",
            capLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = capLook,
                accentBarColor = null,
                borderColor = capCs.error,
            ),
        )
    }

    @Test
    fun metroFlatCardAndTileSuppressCallerSolidBordersWhilePreservingBadgesPanelsOverlaysAndButtons() {
        val metroPack = LayoutPacks.METRO
        assertEquals(CardStyle.FLAT, metroPack.look.card)

        for (palette in Palettes.ALL) {
            val tag = "${palette.key} × ${metroPack.key}"
            val scheme = buildLinkpointColorScheme(palette, metroPack)
            val extra = buildLinkpointExtraColors(palette, metroPack)
            val look = LookResolver.resolve(metroPack, scheme, extra)
            val solidBorder = look.borderStroke(scheme.outlineVariant)
            val gradientBorder = BorderStroke(2.dp, Brush.linearGradient(listOf(scheme.primary, scheme.tertiary)))

            // LookResolver keeps 1dp controlBorderWidth, 4dp accent bar, and contrast-checked viewportOverlayBorder
            assertEquals("$tag controlBorderWidth must remain >= 1.dp", 1.dp, look.controlBorderWidth)
            assertEquals("$tag Metro cardAccentBarWidth must remain 4.dp", 4.dp, look.cardAccentBarWidth)
            assertNotNull("$tag Metro viewportOverlayBorder must remain non-null", look.viewportOverlayBorder)

            // Outlined buttons retain their 1dp border stroke under Metro
            val stateTokens = ThemedControlStateTokens.resolve(look, scheme)
            val outlinedBtnBorder = resolveThemedOutlinedButtonBorder(
                enabled = true,
                isRetroBevel = false,
                look = look,
                stateTokens = stateTokens,
            )
            assertNotNull("$tag Metro outlined button must retain its border", outlinedBtnBorder)
            assertEquals("$tag Metro outlined button border width must remain 1.dp", 1.dp, outlinedBtnBorder?.width)

            // 1. resolveThemedCardSurfacePolicy suppresses borderColor and SolidColor border when routing is active
            val cardWithBorderColor = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                borderColor = scheme.primary.copy(alpha = 0.55f),
            )
            assertNull("$tag Metro ThemedCard(borderColor) must suppress 4-sided border", cardWithBorderColor.surfaceBorder)

            val cardWithSolidBorder = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                border = solidBorder,
            )
            assertNull("$tag Metro ThemedCard(SolidColor border) must suppress 4-sided border", cardWithSolidBorder.surfaceBorder)

            val cardWithGradientBorder = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                border = gradientBorder,
            )
            assertEquals("$tag Metro ThemedCard must preserve non-SolidColor gradient border", gradientBorder, cardWithGradientBorder.surfaceBorder)

            // Opt-out flags preserve explicit caller borders on ThemedCard
            val cardOptOutDefaultBorder = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                border = solidBorder,
                useDefaultBorder = false,
            )
            assertEquals("$tag Metro ThemedCard(useDefaultBorder=false) must preserve border", solidBorder, cardOptOutDefaultBorder.surfaceBorder)

            val cardOptOutRouting = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = scheme,
                glassEnabled = false,
                borderColor = scheme.error,
                allowRuleBorderRouting = false,
            )
            assertEquals(
                "$tag Metro ThemedCard(allowRuleBorderRouting=false) must preserve borderColor",
                look.borderStroke(scheme.error),
                cardOptOutRouting.surfaceBorder,
            )

            // 2. resolveThemedSurfacePolicy & resolveThemedSurfaceStyle keep resting CARD/TILE borderless
            //    while preserving explicit caller borders (contrast-clamped) across CARD, TILE, BADGE, and PANEL
            for (flatRole in listOf(ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE)) {
                val (restingStyle, restingPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = flatRole,
                )
                assertNull("$tag Metro $flatRole resting style border must be null", restingStyle.border)
                assertNull("$tag Metro $flatRole resting policy surfaceBorder must be null", restingPolicy.surfaceBorder)

                val (solidStyle, solidPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = flatRole,
                    border = solidBorder,
                )
                assertEquals("$tag Metro $flatRole style(SolidColor border) must preserve border", solidBorder, solidStyle.border)
                assertEquals("$tag Metro $flatRole policy(SolidColor border) must preserve border", solidBorder, solidPolicy.surfaceBorder)

                val directSolidStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = flatRole,
                    border = solidBorder,
                )
                assertEquals("$tag Metro direct resolveThemedSurfaceStyle($flatRole, SolidColor) must preserve border", solidBorder, directSolidStyle.border)

                val directBorderColorStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = flatRole,
                    borderColor = scheme.error,
                )
                assertEquals(
                    "$tag Metro direct resolveThemedSurfaceStyle($flatRole, borderColor) must preserve borderColor",
                    look.borderStroke(scheme.error),
                    directBorderColorStyle.border,
                )

                val (gradStyle, gradPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = flatRole,
                    border = gradientBorder,
                )
                assertEquals("$tag Metro $flatRole must preserve gradient border in style", gradientBorder, gradStyle.border)
                assertEquals("$tag Metro $flatRole must preserve gradient border in policy", gradientBorder, gradPolicy.surfaceBorder)

                val (optOutDefaultStyle, optOutDefaultPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = flatRole,
                    border = solidBorder,
                    useDefaultBorder = false,
                )
                assertEquals("$tag Metro $flatRole(useDefaultBorder=false) must preserve border", solidBorder, optOutDefaultStyle.border)
                assertEquals("$tag Metro $flatRole(useDefaultBorder=false) policy must preserve border", solidBorder, optOutDefaultPolicy.surfaceBorder)

                val (optOutRoutingStyle, optOutRoutingPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = flatRole,
                    borderColor = scheme.error,
                    allowRuleBorderRouting = false,
                )
                val expectedErrorStroke = look.borderStroke(scheme.error)
                assertEquals("$tag Metro $flatRole(allowRuleBorderRouting=false) must preserve borderColor", expectedErrorStroke, optOutRoutingStyle.border)
                assertEquals("$tag Metro $flatRole(allowRuleBorderRouting=false) policy must preserve borderColor", expectedErrorStroke, optOutRoutingPolicy.surfaceBorder)
            }

            for (preservedRole in listOf(ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY)) {
                val (solidStyle, solidPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = preservedRole,
                    border = solidBorder,
                )
                assertEquals("$tag Metro $preservedRole must preserve SolidColor border in style", solidBorder, solidStyle.border)
                assertEquals("$tag Metro $preservedRole must preserve SolidColor border in policy", solidBorder, solidPolicy.surfaceBorder)

                val directBorderColorStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = scheme,
                    role = preservedRole,
                    borderColor = scheme.error,
                )
                assertEquals(
                    "$tag Metro $preservedRole direct resolveThemedSurfaceStyle must preserve borderColor",
                    look.borderStroke(scheme.error),
                    directBorderColorStyle.border,
                )

                // Floating HUD overlay pattern (PANEL/BADGE + useDefaultBorder=false + viewportOverlayBorder)
                val (_, overlayPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = scheme,
                    glassEnabled = false,
                    role = preservedRole,
                    border = look.viewportOverlayBorder,
                    useDefaultBorder = false,
                )
                assertEquals("$tag Metro $preservedRole HUD overlay must preserve viewportOverlayBorder", look.viewportOverlayBorder, overlayPolicy.surfaceBorder)
            }
        }
    }

    @Test
    fun metroFlatCardRoutesSemanticBorderColorIntoLeftAccentBarWithExplicitPrecedence() {
        val palette = Palettes.ALL.first()
        val metroPack = LayoutPacks.METRO
        val metroScheme = buildLinkpointColorScheme(palette, metroPack)
        val metroExtra = buildLinkpointExtraColors(palette, metroPack)
        val metroLook = LookResolver.resolve(metroPack, metroScheme, metroExtra)

        val selectedTint = metroScheme.primary.copy(alpha = 0.55f)
        val errorTint = metroScheme.error
        val tertiaryTint = metroScheme.tertiary
        val solidBorder = BorderStroke(1.dp, errorTint)
        val gradientBorder = BorderStroke(2.dp, Brush.linearGradient(listOf(metroScheme.primary, metroScheme.tertiary)))

        // Default with no border or accentBarColor falls back to look.cardAccentBarColor
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(look = metroLook),
        )

        // borderColor routes into left accent bar when accentBarColor is null
        assertEquals(
            selectedTint,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                borderColor = selectedTint,
            ),
        )

        // SolidColor border routes into left accent bar when accentBarColor is null
        assertEquals(
            errorTint,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                border = solidBorder,
            ),
        )

        // Explicit accentBarColor always takes precedence over border and borderColor (including Color.Transparent)
        assertEquals(
            tertiaryTint,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = tertiaryTint,
                border = solidBorder,
                borderColor = selectedTint,
            ),
        )
        assertEquals(
            Color.Transparent,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = Color.Transparent,
                border = solidBorder,
                borderColor = selectedTint,
            ),
        )

        // Transparent or zero-alpha border colors do not hide the default Metro accent bar
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                borderColor = Color.Transparent,
            ),
        )
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                border = BorderStroke(1.dp, errorTint.copy(alpha = 0f)),
            ),
        )

        // Non-SolidColor gradient border is not routed into the accent bar
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                border = gradientBorder,
            ),
        )

        // Opt-out flags prevent routing into the accent bar
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                borderColor = selectedTint,
                useDefaultBorder = false,
            ),
        )
        assertEquals(
            metroLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = metroLook,
                accentBarColor = null,
                border = solidBorder,
                allowRuleBorderRouting = false,
            ),
        )

        // Non-FLAT packs with accent bars (e.g. LCARS CardStyle.CAP) do not route caller borders into accent bar
        val lcarsPack = LayoutPacks.LCARS
        val lcarsScheme = buildLinkpointColorScheme(palette, lcarsPack)
        val lcarsExtra = buildLinkpointExtraColors(palette, lcarsPack)
        val lcarsLook = LookResolver.resolve(lcarsPack, lcarsScheme, lcarsExtra)
        assertEquals(
            lcarsLook.cardAccentBarColor,
            resolveThemedCardAccentBarColor(
                look = lcarsLook,
                accentBarColor = null,
                borderColor = lcarsScheme.error,
            ),
        )
    }

    @Test
    fun resolveFloaterChromeLiquidGlassEnforcesGlassAdaptationShapesAndContrastAcrossAllPalettes() {
        val pack = LayoutPacks.LIQUID_GLASS
        val da = pack.desktopAdaptation
        assertEquals(DesktopHeaderStyle.GLASS, da.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.ROUNDED, da.windowChrome.cornerStyle)
        assertEquals(18.dp, da.windowChrome.panelRadius)
        assertEquals(14.dp, da.windowChrome.controlRadius)
        assertEquals(14.dp, da.taskbar.buttonRadius)
        assertEquals(14.dp, da.taskbar.quickChatBorderRadius)
        assertEquals(pack, LayoutPacks.byKey(pack.key))
        assertTrue(pack in LayoutPacks.ALL)

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val resolvedLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            assertEquals(da.windowChrome, resolvedLook.desktopAdaptation.windowChrome)
            assertEquals(da.menuBar, resolvedLook.desktopAdaptation.menuBar)
            assertEquals(da.taskbar, resolvedLook.desktopAdaptation.taskbar)
            assertEquals(da.sweep, resolvedLook.desktopAdaptation.sweep)
            assertEquals(da.cameraHud.panelRadius, resolvedLook.desktopAdaptation.cameraHud.panelRadius)
            assertEquals(da.cameraHud.buttonRadius, resolvedLook.desktopAdaptation.cameraHud.buttonRadius)
            assertTrue(resolvedLook.desktopAdaptation.cameraHud.shadow.enabled)
            assertTrue(resolvedLook.desktopAdaptation.cameraHud.shadow.blurRadius > 0.dp)

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val tag = "${palette.key}/liquid_glass active=$isActive shaded=$isShaded"
                    assertTrue("$tag must resolve isGlassChrome", chrome.isGlassChrome)
                    assertEquals(DesktopHeaderStyle.GLASS, chrome.headerStyle)
                    assertEquals(DesktopCornerStyle.ROUNDED, chrome.cornerStyle)
                    assertEquals(
                        "$tag shape",
                        RoundedCornerShape(if (isShaded) 14.dp else 22.dp),
                        chrome.shape,
                    )
                    assertMinContrast(
                        "$tag titleBarForeground on opaque fallback",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground.copy(alpha = 1f),
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val compositedBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                    assertMinContrast(
                        "$tag titleBarForeground on composited titlebar",
                        chrome.titleBarForeground,
                        compositedBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val borderColor = (chrome.border?.brush as? SolidColor)?.value
                    assertNotNull("$tag border must be present", borderColor)
                    assertMinContrast(
                        "$tag border on windowSurface",
                        borderColor!!,
                        chrome.windowSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }

        // Direct resolveFloaterChrome call with DEFAULT_DESKTOP_ADAPTATION still enables glass chrome for LIQUID_GLASS
        val defaultScheme = buildLinkpointColorScheme(Palettes.byKey("liquid_glass"), pack)
        val directExpanded = LookResolver.resolveFloaterChrome(
            layout = pack,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
        )
        val directShaded = LookResolver.resolveFloaterChrome(
            layout = pack,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = true,
            desktopAdaptation = CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
        )
        assertTrue(directExpanded.isGlassChrome)
        assertTrue(directShaded.isGlassChrome)
        assertEquals(RoundedCornerShape(22.dp), directExpanded.shape)
        assertEquals(RoundedCornerShape(14.dp), directShaded.shape)
    }

    @Test
    fun resolveFloaterChromeOrbitalEnforcesFrostedCapsuleCornersAndContrastAcrossAllPalettes() {
        val pack = LayoutPacks.ORBITAL
        assertTrue(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.ORBITAL))
        assertTrue(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.LIQUID_GLASS))
        assertFalse(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.POLISHED))
        assertFalse(LookResolver.usesFrostedCapsuleFloaterCorners(LayoutPacks.PSP_XMB))

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val resolvedLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
            )

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = resolvedLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val tag = "${palette.key}/orbital active=$isActive shaded=$isShaded"
                    assertTrue("$tag must resolve isGlassChrome", chrome.isGlassChrome)
                    assertEquals(
                        "$tag shape",
                        RoundedCornerShape(if (isShaded) 14.dp else 26.dp),
                        chrome.shape,
                    )
                    assertMinContrast(
                        "$tag titleBarForeground on opaque fallback",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground.copy(alpha = 1f),
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val compositedBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                    assertMinContrast(
                        "$tag titleBarForeground on composited titlebar",
                        chrome.titleBarForeground,
                        compositedBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val borderColor = (chrome.border?.brush as? SolidColor)?.value
                    assertNotNull("$tag border must be present", borderColor)
                    assertMinContrast(
                        "$tag border on windowSurface",
                        borderColor!!,
                        chrome.windowSurface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }

        // Direct resolveFloaterChrome call with DEFAULT_DESKTOP_ADAPTATION preserves Orbital's 26dp / 14dp capsule corners
        val defaultScheme = buildLinkpointColorScheme(Palettes.byKey("ink"), pack)
        val directExpanded = LookResolver.resolveFloaterChrome(
            layout = pack,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
        )
        val directShaded = LookResolver.resolveFloaterChrome(
            layout = pack,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = true,
            desktopAdaptation = CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION,
        )
        assertTrue(directExpanded.isGlassChrome)
        assertTrue(directShaded.isGlassChrome)
        assertEquals(RoundedCornerShape(26.dp), directExpanded.shape)
        assertEquals(RoundedCornerShape(14.dp), directShaded.shape)

        // Zero or negative corner tokens fall back safely to RectangleShape
        val nonPositiveOrbital = pack.copy(cornerSmall = (-2).dp, cornerLarge = 0.dp)
        val nonPositiveExpanded = LookResolver.resolveFloaterChrome(
            layout = nonPositiveOrbital,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = false,
        )
        val nonPositiveShaded = LookResolver.resolveFloaterChrome(
            layout = nonPositiveOrbital,
            colorScheme = defaultScheme,
            isActive = true,
            isShaded = true,
        )
        assertEquals(RectangleShape, nonPositiveExpanded.shape)
        assertEquals(RectangleShape, nonPositiveShaded.shape)
    }

    @Test
    fun lcarsFloaterChromeHonorsDesktopAdaptationTokensWithoutHardcodedClamps() {
        val lcarsPack = LayoutPacks.LCARS
        val scheme = buildLinkpointColorScheme(Palettes.byKey("lcars"), lcarsPack)

        val defaultChrome = LookResolver.resolveFloaterChrome(
            layout = lcarsPack,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
        )
        assertEquals(1.dp, defaultChrome.borderWidth)
        assertEquals(1.dp, defaultChrome.border?.width)
        assertEquals(
            RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 14.dp, bottomStart = 14.dp),
            defaultChrome.shape,
        )

        val customAdaptation = lcarsPack.desktopAdaptation.copy(
            windowChrome = lcarsPack.desktopAdaptation.windowChrome.copy(
                panelRadius = 10.dp,
                borderWidth = 0.5.dp,
            ),
        )
        val customExpanded = LookResolver.resolveFloaterChrome(
            layout = lcarsPack,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = customAdaptation,
        )
        assertEquals(0.5.dp, customExpanded.borderWidth)
        assertEquals(0.5.dp, customExpanded.border?.width)
        assertEquals(
            RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp, bottomEnd = 2.dp, bottomStart = 2.dp),
            customExpanded.shape,
        )

        val customShaded = LookResolver.resolveFloaterChrome(
            layout = lcarsPack,
            colorScheme = scheme,
            isActive = true,
            isShaded = true,
            desktopAdaptation = customAdaptation,
        )
        assertEquals(RoundedCornerShape(10.dp), customShaded.shape)

        val sharpAdaptation = lcarsPack.desktopAdaptation.copy(
            windowChrome = lcarsPack.desktopAdaptation.windowChrome.copy(
                panelRadius = 0.dp,
                borderWidth = 3.dp,
            ),
        )
        val sharpExpanded = LookResolver.resolveFloaterChrome(
            layout = lcarsPack,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = sharpAdaptation,
        )
        assertEquals(3.dp, sharpExpanded.borderWidth)
        assertEquals(RectangleShape, sharpExpanded.shape)

        val lcarsPalette = Palettes.byKey("lcars")
        val lcarsLook = LookResolver.resolve(
            lcarsPack,
            scheme,
            buildLinkpointExtraColors(lcarsPalette, lcarsPack),
        )
        val previewBorder = previewCardBorder(lcarsLook, scheme, lcarsPack)
        assertEquals(lcarsLook.controlBorderWidth, previewBorder?.width)
    }

    @Test
    fun brutalistOverlayAndBannerTokensResolveToOpaqueAcrossAll128PaletteModes() {
        val brutalistPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BRUTALIST }
        val auditedModes = listOf(
            "standard" to brutalistPack,
            "void" to LayoutPacks.LCARS,
        )
        var checkedModes = 0
        for (palette in Palettes.ALL) {
            for ((modeName, schemeLayout) in auditedModes) {
                checkedModes++
                val scheme = buildLinkpointColorScheme(palette, schemeLayout)
                val extra = buildLinkpointExtraColors(palette, schemeLayout, scheme)
                val look = LookResolver.resolve(brutalistPack, scheme, extra)
                val label = "${palette.key} ($modeName)"

                assertEquals("hudOverlaySurfaceAlpha must be 1.0f in Brutalist ($label)", 1.0f, look.hudOverlaySurfaceAlpha, 0.0001f)
                assertEquals("hudBannerSurfaceAlpha must be 1.0f in Brutalist ($label)", 1.0f, look.hudBannerSurfaceAlpha, 0.0001f)
                assertEquals("hudOverlayBorderAlpha must be 1.0f in Brutalist ($label)", 1.0f, look.hudOverlayBorderAlpha, 0.0001f)
                assertEquals("hudBannerBorderAlpha must be 1.0f in Brutalist ($label)", 1.0f, look.hudBannerBorderAlpha, 0.0001f)

                val overlaySurface = scheme.hudOverlaySurface(look)
                assertEquals("hudOverlaySurface must resolve opaque in Brutalist ($label)", 1.0f, overlaySurface.alpha, 0.0001f)
                assertTrue(
                    "onSurface text contrast < 4.5:1 on Brutalist hudOverlaySurface ($label)",
                    ColorContrast.contrastRatio(scheme.onSurface, overlaySurface) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "onSurfaceVariant text contrast < 4.5:1 on Brutalist hudOverlaySurface ($label)",
                    ColorContrast.contrastRatio(scheme.onSurfaceVariant, overlaySurface) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "primary text contrast < 4.5:1 on Brutalist hudOverlaySurface ($label)",
                    ColorContrast.contrastRatio(scheme.primary, overlaySurface) >= ColorContrast.WCAG_AA_TEXT,
                )

                val lensSurface = scheme.surfaceContainerLowest.copy(alpha = look.hudOverlaySurfaceAlpha)
                val heroBadgeSurface = scheme.surfaceContainerHighest.copy(alpha = look.hudBannerSurfaceAlpha)
                val errorBannerSurface = scheme.errorContainer.copy(alpha = look.hudBannerSurfaceAlpha)
                assertEquals("lensSurface must be opaque in Brutalist ($label)", 1.0f, lensSurface.alpha, 0.0001f)
                assertEquals("heroBadgeSurface must be opaque in Brutalist ($label)", 1.0f, heroBadgeSurface.alpha, 0.0001f)
                assertEquals("errorBannerSurface must be opaque in Brutalist ($label)", 1.0f, errorBannerSurface.alpha, 0.0001f)

                val overlayBorders = listOf(
                    "outlineVariant" to scheme.hudOverlayBorderColor(look, surfaceBackground = overlaySurface),
                    "primary" to scheme.hudOverlayBorderColor(look, baseColor = scheme.primary, surfaceBackground = overlaySurface),
                    "warn" to scheme.hudOverlayBorderColor(look, baseColor = extra.warn, surfaceBackground = overlaySurface),
                    "bannerPrimary" to scheme.hudOverlayBorderColor(
                        look = look,
                        baseColor = scheme.primary,
                        minAlpha = look.hudBannerBorderAlpha,
                        surfaceBackground = overlaySurface,
                    ),
                    "bannerError" to scheme.hudOverlayBorderColor(
                        look = look,
                        baseColor = scheme.error,
                        minAlpha = look.hudBannerBorderAlpha,
                        surfaceBackground = heroBadgeSurface,
                    ),
                )
                for ((borderName, borderColor) in overlayBorders) {
                    assertEquals(
                        "$borderName border must be opaque in Brutalist ($label)",
                        1.0f,
                        borderColor.alpha,
                        0.0001f,
                    )
                    val bg = if (borderName == "bannerError") heroBadgeSurface else overlaySurface
                    assertTrue(
                        "$borderName border contrast < 3.0:1 in Brutalist ($label)",
                        ColorContrast.contrastRatio(borderColor, bg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
        assertTrue("Expected at least 128 canonical palette modes checked, got $checkedModes", checkedModes >= 128)
    }

    @Test
    fun nonBrutalistOverlayTokensPreserveTranslucencyAndWcagAaContrast() {
        val translucentPacks = LayoutPacks.ALL.filter {
            it.navChrome != NavChrome.BRUTALIST && it.navChrome != NavChrome.CYBERPUNK
        }
        assertTrue("Expected non-Brutalist packs to exist", translucentPacks.isNotEmpty())
        val samplePalettes = listOf(Palettes.ALL.first(), Palettes.byKey("lcars"), Palettes.ALL.last())
        for (pack in translucentPacks) {
            for (palette in samplePalettes) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val label = "${pack.key}/${palette.key}"

                assertTrue("Expected translucent hudOverlaySurfaceAlpha < 1.0f ($label)", look.hudOverlaySurfaceAlpha < 1.0f)
                assertEquals(
                    "Expected HUD_OVERLAY_SURFACE_ALPHA banner surface alpha ($label)",
                    HUD_OVERLAY_SURFACE_ALPHA,
                    look.hudBannerSurfaceAlpha,
                    0.0001f,
                )

                val overlaySurface = scheme.hudOverlaySurface(look)
                val overBlack = ColorContrast.compositeOver(overlaySurface, Color.Black)
                val overWhite = ColorContrast.compositeOver(overlaySurface, Color.White)
                assertTrue(
                    "onSurface contrast < 4.5:1 over black ($label)",
                    ColorContrast.contrastRatio(scheme.onSurface, overBlack) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "onSurface contrast < 4.5:1 over white ($label)",
                    ColorContrast.contrastRatio(scheme.onSurface, overWhite) >= ColorContrast.WCAG_AA_TEXT,
                )
                val overlayBorder = scheme.hudOverlayBorderColor(look)
                assertTrue(
                    "hudOverlayBorderColor alpha ${overlayBorder.alpha} must stay in [${look.hudOverlayBorderAlpha}, 1.0f] ($label)",
                    overlayBorder.alpha in (look.hudOverlayBorderAlpha - 0.0001f)..1.0f,
                )
                assertTrue(
                    "hudOverlayBorderColor composited contrast < 3.0:1 over black ($label)",
                    ColorContrast.compositedContrastRatio(overlayBorder, overBlack) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "hudOverlayBorderColor composited contrast < 3.0:1 over white ($label)",
                    ColorContrast.compositedContrastRatio(overlayBorder, overWhite) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }
}
