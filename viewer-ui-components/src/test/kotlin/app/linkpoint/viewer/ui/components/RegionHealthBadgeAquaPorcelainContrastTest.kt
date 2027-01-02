package app.linkpoint.viewer.ui.components

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette contract tests verifying [resolveRegionHealthBadgeStyle] calibrates
 * label contrast against treatment-aware backdrops across [LayoutPacks.MAC_AQUA] (standard and
 * high-contrast modes), including explicit `hostBackdropColor = surfaceContainerHigh` (such as
 * `midcentury`), as well as zero regressions on `GLOSS`, `FROSTED`, and `STANDARD`.
 */
class RegionHealthBadgeAquaPorcelainContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun regionHealthBadgePassesMacAquaPorcelainAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val aquaPack = LayoutPacks.MAC_AQUA
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, aquaPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, aquaPack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(aquaPack, cs, extra, palette.effects, highContrast = highContrast)
                val expectedTreatment = if (highContrast) SurfaceTreatment.STANDARD else SurfaceTreatment.AQUA_PORCELAIN
                assertEquals(
                    "${palette.key}(hc=$highContrast) expected $expectedTreatment",
                    expectedTreatment,
                    look.surfaceTreatment,
                )
                val textFloor = ColorContrast.textFloor(highContrast)

                for (health in MapTiles.RegionHealth.entries) {
                    // Explicit hostBackdropColor = surfaceContainerHigh (regression for midcentury)
                    val explicitStyle = resolveRegionHealthBadgeStyle(
                        health = health,
                        look = look,
                        colorScheme = cs,
                        highContrast = highContrast,
                        hostBackdropColor = cs.surfaceContainerHigh,
                    )
                    val explicitBackdrops = look.contrastBackdropsFor(
                        baseSurface = cs.surfaceContainerHigh,
                        colorScheme = cs,
                        highContrast = highContrast,
                    )
                    for ((idx, bg) in explicitBackdrops.withIndex()) {
                        val ratio = ColorContrast.contrastRatio(explicitStyle.labelColor, bg)
                        if (ratio + epsilon < textFloor) {
                            failures += "${palette.key}(hc=$highContrast,$health) surfaceContainerHigh stop=$idx ${"%.2f".format(ratio)}:1 < $textFloor:1"
                        }
                    }

                    // Default card backdrop (hostBackdropColor = null)
                    val defaultStyle = resolveRegionHealthBadgeStyle(
                        health = health,
                        look = look,
                        colorScheme = cs,
                        highContrast = highContrast,
                        hostBackdropColor = null,
                    )
                    val defaultBackdrops = (look.cardContrastBackdrops + cs.surface).distinct()
                    for ((idx, bg) in defaultBackdrops.withIndex()) {
                        val ratio = ColorContrast.contrastRatio(defaultStyle.labelColor, bg)
                        if (ratio + epsilon < textFloor) {
                            failures += "${palette.key}(hc=$highContrast,$health) defaultCard stop=$idx ${"%.2f".format(ratio)}:1 < $textFloor:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "RegionHealthBadge Mac Aqua contrast failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun regionHealthBadgePreservesGlossFrostedAndStandardContrast() {
        val packs = listOf(
            LayoutPacks.FRUTIGER_AERO to SurfaceTreatment.GLOSS,
            LayoutPacks.POLISHED to SurfaceTreatment.FROSTED,
            LayoutPacks.M3_EXPRESSIVE to SurfaceTreatment.STANDARD,
        )
        val samplePalettes = listOf("aero", "midcentury", "aurora", "liquid_glass_dark").map(Palettes::byKey)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for ((pack, expectedTreatment) in packs) {
            for (palette in samplePalettes) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
                val look = LookResolver.resolve(pack, cs, extra, palette.effects, highContrast = false)
                assertEquals(expectedTreatment, look.surfaceTreatment)

                val style = resolveRegionHealthBadgeStyle(
                    health = MapTiles.RegionHealth.ONLINE,
                    look = look,
                    colorScheme = cs,
                    highContrast = false,
                    hostBackdropColor = cs.surfaceContainerHigh,
                )
                val hostIsLight = ColorContrast.isLightSurface(cs.surfaceContainerHigh)
                val backdrops = look.contrastBackdropsFor(
                    baseSurface = cs.surfaceContainerHigh,
                    colorScheme = cs,
                    highContrast = false,
                    specularHighlight = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                        ColorContrast.specularHighlightFor(cs)
                    } else {
                        look.specularHighlight
                    },
                    frostedBackdrops = look.frostedCardEnvelope.filter {
                        ColorContrast.isLightSurface(it) == hostIsLight
                    },
                )
                for ((idx, bg) in backdrops.withIndex()) {
                    val ratio = ColorContrast.contrastRatio(style.labelColor, bg)
                    if (ratio + epsilon < ColorContrast.WCAG_AA_TEXT) {
                        failures += "${palette.key}×${pack.key} stop=$idx ${"%.2f".format(ratio)}:1 < 4.5:1"
                    }
                }
            }
        }

        assertTrue(
            "RegionHealthBadge non-Aqua contrast failures (${failures.size}):\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
