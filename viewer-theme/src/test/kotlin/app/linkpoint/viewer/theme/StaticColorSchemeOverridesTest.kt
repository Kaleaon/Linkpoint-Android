package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM verification of static [buildLinkpointColorScheme] wiring for canonical
 * [PaletteColorSchemeOverrides.onTertiary], [PaletteColorSchemeOverrides.inverseSurface],
 * [PaletteColorSchemeOverrides.inverseOnSurface], and [PaletteColorSchemeOverrides.inversePrimary]
 * roles, including high-contrast polarity clamping, OLED void fallback, null override fallback,
 * and WCAG 2.1 AA / high-contrast floors across all 64 canonical palettes.
 */
class StaticColorSchemeOverridesTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun PaletteDef.withColorSchemeOverrides(
        overrides: PaletteColorSchemeOverrides?,
    ): PaletteDef = PaletteDef(
        key = key,
        name = name,
        light = light,
        note = note,
        c = c,
        surfaceDim = surfaceDim,
        surfaceContainerLowest = surfaceContainerLowest,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        surfaceBright = surfaceBright,
        effects = effects,
        desktopAdaptation = desktopAdaptation,
        colorScheme = overrides,
    )

    @Test
    fun canonicalMaterialDesignLightAndDarkOverridesPreservedExactlyInStandardMode() {
        val lightBase = Palettes.requireByKey("material_design")
        val lightWithOverrides = lightBase.withColorSchemeOverrides(
            (lightBase.colorScheme ?: PaletteColorSchemeOverrides()).copy(
                onTertiary = 0xFFFFFFFF,
                inverseSurface = 0xFF1D1B20,
                inverseOnSurface = 0xFFFEF7FF,
                inversePrimary = 0xFFEADDFF,
            ),
        )
        val lightScheme = buildLinkpointColorScheme(
            palette = lightWithOverrides,
            layout = LayoutPacks.M3_EXPRESSIVE,
            highContrast = false,
        )
        assertEquals("light onTertiary", Color(0xFFFFFFFF), lightScheme.onTertiary)
        assertEquals("light inverseSurface", Color(0xFF1D1B20), lightScheme.inverseSurface)
        assertEquals("light inverseOnSurface", Color(0xFFFEF7FF), lightScheme.inverseOnSurface)
        assertEquals("light inversePrimary", Color(0xFFEADDFF), lightScheme.inversePrimary)

        val darkBase = Palettes.requireByKey("material_design_dark")
        val darkWithOverrides = darkBase.withColorSchemeOverrides(
            (darkBase.colorScheme ?: PaletteColorSchemeOverrides()).copy(
                onTertiary = 0xFF1F1F1F,
                inverseSurface = 0xFFE6E0E9,
                inverseOnSurface = 0xFF141218,
                inversePrimary = 0xFF4F378B,
            ),
        )
        val darkScheme = buildLinkpointColorScheme(
            palette = darkWithOverrides,
            layout = LayoutPacks.M3_EXPRESSIVE,
            highContrast = false,
        )
        assertEquals("dark onTertiary", Color(0xFF1F1F1F), darkScheme.onTertiary)
        assertEquals("dark inverseSurface", Color(0xFFE6E0E9), darkScheme.inverseSurface)
        assertEquals("dark inverseOnSurface", Color(0xFF141218), darkScheme.inverseOnSurface)
        assertEquals("dark inversePrimary", Color(0xFF4F378B), darkScheme.inversePrimary)
    }

    @Test
    fun translucentAndLowContrastOverridesNormalizeAlphaAndEnforceContrastFloors() {
        val cases = listOf(
            Palettes.requireByKey("material_design"),
            Palettes.requireByKey("material_design_dark"),
        )
        for (base in cases) {
            val midToneOverridePalette = base.withColorSchemeOverrides(
                (base.colorScheme ?: PaletteColorSchemeOverrides()).copy(
                    onTertiary = 0x667B7482,
                    inverseSurface = 0x777B7482,
                    inverseOnSurface = 0x55837C8A,
                    inversePrimary = 0x88857596,
                ),
            )
            for (highContrast in listOf(false, true)) {
                val scheme = buildLinkpointColorScheme(
                    palette = midToneOverridePalette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrast = highContrast,
                )
                val floor = ColorContrast.textFloor(highContrast)
                val label = "${base.key} (highContrast=$highContrast)"
                assertEquals("$label onTertiary alpha must be 1f", 1f, scheme.onTertiary.alpha, 1e-6f)
                assertEquals("$label inverseSurface alpha must be 1f", 1f, scheme.inverseSurface.alpha, 1e-6f)
                assertEquals("$label inverseOnSurface alpha must be 1f", 1f, scheme.inverseOnSurface.alpha, 1e-6f)
                assertEquals("$label inversePrimary alpha must be 1f", 1f, scheme.inversePrimary.alpha, 1e-6f)
                assertContrast("$label onTertiary/tertiary", scheme.onTertiary, scheme.tertiary, floor)
                assertContrast(
                    "$label inverseOnSurface/inverseSurface",
                    scheme.inverseOnSurface,
                    scheme.inverseSurface,
                    floor,
                )
                assertContrast(
                    "$label inversePrimary/inverseSurface",
                    scheme.inversePrimary,
                    scheme.inverseSurface,
                    floor,
                )
                if (highContrast) {
                    val hcInverseAnchor = if (!base.light) Color.Black else Color.White
                    assertContrast(
                        "$label inverseSurface vs inverted anchor",
                        hcInverseAnchor,
                        scheme.inverseSurface,
                        ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                    )
                }
            }
        }
    }

    @Test
    fun oledVoidLayoutsIgnoreOverridesAndFallBackDeterministically() {
        val voidLayouts = LayoutPacks.ALL.filter { it.useVoidBackground }
        assertTrue("Expected at least one void layout pack", voidLayouts.isNotEmpty())

        val palettesWithDistinctOverrides = listOf(
            Palettes.requireByKey("material_design").withColorSchemeOverrides(
                PaletteColorSchemeOverrides(
                    onTertiary = 0xFFFFFFFF,
                    inverseSurface = 0xFF332D3B,
                    inverseOnSurface = 0xFFF3EAF9,
                    inversePrimary = 0xFFCBB4FF,
                ),
            ),
            Palettes.requireByKey("material_design_dark").withColorSchemeOverrides(
                PaletteColorSchemeOverrides(
                    onTertiary = 0xFF1F1F1F,
                    inverseSurface = 0xFFE4DCEB,
                    inverseOnSurface = 0xFF2F2A36,
                    inversePrimary = 0xFF6348A8,
                ),
            ),
        )

        for (palette in palettesWithDistinctOverrides) {
            val withoutOverrides = palette.withColorSchemeOverrides(null)
            for (layout in voidLayouts) {
                for (highContrast in listOf(false, true)) {
                    val withOverridesScheme = buildLinkpointColorScheme(
                        palette = palette,
                        layout = layout,
                        highContrast = highContrast,
                    )
                    val withoutOverridesScheme = buildLinkpointColorScheme(
                        palette = withoutOverrides,
                        layout = layout,
                        highContrast = highContrast,
                    )
                    val label = "${palette.key} × ${layout.key} (highContrast=$highContrast)"
                    assertEquals(
                        "$label void onTertiary must match null-override fallback",
                        withoutOverridesScheme.onTertiary,
                        withOverridesScheme.onTertiary,
                    )
                    assertEquals(
                        "$label void inverseSurface must fall back to onSurface",
                        withOverridesScheme.onSurface,
                        withOverridesScheme.inverseSurface,
                    )
                    assertEquals(
                        "$label void inverseOnSurface must match null-override fallback",
                        withoutOverridesScheme.inverseOnSurface,
                        withOverridesScheme.inverseOnSurface,
                    )
                    assertEquals(
                        "$label void inversePrimary must match null-override fallback",
                        withoutOverridesScheme.inversePrimary,
                        withOverridesScheme.inversePrimary,
                    )
                }
            }
        }
    }

    @Test
    fun all64CanonicalPalettesMeetContrastFloorsAcrossStandardHighContrastAndVoidModes() {
        assertEquals(64, Palettes.ALL.size)
        val voidLayout = LayoutPacks.ALL.first { it.useVoidBackground }
        val nonVoidLayout = LayoutPacks.M3_EXPRESSIVE

        for (palette in Palettes.ALL) {
            for (layout in listOf(nonVoidLayout, voidLayout)) {
                for (highContrast in listOf(false, true)) {
                    val scheme = buildLinkpointColorScheme(
                        palette = palette,
                        layout = layout,
                        highContrast = highContrast,
                    )
                    val floor = ColorContrast.textFloor(highContrast)
                    val label = "${palette.key} × ${layout.key} (highContrast=$highContrast)"
                    assertContrast("$label onTertiary/tertiary", scheme.onTertiary, scheme.tertiary, floor)
                    assertContrast(
                        "$label inverseOnSurface/inverseSurface",
                        scheme.inverseOnSurface,
                        scheme.inverseSurface,
                        floor,
                    )
                    assertContrast(
                        "$label inversePrimary/inverseSurface",
                        scheme.inversePrimary,
                        scheme.inverseSurface,
                        floor,
                    )
                }
            }
        }
    }

    @Test
    fun all64CanonicalPalettesBadgeMeetsContrastFloorAcrossExtendedSurfaces() {
        assertEquals(64, Palettes.ALL.size)
        val voidLayout = LayoutPacks.ALL.first { it.useVoidBackground }
        val nonVoidLayout = LayoutPacks.M3_EXPRESSIVE

        for (palette in Palettes.ALL) {
            for (layout in listOf(nonVoidLayout, voidLayout)) {
                for (highContrast in listOf(false, true)) {
                    val scheme = buildLinkpointColorScheme(
                        palette = palette,
                        layout = layout,
                        highContrast = highContrast,
                    )
                    val extra = buildLinkpointExtraColors(
                        palette = palette,
                        layout = layout,
                        scheme = scheme,
                        highContrast = highContrast,
                    )
                    val textFloor = ColorContrast.textFloor(highContrast)
                    val badgeFloor = if (highContrast) textFloor else ColorContrast.chromeFloor(false)
                    val label = "${palette.key} × ${layout.key} (highContrast=$highContrast)"

                    val extendedSurfaces = listOf(
                        "background" to scheme.background,
                        "surface" to scheme.surface,
                        "surfaceContainerLow" to scheme.surfaceContainerLow,
                        "surfaceContainer" to scheme.surfaceContainer,
                        "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                        "surfaceContainerHighest" to scheme.surfaceContainerHighest,
                        "surfaceDim" to scheme.surfaceDim,
                        "surfaceBright" to scheme.surfaceBright,
                        "surfaceVariant" to scheme.surfaceVariant,
                    )
                    for ((surfaceName, surfaceColor) in extendedSurfaces) {
                        assertContrast(
                            "$label badge/$surfaceName",
                            extra.badge,
                            surfaceColor,
                            badgeFloor,
                        )
                    }
                    assertContrast("$label onBadge/badge", extra.onBadge, extra.badge, textFloor)
                }
            }
        }
    }

    @Test
    fun mergeWithPalettePreservesUntouchedStaticOverridesAndInvalidatesDependentRoles() {
        val base = Palettes.requireByKey("material_design_dark").withColorSchemeOverrides(
            PaletteColorSchemeOverrides(
                secondaryContainer = 0xFF3A4458,
                onSecondaryContainer = 0xFFE2E8F8,
                onTertiary = 0xFF3A1D2B,
                tertiaryContainer = 0xFF5A3346,
                onTertiaryContainer = 0xFFFFD8E8,
                errorContainer = 0xFF8C1D18,
                onErrorContainer = 0xFFF9DEDC,
                surfaceVariant = 0xFF43404B,
                outline = 0xFFB0AAB8,
                inverseSurface = 0xFFE4DCEB,
                inverseOnSurface = 0xFF282430,
                inversePrimary = 0xFF5E43A0,
            ),
        )
        val baseOverrides = requireNotNull(base.colorScheme)
        val baseDraft = CustomThemeCodec.fallbackColorsForPalette(base)

        fun forkWith(vararg edits: Pair<String, String>): PaletteDef = CustomThemeCodec.mergeWithPalette(
            base = base,
            customTheme = CustomTheme(
                version = CustomThemeCodec.SCHEMA_VERSION,
                active = true,
                name = "Static Fork",
                colors = baseDraft.toMutableMap().apply { putAll(edits) },
            ),
        )

        // Editing an unrelated token (ok) preserves all 12 static overrides
        val unrelatedFork = forkWith("ok" to "#4ADE80")
        assertEquals(baseOverrides, unrelatedFork.colorScheme)

        // Editing pri clears only inversePrimary
        val priFork = forkWith("pri" to "#7CC6FE")
        assertEquals(baseOverrides.copy(inversePrimary = null), priFork.colorScheme)
        val priScheme = buildLinkpointColorScheme(palette = priFork, layout = LayoutPacks.M3_EXPRESSIVE)
        assertEquals(Color(0xFF3A4458), priScheme.secondaryContainer)
        assertEquals(Color(0xFFE2E8F8), priScheme.onSecondaryContainer)
        assertEquals(Color(0xFF3A1D2B), priScheme.onTertiary)
        assertEquals(Color(0xFF5A3346), priScheme.tertiaryContainer)
        assertEquals(Color(0xFFFFD8E8), priScheme.onTertiaryContainer)
        assertEquals(Color(0xFF8C1D18), priScheme.errorContainer)
        assertEquals(Color(0xFFF9DEDC), priScheme.onErrorContainer)
        assertEquals(Color(0xFF43404B), priScheme.surfaceVariant)
        assertEquals(Color(0xFFB0AAB8), priScheme.outline)
        assertEquals(Color(0xFFE4DCEB), priScheme.inverseSurface)
        assertEquals(Color(0xFF282430), priScheme.inverseOnSurface)

        // Selective invalidation per driving token group
        assertEquals(
            baseOverrides.copy(secondaryContainer = null, onSecondaryContainer = null),
            forkWith("sec" to "#99B8D8").colorScheme,
        )
        assertEquals(
            baseOverrides.copy(onTertiary = null, tertiaryContainer = null, onTertiaryContainer = null),
            forkWith("sec2" to "#F5B8C8").colorScheme,
        )
        assertEquals(
            baseOverrides.copy(errorContainer = null, onErrorContainer = null),
            forkWith("err" to "#FF7A70").colorScheme,
        )
        assertEquals(
            baseOverrides.copy(surfaceVariant = null),
            forkWith("surf2" to "#26232E").colorScheme,
        )
        assertEquals(
            baseOverrides.copy(outline = null),
            forkWith("ink2" to "#C4BED0").colorScheme,
        )
        assertEquals(
            baseOverrides.copy(surfaceVariant = null, inverseSurface = null, inverseOnSurface = null),
            forkWith("bg" to "#100E14").colorScheme,
        )
        assertEquals(
            baseOverrides.copy(surfaceVariant = null, inverseSurface = null, inverseOnSurface = null),
            forkWith("surf" to "#191620").colorScheme,
        )
        assertEquals(
            baseOverrides.copy(outline = null, inverseSurface = null, inverseOnSurface = null),
            forkWith("ink" to "#F3EEF9").colorScheme,
        )

        // Editing all driving tokens collapses overrides to null
        val allCleared = forkWith(
            "pri" to "#7CC6FE",
            "sec" to "#99B8D8",
            "sec2" to "#F5B8C8",
            "err" to "#FF7A70",
            "bg" to "#100E14",
            "ink" to "#F3EEF9",
        )
        assertNull("Expected all-invalidated overrides to collapse to null", allCleared.colorScheme)

        // Polarity flip clears all overrides and keeps contrast-safe synthesized scheme
        val polarityFlipped = forkWith(
            "bg" to "#FAF7FF",
            "surf" to "#FFFFFF",
            "surf2" to "#EFEAF7",
            "ink" to "#1A1622",
            "ink2" to "#484254",
        )
        assertTrue("Expected polarity flip to light", polarityFlipped.light)
        assertNull("Polarity flip must clear all colorScheme overrides", polarityFlipped.colorScheme)
        val flippedScheme = buildLinkpointColorScheme(palette = polarityFlipped, layout = LayoutPacks.M3_EXPRESSIVE)
        assertNotNull(flippedScheme)
        assertContrast("flipped onSurface/surface", flippedScheme.onSurface, flippedScheme.surface, ColorContrast.WCAG_AA_TEXT)
        assertContrast(
            "flipped inverseOnSurface/inverseSurface",
            flippedScheme.inverseOnSurface,
            flippedScheme.inverseSurface,
            ColorContrast.WCAG_AA_TEXT,
        )
    }

    private fun assertContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ratio ${"%.2f".format(ratio)} < required ${"%.2f".format(minRatio)}",
            ratio + 1e-6 >= minRatio,
        )
    }
}
