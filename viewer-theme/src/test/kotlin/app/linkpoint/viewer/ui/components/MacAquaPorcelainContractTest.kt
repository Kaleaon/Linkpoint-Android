package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette contract tests verifying:
 * - [app.linkpoint.viewer.theme.ResolvedLook.aquaPorcelainCardEnvelope] is populated for
 *   [SurfaceTreatment.AQUA_PORCELAIN] and included in `cardContrastBackdrops`.
 * - [resolveThemedSurfaceStyle] calibrates foregrounds against
 *   [ColorContrast.aquaPorcelainCompositeEnvelope] across all 64 palettes in standard and
 *   high-contrast modes.
 */
class MacAquaPorcelainContractTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolvedLookCardContrastBackdropsIncludeAquaPorcelainEnvelopeAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val aquaPack = LayoutPacks.MAC_AQUA

        for (palette in Palettes.ALL) {
            val stdCs = buildLinkpointColorScheme(palette, aquaPack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, aquaPack, stdCs, highContrast = false)
            val stdLook = LookResolver.resolve(aquaPack, stdCs, stdExtra, highContrast = false)

            assertEquals(SurfaceTreatment.AQUA_PORCELAIN, stdLook.surfaceTreatment)
            assertEquals(
                "${palette.key} aquaPorcelainCardEnvelope should contain 3 stops (base, highlight, shadow)",
                3,
                stdLook.aquaPorcelainCardEnvelope.size,
            )
            for (stop in stdLook.aquaPorcelainCardEnvelope) {
                assertTrue(
                    "${palette.key} cardContrastBackdrops must include aquaPorcelainCardEnvelope stop $stop",
                    stdLook.cardContrastBackdrops.contains(stop),
                )
            }

            val hcCs = buildLinkpointColorScheme(palette, aquaPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aquaPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aquaPack, hcCs, hcExtra, highContrast = true)
            assertEquals(SurfaceTreatment.STANDARD, hcLook.surfaceTreatment)
            assertTrue(
                "${palette.key} high-contrast mode should not include porcelain sheen envelope",
                hcLook.aquaPorcelainCardEnvelope.isEmpty(),
            )
        }
    }

    @Test
    fun resolveThemedSurfaceStyleCalibratesAgainstAquaPorcelainEnvelopeAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val aquaPack = LayoutPacks.MAC_AQUA
        val roles = listOf(
            ThemedSurfaceRole.CARD,
            ThemedSurfaceRole.PANEL,
            ThemedSurfaceRole.VIEWPORT_OVERLAY,
            ThemedSurfaceRole.TILE,
            ThemedSurfaceRole.BADGE,
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, aquaPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, aquaPack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(aquaPack, cs, extra, highContrast = highContrast)
                val expectedFloor = look.textFloor
                val tag = "${palette.key}(hc=$highContrast)"

                for (role in roles) {
                    val style = resolveThemedSurfaceStyle(look = look, colorScheme = cs, role = role)
                    val base = if (style.containerColor.alpha < 1f) {
                        ColorContrast.compositeOver(style.containerColor, cs.surface)
                    } else {
                        style.containerColor
                    }
                    val backdrops = if (!highContrast) {
                        val isLightBackdrop = ColorContrast.isLightSurface(base)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = base,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(
                                colorScheme = cs,
                                isLightBackdrop = isLightBackdrop,
                                specularHighlight = look.specularHighlight,
                            ),
                            shadow = cs.scrim,
                            isLightBackdrop = isLightBackdrop,
                        )
                    } else {
                        listOf(base)
                    }
                    for ((idx, bg) in backdrops.withIndex()) {
                        val ratio = ColorContrast.contrastRatio(style.contentColor, bg)
                        if (ratio + epsilon < expectedFloor) {
                            failures += "$tag role=$role stop=$idx ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }
                }

                // Custom containers including dark inverseSurface on light palettes
                for ((label, container) in listOf(
                    "inverseSurface" to cs.inverseSurface,
                    "primaryContainer" to cs.primaryContainer,
                    "surfaceContainerHigh" to cs.surfaceContainerHigh,
                )) {
                    val style = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = container,
                        allowNeutralCardFillNormalization = false,
                    )
                    val base = style.containerColor.copy(alpha = 1f)
                    val backdrops = if (!highContrast) {
                        val isLightBackdrop = ColorContrast.isLightSurface(base)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = base,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(
                                colorScheme = cs,
                                isLightBackdrop = isLightBackdrop,
                                specularHighlight = look.specularHighlight,
                            ),
                            shadow = cs.scrim,
                            isLightBackdrop = isLightBackdrop,
                        )
                    } else {
                        listOf(base)
                    }
                    val maxAchievable = maxOf(
                        backdrops.minOf { ColorContrast.contrastRatio(Color.White, it) },
                        backdrops.minOf { ColorContrast.contrastRatio(Color.Black, it) },
                    )
                    val effectiveFloor = if (label == "primaryContainer") {
                        minOf(expectedFloor, maxAchievable)
                    } else {
                        expectedFloor
                    }
                    for ((idx, bg) in backdrops.withIndex()) {
                        val ratio = ColorContrast.contrastRatio(style.contentColor, bg)
                        if (ratio + epsilon < effectiveFloor) {
                            failures += "$tag custom=$label stop=$idx ratio=${"%.2f".format(ratio)}:1 < ${"%.2f".format(effectiveFloor)}:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Aqua porcelain resolveThemedSurfaceStyle contrast failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun porcelainModifierDistinguishesPaintBaseFillFlag() {
        val baseModifier = androidx.compose.ui.Modifier.macAquaPorcelainSurface(
            cornerRadius = 12.dp,
            containerColor = Color.White,
            paintBaseFill = false,
        )
        val fillModifier = androidx.compose.ui.Modifier.macAquaPorcelainSurface(
            cornerRadius = 12.dp,
            containerColor = Color.White,
            paintBaseFill = true,
        )
        val fillModifierCopy = androidx.compose.ui.Modifier.macAquaPorcelainSurface(
            cornerRadius = 12.dp,
            containerColor = Color.White,
            paintBaseFill = true,
        )
        assertNotEquals(baseModifier, fillModifier)
        assertEquals(fillModifier, fillModifierCopy)
        assertFalse(baseModifier == fillModifier)
    }
}
