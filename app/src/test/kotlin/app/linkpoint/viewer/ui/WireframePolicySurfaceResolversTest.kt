package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WireframePolicySurfaceResolversTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun worldMapTileStatusPillAndRadialPieColorsHonorWireframeChromePolicy() {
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

            val onlinePill = resolveWorldMapTileStatusPillColors(isOnline = true, colorScheme = cs, look = look)
            val offlinePill = resolveWorldMapTileStatusPillColors(isOnline = false, colorScheme = cs, look = look)
            assertEquals("Pack ${pack.key} online map tile status pill must be opaque", 1f, onlinePill.fill.alpha, 1e-4f)
            assertEquals("Pack ${pack.key} offline map tile status pill must be opaque", 1f, offlinePill.fill.alpha, 1e-4f)

            val radialColors = resolveRadialPieSliceColors(
                colorScheme = cs,
                extra = lp,
                look = look,
                glassEnabled = true,
                highContrast = false,
            )
            assertEquals("Pack ${pack.key} radial activeStroke must be opaque", 1f, radialColors.activeStroke.alpha, 1e-4f)
            assertEquals("Pack ${pack.key} radial inactiveStroke must be opaque", 1f, radialColors.inactiveStroke.alpha, 1e-4f)
        }

        val stdCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = false)
        val stdLp = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
        val stdLook = LookResolver.resolve(LayoutPacks.DEFAULT, stdCs, stdLp)
        val stdOnline = resolveWorldMapTileStatusPillColors(isOnline = true, colorScheme = stdCs, look = stdLook)
        assertTrue("Standard online map tile status pill must stay translucent", stdOnline.fill.alpha < 1f)
    }
}
