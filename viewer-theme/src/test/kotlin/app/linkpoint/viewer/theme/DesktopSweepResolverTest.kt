package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests verifying [LookResolver.resolveDesktopMenuBarChrome],
 * [LookResolver.resolveDesktopTaskbarChrome], and [LookResolver.resolveDesktopCameraHudChrome]
 * expose [DesktopSweepTokens] for [LayoutPacks.LCARS] and keep `showElbowBar` disabled for
 * all non-LCARS layout packs.
 */
class DesktopSweepResolverTest {

    @Test
    fun lcarsResolversExposeSweepTokensAndShowElbowBarTrue() {
        val palette = Palettes.byKey("lcars_tng")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, cs)
        val look = LookResolver.resolve(LayoutPacks.LCARS, cs, extra)

        val menuBar = LookResolver.resolveDesktopMenuBarChrome(look.desktopAdaptation)
        assertTrue(menuBar.showElbowBar)
        assertEquals(36.dp, menuBar.elbowWidth)
        assertEquals(999.dp, menuBar.titleCapRadius)
        assertEquals(RoundedCornerShape(999.dp), menuBar.titleCapShape)
        assertEquals(DesktopAccentBand.PRIMARY, menuBar.accentBand)

        val taskbar = LookResolver.resolveDesktopTaskbarChrome(look.desktopAdaptation)
        assertTrue(taskbar.showElbowBar)
        assertEquals(36.dp, taskbar.elbowWidth)
        assertEquals(999.dp, taskbar.titleCapRadius)
        assertEquals(RoundedCornerShape(999.dp), taskbar.titleCapShape)
        assertEquals(DesktopAccentBand.PRIMARY, taskbar.accentBand)

        val cameraHud = LookResolver.resolveDesktopCameraHudChrome(look.desktopAdaptation)
        assertTrue(cameraHud.showElbowBar)
        assertEquals(36.dp, cameraHud.elbowWidth)
        assertEquals(999.dp, cameraHud.titleCapRadius)
        assertEquals(RoundedCornerShape(999.dp), cameraHud.titleCapShape)
        assertEquals(DesktopAccentBand.PRIMARY, cameraHud.accentBand)
    }

    @Test
    fun nonLcarsPacksSanitizeShowElbowBarToFalseEvenWithLcarsPaletteAdaptation() {
        val lcarsPalette = Palettes.byKey("lcars_tng")
        val lcarsAdaptation = LayoutPacks.LCARS.desktopAdaptation

        for (pack in LayoutPacks.ALL) {
            if (pack.navChrome == NavChrome.LCARS_SPLIT_FRAME) continue
            val cs = buildLinkpointColorScheme(lcarsPalette, pack)
            val extra = buildLinkpointExtraColors(lcarsPalette, pack, cs)
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteDesktopAdaptation = lcarsAdaptation,
            )

            val menuBar = LookResolver.resolveDesktopMenuBarChrome(look.desktopAdaptation)
            val taskbar = LookResolver.resolveDesktopTaskbarChrome(look.desktopAdaptation)
            val cameraHud = LookResolver.resolveDesktopCameraHudChrome(look.desktopAdaptation)

            assertFalse("${pack.key} menuBar must keep showElbowBar=false", menuBar.showElbowBar)
            assertFalse("${pack.key} taskbar must keep showElbowBar=false", taskbar.showElbowBar)
            assertFalse("${pack.key} cameraHud must keep showElbowBar=false", cameraHud.showElbowBar)
        }
    }

    @Test
    fun sweepTokenMutationsPropagateToAllThreeDesktopResolvers() {
        val customSweep = DesktopSweepTokens(
            elbowWidth = 42.dp,
            titleCapRadius = 12.dp,
            accentBand = DesktopAccentBand.SECONDARY,
            showElbowBar = true,
        )
        val adaptation = LayoutPacks.LCARS.desktopAdaptation.copy(sweep = customSweep)

        val sharpMenu = LookResolver.resolveDesktopMenuBarChrome(adaptation, isSharpBevel = true)
        assertEquals(42.dp, sharpMenu.elbowWidth)
        assertEquals(12.dp, sharpMenu.titleCapRadius)
        assertEquals(RectangleShape, sharpMenu.titleCapShape)
        assertEquals(DesktopAccentBand.SECONDARY, sharpMenu.accentBand)
        assertTrue(sharpMenu.showElbowBar)

        val chamferTaskbar = LookResolver.resolveDesktopTaskbarChrome(adaptation, isChamfer = true)
        assertEquals(42.dp, chamferTaskbar.elbowWidth)
        assertEquals(12.dp, chamferTaskbar.titleCapRadius)
        assertEquals(CutCornerShape(12.dp), chamferTaskbar.titleCapShape)
        assertEquals(DesktopAccentBand.SECONDARY, chamferTaskbar.accentBand)
        assertTrue(chamferTaskbar.showElbowBar)

        val roundedHud = LookResolver.resolveDesktopCameraHudChrome(adaptation)
        assertEquals(42.dp, roundedHud.elbowWidth)
        assertEquals(12.dp, roundedHud.titleCapRadius)
        assertEquals(RoundedCornerShape(12.dp), roundedHud.titleCapShape)
        assertEquals(DesktopAccentBand.SECONDARY, roundedHud.accentBand)
        assertTrue(roundedHud.showElbowBar)
    }

    @Test
    fun compactSweepGeometryTokensMatchStandardDefaultsAndScaleMonotonically() {
        val compact = LookResolver.lcarsTokensFor(LayoutPacks.LCARS.copy(densityProfile = DensityProfile.COMPACT))
        val standard = LookResolver.lcarsTokensFor(LayoutPacks.LCARS.copy(densityProfile = DensityProfile.STANDARD))
        val comfortable = LookResolver.lcarsTokensFor(LayoutPacks.LCARS.copy(densityProfile = DensityProfile.COMFORTABLE))

        assertEquals(20.dp, standard.compactSweepAccentBlockWidth)
        assertEquals(14.dp, standard.compactSweepEndCapWidth)
        assertTrue(compact.compactSweepAccentBlockWidth < standard.compactSweepAccentBlockWidth)
        assertTrue(standard.compactSweepAccentBlockWidth < comfortable.compactSweepAccentBlockWidth)
        assertTrue(compact.compactSweepEndCapWidth < standard.compactSweepEndCapWidth)
        assertTrue(standard.compactSweepEndCapWidth < comfortable.compactSweepEndCapWidth)
    }

    @Test
    fun zeroCornerSharpPacksNormalizeAllDesktopRadiiToZeroAndPreserveElevatedShadows() {
        val palette = Palettes.byKey("bauhaus")
        val canonicalSwiss = CanonicalLayoutPacks.SWISS
        val cs = buildLinkpointColorScheme(palette, canonicalSwiss)
        val extra = buildLinkpointExtraColors(palette, canonicalSwiss, cs)
        val look = LookResolver.resolve(
            layout = canonicalSwiss,
            colorScheme = cs,
            extra = extra,
            paletteEffects = palette.effects,
            paletteDesktopAdaptation = palette.desktopAdaptation,
        )

        val da = look.desktopAdaptation
        assertEquals(DesktopCornerStyle.SHARP, da.windowChrome.cornerStyle)
        assertEquals(0.dp, da.windowChrome.panelRadius)
        assertEquals(0.dp, da.windowChrome.controlRadius)
        assertEquals(0.dp, da.menuBar.dropdownRadius)
        assertEquals(0.dp, da.taskbar.buttonRadius)
        assertEquals(0.dp, da.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, da.cameraHud.panelRadius)
        assertEquals(0.dp, da.cameraHud.buttonRadius)
        assertEquals(0.dp, da.sweep.titleCapRadius)

        val menuBar = LookResolver.resolveDesktopMenuBarChrome(da)
        assertEquals(RectangleShape, menuBar.controlShape)
        assertEquals(RectangleShape, menuBar.dropdownShape)
        assertEquals(RectangleShape, menuBar.titleCapShape)
        assertTrue(
            "Swiss Grid menu bar dropdown should retain elevated shadow when flatOverlayChrome=false",
            menuBar.dropdownShadowElevation > 0.dp,
        )

        val taskbar = LookResolver.resolveDesktopTaskbarChrome(da)
        assertEquals(RectangleShape, taskbar.buttonShape)
        assertEquals(RectangleShape, taskbar.quickChatShape)
        assertEquals(RectangleShape, taskbar.titleCapShape)

        val cameraHud = LookResolver.resolveDesktopCameraHudChrome(da)
        assertEquals(RectangleShape, cameraHud.panelShape)
        assertEquals(RectangleShape, cameraHud.buttonShape)
        assertEquals(RectangleShape, cameraHud.titleCapShape)
        assertTrue(
            "Swiss Grid camera HUD should retain elevated shadow when flatOverlayChrome=false",
            cameraHud.shadowElevation > 0.dp,
        )
    }

    @Test
    fun cameraHudButtonShapeCollapsesForSwissAndPreservesChamferMicroRadiusAndRoundedPacks() {
        assertEquals(RoundedCornerShape(0.dp), LayoutPacks.SWISS.cameraHudButtonShape())
        assertEquals(
            RoundedCornerShape(0.dp),
            LayoutPacks.SWISS.cameraHudButtonShape(DesktopAdaptation.DEFAULT.cameraHud),
        )

        val palette = Palettes.byKey("cyberv")
        for (pack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE, LayoutPacks.PIP_BOY, LayoutPacks.TERMINAL, LayoutPacks.POLISHED)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            if (pack == LayoutPacks.CYBERPUNK) {
                assertEquals(
                    "cyberpunk must align windowChrome.panelRadius with canonical 0dp corners",
                    0.dp,
                    look.desktopAdaptation.windowChrome.panelRadius,
                )
                assertEquals(
                    "cyberpunk must align cameraHud.buttonRadius with canonical 0dp corners",
                    0.dp,
                    look.desktopAdaptation.cameraHud.buttonRadius,
                )
            } else {
                assertTrue(
                    "${pack.key} must preserve non-zero windowChrome.panelRadius",
                    look.desktopAdaptation.windowChrome.panelRadius > 0.dp,
                )
                assertTrue(
                    "${pack.key} must preserve non-zero cameraHud.buttonRadius",
                    look.desktopAdaptation.cameraHud.buttonRadius > 0.dp,
                )
            }
        }
        assertEquals(
            cyberpunkChamferShape(2.dp),
            LayoutPacks.CYBERPUNK.cameraHudButtonShape(LayoutPacks.CYBERPUNK.desktopAdaptation.cameraHud),
        )
        assertEquals(
            CutCornerShape(4.dp),
            LayoutPacks.STARGATE.cameraHudButtonShape(LayoutPacks.STARGATE.desktopAdaptation.cameraHud),
        )
    }
}
