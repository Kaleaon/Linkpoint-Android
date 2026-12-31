package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * Pure-JVM regression tests across all 64 canonical palettes verifying that [hudSurfaceColors]
 * and [frostedPanelCompositeEnvelope] align their effective polarity and specular highlight with
 * [ThemedLiquidGlassNode] and guarantee WCAG 2.2 AA (`>= 4.5:1`) contrast for inverted container
 * overrides (including the autopilot HUD strip using `tertiaryContainer` on `liquid_glass_dark`).
 */
class FrostedHudContainerPolarityTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    private data class ContainerRole(
        val name: String,
        val container: (ColorScheme) -> Color,
        val content: (ColorScheme) -> Color,
    )

    private val semanticRoles = listOf(
        ContainerRole("tertiaryContainer", { it.tertiaryContainer }, { it.onTertiaryContainer }),
        ContainerRole("primaryContainer", { it.primaryContainer }, { it.onPrimaryContainer }),
        ContainerRole("secondaryContainer", { it.secondaryContainer }, { it.onSecondaryContainer }),
        ContainerRole("errorContainer", { it.errorContainer }, { it.onErrorContainer }),
        ContainerRole("inverseSurface", { it.inverseSurface }, { it.inverseOnSurface }),
    )

    @Test
    fun frostedPanelCompositeEnvelopeUsesPolarityMatchedHighlightWhenContainerInverts() {
        val layout = LayoutPacks.LIQUID_GLASS
        val palette = Palettes.byKey("liquid_glass_dark")
        val cs = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout, cs)

        assertTrue(
            "Expected liquid_glass_dark tertiaryContainer to be light on a dark theme",
            ColorContrast.isLightSurface(cs.tertiaryContainer) && !extra.isLight,
        )

        val expectedHighlight = ColorContrast.defaultLiquidGlassHighlight(cs.onSurface, isLight = true)
        val expectedTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = cs.tertiaryContainer.copy(alpha = 1f),
            alpha = 0.82f,
            highlight = expectedHighlight,
            isLight = true,
            refractionStrength = 0.95f,
            minTextContrast = ColorContrast.WCAG_AA_TEXT,
        )
        val expectedEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
            tint = expectedTint,
            highlight = expectedHighlight,
            isLight = true,
            refractionStrength = 0.95f,
        )

        val actualEnvelope = frostedPanelCompositeEnvelope(
            baseSurface = cs.tertiaryContainer,
            colorScheme = cs,
            extra = extra,
            isLightOverride = null,
            minTextContrast = ColorContrast.WCAG_AA_TEXT,
        )
        assertEquals(expectedEnvelope, actualEnvelope)
    }

    @Test
    fun all64PalettesHudSurfaceColorsClearWcagAaAgainstRenderedLiquidGlassBackdropForAllFiveRoles() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val layout = LayoutPacks.LIQUID_GLASS
        var invertedTertiaryCount = 0
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout, cs)
            val look = LookResolver.resolve(layout, cs, extra, palette.effects)

            // Verify default (non-overridden) HUD surface as well.
            val (defaultFg, _) = hudSurfaceColors(
                pack = layout,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = Typography(),
                extra = extra,
                resolvedLook = look,
                glassEnabled = true,
            )
            val defaultPolarity = resolveLiquidGlassPolarity(
                resolvedBaseColor = cs.surfaceContainerHigh,
                isLightOverride = null,
                themeIsLight = extra.isLight,
                themeSpecularHighlight = extra.specularHighlight,
                onSurface = cs.onSurface,
            )
            val defaultCache = LiquidGlassDrawCache()
            val defaultTint = defaultCache.resolvedLiquidGlassTint(
                baseTint = cs.surfaceContainerHigh,
                paletteOverlayEnabled = look.paletteOverlayEnabled,
                overlayColor = look.paletteOverlayColor,
                overlayOpacity = look.paletteOverlayOpacity,
                overlayBlendMode = look.paletteOverlayBlendMode,
                alpha = 0.82f,
                highlight = defaultPolarity.highlight,
                isLight = defaultPolarity.isLight,
                refractionStrength = 0.95f,
                minTextContrast = look.textFloor,
            )
            val defaultEnvelope = listOf(cs.surfaceContainerHigh.copy(alpha = 1f)) +
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = defaultTint,
                    highlight = defaultPolarity.highlight,
                    isLight = defaultPolarity.isLight,
                    refractionStrength = 0.95f,
                )
            val defaultMinRatio = defaultEnvelope.minOf { bg -> ColorContrast.contrastRatio(defaultFg, bg) }
            if (defaultMinRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                failures.add("${palette.key}/default: HUD text contrast ${"%.2f".format(defaultMinRatio)}:1 < 4.5:1")
            }

            // Verify all 5 semantic container overrides (including autopilot strip tertiaryContainer).
            for (role in semanticRoles) {
                val container = role.container(cs)
                val preferredContent = role.content(cs)
                if (role.name == "tertiaryContainer" && ColorContrast.isLightSurface(container) != extra.isLight) {
                    invertedTertiaryCount++
                }

                val (hudFg, _) = hudSurfaceColors(
                    pack = layout,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = Typography(),
                    extra = extra,
                    resolvedLook = look,
                    containerColorOverride = container,
                    contentColorOverride = preferredContent,
                    glassEnabled = true,
                )

                val polarity = resolveLiquidGlassPolarity(
                    resolvedBaseColor = container,
                    isLightOverride = null,
                    themeIsLight = extra.isLight,
                    themeSpecularHighlight = extra.specularHighlight,
                    onSurface = cs.onSurface,
                )
                val cache = LiquidGlassDrawCache()
                val renderedTint = cache.resolvedLiquidGlassTint(
                    baseTint = container,
                    paletteOverlayEnabled = look.paletteOverlayEnabled,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                    alpha = 0.82f,
                    highlight = polarity.highlight,
                    isLight = polarity.isLight,
                    refractionStrength = 0.95f,
                    minTextContrast = look.textFloor,
                )
                val renderedEnvelope = listOf(container.copy(alpha = 1f)) +
                    ColorContrast.liquidGlassCompositeEnvelope(
                        tint = renderedTint,
                        highlight = polarity.highlight,
                        isLight = polarity.isLight,
                        refractionStrength = 0.95f,
                    )

                val minRatio = renderedEnvelope.minOf { bg -> ColorContrast.contrastRatio(hudFg, bg) }
                if (minRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures.add(
                        "${palette.key}/${role.name}: HUD text contrast ${"%.2f".format(minRatio)}:1 < 4.5:1 " +
                            "(themeIsLight=${extra.isLight}, effectiveIsLight=${polarity.isLight})",
                    )
                }
            }
        }

        assertTrue(
            "Expected at least 11 palettes with inverted tertiaryContainer, found $invertedTertiaryCount",
            invertedTertiaryCount >= 11,
        )
        assertTrue(
            "WCAG 2.2 AA contrast failures on frosted HUD strips:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
