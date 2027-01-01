package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.AccountAccentColor
import app.linkpoint.viewer.theme.ColorContrast
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AccountAccentContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun allCuratedAccountAccentsMeetWcagAaOnDarkAndLightSurfaces() {
        val darkSurfaces = listOf(
            Color(0xFF0A0E12),
            Color(0xFF101318),
            Color(0xFF1B1F27),
            Color(0xFF232833),
        )
        val lightSurfaces = listOf(
            Color(0xFFFFFFFF),
            Color(0xFFF6F8FC),
            Color(0xFFECEFF4),
            Color(0xFFE2E6EE),
        )

        AccountAccentColor.entries.forEach { preset ->
            darkSurfaces.forEach { surface ->
                val resolved = resolveAccountAccentColor(
                    accent = preset,
                    surfaceColor = surface,
                    isLight = false,
                )
                val ratio = ColorContrast.contrastRatio(resolved, surface)
                assertTrue(
                    "Accent ${preset.key} on dark surface $surface had contrast $ratio < ${ColorContrast.WCAG_AA_TEXT}",
                    ratio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
            lightSurfaces.forEach { surface ->
                val resolved = resolveAccountAccentColor(
                    accent = preset,
                    surfaceColor = surface,
                    isLight = true,
                )
                val ratio = ColorContrast.contrastRatio(resolved, surface)
                assertTrue(
                    "Accent ${preset.key} on light surface $surface had contrast $ratio < ${ColorContrast.WCAG_AA_TEXT}",
                    ratio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }
}
