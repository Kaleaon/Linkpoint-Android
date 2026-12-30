package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveThemedBorderSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM 64-palette contrast tests for [ContactSheetGridPreview] empty-slot labels and
 * selected / swap-source tile borders across every [StudioBackdropMode] in both standard
 * (4.5:1 text / 3.0:1 chrome) and high-contrast (7.0:1 text / 4.5:1 chrome) modes.
 */
class ContactSheetTileContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun allPalettesMeetEmptySlotTextAndTileBorderContrastAcrossAllBackdrops() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(
                    palette = palette,
                    layout = LayoutPacks.DEFAULT,
                    highContrast = highContrast,
                )
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = LayoutPacks.DEFAULT,
                    scheme = cs,
                    highContrast = highContrast,
                )
                val look = LookResolver.resolve(
                    layout = LayoutPacks.DEFAULT,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (backdrop in StudioBackdropMode.entries) {
                    val backdropColor = resolveContactSheetBackdropColor(backdrop, cs)

                    val emptySlotTextColor = resolveContactSheetEmptySlotTextColor(
                        backdropColor = backdropColor,
                        colorScheme = cs,
                        highContrast = highContrast,
                    )
                    val textRatio = ColorContrast.contrastRatio(emptySlotTextColor, backdropColor)
                    if (textRatio < textFloor) {
                        failures += "${palette.key} hc=$highContrast ${backdrop.name} emptySlotText: $textRatio < $textFloor"
                    }

                    val selectedBorderSpec = resolveThemedBorderSpec(
                        look = look,
                        color = cs.primary,
                        width = look.emphasisBorderWidth(2.dp),
                        shape = look.tileShape,
                        containerColor = backdropColor,
                    )
                    val selectedRatio = ColorContrast.compositedContrastRatio(selectedBorderSpec.color, backdropColor)
                    if (selectedRatio < chromeFloor) {
                        failures += "${palette.key} hc=$highContrast ${backdrop.name} selectedBorder: $selectedRatio < $chromeFloor"
                    }

                    val swapBorderSpec = resolveThemedBorderSpec(
                        look = look,
                        color = cs.tertiary,
                        width = look.emphasisBorderWidth(2.dp),
                        shape = look.tileShape,
                        containerColor = backdropColor,
                    )
                    val swapRatio = ColorContrast.compositedContrastRatio(swapBorderSpec.color, backdropColor)
                    if (swapRatio < chromeFloor) {
                        failures += "${palette.key} hc=$highContrast ${backdrop.name} swapBorder: $swapRatio < $chromeFloor"
                    }
                }
            }
        }

        assertTrue(
            "Contact sheet tile contrast failures (${failures.size}):\n${failures.take(25).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun worldBackdropUsesSurfaceContainerHighestAndPreservesPassingOnSurfaceVariant() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette = palette, layout = LayoutPacks.DEFAULT)
            val backdropColor = resolveContactSheetBackdropColor(StudioBackdropMode.WORLD, cs)
            assertEquals(
                "WORLD backdrop should use surfaceContainerHighest for ${palette.key}",
                cs.surfaceContainerHighest,
                backdropColor,
            )

            val rawRatio = ColorContrast.contrastRatio(cs.onSurfaceVariant, backdropColor)
            val resolved = resolveContactSheetEmptySlotTextColor(
                backdropColor = backdropColor,
                colorScheme = cs,
                highContrast = false,
            )
            if (rawRatio >= ColorContrast.WCAG_AA_TEXT) {
                assertEquals(
                    "WORLD backdrop should keep onSurfaceVariant unchanged when it already passes for ${palette.key}",
                    cs.onSurfaceVariant,
                    resolved,
                )
            } else {
                assertTrue(
                    "WORLD backdrop should clamp failing onSurfaceVariant for ${palette.key}",
                    ColorContrast.contrastRatio(resolved, backdropColor) >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun retroBevelSuppressionRemainsIntactForTileBorders() {
        val palette = Palettes.byKey("retro_os")
        val layout = LayoutPacks.WIN95
        val cs = buildLinkpointColorScheme(palette = palette, layout = layout)
        val extra = buildLinkpointExtraColors(palette = palette, layout = layout, scheme = cs)
        val look = LookResolver.resolve(layout = layout, colorScheme = cs, extra = extra)
        val backdropColor = resolveContactSheetBackdropColor(StudioBackdropMode.STUDIO_WHITE, cs)

        val spec = resolveThemedBorderSpec(
            look = look,
            color = cs.primary,
            width = look.emphasisBorderWidth(2.dp),
            shape = look.tileShape,
            containerColor = backdropColor,
        )
        assertEquals(0.dp, spec.width)
    }
}
