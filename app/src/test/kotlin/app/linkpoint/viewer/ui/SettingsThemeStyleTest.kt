package app.linkpoint.viewer.ui

import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.family
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsThemeStyleTest {

    @Test
    fun `every layout pack and palette preset group produces readable section accents and valid formatting`() {
        for (layout in LayoutPacks.ALL) {
            val formatted = SettingsThemeStyle.formatTitle("Graphics & Quality", layout)
            if (layout.uppercaseHeaders) {
                assertEquals("GRAPHICS & QUALITY", formatted)
            } else {
                assertEquals("Graphics & Quality", formatted)
            }
            assertTrue(SettingsThemeStyle.listSpacing(layout).value >= 8f)
        }

        for (palette in Palettes.ALL) {
            val group = palette.family()
            assertTrue(SettingsThemeStyle.presetGroupTagline(group).isNotBlank())
            for (layout in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                for (role in SettingsSectionRole.entries) {
                    val accent = SettingsThemeStyle.sectionAccent(role, group, cs, extra)
                    val bg = ColorContrast.blend(cs.surfaceContainerHigh, accent, 0.24f)
                    val fg = ColorContrast.ensureMinContrast(accent, bg, ColorContrast.WCAG_AA_TEXT)
                    val ratio = ColorContrast.contrastRatio(fg, bg)
                    assertTrue(
                        "Badge contrast failed for ${palette.key} × ${layout.key} × $role ($ratio)",
                        ratio >= ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }
        }
    }

    @Test
    fun `every non-ALL palette preset group has at least one palette`() {
        for (group in PaletteFamily.entries) {
            if (group == PaletteFamily.ALL) continue
            val matches = Palettes.ALL.filter { it.family() == group }
            assertTrue("Preset group ${group.label} should not be empty", matches.isNotEmpty())
        }
    }
}
