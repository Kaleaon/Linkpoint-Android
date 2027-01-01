package app.linkpoint.viewer.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ScreenHeaderStyleResolverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val defaultTypography = Typography()

    @Test
    fun allSixHeadStyleVariantsAreCoveredByCanonicalLayoutPacks() {
        val covered = LayoutPacks.ALL.map { it.look.head }.toSet()
        assertEquals(
            "Canonical LayoutPacks.ALL must cover all 6 HeadStyle variants",
            HeadStyle.entries.toSet(),
            covered,
        )
    }

    @Test
    fun resolveScreenHeaderStyleProducesDistinctPackAccurateTokensPerHeadStyle() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette)

        val stack = LookResolver.resolveScreenHeaderStyle(LayoutPacks.POLISHED, cs, defaultTypography)
        assertEquals(HeadStyle.STACK, stack.headStyle)
        assertEquals(ScreenHeaderDividerStyle.SINGLE, stack.dividerStyle)
        assertFalse(stack.showTopRule)
        assertFalse(stack.showSweepEndcaps)
        assertFalse(stack.useRaisedBevel)

        val tonalStack = LookResolver.resolveScreenHeaderStyle(LayoutPacks.M3_EXPRESSIVE, cs, defaultTypography)
        assertEquals(HeadStyle.STACK, tonalStack.headStyle)
        assertEquals(ScreenHeaderDividerStyle.NONE, tonalStack.dividerStyle)

        val sweep = LookResolver.resolveScreenHeaderStyle(LayoutPacks.LCARS, cs, defaultTypography)
        assertEquals(HeadStyle.SWEEP, sweep.headStyle)
        assertEquals(ScreenHeaderDividerStyle.NONE, sweep.dividerStyle)
        assertEquals(ScreenHeaderCasing.UPPERCASE, sweep.titleCasing)
        assertEquals("INVENTORY", sweep.formatTitle("Inventory"))
        assertTrue(sweep.showSweepEndcaps)
        assertFalse(sweep.showTopRule)

        val pivot = LookResolver.resolveScreenHeaderStyle(LayoutPacks.METRO, cs, defaultTypography)
        assertEquals(HeadStyle.PIVOT, pivot.headStyle)
        assertEquals(ScreenHeaderDividerStyle.NONE, pivot.dividerStyle)
        assertEquals(ScreenHeaderCasing.LOWERCASE, pivot.titleCasing)
        assertEquals("settings", pivot.formatTitle("Settings"))
        assertEquals(FontWeight.Light, pivot.titleStyle.fontWeight)

        val rule = LookResolver.resolveScreenHeaderStyle(LayoutPacks.RULE_RAIL, cs, defaultTypography)
        assertEquals(HeadStyle.RULE, rule.headStyle)
        assertEquals(ScreenHeaderDividerStyle.SINGLE, rule.dividerStyle)
        assertEquals(ScreenHeaderDividerStyle.ART_DECO_RULE, LookResolver.resolveHeadStyleDivider(LayoutPacks.RULE_RAIL))
        assertTrue(rule.showTopRule)
        assertFalse(rule.showSweepEndcaps)
        assertEquals(LayoutPacks.RULE_RAIL.headerLetterSpacing.sp, rule.titleStyle.letterSpacing)
        assertEquals(0.08.em, rule.compactTitleStyle.letterSpacing)
        assertEquals(0.16.em, rule.subtitleStyle.letterSpacing)

        val editorial = LookResolver.resolveScreenHeaderStyle(LayoutPacks.PRESS, cs, defaultTypography)
        assertEquals(HeadStyle.EDITORIAL, editorial.headStyle)
        assertEquals(ScreenHeaderDividerStyle.DOUBLE_EDITORIAL, editorial.dividerStyle)
        assertEquals(LayoutPacks.PRESS.bodyFontFamily, editorial.titleStyle.fontFamily)
        assertFalse(editorial.showTopRule)

        val titlebar = LookResolver.resolveScreenHeaderStyle(LayoutPacks.WIN95, cs, defaultTypography)
        assertEquals(HeadStyle.TITLEBAR, titlebar.headStyle)
        assertEquals(ScreenHeaderDividerStyle.NONE, titlebar.dividerStyle)
        assertTrue(titlebar.useRaisedBevel)
        assertEquals(FontWeight.Bold, titlebar.titleStyle.fontWeight)
        assertEquals(ScreenHeaderSubtitlePresentation.RECESSED_STRIP, titlebar.subtitlePresentation)
        assertEquals(cs.surfaceContainerHigh, titlebar.subtitleContainerColor)

        val winamp = LookResolver.resolveScreenHeaderStyle(LayoutPacks.WINAMP, cs, defaultTypography)
        assertEquals(HeadStyle.STACK, winamp.headStyle)
        assertTrue(winamp.useRaisedBevel)
        assertEquals(ScreenHeaderCasing.UPPERCASE, winamp.titleCasing)
        assertEquals(FontWeight.Bold, winamp.titleStyle.fontWeight)
        assertEquals(0.9.sp, winamp.titleStyle.letterSpacing)
        assertEquals(
            0.9.sp,
            LookResolver.resolveHeadStyleTitleTypography(LayoutPacks.WINAMP, defaultTypography).letterSpacing,
        )
        assertTrue(
            "Winamp compactTitleStyle (${winamp.compactTitleStyle.fontSize}) must not enlarge titleStyle (${winamp.titleStyle.fontSize})",
            winamp.compactTitleStyle.fontSize <= winamp.titleStyle.fontSize,
        )
        assertEquals(winamp.titleStyle, winamp.compactTitleStyle)
        assertEquals(ScreenHeaderSubtitlePresentation.SUNKEN_LED_WELL, winamp.subtitlePresentation)
        assertEquals(cs.background, winamp.subtitleContainerColor)

        val skeuomorph = LookResolver.resolveScreenHeaderStyle(LayoutPacks.SKEUOMORPH, cs, defaultTypography)
        assertFalse(skeuomorph.useRaisedBevel)
        assertEquals(ScreenHeaderSubtitlePresentation.INLINE, skeuomorph.subtitlePresentation)
    }

    @Test
    fun allPalettesAndHeadStylesMeetWcagAaAndHighContrastFloors() {
        val representativePacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LCARS,
            LayoutPacks.METRO,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.PRESS,
            LayoutPacks.WIN95,
            LayoutPacks.WINAMP,
            LayoutPacks.STARGATE,
            LayoutPacks.TERMINAL,
        )
        for (palette in Palettes.ALL) {
            for (pack in representativePacks) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, layout = pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, layout = pack)
                    val style = LookResolver.resolveScreenHeaderStyle(
                        layout = pack,
                        colorScheme = cs,
                        typography = defaultTypography,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    val minText = ColorContrast.textFloor(highContrast)
                    val fgRatio = ColorContrast.contrastRatio(style.contentColor, style.opaqueReferenceBackground)
                    assertTrue(
                        "Foreground contrast failed for ${palette.key} pack=${pack.key} hc=$highContrast: $fgRatio < $minText",
                        fgRatio >= minText - 0.05,
                    )
                    val subRatio = ColorContrast.contrastRatio(
                        style.subtitleColor,
                        style.subtitleContainerColor.copy(alpha = 1f),
                    )
                    assertTrue(
                        "Subtitle contrast failed for ${palette.key} pack=${pack.key} hc=$highContrast: $subRatio < $minText",
                        subRatio >= minText - 0.05,
                    )
                    if (style.dividerStyle != ScreenHeaderDividerStyle.NONE) {
                        val minChrome = if (highContrast) LookResolver.HIGH_CONTRAST_CHROME_FLOOR else ColorContrast.WCAG_AA_CHROME
                        val divRatio = ColorContrast.contrastRatio(style.dividerColor, style.opaqueReferenceBackground)
                        assertTrue(
                            "Divider contrast failed for ${palette.key} pack=${pack.key} hc=$highContrast: $divRatio < $minChrome",
                            divRatio >= minChrome - 0.05,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun terminalCasingBracketsUppercaseTitle() {
        val cs = buildLinkpointColorScheme(Palettes.ALL.first(), layout = LayoutPacks.TERMINAL)
        val terminal = LookResolver.resolveScreenHeaderStyle(LayoutPacks.TERMINAL, cs, defaultTypography)
        assertEquals(ScreenHeaderCasing.TERMINAL_BRACKET, terminal.titleCasing)
        assertEquals("[ SETTINGS ]", terminal.formatTitle("Settings"))
    }
}
