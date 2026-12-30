package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests verifying typed [ChamferMode] resolution across [LayoutPack],
 * [ResolvedLook], secondary surface/control/sheet resolvers, and desktop chrome resolvers.
 */
class ChamferModeResolverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun chamferModeDistinguishesCyberpunkStargateAndNonChamferPacks() {
        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, LayoutPacks.CYBERPUNK.chamferMode)
        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, CanonicalLayoutPacks.CYBERPUNK.chamferMode)
        assertEquals(ChamferMode.SYMMETRIC_FOUR_CORNER, LayoutPacks.STARGATE.chamferMode)
        assertEquals(ChamferMode.SYMMETRIC_FOUR_CORNER, CanonicalLayoutPacks.STARGATE.chamferMode)

        for (pack in LayoutPacks.ALL) {
            val expected = when {
                pack.look.card != CardStyle.CHAMFER -> ChamferMode.NONE
                pack.key == LayoutPacks.CYBERPUNK.key -> ChamferMode.ASYMMETRIC_TWO_CORNER
                else -> ChamferMode.SYMMETRIC_FOUR_CORNER
            }
            assertEquals("${pack.key}.chamferMode", expected, pack.chamferMode)

            val palette = Palettes.byKey("ink")
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra)
            assertEquals("${pack.key} ResolvedLook.chamferMode", expected, look.chamferMode)
        }
    }

    @Test
    fun inputTrackAndControlResolversEmitTwoCornerBladeCutsForCyberpunkAndFourCornerForStargate() {
        assertEquals(cyberpunkChamferShape(4.dp), resolveInputShape(LayoutPacks.CYBERPUNK))
        assertEquals(cyberpunkChamferShape(4.dp), resolveTrackShape(LayoutPacks.CYBERPUNK))
        assertEquals(cyberpunkChamferShape(4.dp), resolveControlTrackShape(LayoutPacks.CYBERPUNK))
        assertEquals(cyberpunkChamferShape(3.dp), resolveControlThumbShape(LayoutPacks.CYBERPUNK))
        assertEquals(cyberpunkChamferShape(4.dp), resolveCheckboxShape(LayoutPacks.CYBERPUNK))
        assertEquals(cyberpunkChamferShape(5.dp), resolveRadioShape(LayoutPacks.CYBERPUNK))
        assertEquals(cyberpunkChamferShape(6.dp), resolveAvatarClipShape(LayoutPacks.CYBERPUNK))

        assertEquals(CutCornerShape(4.dp), resolveInputShape(LayoutPacks.STARGATE))
        assertEquals(CutCornerShape(4.dp), resolveTrackShape(LayoutPacks.STARGATE))
        assertEquals(CutCornerShape(4.dp), resolveControlTrackShape(LayoutPacks.STARGATE))
        assertEquals(CutCornerShape(3.dp), resolveControlThumbShape(LayoutPacks.STARGATE))
        assertEquals(CutCornerShape(4.dp), resolveCheckboxShape(LayoutPacks.STARGATE))
        assertEquals(CutCornerShape(5.dp), resolveRadioShape(LayoutPacks.STARGATE))
        assertEquals(CutCornerShape(6.dp), resolveAvatarClipShape(LayoutPacks.STARGATE))
    }

    @Test
    fun topSheetAndCameraHudButtonShapesDispatchOnChamferMode() {
        val density = Density(1f)
        val sampleSize = Size(200f, 120f)

        val cyberpunkSheet = LayoutPacks.CYBERPUNK.topSheetShape()
        assertTrue(cyberpunkSheet is CutCornerShape)
        assertEquals(0f, cyberpunkSheet.topStart.toPx(sampleSize, density), 0.001f)
        assertTrue(cyberpunkSheet.topEnd.toPx(sampleSize, density) > 0f)
        assertTrue(cyberpunkSheet.bottomStart.toPx(sampleSize, density) > 0f)
        assertEquals(0f, cyberpunkSheet.bottomEnd.toPx(sampleSize, density), 0.001f)

        val stargateSheet = LayoutPacks.STARGATE.topSheetShape()
        assertTrue(stargateSheet is CutCornerShape)
        assertTrue(stargateSheet.topStart.toPx(sampleSize, density) > 0f)
        assertTrue(stargateSheet.topEnd.toPx(sampleSize, density) > 0f)
        assertTrue(stargateSheet.bottomStart.toPx(sampleSize, density) > 0f)
        assertTrue(stargateSheet.bottomEnd.toPx(sampleSize, density) > 0f)

        assertEquals(
            cyberpunkChamferShape(LayoutPacks.CYBERPUNK.cameraHud.buttonRadius.coerceAtLeast(2.dp)),
            LayoutPacks.CYBERPUNK.cameraHudButtonShape(),
        )
        assertEquals(
            cyberpunkChamferShape(LayoutPacks.CYBERPUNK.desktopAdaptation.cameraHud.buttonRadius.coerceAtLeast(2.dp)),
            LayoutPacks.CYBERPUNK.cameraHudButtonShape(LayoutPacks.CYBERPUNK.desktopAdaptation.cameraHud),
        )
        assertEquals(
            CutCornerShape(LayoutPacks.STARGATE.cameraHud.buttonRadius.coerceAtLeast(2.dp)),
            LayoutPacks.STARGATE.cameraHudButtonShape(),
        )
        assertEquals(
            CutCornerShape(LayoutPacks.STARGATE.desktopAdaptation.cameraHud.buttonRadius.coerceAtLeast(2.dp)),
            LayoutPacks.STARGATE.cameraHudButtonShape(LayoutPacks.STARGATE.desktopAdaptation.cameraHud),
        )
    }

    @Test
    fun desktopChromeResolversHonorChamferModeLegacyFallbackAndSharpPrecedence() {
        assertEquals(
            RectangleShape,
            LookResolver.resolveDesktopCornerShape(
                radius = 6.dp,
                forceSharp = true,
                chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            ),
        )
        assertEquals(
            RectangleShape,
            LookResolver.resolveDesktopCornerShape(
                radius = 0.dp,
                forceSharp = false,
                chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            ),
        )
        assertEquals(
            CutCornerShape(6.dp),
            LookResolver.resolveDesktopCornerShape(radius = 6.dp, isChamfer = true),
        )
        assertEquals(
            cyberpunkChamferShape(6.dp),
            LookResolver.resolveDesktopCornerShape(
                radius = 6.dp,
                chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            ),
        )
        assertEquals(
            RoundedCornerShape(6.dp),
            LookResolver.resolveDesktopCornerShape(
                radius = 6.dp,
                isChamfer = true,
                chamferMode = ChamferMode.NONE,
            ),
        )

        val cyberMenu = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = LayoutPacks.CYBERPUNK.desktopAdaptation,
            chamferMode = LayoutPacks.CYBERPUNK.chamferMode,
        )
        val cyberTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = LayoutPacks.CYBERPUNK.desktopAdaptation,
            chamferMode = LayoutPacks.CYBERPUNK.chamferMode,
        )
        val cyberHud = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = LayoutPacks.CYBERPUNK.desktopAdaptation,
            chamferMode = LayoutPacks.CYBERPUNK.chamferMode,
        )
        assertEquals(cyberpunkChamferShape(4.dp), cyberMenu.controlShape)
        assertEquals(cyberpunkChamferShape(6.dp), cyberMenu.dropdownShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberTaskbar.buttonShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberTaskbar.quickChatShape)
        assertEquals(cyberpunkChamferShape(6.dp), cyberHud.panelShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberHud.buttonShape)

        val stargateMenu = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = LayoutPacks.STARGATE.desktopAdaptation,
            chamferMode = LayoutPacks.STARGATE.chamferMode,
        )
        val stargateTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = LayoutPacks.STARGATE.desktopAdaptation,
            chamferMode = LayoutPacks.STARGATE.chamferMode,
        )
        val stargateHud = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = LayoutPacks.STARGATE.desktopAdaptation,
            chamferMode = LayoutPacks.STARGATE.chamferMode,
        )
        assertEquals(CutCornerShape(4.dp), stargateMenu.controlShape)
        assertEquals(CutCornerShape(6.dp), stargateMenu.dropdownShape)
        assertEquals(CutCornerShape(4.dp), stargateTaskbar.buttonShape)
        assertEquals(CutCornerShape(4.dp), stargateTaskbar.quickChatShape)
        assertEquals(CutCornerShape(6.dp), stargateHud.panelShape)
        assertEquals(CutCornerShape(4.dp), stargateHud.buttonShape)
    }
}
