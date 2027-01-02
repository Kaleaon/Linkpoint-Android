package app.linkpoint.viewer.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests verifying palette shadow and shimmer token propagation across
 * [LinkpointColors], [LookResolver.resolve], [ResolvedLook], shadow elevation resolvers, and
 * [resolveArtDecoMetallicStyle].
 */
class ArtDecoShadowAndShimmerPropagationTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun paletteBuilderPropagatesEnabledShadowsAndShimmerAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL)
            val expectedShadows = palette.effects?.shadows?.takeIf { it.enabled }
            val expectedShimmer = palette.effects?.shimmer?.takeIf { it.enabled }
            assertEquals("${palette.key} LinkpointColors.shadows mismatch", expectedShadows, extra.shadows)
            assertEquals("${palette.key} LinkpointColors.shimmer mismatch", expectedShimmer, extra.shimmer)
        }

        val decoExtra = buildLinkpointExtraColors(Palettes.byKey("deco"), LayoutPacks.RULE_RAIL)
        val decoShadows = decoExtra.shadows
        assertNotNull("deco palette must expose enabled shadows", decoShadows)
        assertEquals(6.0f, decoShadows!!.elevation, 0.001f)
        assertEquals(14.0f, decoShadows.blur, 0.001f)
        assertEquals(0x88000000, decoShadows.color)

        val decoShimmer = decoExtra.shimmer
        assertNotNull("deco palette must expose enabled shimmer", decoShimmer)
        assertEquals(3.0f, decoShimmer!!.speed, 0.001f)
        assertEquals(0.4f, decoShimmer.intensity, 0.001f)
        assertEquals(90.0f, decoShimmer.angle, 0.001f)

        val inkExtra = buildLinkpointExtraColors(Palettes.byKey("ink"), LayoutPacks.RULE_RAIL)
        assertNull("Non-shimmer ink palette must expose null shimmer", inkExtra.shimmer)
    }

    @Test
    fun lookResolverPopulatesClampedAndAccessibilityGatedShadowAndShimmerTokens() {
        val deco = Palettes.byKey("deco")
        val layout = LayoutPacks.RULE_RAIL
        val cs = buildLinkpointColorScheme(deco, layout)
        val extra = buildLinkpointExtraColors(deco, layout)

        val standardLook = LookResolver.resolve(
            layout = layout,
            colorScheme = cs,
            extra = extra,
            paletteEffects = deco.effects,
            highContrast = false,
        )
        assertTrue(standardLook.paletteShadow.enabled)
        assertEquals(6.dp, standardLook.paletteShadow.elevation)
        assertEquals(14.dp, standardLook.paletteShadow.blurRadius)
        assertEquals(Color(0x88000000), standardLook.paletteShadow.color)
        assertTrue(standardLook.paletteShimmer.enabled)
        assertEquals(3.0f, standardLook.paletteShimmer.speed, 0.001f)
        assertEquals(0.4f, standardLook.paletteShimmer.intensity, 0.001f)
        assertEquals(90.0f, standardLook.paletteShimmer.angleDegrees, 0.001f)

        // Art Deco elevated chrome & overlays use palette shadow elevation (6.dp) while inline rules stay 0.dp.
        assertEquals(0.dp, standardLook.cardShadowElevation)
        assertEquals(6.dp, standardLook.chromeShadowElevation)
        assertEquals(6.dp, standardLook.overlayShadowElevation)

        // High contrast suppresses palette shadow & shimmer tokens and collapses chrome shadow to 0.dp.
        val hcLook = LookResolver.resolve(
            layout = layout,
            colorScheme = cs,
            extra = extra,
            paletteEffects = deco.effects,
            highContrast = true,
        )
        assertFalse(hcLook.paletteShadow.enabled)
        assertEquals(0.dp, hcLook.paletteShadow.elevation)
        assertEquals(0.dp, hcLook.paletteShadow.blurRadius)
        assertFalse(hcLook.paletteShimmer.enabled)
        assertEquals(0f, hcLook.paletteShimmer.intensity, 0.001f)
        assertEquals(0.dp, hcLook.chromeShadowElevation)
        assertEquals(0.dp, hcLook.overlayShadowElevation)

        // Out-of-range and non-finite effect values are clamped to safe mobile bounds.
        val extremeEffects = PaletteEffects(
            shadows = ShadowEffect(enabled = true, elevation = 99f, blur = 120f, color = 0x88000000),
            shimmer = ShimmerEffect(enabled = true, speed = 0.05f, intensity = 5.0f, angle = -45f),
        )
        val clampedLook = LookResolver.resolve(
            layout = layout,
            colorScheme = cs,
            extra = extra,
            paletteEffects = extremeEffects,
            highContrast = false,
        )
        assertEquals(MAX_PALETTE_SHADOW_ELEVATION, clampedLook.paletteShadow.elevation)
        assertEquals(MAX_PALETTE_SHADOW_BLUR_RADIUS, clampedLook.paletteShadow.blurRadius)
        assertEquals(MAX_PALETTE_SHADOW_ELEVATION, clampedLook.chromeShadowElevation)
        assertEquals(MIN_PALETTE_SHIMMER_SPEED, clampedLook.paletteShimmer.speed, 0.001f)
        assertEquals(1.0f, clampedLook.paletteShimmer.intensity, 0.001f)
        assertEquals(315.0f, clampedLook.paletteShimmer.angleDegrees, 0.001f)

        val invalidEffects = PaletteEffects(
            shadows = ShadowEffect(enabled = true, elevation = Float.NaN, blur = -5f, color = 0x88000000),
            shimmer = ShimmerEffect(enabled = true, speed = Float.NaN, intensity = -1f, angle = Float.POSITIVE_INFINITY),
        )
        val invalidLook = LookResolver.resolve(
            layout = layout,
            colorScheme = cs,
            extra = extra,
            paletteEffects = invalidEffects,
            highContrast = false,
        )
        assertFalse(invalidLook.paletteShadow.enabled)
        assertEquals(0.dp, invalidLook.paletteShadow.elevation)
        assertFalse(invalidLook.paletteShimmer.enabled)
    }

    @Test
    fun shadowElevationRespectsShadowPolicyAndLayoutIsolation() {
        val deco = Palettes.byKey("deco")

        // Elevated card pack (POLISHED, base 4.dp) absorbs deco's 6.dp palette shadow in standard mode.
        assertEquals(6.dp, resolveCardShadowElevation(LayoutPacks.POLISHED, highContrast = false, paletteShadowElevation = 6.dp))
        // High contrast suppresses palette shadow boost on elevated card packs.
        assertEquals(4.dp, resolveCardShadowElevation(LayoutPacks.POLISHED, highContrast = true, paletteShadowElevation = 6.dp))
        // ORBITAL (base 8.dp) keeps its higher canonical elevation.
        assertEquals(8.dp, resolveCardShadowElevation(LayoutPacks.ORBITAL, highContrast = false, paletteShadowElevation = 6.dp))
        // Beveled pack (SKEUOMORPH, ShadowPolicy.BEVEL) never overrides with palette shadow.
        assertEquals(2.dp, resolveCardShadowElevation(LayoutPacks.SKEUOMORPH, highContrast = false, paletteShadowElevation = 6.dp))
        assertEquals(0.dp, resolveCardShadowElevation(LayoutPacks.SKEUOMORPH, highContrast = true, paletteShadowElevation = 6.dp))
        // Flat packs (BRUTALIST, SWISS, ShadowPolicy.NONE) always stay 0.dp even with deco palette.
        for (flatPack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.SWISS, LayoutPacks.TERMINAL)) {
            val cs = buildLinkpointColorScheme(deco, flatPack)
            val extra = buildLinkpointExtraColors(deco, flatPack)
            val look = LookResolver.resolve(flatPack, cs, extra, paletteEffects = deco.effects)
            assertEquals("${flatPack.key} cardShadowElevation must remain 0.dp", 0.dp, look.cardShadowElevation)
            assertEquals("${flatPack.key} chromeShadowElevation must remain 0.dp", 0.dp, look.chromeShadowElevation)
            assertEquals("${flatPack.key} overlayShadowElevation must remain 0.dp", 0.dp, look.overlayShadowElevation)
        }

        // Direct chrome resolver checks across policies.
        assertEquals(
            6.dp,
            resolveChromeShadowElevation(
                overlayShadowPolicy = ShadowPolicy.ELEVATED,
                cardShadowElevation = 0.dp,
                highContrast = false,
                paletteShadowElevation = 6.dp,
            ),
        )
        assertEquals(
            0.dp,
            resolveChromeShadowElevation(
                overlayShadowPolicy = ShadowPolicy.NONE,
                cardShadowElevation = 0.dp,
                highContrast = false,
                paletteShadowElevation = 6.dp,
            ),
        )
        assertEquals(
            0.dp,
            resolveChromeShadowElevation(
                overlayShadowPolicy = ShadowPolicy.BEVEL,
                cardShadowElevation = 2.dp,
                highContrast = false,
                paletteShadowElevation = 6.dp,
            ),
        )
        assertEquals(
            0.dp,
            resolveChromeShadowElevation(
                overlayShadowPolicy = ShadowPolicy.ELEVATED,
                cardShadowElevation = 0.dp,
                highContrast = true,
                paletteShadowElevation = 6.dp,
            ),
        )
    }

    @Test
    fun resolveArtDecoMetallicStyleCalibratesShimmerHighlightAndDegradesSafely() {
        val deco = Palettes.byKey("deco")
        val cs = buildLinkpointColorScheme(deco, LayoutPacks.RULE_RAIL)
        val extra = buildLinkpointExtraColors(deco, LayoutPacks.RULE_RAIL)

        val standard = resolveArtDecoMetallicStyle(
            metallic = extra.metallic,
            shimmer = extra.shimmer,
            fallbackAccent = cs.primary,
            reducedMotion = false,
            highContrast = false,
            isFocused = true,
            surfaceBackground = cs.surface,
        )
        assertTrue(standard.useGradient)
        assertTrue(standard.shimmerEnabled)
        assertEquals(3.0f, standard.shimmerSpeed, 0.001f)
        assertEquals(0.4f, standard.shimmerIntensity, 0.001f)
        assertEquals(90.0f, standard.shimmerAngleDegrees, 0.001f)
        assertTrue(
            "Shimmer highlight must pass WCAG AA chrome contrast",
            ColorContrast.contrastRatio(standard.shimmerHighlightColor, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
        )
        val stopsAtStart = standard.shimmerSweepStops(0f)
        val stopsAtMid = standard.shimmerSweepStops(0.5f)
        assertNotEquals(stopsAtStart[2].first, stopsAtMid[2].first)
        for ((_, stopColor) in stopsAtMid) {
            assertTrue(
                "Every shimmer sweep stop must pass WCAG AA chrome contrast",
                ColorContrast.contrastRatio(stopColor, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        // Reduced motion, high contrast, unfocused, and non-shimmer palettes all disable shimmer.
        val reducedMotion = resolveArtDecoMetallicStyle(
            metallic = extra.metallic,
            shimmer = extra.shimmer,
            fallbackAccent = cs.primary,
            reducedMotion = true,
            highContrast = false,
            isFocused = true,
            surfaceBackground = cs.surface,
        )
        assertFalse(reducedMotion.useGradient)
        assertFalse(reducedMotion.shimmerEnabled)
        assertTrue(reducedMotion.strokeBrush(Size(100f, 40f), 0.5f) is SolidColor)
        assertTrue(reducedMotion.horizontalBrush(100f, 0.5f) is SolidColor)

        val highContrast = resolveArtDecoMetallicStyle(
            metallic = extra.metallic,
            shimmer = extra.shimmer,
            fallbackAccent = cs.primary,
            reducedMotion = false,
            highContrast = true,
            isFocused = true,
            surfaceBackground = cs.surface,
        )
        assertFalse(highContrast.useGradient)
        assertFalse(highContrast.shimmerEnabled)
        assertTrue(
            ColorContrast.contrastRatio(highContrast.solidColor, cs.surface) >= ColorContrast.WCAG_AA_TEXT,
        )

        val unfocused = resolveArtDecoMetallicStyle(
            metallic = extra.metallic,
            shimmer = extra.shimmer,
            fallbackAccent = cs.outlineVariant,
            reducedMotion = false,
            highContrast = false,
            isFocused = false,
            surfaceBackground = cs.surface,
        )
        assertFalse(unfocused.useGradient)
        assertFalse(unfocused.shimmerEnabled)

        val nonShimmer = resolveArtDecoMetallicStyle(
            metallic = extra.metallic,
            shimmer = null,
            fallbackAccent = cs.primary,
            reducedMotion = false,
            highContrast = false,
            isFocused = true,
            surfaceBackground = cs.surface,
        )
        assertTrue(nonShimmer.useGradient)
        assertFalse(nonShimmer.shimmerEnabled)
    }

    @Test
    fun allShimmerPalettesMeetContrastFloorOnSurfaceBackdrops() {
        val shimmerPalettes = Palettes.ALL.filter { it.effects?.shimmer?.enabled == true }
        assertTrue("Expected at least one canonical shimmer palette", shimmerPalettes.isNotEmpty())
        for (palette in shimmerPalettes) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL)
            val style = resolveArtDecoMetallicStyle(
                metallic = extra.metallic,
                shimmer = extra.shimmer,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = false,
                isFocused = true,
                surfaceBackground = cs.surface,
            )
            if (style.shimmerEnabled) {
                for ((_, color) in style.shimmerSweepStops(0.5f)) {
                    val ratio = ColorContrast.contrastRatio(color, cs.surface)
                    assertTrue(
                        "${palette.key} shimmer stop contrast $ratio < ${ColorContrast.WCAG_AA_CHROME}",
                        ratio >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }
}
