package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.LiquidGlassDrawCache
import app.linkpoint.viewer.ui.components.resolveDesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.resolveDesktopSurfaceForegroundColor
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM WCAG 2.2 AA contrast guardrail across all 64 canonical palettes under Liquid Glass
 * (`LayoutPacks.LIQUID_GLASS` / `SurfaceTreatment.FROSTED`) for desktop chrome bars, taskbar
 * pills, taskbar toggle buttons, inline chat inputs, and active/inactive floater headers.
 */
class DesktopLiquidGlassContrastTest {

    private fun assertEnvelopeContrast(
        label: String,
        foreground: Color,
        envelope: List<Color>,
        minRatio: Double,
    ) {
        val worstRatio = envelope.minOf { bg -> ColorContrast.contrastRatio(foreground, bg) }
        assertTrue(
            "$label contrast must be >= $minRatio:1 across frosted composite envelope (was ${"%.2f".format(worstRatio)}:1)",
            worstRatio >= minRatio,
        )
    }

    @Test
    fun all64CanonicalPalettesPassDesktopBarTextContrastUnderLiquidGlass() {
        val pack = LayoutPacks.LIQUID_GLASS
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)

        val barConfigs = listOf(
            Triple(
                "DesktopMenuBar",
                ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
                ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
            ),
            Triple(
                "DesktopTaskbar",
                ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
            ),
        )

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            for ((barName, alpha, refraction) in barConfigs) {
                val barColors = resolveDesktopBarForegroundColors(
                    surfaceTreatment = SurfaceTreatment.FROSTED,
                    barContainerColor = cs.surfaceContainerHigh,
                    colorScheme = cs,
                    specularHighlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    glassEnabled = true,
                    frostedAlpha = alpha,
                    frostedRefractionStrength = refraction,
                    paletteOverlayColor = overlayColor,
                    paletteOverlayOpacity = overlayOpacity,
                    paletteOverlayBlendMode = overlayBlendMode,
                )
                val envelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = cs.surfaceContainerHigh,
                    alpha = alpha,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = refraction,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                )
                assertEnvelopeContrast(
                    label = "${palette.key} $barName primaryText",
                    foreground = barColors.primaryText,
                    envelope = envelope,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
                assertEnvelopeContrast(
                    label = "${palette.key} $barName secondaryText",
                    foreground = barColors.secondaryText,
                    envelope = envelope,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
                assertEnvelopeContrast(
                    label = "${palette.key} $barName accentText",
                    foreground = barColors.accentText,
                    envelope = envelope,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun all64CanonicalPalettesPassTaskbarPillAndToggleTextAndBorderContrast() {
        val pack = LayoutPacks.LIQUID_GLASS
        val drawCache = LiquidGlassDrawCache()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            data class ControlState(
                val name: String,
                val baseColor: Color,
                val isAccent: Boolean,
                val alpha: Float,
                val preferredFg: Color,
                val explicitBorder: Color,
            )

            val states = listOf(
                ControlState(
                    name = "DesktopTaskbarWindowPill(focused)",
                    baseColor = cs.primaryContainer,
                    isAccent = true,
                    alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA,
                    preferredFg = cs.onPrimaryContainer,
                    explicitBorder = cs.primary,
                ),
                ControlState(
                    name = "DesktopTaskbarWindowPill(unfocused)",
                    baseColor = cs.surfaceContainerHigh,
                    isAccent = false,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    preferredFg = cs.onSurface,
                    explicitBorder = cs.outlineVariant,
                ),
                ControlState(
                    name = "DesktopTaskbarWindowPill(minimized)",
                    baseColor = cs.surfaceContainerLow,
                    isAccent = false,
                    alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                    preferredFg = cs.onSurfaceVariant,
                    explicitBorder = cs.outlineVariant.copy(alpha = 0.6f),
                ),
                ControlState(
                    name = "DesktopTaskbarToggleButton(active)",
                    baseColor = cs.primaryContainer,
                    isAccent = true,
                    alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA,
                    preferredFg = cs.onPrimaryContainer,
                    explicitBorder = cs.primary,
                ),
                ControlState(
                    name = "DesktopTaskbarToggleButton(inactive)",
                    baseColor = cs.surfaceContainerHigh,
                    isAccent = false,
                    alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                    preferredFg = cs.onSurface,
                    explicitBorder = cs.outlineVariant,
                ),
            )

            for (state in states) {
                val isLight = if (state.isAccent) ColorContrast.isLightSurface(state.baseColor) else extra.isLight
                val resolvedFg = resolveDesktopSurfaceForegroundColor(
                    surfaceTreatment = SurfaceTreatment.FROSTED,
                    containerColor = state.baseColor,
                    colorScheme = cs,
                    specularHighlight = extra.specularHighlight,
                    isLight = isLight,
                    glassEnabled = true,
                    frostedAlpha = state.alpha,
                    frostedRefractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                    paletteOverlayColor = overlayColor,
                    paletteOverlayOpacity = overlayOpacity,
                    paletteOverlayBlendMode = overlayBlendMode,
                    preferred = state.preferredFg,
                    alternate = cs.onSurface,
                )
                val envelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = state.baseColor,
                    alpha = state.alpha,
                    highlight = extra.specularHighlight,
                    isLight = isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                )
                assertEnvelopeContrast(
                    label = "${palette.key} ${state.name} foreground",
                    foreground = resolvedFg,
                    envelope = envelope,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )

                val tint = drawCache.resolvedLiquidGlassTint(
                    baseTint = state.baseColor,
                    paletteOverlayEnabled = look.paletteOverlayEnabled,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                    alpha = state.alpha,
                    highlight = extra.specularHighlight,
                    isLight = isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                )
                val resolvedBorder = drawCache.resolvedLiquidGlassBorderColor(
                    explicitBorderColor = state.explicitBorder,
                    outlineVariant = cs.outlineVariant,
                    opaqueSurfaceColor = state.baseColor.copy(alpha = 1f),
                    tint = tint,
                    highlight = extra.specularHighlight,
                    isLight = isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                )
                assertEnvelopeContrast(
                    label = "${palette.key} ${state.name} border",
                    foreground = resolvedBorder,
                    envelope = envelope,
                    minRatio = ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun all64CanonicalPalettesPassInlineChatInputTextAndBorderContrast() {
        val pack = LayoutPacks.LIQUID_GLASS
        val drawCache = LiquidGlassDrawCache()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            val resolvedText = resolveDesktopSurfaceForegroundColor(
                surfaceTreatment = SurfaceTreatment.FROSTED,
                containerColor = look.inputContainer,
                colorScheme = cs,
                specularHighlight = extra.specularHighlight,
                isLight = extra.isLight,
                glassEnabled = true,
                preferred = cs.onSurface,
                alternate = cs.onBackground,
                frostedAlpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
                frostedRefractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
                paletteOverlayColor = overlayColor,
                paletteOverlayOpacity = overlayOpacity,
                paletteOverlayBlendMode = overlayBlendMode,
            )
            val resolvedPlaceholder = resolveDesktopSurfaceForegroundColor(
                surfaceTreatment = SurfaceTreatment.FROSTED,
                containerColor = look.inputContainer,
                colorScheme = cs,
                specularHighlight = extra.specularHighlight,
                isLight = extra.isLight,
                glassEnabled = true,
                preferred = cs.onSurfaceVariant,
                alternate = resolvedText,
                frostedAlpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
                frostedRefractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
                paletteOverlayColor = overlayColor,
                paletteOverlayOpacity = overlayOpacity,
                paletteOverlayBlendMode = overlayBlendMode,
            )
            val envelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = look.inputContainer,
                alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            assertEnvelopeContrast(
                label = "${palette.key} DesktopInlineChatInput text",
                foreground = resolvedText,
                envelope = envelope,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            assertEnvelopeContrast(
                label = "${palette.key} DesktopInlineChatInput placeholder",
                foreground = resolvedPlaceholder,
                envelope = envelope,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )

            val tint = drawCache.resolvedLiquidGlassTint(
                baseTint = look.inputContainer,
                paletteOverlayEnabled = look.paletteOverlayEnabled,
                overlayColor = look.paletteOverlayColor,
                overlayOpacity = look.paletteOverlayOpacity,
                overlayBlendMode = look.paletteOverlayBlendMode,
                alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
            )
            val defaultBorder = drawCache.resolvedLiquidGlassBorderColor(
                explicitBorderColor = null,
                outlineVariant = cs.outlineVariant,
                opaqueSurfaceColor = look.inputContainer.copy(alpha = 1f),
                tint = tint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
            )
            assertEnvelopeContrast(
                label = "${palette.key} DesktopInlineChatInput default border",
                foreground = defaultBorder,
                envelope = envelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )

            val clampedExplicitBorder = drawCache.resolvedLiquidGlassBorderColor(
                explicitBorderColor = cs.outlineVariant,
                outlineVariant = cs.outlineVariant,
                opaqueSurfaceColor = look.inputContainer.copy(alpha = 1f),
                tint = tint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
            )
            assertEnvelopeContrast(
                label = "${palette.key} DesktopInlineChatInput explicit border",
                foreground = clampedExplicitBorder,
                envelope = envelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun all64CanonicalPalettesPassFloaterHeaderTextContrastUnderLiquidGlass() {
        val pack = LayoutPacks.LIQUID_GLASS

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val envelope = ColorContrast.frostedControlCompositeEnvelope(
                        baseSurface = chrome.titleBarBackground.copy(alpha = 1f),
                        alpha = chrome.titleBarBackground.alpha.coerceIn(0.72f, 0.90f),
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                        refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = overlayBlendMode,
                    )
                    assertEnvelopeContrast(
                        label = "${palette.key} FloaterWindowFrame(active=$isActive, shaded=$isShaded) titleBarForeground",
                        foreground = chrome.titleBarForeground,
                        envelope = envelope,
                        minRatio = ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }
        }
    }

    @Test
    fun all64CanonicalPalettesPassDesktopBarHighContrast7To1ForStandardAndGloss() {
        val pack = LayoutPacks.FRUTIGER_AERO
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val minRatio = ColorContrast.WCAG_HIGH_CONTRAST_TEXT
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val barContainerColor = cs.surfaceContainerHigh

            for (treatment in listOf(SurfaceTreatment.STANDARD, SurfaceTreatment.GLOSS)) {
                for (glassEnabled in listOf(true, false)) {
                    val barColors = resolveDesktopBarForegroundColors(
                        surfaceTreatment = treatment,
                        barContainerColor = barContainerColor,
                        colorScheme = cs,
                        specularHighlight = extra.specularHighlight,
                        isLight = extra.isLight,
                        glassEnabled = glassEnabled,
                        minTextContrast = minRatio,
                    )
                    val highlight = if (glassEnabled) {
                        extra.specularHighlight
                    } else {
                        resolveFrutigerAeroGlossColors(cs).highlight
                    }
                    val barSurfaces = if (treatment == SurfaceTreatment.GLOSS) {
                        listOf(
                            "base" to barContainerColor,
                            "glossed" to ColorContrast.aeroGlossCompositedSurface(barContainerColor, highlight),
                        )
                    } else {
                        listOf("opaque" to barContainerColor)
                    }
                    val expandedSurfaces = if (treatment == SurfaceTreatment.GLOSS) {
                        listOf(
                            "base" to cs.primaryContainer,
                            "glossed" to ColorContrast.aeroGlossCompositedSurface(cs.primaryContainer, highlight),
                        )
                    } else {
                        listOf("opaque" to cs.primaryContainer)
                    }
                    val tag = "${palette.key}($treatment, glass=$glassEnabled)"

                    for ((surfName, bg) in barSurfaces) {
                        for ((slot, fg) in listOf(
                            "primaryText" to barColors.primaryText,
                            "secondaryText" to barColors.secondaryText,
                            "accentText" to barColors.accentText,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, bg)
                            if (ratio < minRatio - epsilon) {
                                failures += "$tag $slot vs $surfName ${"%.2f".format(ratio)}:1 < 7.0:1"
                            }
                        }
                    }
                    for ((surfName, bg) in expandedSurfaces) {
                        val ratio = ColorContrast.contrastRatio(barColors.expandedContent, bg)
                        if (ratio < minRatio - epsilon) {
                            failures += "$tag expandedContent vs $surfName ${"%.2f".format(ratio)}:1 < 7.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Desktop bar 7.0:1 contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
