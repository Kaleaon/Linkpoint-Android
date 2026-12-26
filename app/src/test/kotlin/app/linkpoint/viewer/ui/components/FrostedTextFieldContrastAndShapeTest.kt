package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM contrast and corner-radius contract tests for frosted [ThemedTextField] wells across
 * all 64 canonical palettes from `app/src/main/design-tokens/canonical-tokens.json`.
 */
class FrostedTextFieldContrastAndShapeTest {

    @Test
    fun frostedTextFieldErrorAndDisabledTokensMeetContrastFloorsAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val pack = LayoutPacks.LIQUID_GLASS

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = false)
            val frostedState = resolveFrostedTextFieldStateColors(
                look = look,
                stateTokens = stateTokens,
                highContrast = false,
            )

            val errorEnvelope = resolveFrostedTextFieldCompositeEnvelope(
                baseSurface = stateTokens.errorContainerColor,
                look = look,
                includeHostCardEnvelope = true,
            )
            val disabledEnvelope = resolveFrostedTextFieldCompositeEnvelope(
                baseSurface = stateTokens.disabledContainerColor,
                look = look,
                includeHostCardEnvelope = true,
            )

            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "errorLabelColor",
                fg = frostedState.errorLabelColor,
                backgrounds = errorEnvelope,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "errorTextColor",
                fg = frostedState.errorTextColor,
                backgrounds = errorEnvelope,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "errorPlaceholderColor",
                fg = frostedState.errorPlaceholderColor,
                backgrounds = errorEnvelope,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "errorLeadingIconColor",
                fg = frostedState.errorLeadingIconColor,
                backgrounds = errorEnvelope,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "errorTrailingIconColor",
                fg = frostedState.errorTrailingIconColor,
                backgrounds = errorEnvelope,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "errorSupportingTextColor",
                fg = frostedState.errorSupportingTextColor,
                backgrounds = errorEnvelope,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )

            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "disabledTextColor",
                fg = frostedState.disabledTextColor,
                backgrounds = disabledEnvelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "disabledPlaceholderColor",
                fg = frostedState.disabledPlaceholderColor,
                backgrounds = disabledEnvelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "disabledLabelColor",
                fg = frostedState.disabledLabelColor,
                backgrounds = disabledEnvelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "disabledLeadingIconColor",
                fg = frostedState.disabledLeadingIconColor,
                backgrounds = disabledEnvelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "disabledTrailingIconColor",
                fg = frostedState.disabledTrailingIconColor,
                backgrounds = disabledEnvelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "disabledSupportingTextColor",
                fg = frostedState.disabledSupportingTextColor,
                backgrounds = disabledEnvelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun frostedTextFieldRimColorsMeetStandardAndHighContrastFloorsAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val pack = LayoutPacks.LIQUID_GLASS

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            val standardTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = false)
            val normalEnvelope = resolveFrostedTextFieldCompositeEnvelope(
                baseSurface = look.inputContainer,
                look = look,
                includeHostCardEnvelope = true,
            )
            val errorEnvelope = resolveFrostedTextFieldCompositeEnvelope(
                baseSurface = standardTokens.errorContainerColor,
                look = look,
                includeHostCardEnvelope = true,
            )
            val disabledEnvelope = resolveFrostedTextFieldCompositeEnvelope(
                baseSurface = standardTokens.disabledContainerColor,
                look = look,
                includeHostCardEnvelope = true,
            )

            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "frostedRim(unfocused)",
                fg = resolveFrostedTextFieldRimColor(
                    look = look,
                    stateTokens = standardTokens,
                    enabled = true,
                    isError = false,
                    isFocused = false,
                    highContrast = false,
                ),
                backgrounds = normalEnvelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "frostedRim(focused)",
                fg = resolveFrostedTextFieldRimColor(
                    look = look,
                    stateTokens = standardTokens,
                    enabled = true,
                    isError = false,
                    isFocused = true,
                    highContrast = false,
                ),
                backgrounds = normalEnvelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "frostedRim(error)",
                fg = resolveFrostedTextFieldRimColor(
                    look = look,
                    stateTokens = standardTokens,
                    enabled = true,
                    isError = true,
                    isFocused = false,
                    highContrast = false,
                ),
                backgrounds = errorEnvelope,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "frostedRim(disabled, standard)",
                fg = resolveFrostedTextFieldRimColor(
                    look = look,
                    stateTokens = standardTokens,
                    enabled = false,
                    isError = false,
                    isFocused = false,
                    highContrast = false,
                ),
                backgrounds = disabledEnvelope,
                minRatio = FROSTED_DISABLED_BORDER_MIN_CONTRAST,
            )

            val highContrastTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = true)
            val hcDisabledEnvelope = resolveFrostedTextFieldCompositeEnvelope(
                baseSurface = highContrastTokens.disabledContainerColor,
                look = look,
                includeHostCardEnvelope = true,
            )
            assertMinContrastAgainstAll(
                paletteKey = palette.key,
                tokenName = "frostedRim(disabled, highContrast)",
                fg = resolveFrostedTextFieldRimColor(
                    look = look,
                    stateTokens = highContrastTokens,
                    enabled = false,
                    isError = false,
                    isFocused = false,
                    highContrast = true,
                ),
                backgrounds = hcDisabledEnvelope,
                minRatio = FROSTED_HIGH_CONTRAST_CHROME_FLOOR,
            )
        }
    }

    @Test
    fun resolveFrostedTextFieldCornerSpecHonorsRectangleUniformAsymmetricAndFallbackShapes() {
        val defaultRadius = 10.dp

        val rectSpec = resolveFrostedTextFieldCornerSpec(RectangleShape, defaultRadius)
        assertEquals(0.dp, rectSpec.cornerRadius)
        assertEquals(0.dp, rectSpec.bottomCornerRadius)
        assertNull(rectSpec.cornerRadii)

        val mediumSpec = resolveFrostedTextFieldCornerSpec(RoundedCornerShape(16.dp), defaultRadius)
        assertEquals(16.dp, mediumSpec.cornerRadius)
        assertEquals(16.dp, mediumSpec.bottomCornerRadius)
        assertNull(mediumSpec.cornerRadii)

        val asymmetricShape = RoundedCornerShape(
            topStart = 18.dp,
            topEnd = 14.dp,
            bottomEnd = 6.dp,
            bottomStart = 4.dp,
        )
        val asymmetricSpec = resolveFrostedTextFieldCornerSpec(asymmetricShape, defaultRadius)
        assertEquals(18.dp, asymmetricSpec.cornerRadius)
        assertEquals(6.dp, asymmetricSpec.bottomCornerRadius)
        assertEquals(
            SurfaceCornerRadii(
                topStart = 18.dp,
                topEnd = 14.dp,
                bottomEnd = 6.dp,
                bottomStart = 4.dp,
            ),
            asymmetricSpec.cornerRadii,
        )

        val fallbackSpec = resolveFrostedTextFieldCornerSpec(GenericShape { _, _ -> }, defaultRadius)
        assertEquals(defaultRadius, fallbackSpec.cornerRadius)
        assertEquals(defaultRadius, fallbackSpec.bottomCornerRadius)
        assertNull(fallbackSpec.cornerRadii)
    }

    private fun assertMinContrastAgainstAll(
        paletteKey: String,
        tokenName: String,
        fg: Color,
        backgrounds: List<Color>,
        minRatio: Double,
    ) {
        val worstRatio = backgrounds.minOf { bg -> ColorContrast.contrastRatio(fg, bg) }
        assertTrue(
            "$paletteKey $tokenName worst contrast $worstRatio < $minRatio against frosted composite envelope",
            worstRatio >= minRatio - 0.01,
        )
    }
}
