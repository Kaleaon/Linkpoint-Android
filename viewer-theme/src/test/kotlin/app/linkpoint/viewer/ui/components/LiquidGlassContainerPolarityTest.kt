package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * Pure-JVM regression tests for [resolveLiquidGlassPolarity], [LiquidGlassDrawCache] invalidation,
 * AGSL `uIsLight` alignment, and WCAG 2.2 AA contrast across all 64 canonical palettes for inverted
 * semantic container overrides (`tertiaryContainer`, `primaryContainer`, `secondaryContainer`,
 * `errorContainer`, and `inverseSurface`).
 */
class LiquidGlassContainerPolarityTest {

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
    fun resolveLiquidGlassPolarityFollowsStrictPrecedenceAndHighlightRules() {
        val customDarkHighlight = Color(0xFF88CCFF)
        val customLightHighlight = Color(0xFFF5F8FF)
        val darkOnSurface = Color(0xFFF0F4F8)
        val lightOnSurface = Color(0xFF12161C)
        val lightContainer = Color(0xFFE6F0FF)
        val darkContainer = Color(0xFF181E28)

        // 1. Explicit isLightOverride wins over both container luminance and themeIsLight.
        val forcedLightOnDarkContainer = resolveLiquidGlassPolarity(
            resolvedBaseColor = darkContainer,
            isLightOverride = true,
            themeIsLight = false,
            themeSpecularHighlight = customDarkHighlight,
            onSurface = darkOnSurface,
        )
        assertTrue(forcedLightOnDarkContainer.isLight)
        assertEquals(
            ColorContrast.defaultLiquidGlassHighlight(darkOnSurface, isLight = true),
            forcedLightOnDarkContainer.highlight,
        )

        val forcedDarkMatchingTheme = resolveLiquidGlassPolarity(
            resolvedBaseColor = lightContainer,
            isLightOverride = false,
            themeIsLight = false,
            themeSpecularHighlight = customDarkHighlight,
            onSurface = darkOnSurface,
        )
        assertFalse(forcedDarkMatchingTheme.isLight)
        assertEquals(customDarkHighlight, forcedDarkMatchingTheme.highlight)

        // 2. Luminance derivation when isLightOverride is null and base color is concrete.
        val invertedLightContainerInDarkTheme = resolveLiquidGlassPolarity(
            resolvedBaseColor = lightContainer.copy(alpha = 0.65f),
            isLightOverride = null,
            themeIsLight = false,
            themeSpecularHighlight = customDarkHighlight,
            onSurface = darkOnSurface,
        )
        assertTrue(invertedLightContainerInDarkTheme.isLight)
        assertEquals(
            ColorContrast.defaultLiquidGlassHighlight(darkOnSurface, isLight = true),
            invertedLightContainerInDarkTheme.highlight,
        )

        val invertedDarkContainerInLightTheme = resolveLiquidGlassPolarity(
            resolvedBaseColor = darkContainer,
            isLightOverride = null,
            themeIsLight = true,
            themeSpecularHighlight = customLightHighlight,
            onSurface = lightOnSurface,
        )
        assertFalse(invertedDarkContainerInLightTheme.isLight)
        assertEquals(
            ColorContrast.defaultLiquidGlassHighlight(lightOnSurface, isLight = false),
            invertedDarkContainerInLightTheme.highlight,
        )

        // Non-inverted concrete container preserves themeSpecularHighlight.
        val nonInvertedDarkContainer = resolveLiquidGlassPolarity(
            resolvedBaseColor = darkContainer,
            isLightOverride = null,
            themeIsLight = false,
            themeSpecularHighlight = customDarkHighlight,
            onSurface = darkOnSurface,
        )
        assertFalse(nonInvertedDarkContainer.isLight)
        assertEquals(customDarkHighlight, nonInvertedDarkContainer.highlight)

        // 3. Fallback to themeIsLight for Color.Unspecified and Color.Transparent.
        for (sentinel in listOf(Color.Unspecified, Color.Transparent)) {
            val fallbackDark = resolveLiquidGlassPolarity(
                resolvedBaseColor = sentinel,
                isLightOverride = null,
                themeIsLight = false,
                themeSpecularHighlight = customDarkHighlight,
                onSurface = darkOnSurface,
            )
            assertFalse("Expected themeIsLight=false for $sentinel", fallbackDark.isLight)
            assertEquals(customDarkHighlight, fallbackDark.highlight)

            val fallbackLight = resolveLiquidGlassPolarity(
                resolvedBaseColor = sentinel,
                isLightOverride = null,
                themeIsLight = true,
                themeSpecularHighlight = customLightHighlight,
                onSurface = lightOnSurface,
            )
            assertTrue("Expected themeIsLight=true for $sentinel", fallbackLight.isLight)
            assertEquals(customLightHighlight, fallbackLight.highlight)
        }
    }

    @Test
    fun drawCacheInvalidatesTintBorderAndSpecularBrushOnPolarityChange() {
        val cache = LiquidGlassDrawCache()
        val palette = Palettes.byKey("liquid_glass_dark")
        val layout = LayoutPacks.LIQUID_GLASS
        val cs = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout, cs)
        val look = LookResolver.resolve(layout, cs, extra, palette.effects)

        val defaultPolarity = resolveLiquidGlassPolarity(
            resolvedBaseColor = cs.surfaceContainerHigh,
            isLightOverride = null,
            themeIsLight = extra.isLight,
            themeSpecularHighlight = extra.specularHighlight,
            onSurface = cs.onSurface,
        )
        val invertedPolarity = resolveLiquidGlassPolarity(
            resolvedBaseColor = cs.tertiaryContainer,
            isLightOverride = null,
            themeIsLight = extra.isLight,
            themeSpecularHighlight = extra.specularHighlight,
            onSurface = cs.onSurface,
        )
        assertFalse("liquid_glass_dark default surface must be dark", defaultPolarity.isLight)
        assertTrue("liquid_glass_dark tertiaryContainer must be light", invertedPolarity.isLight)

        val darkTint = cache.resolvedLiquidGlassTint(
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
        val darkBorder = cache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = null,
            outlineVariant = cs.outlineVariant,
            opaqueSurfaceColor = cs.surfaceContainerHigh.copy(alpha = 1f),
            tint = darkTint,
            highlight = defaultPolarity.highlight,
            isLight = defaultPolarity.isLight,
            refractionStrength = 0.95f,
            minChromeContrast = look.chromeFloor,
        )
        val darkSpecularBrush = cache.specularCapBrush(defaultPolarity.highlight, defaultPolarity.isLight)

        val lightTint = cache.resolvedLiquidGlassTint(
            baseTint = cs.tertiaryContainer,
            paletteOverlayEnabled = look.paletteOverlayEnabled,
            overlayColor = look.paletteOverlayColor,
            overlayOpacity = look.paletteOverlayOpacity,
            overlayBlendMode = look.paletteOverlayBlendMode,
            alpha = 0.82f,
            highlight = invertedPolarity.highlight,
            isLight = invertedPolarity.isLight,
            refractionStrength = 0.95f,
            minTextContrast = look.textFloor,
        )
        val lightBorder = cache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = null,
            outlineVariant = cs.outlineVariant,
            opaqueSurfaceColor = cs.tertiaryContainer.copy(alpha = 1f),
            tint = lightTint,
            highlight = invertedPolarity.highlight,
            isLight = invertedPolarity.isLight,
            refractionStrength = 0.95f,
            minChromeContrast = look.chromeFloor,
        )
        val lightSpecularBrush = cache.specularCapBrush(invertedPolarity.highlight, invertedPolarity.isLight)

        assertNotEquals("Tint must invalidate when container polarity switches", darkTint, lightTint)
        assertNotEquals("Border must invalidate when container polarity switches", darkBorder, lightBorder)
        assertNotSame("Specular brush must invalidate when polarity switches", darkSpecularBrush, lightSpecularBrush)
    }

    @Test
    fun all64PalettesMaintainPolarityHighlightUIsLightAndWcagContrastAcrossAllFiveContainerRoles() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val layout = LayoutPacks.LIQUID_GLASS
        var invertedRoleCount = 0
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout, cs)
            val look = LookResolver.resolve(layout, cs, extra, palette.effects)

            // Non-inverted default surface preserves theme specular highlight when luminance matches.
            val defaultPolarity = resolveLiquidGlassPolarity(
                resolvedBaseColor = cs.surfaceContainerHigh,
                isLightOverride = null,
                themeIsLight = extra.isLight,
                themeSpecularHighlight = extra.specularHighlight,
                onSurface = cs.onSurface,
            )
            if (defaultPolarity.isLight == extra.isLight) {
                assertEquals(
                    "${palette.key}: non-inverted surface must preserve lp.specularHighlight",
                    extra.specularHighlight,
                    defaultPolarity.highlight,
                )
            }

            val cache = LiquidGlassDrawCache()
            for (role in semanticRoles) {
                val baseContainer = role.container(cs)
                val opaqueContainer = baseContainer.copy(alpha = 1f)
                val expectedIsLight = ColorContrast.isLightSurface(opaqueContainer)
                val polarity = resolveLiquidGlassPolarity(
                    resolvedBaseColor = baseContainer,
                    isLightOverride = null,
                    themeIsLight = extra.isLight,
                    themeSpecularHighlight = extra.specularHighlight,
                    onSurface = cs.onSurface,
                )

                assertEquals(
                    "${palette.key}/${role.name}: effective isLight must match ColorContrast.isLightSurface",
                    expectedIsLight,
                    polarity.isLight,
                )
                val uIsLight = if (polarity.isLight) 1f else 0f
                assertEquals(
                    "${palette.key}/${role.name}: AGSL uIsLight must match container polarity",
                    if (expectedIsLight) 1f else 0f,
                    uIsLight,
                    0f,
                )
                if (polarity.isLight != extra.isLight) {
                    invertedRoleCount++
                    assertEquals(
                        "${palette.key}/${role.name}: inverted polarity must derive matching default highlight",
                        ColorContrast.defaultLiquidGlassHighlight(cs.onSurface, polarity.isLight),
                        polarity.highlight,
                    )
                } else {
                    assertEquals(
                        "${palette.key}/${role.name}: matching polarity must preserve lp.specularHighlight",
                        extra.specularHighlight,
                        polarity.highlight,
                    )
                }

                val renderedTint = cache.resolvedLiquidGlassTint(
                    baseTint = baseContainer,
                    paletteOverlayEnabled = look.paletteOverlayEnabled,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    highlight = polarity.highlight,
                    isLight = polarity.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    minTextContrast = look.textFloor,
                )
                val renderedBorder = cache.resolvedLiquidGlassBorderColor(
                    explicitBorderColor = null,
                    outlineVariant = cs.outlineVariant,
                    opaqueSurfaceColor = opaqueContainer,
                    tint = renderedTint,
                    highlight = polarity.highlight,
                    isLight = polarity.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    minChromeContrast = look.chromeFloor,
                )
                val renderedEnvelope = listOf(opaqueContainer) + ColorContrast.liquidGlassCompositeEnvelope(
                    tint = renderedTint,
                    highlight = polarity.highlight,
                    isLight = polarity.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                )

                val frostedSpec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = baseContainer,
                    isLight = extra.isLight,
                    colorScheme = cs,
                    rawContentColor = role.content(cs),
                    overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                    overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                    overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    minTextContrast = look.textFloor,
                    minChromeContrast = look.chromeFloor,
                )
                assertEquals(
                    "${palette.key}/${role.name}: ThemedLiquidGlassNode and FrostedBackdropScope polarity must agree",
                    frostedSpec.isLight,
                    polarity.isLight,
                )

                val minTextRatio = renderedEnvelope.minOf { bg ->
                    ColorContrast.contrastRatio(frostedSpec.contentColor, bg)
                }
                if (minTextRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                    failures.add(
                        "${palette.key}/${role.name}: text contrast ${"%.2f".format(minTextRatio)}:1 < 4.5:1 " +
                            "(themeIsLight=${extra.isLight}, effectiveIsLight=${polarity.isLight})",
                    )
                }

                val minRimRatio = renderedEnvelope.minOf { bg ->
                    ColorContrast.contrastRatio(renderedBorder, bg)
                }
                if (minRimRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                    failures.add(
                        "${palette.key}/${role.name}: rim contrast ${"%.2f".format(minRimRatio)}:1 < 3.0:1",
                    )
                }
            }
        }

        assertTrue("Expected inverted container overrides across 64 palettes", invertedRoleCount > 0)
        assertTrue(
            "WCAG 2.2 AA contrast failures on frosted container overrides:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
