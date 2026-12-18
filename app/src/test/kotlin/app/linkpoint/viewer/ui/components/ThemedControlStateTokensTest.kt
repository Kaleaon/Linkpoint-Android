package app.linkpoint.viewer.ui.components

import androidx.compose.material3.MenuItemColors
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive pure-JVM contract tests validating [ThemedControlStateTokens],
 * [resolveThemedDropdownMenuItemStyle], [resolveThemedEnabledStateAlpha], and
 * [resolveSkinSliderAlpha] across all 64 [Palettes.ALL] × 21 [LayoutPacks.ALL].
 */
class ThemedControlStateTokensTest {

    @Test
    fun all64PalettesAcrossAll21LayoutPacksSatisfyStateTokenContrastContracts() {
        assertEquals("Expected 64 palettes", 64, Palettes.ALL.size)
        assertEquals("Expected 21 layout packs", 21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (pack in LayoutPacks.ALL) {
                val pairLabel = "${palette.key} x ${pack.key}"
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val tokens = resolveThemedControlStateTokens(look = look, colorScheme = cs)

                // Error input tokens: non-transparent themed fill + WCAG AA contrast
                assertNotEquals(
                    "$pairLabel: errorInputContainer must not be transparent",
                    Color.Transparent,
                    tokens.errorInputContainer,
                )
                assertEquals(
                    "$pairLabel: errorInputContainer must remain opaque",
                    1f,
                    tokens.errorInputContainer.alpha,
                    0.001f,
                )
                assertTrue(
                    "$pairLabel: errorInputText contrast >= 4.5",
                    ColorContrast.contrastRatio(tokens.errorInputText, tokens.errorInputContainer) >=
                        ColorContrast.WCAG_AA_TEXT - 0.05,
                )
                assertTrue(
                    "$pairLabel: errorInputPlaceholder contrast >= 4.5",
                    ColorContrast.contrastRatio(tokens.errorInputPlaceholder, tokens.errorInputContainer) >=
                        ColorContrast.WCAG_AA_TEXT - 0.05,
                )
                assertTrue(
                    "$pairLabel: errorInputLabel contrast >= 4.5",
                    ColorContrast.contrastRatio(tokens.errorInputLabel, tokens.errorInputContainer) >=
                        ColorContrast.WCAG_AA_TEXT - 0.05,
                )
                assertTrue(
                    "$pairLabel: errorInputLeadingIcon contrast >= 4.5",
                    ColorContrast.contrastRatio(tokens.errorInputLeadingIcon, tokens.errorInputContainer) >=
                        ColorContrast.WCAG_AA_TEXT - 0.05,
                )
                assertTrue(
                    "$pairLabel: errorInputTrailingIcon contrast >= 4.5",
                    ColorContrast.contrastRatio(tokens.errorInputTrailingIcon, tokens.errorInputContainer) >=
                        ColorContrast.WCAG_AA_TEXT - 0.05,
                )
                assertTrue(
                    "$pairLabel: errorInputBorder contrast >= 3.0",
                    ColorContrast.contrastRatio(tokens.errorInputBorder, tokens.errorInputContainer) >=
                        ColorContrast.WCAG_AA_CHROME - 0.05,
                )
                assertTrue(
                    "$pairLabel: errorInputCursor contrast >= 3.0",
                    ColorContrast.contrastRatio(tokens.errorInputCursor, tokens.errorInputContainer) >=
                        ColorContrast.WCAG_AA_CHROME - 0.05,
                )
                assertTrue(
                    "$pairLabel: errorInputSupportingText contrast >= 4.5 against surface",
                    ColorContrast.contrastRatio(tokens.errorInputSupportingText, cs.surface.copy(alpha = 1f)) >=
                        ColorContrast.WCAG_AA_TEXT - 0.05,
                )

                // Disabled input tokens: non-transparent fill + readable muted contrast
                assertNotEquals(
                    "$pairLabel: disabledInputContainer must not be transparent",
                    Color.Transparent,
                    tokens.disabledInputContainer,
                )
                assertEquals(
                    "$pairLabel: disabledInputContainer must remain opaque",
                    1f,
                    tokens.disabledInputContainer.alpha,
                    0.001f,
                )
                assertTrue(
                    "$pairLabel: disabledInputBorder contrast >= ${ThemedControlStateTokens.MIN_DISABLED_BORDER_CONTRAST}",
                    ColorContrast.contrastRatio(tokens.disabledInputBorder, tokens.disabledInputContainer) >=
                        ThemedControlStateTokens.MIN_DISABLED_BORDER_CONTRAST - 0.05,
                )
                assertTrue(
                    "$pairLabel: disabledInputText contrast >= 3.0",
                    ColorContrast.contrastRatio(tokens.disabledInputText, tokens.disabledInputContainer) >=
                        ColorContrast.WCAG_AA_CHROME - 0.05,
                )
                assertTrue(
                    "$pairLabel: disabledInputLabel contrast >= 3.0",
                    ColorContrast.contrastRatio(tokens.disabledInputLabel, tokens.disabledInputContainer) >=
                        ColorContrast.WCAG_AA_CHROME - 0.05,
                )
                assertTrue(
                    "$pairLabel: disabledInputPlaceholder contrast >= 3.0",
                    ColorContrast.contrastRatio(tokens.disabledInputPlaceholder, tokens.disabledInputContainer) >=
                        ColorContrast.WCAG_AA_CHROME - 0.05,
                )
                assertTrue(
                    "$pairLabel: disabledInputIcon contrast >= 3.0",
                    ColorContrast.contrastRatio(tokens.disabledInputIcon, tokens.disabledInputContainer) >=
                        ColorContrast.WCAG_AA_CHROME - 0.05,
                )
                assertTrue(
                    "$pairLabel: disabledInputSupportingText contrast >= 3.0",
                    ColorContrast.contrastRatio(tokens.disabledInputSupportingText, cs.surface.copy(alpha = 1f)) >=
                        ColorContrast.WCAG_AA_CHROME - 0.05,
                )

                // Selected dropdown item tokens: non-transparent tint + WCAG AA text contrast
                assertNotEquals(
                    "$pairLabel: selectedContainerColor must not be transparent",
                    Color.Transparent,
                    tokens.selectedContainerColor,
                )
                assertEquals(
                    "$pairLabel: selectedContainerColor must remain opaque",
                    1f,
                    tokens.selectedContainerColor.alpha,
                    0.001f,
                )
                assertTrue(
                    "$pairLabel: selectedContentColor contrast >= 4.5",
                    ColorContrast.contrastRatio(tokens.selectedContentColor, tokens.selectedContainerColor) >=
                        ColorContrast.WCAG_AA_TEXT - 0.05,
                )
                assertTrue(
                    "$pairLabel: selectedIndicatorColor contrast >= 3.0",
                    ColorContrast.contrastRatio(tokens.selectedIndicatorColor, tokens.selectedContainerColor) >=
                        ColorContrast.WCAG_AA_CHROME - 0.05,
                )
            }
        }
    }

    @Test
    fun dropdownMenuItemStyleAppliesSelectedHighlightAndPreservesCustomColors() {
        val defaultColors = MenuItemColors(
            textColor = Color(0xFFEEEEEE),
            leadingIconColor = Color(0xFFCCCCCC),
            trailingIconColor = Color(0xFFCCCCCC),
            disabledTextColor = Color(0x61EEEEEE),
            disabledLeadingIconColor = Color(0x61CCCCCC),
            disabledTrailingIconColor = Color(0x61CCCCCC),
        )
        val customColors = MenuItemColors(
            textColor = Color(0xFF00FF88),
            leadingIconColor = Color(0xFF00FF88),
            trailingIconColor = Color(0xFF00FF88),
            disabledTextColor = Color(0x6100FF88),
            disabledLeadingIconColor = Color(0x6100FF88),
            disabledTrailingIconColor = Color(0x6100FF88),
        )

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val tokens = resolveThemedControlStateTokens(look = look, colorScheme = cs)

            val unselected = resolveThemedDropdownMenuItemStyle(
                look = look,
                colorScheme = cs,
                selected = false,
                enabled = true,
                colors = defaultColors,
                defaultColors = defaultColors,
            )
            assertEquals(Color.Transparent, unselected.containerColor)
            assertNull(unselected.borderColor)
            assertEquals(defaultColors, unselected.itemColors)

            val selectedEnabled = resolveThemedDropdownMenuItemStyle(
                look = look,
                colorScheme = cs,
                selected = true,
                enabled = true,
                colors = defaultColors,
                defaultColors = defaultColors,
            )
            assertEquals(tokens.selectedContainerColor, selectedEnabled.containerColor)
            assertNotNull(selectedEnabled.borderColor)
            assertEquals(tokens.selectedIndicatorColor, selectedEnabled.borderColor)
            assertEquals(tokens.selectedContentColor, selectedEnabled.itemColors.textColor)
            assertEquals(tokens.selectedContentColor, selectedEnabled.itemColors.leadingIconColor)
            assertEquals(tokens.selectedContentColor, selectedEnabled.itemColors.trailingIconColor)

            val selectedDisabled = resolveThemedDropdownMenuItemStyle(
                look = look,
                colorScheme = cs,
                selected = true,
                enabled = false,
                colors = defaultColors,
                defaultColors = defaultColors,
            )
            assertEquals(
                ThemedControlStateTokens.DISABLED_CONTENT_ALPHA,
                selectedDisabled.containerColor.alpha,
                0.001f,
            )
            assertEquals(
                ThemedControlStateTokens.DISABLED_CONTENT_ALPHA,
                requireNotNull(selectedDisabled.borderColor).alpha,
                0.001f,
            )

            val selectedWithCustomColors = resolveThemedDropdownMenuItemStyle(
                look = look,
                colorScheme = cs,
                selected = true,
                enabled = true,
                colors = customColors,
                defaultColors = defaultColors,
            )
            assertEquals(tokens.selectedContainerColor, selectedWithCustomColors.containerColor)
            assertEquals(customColors, selectedWithCustomColors.itemColors)
        }
    }

    @Test
    fun disabledAlphaHelpersShareConsistentDisabledControlAlpha() {
        assertEquals(1f, resolveThemedEnabledStateAlpha(enabled = true), 0.0001f)
        assertEquals(
            ThemedControlStateTokens.DISABLED_CONTROL_ALPHA,
            resolveThemedEnabledStateAlpha(enabled = false),
            0.0001f,
        )
        assertEquals(1f, resolveSkinSliderAlpha(enabled = true), 0.0001f)
        assertEquals(
            ThemedControlStateTokens.DISABLED_CONTROL_ALPHA,
            resolveSkinSliderAlpha(enabled = false),
            0.0001f,
        )
    }
}
