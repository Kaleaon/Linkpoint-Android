package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.SolidColor
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LayoutPackPickerWireframeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun layoutPackPickerRendersOpaqueSurfaceAndWireframeBorderForBrutalistTerminalAndPipBoy() {
        val palette = Palettes.byKey("ink")
        val wireframePacks = listOf(
            LayoutPacks.BRUTALIST,
            LayoutPacks.TERMINAL,
            LayoutPacks.PIP_BOY,
        )

        for (pack in wireframePacks) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp)

            val containerColor = resolveLayoutPackPickerContainerColor(pack, cs)
            assertEquals("Pack ${pack.key} picker container must use surfaceContainer", cs.surfaceContainer, containerColor)
            assertEquals("Pack ${pack.key} picker container must be opaque", 1f, containerColor.alpha, 1e-4f)

            val border = resolveLayoutPackPickerContainerBorder(
                activeLayout = pack,
                look = look,
                colorScheme = cs,
                containerColor = containerColor,
            )
            assertNotNull("Pack ${pack.key} picker container must have a solid wireframe border", border)
            val expectedBorder = look.borderStroke(
                color = look.wireframeInactiveBorderColor(cs),
                width = pack.borderWidth,
                containerColor = containerColor,
            )
            assertEquals(
                "Pack ${pack.key} picker border must match wireframeInactiveBorderColor",
                (expectedBorder.brush as SolidColor).value,
                (border!!.brush as SolidColor).value,
            )
        }

        // Standard pack preserves translucent surfaceDim(0.45f) and no outer border.
        val stdCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = false)
        val stdLp = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
        val stdLook = LookResolver.resolve(LayoutPacks.DEFAULT, stdCs, stdLp)
        val stdContainer = resolveLayoutPackPickerContainerColor(LayoutPacks.DEFAULT, stdCs)
        assertTrue("Standard picker container must remain translucent", stdContainer.alpha < 1f)
        assertNull(
            "Standard picker container must remain borderless",
            resolveLayoutPackPickerContainerBorder(LayoutPacks.DEFAULT, stdLook, stdCs, stdContainer),
        )

        // Skeuomorph preserves opaque surfaceContainer and no wireframe border.
        val skeuoPack = LayoutPacks.ALL.first { it.navChrome == app.linkpoint.viewer.theme.NavChrome.SKEUOMORPH }
        val skeuoCs = buildLinkpointColorScheme(palette, skeuoPack, highContrast = false)
        val skeuoLp = buildLinkpointExtraColors(palette, skeuoPack)
        val skeuoLook = LookResolver.resolve(skeuoPack, skeuoCs, skeuoLp)
        assertEquals(skeuoCs.surfaceContainer, resolveLayoutPackPickerContainerColor(skeuoPack, skeuoCs))
        assertNull(resolveLayoutPackPickerContainerBorder(skeuoPack, skeuoLook, skeuoCs))
    }
}
