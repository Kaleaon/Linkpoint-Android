package app.linkpoint.viewer.ui

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PresetGroupHeaderIndicator
import app.linkpoint.viewer.theme.SectionTitleColorRole
import app.linkpoint.viewer.theme.SectionTitleTypographyRole
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.hudChipActiveBorderColor
import app.linkpoint.viewer.ui.components.hudChipActiveCueThickness
import app.linkpoint.viewer.ui.components.hudChipBorderColor
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsThemeStyleTest {

    @Test
    fun `every layout pack and palette preset group produces readable section accents and valid formatting`() {
        for (layout in LayoutPacks.ALL) {
            val formatted = SettingsThemeStyle.formatTitle("Graphics & Quality", layout)
            when {
                layout.uppercaseHeaders -> assertEquals("GRAPHICS & QUALITY", formatted)

                LookResolver.sectionTitleChromeFor(layout).typographyRole == SectionTitleTypographyRole.METRO_LIGHT_LOWERCASE ->
                    assertEquals("graphics & quality", formatted)

                else -> assertEquals("Graphics & Quality", formatted)
            }
            assertEquals(LookResolver.densityTokensFor(layout).listSpacing, SettingsThemeStyle.listSpacing(layout))
        }
        assertEquals("metro", SettingsThemeStyle.formatTitle("Metro", LayoutPacks.METRO))
        assertEquals("Metro", SettingsThemeStyle.formatTitle("Metro", LayoutPacks.METRO, preserveProperNoun = true))
        assertEquals("CYBERPUNK", SettingsThemeStyle.formatTitle("Cyberpunk", LayoutPacks.CYBERPUNK, preserveProperNoun = true))

        for (palette in Palettes.ALL + Palettes.MATERIAL_YOU) {
            val group = palette.family()
            assertTrue(SettingsThemeStyle.presetGroupTaglineRes(group) != 0)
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
            if (group == PaletteFamily.DYNAMIC) {
                assertEquals(PaletteFamily.DYNAMIC, Palettes.MATERIAL_YOU.family())
                assertTrue(
                    "Canonical Palettes.ALL must remain static and exclude PaletteFamily.DYNAMIC",
                    Palettes.ALL.none { it.family() == PaletteFamily.DYNAMIC },
                )
                continue
            }
            val matches = Palettes.ALL.filter { it.family() == group }
            assertTrue("Preset group ${group.label} should not be empty", matches.isNotEmpty())
        }
    }

    @Test
    fun `color preset groups default to minimized and labelled with expand controls in settings`() {
        fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

        val pickerSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val styleSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        // All groups initialize collapsed (emptyList) rather than expanded.
        assertTrue(
            "All colour preset groups must default to minimized",
            pickerSrc.contains("mutableStateOf(emptyList<String>())"),
        )
        assertTrue(pickerSrc.contains("AnimatedVisibility("))
        assertTrue(pickerSrc.contains("testTag(\"preset_group_toggle_\${group.name.lowercase()}\")"))
        assertTrue(pickerSrc.contains("testTag(\"colour_presets_expand_all_toggle\")"))
        assertTrue(pickerSrc.contains("testTag(\"colour_presets_active_summary\")"))
        assertTrue(styleSrc.contains("LinkpointIcons.Nav.ExpandLess"))
        assertTrue(styleSrc.contains("LinkpointIcons.Nav.ExpandMore"))
    }

    @Test
    fun `cyberpunk layout pack formats uppercase telemetry headers with contrast-safe accents across all palettes`() {
        val cyberpunk = LayoutPacks.CYBERPUNK
        assertTrue("CYBERPUNK must use uppercase headers", cyberpunk.uppercaseHeaders)
        assertTrue("CYBERPUNK must specify positive header letter spacing", cyberpunk.headerLetterSpacing > 0f)
        assertEquals("TERMINAL NEON", SettingsThemeStyle.formatTitle("Terminal Neon", cyberpunk))

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, cyberpunk)
            val extra = buildLinkpointExtraColors(palette, cyberpunk)
            for (family in PaletteFamily.entries) {
                val accent = SettingsThemeStyle.presetGroupAccent(family, cs, extra)
                val bg = ColorContrast.blend(cs.surfaceContainerHigh, accent, 0.24f)
                val fg = ColorContrast.ensureMinContrast(accent, bg, ColorContrast.WCAG_AA_TEXT)
                val ratio = ColorContrast.contrastRatio(fg, bg)
                assertTrue(
                    "Cyberpunk group badge contrast failed for ${palette.key} × $family ($ratio)",
                    ratio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun `settings accent badge resolves Brutalist monospace zero tracking and clamps wide uppercase packs`() {
        val brutalist = LayoutPacks.BRUTALIST
        assertEquals(FontFamily.Monospace, SettingsThemeStyle.badgeFontFamily(brutalist, FontFamily.SansSerif))
        assertEquals(0.sp, SettingsThemeStyle.badgeLetterSpacing(brutalist))

        for (widePack in listOf(LayoutPacks.LCARS, LayoutPacks.RULE_RAIL, LayoutPacks.PIP_BOY)) {
            assertEquals(widePack.displayFontFamily, SettingsThemeStyle.badgeFontFamily(widePack, FontFamily.SansSerif))
            assertEquals(
                LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING.sp,
                SettingsThemeStyle.badgeLetterSpacing(widePack),
            )
        }

        val nonUppercase = LayoutPacks.DEFAULT
        assertEquals(FontFamily.SansSerif, SettingsThemeStyle.badgeFontFamily(nonUppercase, FontFamily.SansSerif))
        assertEquals(0.2.sp, SettingsThemeStyle.badgeLetterSpacing(nonUppercase))
    }

    @Test
    fun `frutiger aero settings accent badge resolves gloss surface policy and preserves TOP_PIVOT borderless mode`() {
        val aero = LayoutPacks.FRUTIGER_AERO
        assertEquals(NavChrome.FRUTIGER_AERO, aero.navChrome)
        assertEquals(SurfaceTreatment.GLOSS, LookResolver.surfaceTreatmentFor(aero))

        val palette = Palettes.ALL.first { it.key == "aero" }
        val cs = buildLinkpointColorScheme(palette, aero)
        val extra = buildLinkpointExtraColors(palette, aero)
        val look = LookResolver.resolve(aero, cs, extra)

        for (family in PaletteFamily.entries) {
            val accent = SettingsThemeStyle.presetGroupAccent(family, cs, extra)
            val bg = ColorContrast.blend(cs.surfaceContainerHigh, accent, 0.24f)
            val fg = ColorContrast.ensureMinContrast(accent, bg, ColorContrast.WCAG_AA_TEXT)
            val (style, policy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                role = ThemedSurfaceRole.BADGE,
                shape = SettingsThemeStyle.badgeShape(aero),
                containerColor = bg,
                contentColor = fg,
                border = null,
                borderColor = null,
                useDefaultBorder = false,
                tonalElevation = null,
                shadowElevation = null,
                allowSurfaceTreatment = true,
            )
            assertEquals(SettingsThemeStyle.badgeShape(aero), style.shape)
            assertEquals(null, policy.surfaceBorder)
            assertTrue(
                "Frutiger Aero badge foreground must satisfy WCAG AA contrast against base bg for $family",
                ColorContrast.contrastRatio(fg, bg) >= ColorContrast.WCAG_AA_TEXT,
            )
        }

        val topPivot = LayoutPacks.ALL.first { it.navChrome == NavChrome.TOP_PIVOT }
        val topPivotCs = buildLinkpointColorScheme(palette, topPivot)
        val topPivotExtra = buildLinkpointExtraColors(palette, topPivot)
        val topPivotLook = LookResolver.resolve(topPivot, topPivotCs, topPivotExtra)
        val (_, topPivotPolicy) = resolveThemedSurfacePolicy(
            look = topPivotLook,
            colorScheme = topPivotCs,
            glassEnabled = true,
            role = ThemedSurfaceRole.BADGE,
            shape = SettingsThemeStyle.badgeShape(topPivot),
            containerColor = topPivotCs.surfaceContainerHigh,
            contentColor = topPivotCs.onSurface,
            border = null,
            borderColor = null,
            useDefaultBorder = false,
            tonalElevation = null,
            shadowElevation = null,
            allowSurfaceTreatment = true,
        )
        assertEquals("TOP_PIVOT accent badge must remain borderless", null, topPivotPolicy.surfaceBorder)
    }

    @Test
    fun `all 21 NavChrome packs resolve exhaustive shared chrome tokens and pass WCAG AA contrast across all palettes`() {
        assertEquals("Expected 21 canonical NavChrome packs", 21, NavChrome.entries.size)
        assertEquals(
            "LayoutPacks.ALL must cover every NavChrome enum value",
            NavChrome.entries.toSet(),
            LayoutPacks.ALL.map { it.navChrome }.toSet(),
        )

        assertEquals(
            "LEFT_RAIL must resolve to ART_DECO_DIAMOND preset group header indicator",
            PresetGroupHeaderIndicator.ART_DECO_DIAMOND,
            LookResolver.presetGroupHeaderIndicatorFor(NavChrome.LEFT_RAIL),
        )
        assertEquals(
            "BOTTOM_EDITORIAL must keep VERTICAL_RULE preset group header indicator",
            PresetGroupHeaderIndicator.VERTICAL_RULE,
            LookResolver.presetGroupHeaderIndicatorFor(NavChrome.BOTTOM_EDITORIAL),
        )
        assertEquals(
            "SWISS_GRID must keep VERTICAL_RULE preset group header indicator",
            PresetGroupHeaderIndicator.VERTICAL_RULE,
            LookResolver.presetGroupHeaderIndicatorFor(NavChrome.SWISS_GRID),
        )

        for (navChrome in NavChrome.entries) {
            assertNotNull(LookResolver.presetGroupHeaderIndicatorFor(navChrome))
            assertNotNull(LookResolver.toolPanelChromeFor(navChrome))
            val hudChrome = LookResolver.hudChipChromeFor(navChrome)
            assertNotNull(hudChrome)
            assertEquals(hudChrome.activeCueThickness, hudChipActiveCueThickness(navChrome))
            assertNotNull(LookResolver.sectionTitleChromeFor(navChrome))
        }

        for (palette in Palettes.ALL) {
            val group = palette.family()
            for (layout in LayoutPacks.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, cs, extra)

                assertEquals(
                    LookResolver.presetGroupHeaderIndicatorFor(layout),
                    resolved.presetGroupHeaderIndicator,
                )
                assertEquals(LookResolver.toolPanelChromeFor(layout), resolved.toolPanelChrome)
                assertEquals(LookResolver.hudChipChromeFor(layout), resolved.hudChipChrome)
                assertEquals(LookResolver.sectionTitleChromeFor(layout), resolved.sectionTitleChrome)

                // Active & inactive HUD chip text contrast >= 4.5:1
                val (activeFg, activeBg) = hudChipColors(
                    active = true,
                    accent = cs.primary,
                    navChrome = layout.navChrome,
                    colorScheme = cs,
                    extra = extra,
                )
                val activeRatio = ColorContrast.contrastRatio(activeFg, activeBg)
                assertTrue(
                    "Active HUD chip text contrast failed for ${palette.key} × ${layout.key} ($activeRatio)",
                    activeRatio >= ColorContrast.WCAG_AA_TEXT,
                )

                val (inactiveFg, inactiveBg) = hudChipColors(
                    active = false,
                    accent = cs.primary,
                    navChrome = layout.navChrome,
                    colorScheme = cs,
                    extra = extra,
                )
                val inactiveRatio = ColorContrast.contrastRatio(inactiveFg, inactiveBg)
                assertTrue(
                    "Inactive HUD chip text contrast failed for ${palette.key} × ${layout.key} ($inactiveRatio)",
                    inactiveRatio >= ColorContrast.WCAG_AA_TEXT,
                )

                // Active & inactive HUD chip border chrome contrast >= 3.0:1
                val activeBorder = hudChipActiveBorderColor(
                    accent = cs.primary,
                    navChrome = layout.navChrome,
                    colorScheme = cs,
                    extra = extra,
                )
                val activeBorderRatio = ColorContrast.contrastRatio(activeBorder, cs.primary)
                assertTrue(
                    "Active HUD chip border contrast failed for ${palette.key} × ${layout.key} ($activeBorderRatio)",
                    activeBorderRatio >= ColorContrast.WCAG_AA_CHROME,
                )

                val inactiveBorder = hudChipBorderColor(
                    active = false,
                    accent = cs.primary,
                    navChrome = layout.navChrome,
                    colorScheme = cs,
                )
                for (surface in listOf(cs.background, cs.surface, cs.surfaceContainerHigh)) {
                    val borderRatio = ColorContrast.contrastRatio(inactiveBorder, surface)
                    assertTrue(
                        "Inactive HUD chip border contrast failed for ${palette.key} × ${layout.key} ($borderRatio)",
                        borderRatio >= ColorContrast.WCAG_AA_CHROME,
                    )
                }

                // Section title text contrast >= 4.5:1 against panel/card contrast surface
                val titleColor = when (resolved.sectionTitleChrome.titleColorRole) {
                    SectionTitleColorRole.PRIMARY -> cs.primary
                    SectionTitleColorRole.SECONDARY -> cs.secondary
                }
                val titleRatio = ColorContrast.contrastRatio(titleColor, resolved.cardContrastSurface)
                assertTrue(
                    "Section title text contrast failed for ${palette.key} × ${layout.key} ($titleRatio)",
                    titleRatio >= ColorContrast.WCAG_AA_TEXT,
                )

                // Preset group header badge contrast >= 4.5:1
                val groupAccent = SettingsThemeStyle.presetGroupAccent(group, cs, extra)
                val badgeBg = ColorContrast.blend(cs.surfaceContainerHigh, groupAccent, 0.24f)
                val badgeFg = ColorContrast.ensureMinContrast(groupAccent, badgeBg, ColorContrast.WCAG_AA_TEXT)
                val badgeRatio = ColorContrast.contrastRatio(badgeFg, badgeBg)
                assertTrue(
                    "Preset group badge contrast failed for ${palette.key} × ${layout.key} ($badgeRatio)",
                    badgeRatio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }
}
