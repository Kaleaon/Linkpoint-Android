package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.FocusRingStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure Kotlin unit tests verifying [resolveThemedTextFieldBorderThickness] and
 * [resolveThemedTextFieldOutlineBorderThickness] across normal and High Contrast combinations.
 */
class ThemedTextFieldBorderThicknessTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val darkPalette = Palettes.ALL.first { !it.light }

    @Test
    fun highContrastFocusedAndErrorThicknessExceedRestingByAtLeastHalfDpAcrossAllPacks() {
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(darkPalette, pack, highContrast = true)
            val extra = buildLinkpointExtraColors(darkPalette, pack, cs, highContrast = true)
            val hcLook = LookResolver.resolve(pack, cs, extra, highContrast = true)

            val resting = resolveThemedTextFieldBorderThickness(
                look = hcLook,
                highContrast = true,
                isFocused = false,
                isHovered = false,
                isError = false,
            )
            val hovered = resolveThemedTextFieldBorderThickness(
                look = hcLook,
                highContrast = true,
                isFocused = false,
                isHovered = true,
                isError = false,
            )
            val focused = resolveThemedTextFieldBorderThickness(
                look = hcLook,
                highContrast = true,
                isFocused = true,
                isHovered = false,
                isError = false,
            )
            val errored = resolveThemedTextFieldBorderThickness(
                look = hcLook,
                highContrast = true,
                isFocused = false,
                isHovered = false,
                isError = true,
            )

            assertTrue(
                "${pack.key} High Contrast resting border ($resting) must be >= 2.dp",
                resting >= 2.dp,
            )
            assertEquals("${pack.key} High Contrast hovered border matches resting", resting, hovered)
            assertTrue(
                "${pack.key} High Contrast focused border ($focused) must exceed resting ($resting) by >= 0.5.dp",
                focused - resting >= 0.5.dp,
            )
            assertTrue(
                "${pack.key} High Contrast error border ($errored) must exceed resting ($resting) by >= 0.5.dp",
                errored - resting >= 0.5.dp,
            )

            val outline = resolveThemedTextFieldOutlineBorderThickness(hcLook, highContrast = true)
            assertEquals("${pack.key} outline unfocused matches resting", resting, outline.unfocused)
            assertEquals("${pack.key} outline focused matches focused", focused, outline.focused)
            assertTrue(
                "${pack.key} High Contrast outline focused (${outline.focused}) must exceed unfocused (${outline.unfocused}) by >= 0.5.dp",
                outline.focused - outline.unfocused >= 0.5.dp,
            )
        }
    }

    @Test
    fun normalModePreservesStandardAndCustomPackWidths() {
        val m3Cs = buildLinkpointColorScheme(darkPalette, LayoutPacks.POLISHED, highContrast = false)
        val m3Extra = buildLinkpointExtraColors(darkPalette, LayoutPacks.POLISHED, m3Cs, highContrast = false)
        val m3Look = LookResolver.resolve(LayoutPacks.POLISHED, m3Cs, m3Extra, highContrast = false)

        assertEquals(1.dp, resolveThemedTextFieldBorderThickness(m3Look, highContrast = false))
        assertEquals(1.dp, resolveThemedTextFieldBorderThickness(m3Look, highContrast = false, isHovered = true))
        assertEquals(2.dp, resolveThemedTextFieldBorderThickness(m3Look, highContrast = false, isFocused = true))
        assertEquals(2.dp, resolveThemedTextFieldBorderThickness(m3Look, highContrast = false, isError = true))

        // Mac Aqua uses 1.dp resting and 1.75.dp focused normally, scaling to 2.dp -> 2.5.dp in High Contrast.
        val aquaCs = buildLinkpointColorScheme(darkPalette, LayoutPacks.MAC_AQUA, highContrast = false)
        val aquaExtra = buildLinkpointExtraColors(darkPalette, LayoutPacks.MAC_AQUA, aquaCs, highContrast = false)
        val aquaLook = LookResolver.resolve(LayoutPacks.MAC_AQUA, aquaCs, aquaExtra, highContrast = false)
        assertEquals(
            1.dp,
            resolveThemedTextFieldBorderThickness(
                look = aquaLook,
                highContrast = false,
                restingBaseWidth = 1.dp,
                focusedBaseWidth = 1.75.dp,
            ),
        )
        assertEquals(
            1.75.dp,
            resolveThemedTextFieldBorderThickness(
                look = aquaLook,
                highContrast = false,
                isFocused = true,
                restingBaseWidth = 1.dp,
                focusedBaseWidth = 1.75.dp,
            ),
        )
        assertEquals(
            2.dp,
            resolveThemedTextFieldBorderThickness(
                look = aquaLook,
                highContrast = true,
                restingBaseWidth = 1.dp,
                focusedBaseWidth = 1.75.dp,
            ),
        )
        assertEquals(
            2.5.dp,
            resolveThemedTextFieldBorderThickness(
                look = aquaLook,
                highContrast = true,
                isFocused = true,
                restingBaseWidth = 1.dp,
                focusedBaseWidth = 1.75.dp,
            ),
        )
    }

    @Test
    fun highContrastScalesAboveThickerCustomControlBorderWidth() {
        val brutalistCs = buildLinkpointColorScheme(darkPalette, LayoutPacks.BRUTALIST, highContrast = true)
        val brutalistExtra = buildLinkpointExtraColors(darkPalette, LayoutPacks.BRUTALIST, brutalistCs, highContrast = true)
        val customThickLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra, highContrast = true)
            .copy(controlBorderWidth = 3.dp)

        val resting = resolveThemedTextFieldBorderThickness(customThickLook, highContrast = true, isFocused = false)
        val focused = resolveThemedTextFieldBorderThickness(customThickLook, highContrast = true, isFocused = true)

        assertEquals(3.dp, resting)
        assertEquals(3.5.dp, focused)
    }

    @Test
    fun retroTextFieldEnforcesSolidFocusStrokeInHighContrast() {
        assertTrue(
            resolveRetroTextFieldUsesDottedFocusStroke(
                isError = false,
                isFocused = true,
                focusRingStyle = FocusRingStyle.DOTTED,
                highContrast = false,
            ),
        )
        assertFalse(
            resolveRetroTextFieldUsesDottedFocusStroke(
                isError = false,
                isFocused = true,
                focusRingStyle = FocusRingStyle.DOTTED,
                highContrast = true,
            ),
        )
        assertFalse(
            resolveRetroTextFieldUsesDottedFocusStroke(
                isError = true,
                isFocused = true,
                focusRingStyle = FocusRingStyle.DOTTED,
                highContrast = false,
            ),
        )
        assertFalse(
            resolveRetroTextFieldUsesDottedFocusStroke(
                isError = false,
                isFocused = false,
                focusRingStyle = FocusRingStyle.DOTTED,
                highContrast = false,
            ),
        )
    }
}
