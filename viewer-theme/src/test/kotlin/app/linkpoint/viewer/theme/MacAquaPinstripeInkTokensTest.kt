package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies [ResolvedLook.macAquaPinstripeForeground] and
 * [ResolvedLook.macAquaPinstripeSecondaryForeground] computed in [LookResolver.resolve]
 * across all 64 canonical palettes in normal (4.5:1) and high-contrast (7.0:1) modes.
 */
class MacAquaPinstripeInkTokensTest {

    private val contrastTolerance = 0.01

    @Test
    fun all64PalettesMeetMacAquaPinstripeContrastFloorsInNormalAndHighContrastModes() {
        assertEquals(64, Palettes.ALL.size)
        val aquaPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.AQUA_PORCELAIN
        }
        assertTrue("Expected at least one AQUA_PORCELAIN layout pack", aquaPacks.isNotEmpty())

        val failures = mutableListOf<String>()
        val clampedNormalPalettes = mutableSetOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in aquaPacks) {
                for (highContrast in listOf(false, true)) {
                    val tag = "${palette.key}/${pack.key}/hc=$highContrast"
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(
                        layout = pack,
                        colorScheme = cs,
                        extra = extra,
                        paletteEffects = palette.effects,
                        paletteDesktopAdaptation = palette.desktopAdaptation,
                        highContrast = highContrast,
                    )
                    val textFloor = ColorContrast.textFloor(highContrast)
                    assertEquals(textFloor, look.textFloor, 1e-6)
                    assertNotEquals(Color.Unspecified, look.macAquaPinstripeForeground)
                    assertNotEquals(Color.Unspecified, look.macAquaPinstripeSecondaryForeground)

                    val aquaPolicy = MacAquaAccessibilityPolicy.from(highContrast = highContrast)
                    val envelope = if (aquaPolicy.allowPinstripe) {
                        ColorContrast.macAquaPinstripeCompositeEnvelope(
                            base = cs.surfaceContainerHigh,
                            stripeColor = cs.onSurface,
                        )
                    } else {
                        listOf(cs.surfaceContainerHigh.copy(alpha = 1f))
                    }
                    val opaqueOnSurfaceVariant = cs.onSurfaceVariant.copy(alpha = 1f)
                    val rawPasses = envelope.all { ColorContrast.contrastRatio(opaqueOnSurfaceVariant, it) >= textFloor }
                    if (rawPasses) {
                        if (look.macAquaPinstripeSecondaryForeground != opaqueOnSurfaceVariant) {
                            failures += "$tag: altered already-passing onSurfaceVariant"
                        }
                    } else if (!highContrast) {
                        clampedNormalPalettes += palette.key
                    }

                    for (bg in envelope) {
                        val fgRatio = ColorContrast.contrastRatio(look.macAquaPinstripeForeground, bg)
                        if (fgRatio < textFloor - contrastTolerance) {
                            failures += "$tag/foreground: ${"%.2f".format(fgRatio)}:1 < $textFloor"
                        }
                        val secRatio = ColorContrast.contrastRatio(look.macAquaPinstripeSecondaryForeground, bg)
                        if (secRatio < textFloor - contrastTolerance) {
                            failures += "$tag/secondaryForeground: ${"%.2f".format(secRatio)}:1 < $textFloor"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Mac Aqua pinstripe token contrast failures (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
        assertTrue(
            "Expected known low-margin palettes to be clamped in normal mode, got: $clampedNormalPalettes",
            clampedNormalPalettes.containsAll(
                setOf("stargate_atlantis", "stargate_sg1", "midcentury", "cobalt", "gold", "cassette"),
            ),
        )
    }
}
