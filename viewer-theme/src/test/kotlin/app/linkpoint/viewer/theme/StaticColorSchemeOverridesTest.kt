package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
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

    private fun assertContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ratio ${"%.2f".format(ratio)} < required ${"%.2f".format(minRatio)}",
            ratio + 1e-6 >= minRatio,
        )
    }
}
