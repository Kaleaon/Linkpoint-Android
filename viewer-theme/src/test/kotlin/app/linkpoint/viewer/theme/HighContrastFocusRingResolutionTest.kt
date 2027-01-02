package app.linkpoint.viewer.theme

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests verifying High Contrast focus ring width (`3.dp`) and solid-stroke
 * enforcement in [LookResolver] and [resolveFocusRingWidth].
 */
class HighContrastFocusRingResolutionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun retroOsUsesDotted2dpInStandardModeAndSolid3dpInHighContrast() {
        val palette = Palettes.ALL.first()
        val standardWin95 = LookResolver.resolve(
            layout = LayoutPacks.WIN95,
            colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.WIN95, highContrast = false),
            extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95, highContrast = false),
            highContrast = false,
        )
        val highContrastWin95 = LookResolver.resolve(
            layout = LayoutPacks.WIN95,
            colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.WIN95, highContrast = true),
            extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95, highContrast = true),
            highContrast = true,
        )

        assertEquals(FocusRingStyle.DOTTED, LookResolver.focusRingStyleFor(LayoutPacks.WIN95))
        assertEquals(FocusRingStyle.DOTTED, LookResolver.focusRingStyleFor(LayoutPacks.WIN95, highContrast = false))
        assertEquals(FocusRingStyle.DOTTED, standardWin95.focusRingStyle)
        assertEquals(DEFAULT_FOCUS_RING_WIDTH, resolveFocusRingWidth(standardWin95))

        assertEquals(FocusRingStyle.SOLID, LookResolver.focusRingStyleFor(LayoutPacks.WIN95, highContrast = true))
        assertEquals(FocusRingStyle.SOLID, highContrastWin95.focusRingStyle)
        assertEquals(HIGH_CONTRAST_FOCUS_RING_WIDTH, resolveFocusRingWidth(highContrastWin95))
        assertEquals(3.dp, resolveFocusRingWidth(highContrastWin95, baseRingWidth = 1.dp))
        assertEquals(4.dp, resolveFocusRingWidth(highContrastWin95, baseRingWidth = 4.dp))
    }

    @Test
    fun allLayoutPacksResolveSolid3dpFocusRingInHighContrast() {
        val palette = Palettes.ALL.first()
        for (layout in LayoutPacks.ALL) {
            val highContrastLook = LookResolver.resolve(
                layout = layout,
                colorScheme = buildLinkpointColorScheme(palette, layout, highContrast = true),
                extra = buildLinkpointExtraColors(palette, layout, highContrast = true),
                highContrast = true,
            )
            assertEquals(
                "${layout.key} High Contrast must resolve to FocusRingStyle.SOLID",
                FocusRingStyle.SOLID,
                highContrastLook.focusRingStyle,
            )
            assertEquals(
                "${layout.key} High Contrast must resolve to 3.dp focus ring width",
                HIGH_CONTRAST_FOCUS_RING_WIDTH,
                resolveFocusRingWidth(highContrastLook),
            )
        }
    }
}
