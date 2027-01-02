package app.linkpoint.viewer.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
        assertEquals(ScreenHeaderBevelStyle.SHARP_RETRO, titlebar.bevelStyle)
        assertEquals(FontWeight.Bold, titlebar.titleStyle.fontWeight)
        assertEquals(ScreenHeaderSubtitlePresentation.RECESSED_STRIP, titlebar.subtitlePresentation)
        assertEquals(cs.surfaceContainerHigh, titlebar.subtitleContainerColor)

        val winamp = LookResolver.resolveScreenHeaderStyle(LayoutPacks.WINAMP, cs, defaultTypography)
        assertEquals(HeadStyle.STACK, winamp.headStyle)
        assertTrue(winamp.useRaisedBevel)
        assertEquals(ScreenHeaderBevelStyle.SHARP_RETRO, winamp.bevelStyle)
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
        assertEquals(ScreenHeaderBevelStyle.ROUNDED_TACTILE, skeuomorph.bevelStyle)
        assertEquals(ScreenHeaderSubtitlePresentation.INLINE, skeuomorph.subtitlePresentation)
        assertFalse(skeuomorph.useFrostedBackdrop)
        assertFalse(skeuomorph.showLeadingDotIndicator)
        assertFalse(skeuomorph.useRoundedBorderedBackButton)

        val pspXmb = LookResolver.resolveScreenHeaderStyle(LayoutPacks.PSP_XMB, cs, defaultTypography)
        assertEquals(HeadStyle.PIVOT, pspXmb.headStyle)
        assertEquals(ScreenHeaderDividerStyle.SINGLE, pspXmb.dividerStyle)
        assertEquals(1.dp, pspXmb.dividerThickness)
        assertEquals(ScreenHeaderCasing.NONE, pspXmb.titleCasing)
        assertEquals("Group Details", pspXmb.formatTitle("Group Details"))
        assertEquals(FontWeight.SemiBold, pspXmb.titleStyle.fontWeight)
        assertEquals(defaultTypography.titleSmall.fontSize, pspXmb.titleStyle.fontSize)
        assertEquals(LayoutPacks.PSP_XMB.headerLetterSpacing.sp, pspXmb.titleStyle.letterSpacing)
        assertEquals(pspXmb.titleStyle, pspXmb.compactTitleStyle)
        assertTrue(pspXmb.useFrostedBackdrop)
        assertEquals(12f, pspXmb.frostedBackdropBlurRadiusDp, 0.001f)
        assertTrue(pspXmb.showLeadingDotIndicator)
        assertTrue(pspXmb.useRoundedBorderedBackButton)
        assertEquals(8.dp, pspXmb.backButtonCornerRadius)
        assertFalse(pspXmb.showTopRule)
        assertFalse(pspXmb.showSweepEndcaps)

        val pspXmbHc = LookResolver.resolveScreenHeaderStyle(
            LayoutPacks.PSP_XMB,
            cs,
            defaultTypography,
            highContrast = true,
        )
        assertFalse(pspXmbHc.useFrostedBackdrop)
        assertEquals(0f, pspXmbHc.frostedBackdropBlurRadiusDp, 0.001f)
        assertEquals(2.dp, pspXmbHc.dividerThickness)
        assertEquals(cs.surfaceContainerLow, pspXmbHc.containerColor)
        assertTrue(pspXmbHc.showLeadingDotIndicator)
        assertTrue(pspXmbHc.useRoundedBorderedBackButton)

        val pipBoyPack = LayoutPacks.byKey("pipboy")
        val pipBoy = LookResolver.resolveScreenHeaderStyle(pipBoyPack, cs, defaultTypography)
        assertEquals(HeadStyle.STACK, pipBoy.headStyle)
        assertEquals(ScreenHeaderDividerStyle.PIP_BOY_TELEMETRY_RULE, pipBoy.dividerStyle)
        assertEquals(
            ScreenHeaderDividerStyle.PIP_BOY_TELEMETRY_RULE,
            LookResolver.resolveHeadStyleDivider(pipBoyPack),
        )
    }

    @Test
    fun allPalettesAndHeadStylesMeetWcagAaAndHighContrastFloors() {
        val representativePacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LCARS,
            LayoutPacks.METRO,
            LayoutPacks.PSP_XMB,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.PRESS,
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.WIN95,
            LayoutPacks.WINAMP,
            LayoutPacks.STARGATE,
            LayoutPacks.byKey("pipboy"),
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
    fun pspXmbFrostedCompositeEnvelopeMeetsContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, layout = LayoutPacks.PSP_XMB, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout = LayoutPacks.PSP_XMB)
                val style = LookResolver.resolveScreenHeaderStyle(
                    layout = LayoutPacks.PSP_XMB,
                    colorScheme = cs,
                    typography = defaultTypography,
                    extra = extra,
                    highContrast = highContrast,
                )
                val minText = ColorContrast.textFloor(highContrast)
                val minChrome = if (highContrast) LookResolver.HIGH_CONTRAST_CHROME_FLOOR else ColorContrast.WCAG_AA_CHROME
                val backgrounds = if (highContrast) {
                    listOf(style.opaqueReferenceBackground)
                } else {
                    pspXmbFrostedHeaderCompositeEnvelope(
                        colorScheme = cs,
                        extra = extra,
                        minTextContrast = minText,
                    )
                }
                for (bg in backgrounds) {
                    val fgRatio = ColorContrast.contrastRatio(style.contentColor, bg)
                    assertTrue(
                        "PSP_XMB fg contrast failed for ${palette.key} hc=$highContrast: $fgRatio < $minText",
                        fgRatio >= minText - 0.05,
                    )
                    val subRatio = ColorContrast.contrastRatio(style.subtitleColor, bg)
                    assertTrue(
                        "PSP_XMB subtitle contrast failed for ${palette.key} hc=$highContrast: $subRatio < $minText",
                        subRatio >= minText - 0.05,
                    )
                    val divRatio = ColorContrast.contrastRatio(style.dividerColor, bg)
                    assertTrue(
                        "PSP_XMB divider contrast failed for ${palette.key} hc=$highContrast: $divRatio < $minChrome",
                        divRatio >= minChrome - 0.05,
                    )
                    val dotRatio = ColorContrast.contrastRatio(style.leadingDotColor, bg)
                    assertTrue(
                        "PSP_XMB dot contrast failed for ${palette.key} hc=$highContrast: $dotRatio < $minChrome",
                        dotRatio >= minChrome - 0.05,
                    )
                    val backBorderRatio = ColorContrast.contrastRatio(style.backButtonBorderColor, bg)
                    assertTrue(
                        "PSP_XMB back border contrast failed for ${palette.key} hc=$highContrast: $backBorderRatio < $minChrome",
                        backBorderRatio >= minChrome - 0.05,
                    )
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

    @Test
    fun resolveHeadStyleSubtitleTypographyMatchesScreenHeaderAndPanelRules() {
        val ruleStyle = LookResolver.resolveHeadStyleSubtitleTypography(
            layout = LayoutPacks.RULE_RAIL,
            typography = defaultTypography,
        )
        assertEquals(0.16.em, ruleStyle.letterSpacing)
        assertEquals(defaultTypography.labelSmall.fontSize, ruleStyle.fontSize)

        val rulePanelStyle = LookResolver.resolveHeadStyleSubtitleTypography(
            layout = LayoutPacks.RULE_RAIL,
            typography = defaultTypography,
            useEditorialMastheadStyle = true,
            lcarsSubtitleLetterSpacing = 1.4.sp,
        )
        assertEquals(0.16.em, rulePanelStyle.letterSpacing)

        val editorialHeaderStyle = LookResolver.resolveHeadStyleSubtitleTypography(
            layout = LayoutPacks.PRESS,
            typography = defaultTypography,
        )
        assertEquals(
            defaultTypography.bodySmall.copy(fontFamily = LayoutPacks.PRESS.bodyFontFamily),
            editorialHeaderStyle,
        )

        val pressTypography = LayoutPacks.typographyFor(LayoutPacks.PRESS)
        val editorialPanelStyle = LookResolver.resolveHeadStyleSubtitleTypography(
            layout = LayoutPacks.PRESS,
            typography = pressTypography,
            useEditorialMastheadStyle = true,
        )
        assertEquals(
            LayoutPacks.editorialMastheadSubtitleStyle(LayoutPacks.PRESS, pressTypography),
            editorialPanelStyle,
        )

        val lcarsHeaderStyle = LookResolver.resolveHeadStyleSubtitleTypography(
            layout = LayoutPacks.LCARS,
            typography = defaultTypography,
        )
        assertEquals(defaultTypography.labelSmall, lcarsHeaderStyle)

        val lcarsTokens = LookResolver.lcarsTokensFor(LayoutPacks.LCARS)
        val lcarsPanelStyle = LookResolver.resolveHeadStyleSubtitleTypography(
            layout = LayoutPacks.LCARS,
            typography = defaultTypography,
            lcarsSubtitleLetterSpacing = lcarsTokens.headerTitleLetterSpacing,
        )
        assertEquals(lcarsTokens.headerTitleLetterSpacing, lcarsPanelStyle.letterSpacing)

        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.POLISHED, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)) {
            assertEquals(
                "Expected default labelSmall subtitle typography for ${pack.key}",
                defaultTypography.labelSmall,
                LookResolver.resolveHeadStyleSubtitleTypography(pack, defaultTypography),
            )
        }
    }

    @Test
    fun resolvedLookChipLabelLetterSpacingMatchesSharedTrackingPolicy() {
        val palette = Palettes.ALL.first()
        fun resolveFor(pack: LayoutPack): ResolvedLook {
            val cs = buildLinkpointColorScheme(palette, layout = pack)
            val extra = buildLinkpointExtraColors(palette, layout = pack)
            return LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
        }

        val artDeco = resolveFor(LayoutPacks.RULE_RAIL)
        assertEquals(0.9.sp, artDeco.chipLabelLetterSpacing)
        assertEquals(artDeco.hudChipLabelLetterSpacing, artDeco.chipLabelLetterSpacing)

        val lcars = resolveFor(LayoutPacks.LCARS)
        assertEquals(0.9.sp, lcars.chipLabelLetterSpacing)
        assertEquals(lcars.hudChipLabelLetterSpacing, lcars.chipLabelLetterSpacing)

        val brutalist = resolveFor(LayoutPacks.BRUTALIST)
        assertEquals(LayoutPacks.BRUTALIST.headerLetterSpacing.em, brutalist.chipLabelLetterSpacing)
        assertEquals(brutalist.hudChipLabelLetterSpacing, brutalist.chipLabelLetterSpacing)

        for (mixedCasePack in listOf(LayoutPacks.PRESS, LayoutPacks.POLISHED, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)) {
            val resolved = resolveFor(mixedCasePack)
            assertEquals(
                "Expected 0.sp chipLabelLetterSpacing for mixed-case pack ${mixedCasePack.key}",
                0.sp,
                resolved.chipLabelLetterSpacing,
            )
            assertEquals(resolved.hudChipLabelLetterSpacing, resolved.chipLabelLetterSpacing)
        }
    }

    @Test
    fun skeuomorphHeaderResolvesRoundedTactileBevelAndSuppressesItInHighContrast() {
        val palette = Palettes.ALL.first()
        val stdCs = buildLinkpointColorScheme(palette, layout = LayoutPacks.SKEUOMORPH, highContrast = false)
        val hcCs = buildLinkpointColorScheme(palette, layout = LayoutPacks.SKEUOMORPH, highContrast = true)

        val skeuoStd = LookResolver.resolveScreenHeaderStyle(
            layout = LayoutPacks.SKEUOMORPH,
            colorScheme = stdCs,
            typography = defaultTypography,
            highContrast = false,
        )
        assertFalse(skeuoStd.useRaisedBevel)
        assertEquals(ScreenHeaderBevelStyle.ROUNDED_TACTILE, skeuoStd.bevelStyle)

        val skeuoHc = LookResolver.resolveScreenHeaderStyle(
            layout = LayoutPacks.SKEUOMORPH,
            colorScheme = hcCs,
            typography = defaultTypography,
            highContrast = true,
        )
        assertFalse(skeuoHc.useRaisedBevel)
        assertEquals(ScreenHeaderBevelStyle.NONE, skeuoHc.bevelStyle)

        for (sharpPack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            for (hc in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, layout = sharpPack, highContrast = hc)
                val style = LookResolver.resolveScreenHeaderStyle(sharpPack, cs, defaultTypography, highContrast = hc)
                assertTrue("${sharpPack.key} (hc=$hc) must keep useRaisedBevel=true", style.useRaisedBevel)
                assertEquals(
                    "${sharpPack.key} (hc=$hc) must resolve SHARP_RETRO bevelStyle",
                    ScreenHeaderBevelStyle.SHARP_RETRO,
                    style.bevelStyle,
                )
            }
        }

        val nonBevelPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.PSP_XMB,
            LayoutPacks.LCARS,
            LayoutPacks.METRO,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.PRESS,
            LayoutPacks.STARGATE,
            LayoutPacks.TERMINAL,
        )
        for (pack in nonBevelPacks) {
            val cs = buildLinkpointColorScheme(palette, layout = pack, highContrast = false)
            val style = LookResolver.resolveScreenHeaderStyle(pack, cs, defaultTypography, highContrast = false)
            assertFalse("${pack.key} must keep useRaisedBevel=false", style.useRaisedBevel)
            assertEquals(
                "${pack.key} must resolve NONE bevelStyle",
                ScreenHeaderBevelStyle.NONE,
                style.bevelStyle,
            )
        }
    }
}
