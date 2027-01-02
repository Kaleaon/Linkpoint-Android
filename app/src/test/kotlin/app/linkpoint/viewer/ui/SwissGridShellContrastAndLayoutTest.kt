package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopAdaptation
import app.linkpoint.viewer.theme.DesktopCornerStyle
import app.linkpoint.viewer.theme.DialogFooterBackgroundRole
import app.linkpoint.viewer.theme.DialogFooterDividerKind
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveHighContrastHairlineWidth
import app.linkpoint.viewer.theme.resolveSegmentedTextActiveUnderlineWidth
import app.linkpoint.viewer.theme.resolveSegmentedTextHairlineWidth
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.resolveDesktopDropdownMenuItemShape
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveSwissControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveThemedDialogFooterChrome
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies WCAG 2.1 AA contrast across all 64 canonical palettes and modular grid spacing
 * derivation for [SwissGridShell].
 */
class SwissGridShellContrastAndLayoutTest {

    @Test
    fun activeTabForegroundAndBackgroundMeetWcagAaAcrossAll64CanonicalPalettes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
            val active = resolveSwissGridTabColors(cs, active = true)
            assertEquals("${palette.key}: active container must use primaryContainer", cs.primaryContainer, active.container)
            assertEquals("${palette.key}: active content must use onPrimaryContainer", cs.onPrimaryContainer, active.content)

            val contentRatio = ColorContrast.contrastRatio(active.content, active.container)
            if (contentRatio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: active tab contrast ${"%.2f".format(contentRatio)}:1 < 4.5:1"
            }

            val indicatorRatio = ColorContrast.contrastRatio(active.indicator, active.container)
            if (indicatorRatio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: active indicator contrast ${"%.2f".format(indicatorRatio)}:1 < 4.5:1"
            }
        }

        assertTrue(
            "SwissGridShell active tabs failed WCAG AA (4.5:1) on canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun bauhausAndMetroMagentaActiveTabsMeetWcagAa() {
        for (key in listOf("bauhaus", "metro_magenta")) {
            val cs = buildLinkpointColorScheme(Palettes.byKey(key), LayoutPacks.SWISS)
            val active = resolveSwissGridTabColors(cs, active = true)
            val ratio = ColorContrast.contrastRatio(active.content, active.container)
            assertTrue(
                "Expected $key active tab contrast >= 4.5:1, got ${"%.2f".format(ratio)}:1",
                ratio >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun inactiveTabsUseOnSurfaceVariantOnTransparentOverSurfaceContainerLowAcrossAll64Palettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
            val inactive = resolveSwissGridTabColors(cs, active = false)
            assertEquals("${palette.key}: inactive container must be Transparent", Color.Transparent, inactive.container)
            assertEquals("${palette.key}: inactive content must use onSurfaceVariant", cs.onSurfaceVariant, inactive.content)
            assertEquals("${palette.key}: inactive indicator must be Transparent", Color.Transparent, inactive.indicator)

            val ratio = ColorContrast.contrastRatio(inactive.content, cs.surfaceContainerLow)
            if (ratio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: inactive tab contrast ${"%.2f".format(ratio)}:1 < 4.5:1"
            }
        }

        assertTrue(
            "SwissGridShell inactive tabs failed WCAG AA (4.5:1) on surfaceContainerLow:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun wordmarkMeetsWcagAaOnRailSurfaceAcrossAll64CanonicalPalettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
            val wordmarkColor = resolveSwissGridWordmarkColor(cs)
            val ratio = ColorContrast.contrastRatio(wordmarkColor, cs.surfaceContainerLow)
            if (ratio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: wordmark contrast ${"%.2f".format(ratio)}:1 < 4.5:1"
            }
        }

        assertTrue(
            "SwissGridShell wordmark failed WCAG AA (4.5:1) on surfaceContainerLow:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun wordmarkForwardsCustomTextFloorAcrossAll64CanonicalPalettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, cs, highContrast = true)
            val hcLook = LookResolver.resolve(
                layout = LayoutPacks.SWISS,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = true,
            )
            val wordmarkColor = resolveSwissGridWordmarkColor(
                colorScheme = cs,
                textFloor = hcLook.textFloor,
            )
            val ratio = ColorContrast.contrastRatio(wordmarkColor, cs.surfaceContainerLow)
            if (ratio < hcLook.textFloor - 0.01) {
                failures += "${palette.key}: HC wordmark contrast ${"%.2f".format(ratio)}:1 < ${hcLook.textFloor}:1"
            }
        }

        assertTrue(
            "SwissGridShell wordmark failed forwarded high-contrast textFloor on surfaceContainerLow:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun activeTabBadgeMeetsWcagContrastAcrossAll64CanonicalPalettes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
            val activeTab = resolveSwissGridTabColors(cs, active = true)
            val activeBadge = resolveShellTabBadgeColors(
                colorScheme = cs,
                active = true,
                activeTabContainerColor = activeTab.container,
            )

            val containerRatio = ColorContrast.contrastRatio(activeBadge.container, activeTab.container)
            if (containerRatio < ColorContrast.WCAG_AA_CHROME) {
                failures += "${palette.key}: active badge container contrast ${"%.2f".format(containerRatio)}:1 < 3.0:1"
            }

            val textRatio = ColorContrast.contrastRatio(activeBadge.content, activeBadge.container)
            if (textRatio < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: active badge text contrast ${"%.2f".format(textRatio)}:1 < 4.5:1"
            }

            if (ColorContrast.contrastRatio(cs.primary, activeTab.container) >= ColorContrast.WCAG_AA_CHROME) {
                assertEquals(
                    "${palette.key}: already-contrasting palette must keep primary active badge container",
                    cs.primary,
                    activeBadge.container,
                )
                if (ColorContrast.contrastRatio(cs.onPrimary, cs.primary) >= ColorContrast.WCAG_AA_TEXT) {
                    assertEquals(
                        "${palette.key}: already-contrasting palette must keep onPrimary active badge content",
                        cs.onPrimary,
                        activeBadge.content,
                    )
                }
            }

            val inactiveBadge = resolveShellTabBadgeColors(
                colorScheme = cs,
                active = false,
                activeTabContainerColor = Color.Transparent,
            )
            assertEquals("${palette.key}: inactive badge container must use primaryContainer", cs.primaryContainer, inactiveBadge.container)
            assertEquals("${palette.key}: inactive badge content must use onPrimaryContainer", cs.onPrimaryContainer, inactiveBadge.content)
        }

        assertTrue(
            "SwissGridShell active tab badges failed WCAG contrast on canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun modularSpacingDerivesFromSpacingUnitAndPackGeometry() {
        val swissGeometry = LpLayoutModel.geometryFor("swiss")
        val spacing = resolveSwissGridSpacing(
            spacingUnit = LayoutPacks.SWISS.spacingUnit,
            panelGap = swissGeometry.panelGapDp.dp,
        )

        assertEquals(8.dp, spacing.railContentVerticalPadding)
        assertEquals(4.dp, spacing.railItemSpacing)
        assertEquals(8.dp, spacing.wordmarkBottomSpacing)
        assertEquals(swissGeometry.panelGapDp.dp, spacing.headerHorizontalPadding)
        assertEquals(8.dp, spacing.headerVerticalPadding)
    }

    @Test
    fun highContrastStrokeTokensScaleSwissShellRulesAndControlsTo2dpAndPreserveStandard1dp() {
        val palette = Palettes.byKey("bauhaus")
        val stdScheme = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, stdScheme, highContrast = false)
        val stdLook = LookResolver.resolve(
            layout = LayoutPacks.SWISS,
            colorScheme = stdScheme,
            extra = stdExtra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
            highContrast = false,
        )

        val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, hcScheme, highContrast = true)
        val hcLook = LookResolver.resolve(
            layout = LayoutPacks.SWISS,
            colorScheme = hcScheme,
            extra = hcExtra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
            highContrast = true,
        )

        assertEquals(1.dp, resolveHighContrastHairlineWidth(highContrast = false))
        assertEquals(2.dp, resolveHighContrastHairlineWidth(highContrast = true))
        assertEquals(1.dp, stdLook.cardTopRuleWidth)
        assertEquals(2.dp, hcLook.cardTopRuleWidth)
        assertEquals(
            1.dp,
            resolveHighContrastShellRuleWidth(LayoutPacks.SWISS.borderWidth, stdLook.controlBorderWidth),
        )
        assertEquals(
            2.dp,
            resolveHighContrastShellRuleWidth(LayoutPacks.SWISS.borderWidth, hcLook.controlBorderWidth),
        )
        assertEquals(1.dp, resolveSwissControlBorderWidth(stdLook))
        assertEquals(2.dp, resolveSwissControlBorderWidth(hcLook))
        assertEquals(1.dp, resolveSegmentedTextHairlineWidth(stdLook))
        assertEquals(2.dp, resolveSegmentedTextHairlineWidth(hcLook))
        assertEquals(2.dp, resolveSegmentedTextActiveUnderlineWidth(stdLook))
        assertEquals(3.dp, resolveSegmentedTextActiveUnderlineWidth(hcLook))
        assertEquals(2.dp, resolveRuleHeaderStrokeWidth(isActive = true, highContrast = false))
        assertEquals(1.dp, resolveRuleHeaderStrokeWidth(isActive = false, highContrast = false))
        assertEquals(3.dp, resolveRuleHeaderStrokeWidth(isActive = true, highContrast = true))
        assertEquals(2.dp, resolveRuleHeaderStrokeWidth(isActive = false, highContrast = true))
        assertEquals(0.dp, resolveRuleHeaderStrokeWidth(isActive = true, highContrast = false, shaded = true))
        assertEquals(0.dp, resolveRuleHeaderStrokeWidth(isActive = false, highContrast = false, shaded = true))
        assertEquals(0.dp, resolveRuleHeaderStrokeWidth(isActive = true, highContrast = true, shaded = true))
        assertEquals(0.dp, resolveRuleHeaderStrokeWidth(isActive = false, highContrast = true, shaded = true))
    }

    @Test
    fun highContrastTaskbarControlBorderWidthStepsActiveControlsTo3dpWhilePreservingPackContracts() {
        val palette = Palettes.byKey("bauhaus")

        fun resolveLook(pack: app.linkpoint.viewer.theme.LayoutPack, highContrast: Boolean) = LookResolver.resolve(
            layout = pack,
            colorScheme = buildLinkpointColorScheme(palette, pack, highContrast = highContrast),
            extra = buildLinkpointExtraColors(
                palette,
                pack,
                buildLinkpointColorScheme(palette, pack, highContrast = highContrast),
                highContrast = highContrast,
            ),
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
            highContrast = highContrast,
        )

        // Swiss Grid: 1.dp hairline in standard mode, 3.dp active vs 2.dp inactive in High Contrast
        val swissStd = resolveLook(LayoutPacks.SWISS, highContrast = false)
        val swissHc = resolveLook(LayoutPacks.SWISS, highContrast = true)
        assertEquals(1.dp, resolveDesktopTaskbarControlBorderWidth(swissStd, isActive = true))
        assertEquals(1.dp, resolveDesktopTaskbarControlBorderWidth(swissStd, isActive = false))
        assertEquals(3.dp, resolveDesktopTaskbarControlBorderWidth(swissHc, isActive = true))
        assertEquals(2.dp, resolveDesktopTaskbarControlBorderWidth(swissHc, isActive = false))

        // Brutalist (CardStyle.BOX + SHARP) and Metro (CardStyle.FLAT + SHARP) stay at controlBorderWidth
        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.METRO)) {
            val std = resolveLook(pack, highContrast = false)
            val hc = resolveLook(pack, highContrast = true)
            assertEquals(std.controlBorderWidth, resolveDesktopTaskbarControlBorderWidth(std, isActive = true))
            assertEquals(std.controlBorderWidth, resolveDesktopTaskbarControlBorderWidth(std, isActive = false))
            assertEquals(hc.controlBorderWidth, resolveDesktopTaskbarControlBorderWidth(hc, isActive = true))
            assertEquals(hc.controlBorderWidth, resolveDesktopTaskbarControlBorderWidth(hc, isActive = false))
        }

        // Polished: 2.dp active / 1.dp inactive in standard; 3.dp active / 2.dp inactive in High Contrast
        val polishedStd = resolveLook(LayoutPacks.POLISHED, highContrast = false)
        val polishedHc = resolveLook(LayoutPacks.POLISHED, highContrast = true)
        assertEquals(2.dp, resolveDesktopTaskbarControlBorderWidth(polishedStd, isActive = true))
        assertEquals(1.dp, resolveDesktopTaskbarControlBorderWidth(polishedStd, isActive = false))
        assertEquals(3.dp, resolveDesktopTaskbarControlBorderWidth(polishedHc, isActive = true))
        assertEquals(2.dp, resolveDesktopTaskbarControlBorderWidth(polishedHc, isActive = false))

        // M3_EXPRESSIVE (CardStyle.TONAL with null panelBorder) stays 0.dp borderless in standard mode
        val m3Std = resolveLook(LayoutPacks.M3_EXPRESSIVE, highContrast = false)
        assertEquals(0.dp, resolveDesktopTaskbarControlBorderWidth(m3Std, isActive = true))
        assertEquals(0.dp, resolveDesktopTaskbarControlBorderWidth(m3Std, isActive = false))
    }

    @Test
    fun highContrast2dpDividersPreserveCompactLandscapeRailChromeBudget() {
        val swissGeometry = LpLayoutModel.geometryFor("swiss")
        val spacing = resolveSwissGridSpacing(
            spacingUnit = LayoutPacks.SWISS.spacingUnit,
            panelGap = swissGeometry.panelGapDp.dp,
        )
        val standardBudget = resolveSwissGridRailChromeBudget(
            baseGap = spacing.railItemSpacing,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.dp,
        )
        val highContrastBudget = resolveSwissGridRailChromeBudget(
            baseGap = spacing.railItemSpacing,
            mergeHeaderIntoRail = true,
            dividerThickness = 2.dp,
        )

        assertEquals(standardBudget.baseHeaderHeight, highContrastBudget.baseHeaderHeight)
        assertEquals(standardBudget.minHeaderHeight, highContrastBudget.minHeaderHeight)
        assertEquals(
            standardBudget.extraFixedHeight + 1.dp,
            highContrastBudget.extraFixedHeight,
        )
    }

    @Test
    fun highContrastTabsAndWordmarkMeetContrastAcrossAll64CanonicalPalettes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = true)
            val active = resolveSwissGridTabColors(cs, active = true)
            val inactive = resolveSwissGridTabColors(cs, active = false)
            val wordmark = resolveSwissGridWordmarkColor(cs)

            if (ColorContrast.contrastRatio(active.content, active.container) < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: HC active tab content < 4.5:1"
            }
            if (ColorContrast.contrastRatio(inactive.content, cs.surfaceContainerLow) < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: HC inactive tab content < 4.5:1"
            }
            if (ColorContrast.contrastRatio(wordmark, cs.surfaceContainerLow) < ColorContrast.WCAG_AA_TEXT) {
                failures += "${palette.key}: HC wordmark < 4.5:1"
            }
        }

        assertTrue(
            "SwissGridShell High Contrast failed WCAG AA across canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun swissOverlayHeaderInsetsAndDialogFooterDividerMeetGridAndWcagContrastAcrossAll64Palettes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        val typography = Typography()
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val mode = if (highContrast) "HC" else "STD"
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS, cs, highContrast = highContrast)
                val look = LookResolver.resolve(
                    layout = LayoutPacks.SWISS,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = highContrast,
                )
                val modal = modalChromeTokens(
                    pack = LayoutPacks.SWISS,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    resolvedLook = look,
                )
                assertEquals(
                    "${palette.key} ($mode): header start padding must match 16.dp body padding",
                    16.dp,
                    modal.panelStyle.headerPadding.calculateStartPadding(LayoutDirection.Ltr),
                )
                assertEquals(
                    "${palette.key} ($mode): body start padding must be 16.dp",
                    16.dp,
                    modal.panelStyle.bodyPadding.calculateStartPadding(LayoutDirection.Ltr),
                )

                val footerTokens = look.dialogFooterChrome
                assertEquals(DialogFooterDividerKind.SWISS_HAIRLINE, footerTokens.dividerKind)
                assertEquals(DialogFooterBackgroundRole.TRANSPARENT, footerTokens.backgroundRole)
                assertEquals(0.dp, footerTokens.horizontalInsetOffset)

                val footerChrome = resolveThemedDialogFooterChrome(footerTokens, cs)
                assertTrue("${palette.key} ($mode): Swiss footer must show divider", footerChrome.showDivider)
                assertEquals(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG, footerChrome.dividerTestTag)
                assertEquals(Color.Transparent, footerChrome.backgroundColor)
                assertEquals(0.dp, footerChrome.horizontalInsetOffset)

                val divider = resolveThemedDividerStyle(
                    look = look,
                    style = ThemedDividerStyle.SINGLE,
                    surfaceColor = modal.opaqueSurfaceRef,
                    highContrast = highContrast,
                )
                val expectedThickness = if (highContrast) 2.dp else 1.dp
                assertEquals("${palette.key} ($mode): footer divider thickness", expectedThickness, divider.thickness)

                val minRatio = if (highContrast) 4.5 else ColorContrast.WCAG_AA_CHROME
                val ratio = ColorContrast.contrastRatio(divider.color, modal.opaqueSurfaceRef)
                if (ratio < minRatio - 0.01) {
                    failures += "${palette.key} ($mode): Swiss dialog footer divider contrast ${"%.2f".format(ratio)}:1 < $minRatio:1"
                }
            }
        }

        assertTrue(
            "Swiss dialog footer hairline divider failed WCAG contrast across canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun swissDesktopChromeTokensResolveZeroDpSharpShapesAcrossAll64Palettes() {
        assertEquals("Expected all 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals(RoundedCornerShape(0.dp), LayoutPacks.SWISS.cameraHudButtonShape())
        assertEquals(
            RoundedCornerShape(0.dp),
            LayoutPacks.SWISS.cameraHudButtonShape(DesktopAdaptation.DEFAULT.cameraHud),
        )

        for (pack in listOf(LayoutPacks.SWISS, CanonicalLayoutPacks.SWISS)) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(
                    layout = pack,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                )
                val da = look.desktopAdaptation
                assertEquals("${palette.key}: cornerStyle must be SHARP", DesktopCornerStyle.SHARP, da.windowChrome.cornerStyle)
                assertEquals("${palette.key}: panelRadius must be 0.dp", 0.dp, da.windowChrome.panelRadius)
                assertEquals("${palette.key}: controlRadius must be 0.dp", 0.dp, da.windowChrome.controlRadius)
                assertEquals("${palette.key}: dropdownRadius must be 0.dp", 0.dp, da.menuBar.dropdownRadius)
                assertEquals("${palette.key}: buttonRadius must be 0.dp", 0.dp, da.taskbar.buttonRadius)
                assertEquals("${palette.key}: quickChatBorderRadius must be 0.dp", 0.dp, da.taskbar.quickChatBorderRadius)
                assertEquals("${palette.key}: cameraHud.panelRadius must be 0.dp", 0.dp, da.cameraHud.panelRadius)
                assertEquals("${palette.key}: cameraHud.buttonRadius must be 0.dp", 0.dp, da.cameraHud.buttonRadius)
                assertEquals("${palette.key}: sweep.titleCapRadius must be 0.dp", 0.dp, da.sweep.titleCapRadius)

                val menuBar = LookResolver.resolveDesktopMenuBarChrome(da)
                assertEquals("${palette.key}: menuBar controlShape", RectangleShape, menuBar.controlShape)
                assertEquals("${palette.key}: menuBar dropdownShape", RectangleShape, menuBar.dropdownShape)
                assertEquals("${palette.key}: menuBar titleCapShape", RectangleShape, menuBar.titleCapShape)
                assertEquals(
                    "${palette.key}: dropdown item shape",
                    RectangleShape,
                    resolveDesktopDropdownMenuItemShape(look),
                )

                val taskbar = LookResolver.resolveDesktopTaskbarChrome(da)
                assertEquals("${palette.key}: taskbar buttonShape", RectangleShape, taskbar.buttonShape)
                assertEquals("${palette.key}: taskbar quickChatShape", RectangleShape, taskbar.quickChatShape)
                assertEquals("${palette.key}: taskbar titleCapShape", RectangleShape, taskbar.titleCapShape)

                val cameraHud = LookResolver.resolveDesktopCameraHudChrome(da)
                assertEquals("${palette.key}: cameraHud panelShape", RectangleShape, cameraHud.panelShape)
                assertEquals("${palette.key}: cameraHud buttonShape", RectangleShape, cameraHud.buttonShape)
                assertEquals("${palette.key}: cameraHud titleCapShape", RectangleShape, cameraHud.titleCapShape)
                assertEquals(
                    "${palette.key}: resolveDesktopCameraHudButtonShape",
                    RoundedCornerShape(0.dp),
                    resolveDesktopCameraHudButtonShape(pack, da.cameraHud),
                )
            }
        }
    }
}
