package app.linkpoint.viewer.ui.components

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SectionTitleLeadingIndicator
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.cyberpunkChamferShape
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CyberpunkIndicatorChamferShapeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun sectionTitleCyberpunkIndicatorUsesTwoCornerAsymmetricCyberpunkChamferShape() {
        val shape = cyberpunkSectionTitleIndicatorShape()
        assertEquals(cyberpunkChamferShape(2.dp), shape)

        val density = Density(density = 2f, fontScale = 1f)
        val size = Size(width = 24f, height = 16f)
        assertEquals(0f, shape.topStart.toPx(size, density), 0.001f)
        assertEquals(4f, shape.topEnd.toPx(size, density), 0.001f)
        assertEquals(0f, shape.bottomEnd.toPx(size, density), 0.001f)
        assertEquals(4f, shape.bottomStart.toPx(size, density), 0.001f)

        val palette = Palettes.byKey("cyberpunk")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK, highContrast = false)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK, cs, highContrast = false)
        val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, lp, highContrast = false)
        assertEquals(SectionTitleLeadingIndicator.CYBERPUNK_CHAMFER, look.sectionTitleChrome.leadingIndicator)
    }

    @Test
    fun panelLeadingCyberpunkBracketUsesTwoCornerAsymmetricCyberpunkChamferShape() {
        val shape = cyberpunkPanelLeadingBarShape()
        assertEquals(cyberpunkChamferShape(1.5.dp), shape)

        val density = Density(density = 2f, fontScale = 1f)
        val size = Size(width = 8f, height = 28f)
        assertEquals(0f, shape.topStart.toPx(size, density), 0.001f)
        assertEquals(3f, shape.topEnd.toPx(size, density), 0.001f)
        assertEquals(0f, shape.bottomEnd.toPx(size, density), 0.001f)
        assertEquals(3f, shape.bottomStart.toPx(size, density), 0.001f)
    }
}
