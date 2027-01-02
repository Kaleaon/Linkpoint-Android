package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Verifies [resolveDesktopTaskbarControlBorderColors] phosphor border seeding for
 * [ChromeProfile.TERMINAL_CRT] across inactive and minimized states in standard and High Contrast
 * modes, while preserving existing [ChromeProfile.STANDARD] and [ChromeProfile.BRUTALIST] behavior.
 */
class DesktopTaskbarTerminalBorderColorsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun terminalCrtSeedsInactiveAndMinimizedTaskbarBordersFromOpaquePrimaryAcrossAllPalettes() {
        val terminalPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        for (pack in terminalPacks) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val chromeFloor = ColorContrast.chromeFloor(highContrast)
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)

                    val backdrop = resolveDesktopTaskbarBackdropColor(
                        colorScheme = cs,
                        surfaceTreatment = look.surfaceTreatment,
                        isSharpBevel = LookResolver.isSharpBevel(pack),
                    )
                    val cases = listOf(
                        Triple("inactive_open", cs.surfaceContainerHigh, false),
                        Triple("minimized", cs.surfaceContainerLow, true),
                    )
                    for ((label, container, isMinimized) in cases) {
                        val resolved = resolveDesktopTaskbarControlBorderColors(
                            colorScheme = cs,
                            containerColor = container,
                            taskbarBackdrop = backdrop,
                            isActive = false,
                            isMinimized = isMinimized,
                            highContrast = highContrast,
                            chromeProfile = look.chromeProfile,
                        )
                        assertEquals(
                            "${pack.key}/${palette.key} $label (hc=$highContrast) border must be opaque",
                            1f,
                            resolved.borderColor.alpha,
                            0.0001f,
                        )
                        val expectedBorder = ColorContrast.ensureMinContrastAgainstBoth(
                            fg = cs.primary.copy(alpha = 1f),
                            bg1 = resolved.containerColor.copy(alpha = 1f),
                            bg2 = backdrop.copy(alpha = 1f),
                            minRatio = chromeFloor,
                        )
                        assertEquals(
                            "${pack.key}/${palette.key} $label (hc=$highContrast) must seed border from opaque primary",
                            expectedBorder,
                            resolved.borderColor,
                        )
                        val vsContainer = ColorContrast.contrastRatio(resolved.borderColor, resolved.containerColor)
                        val vsBackdrop = ColorContrast.contrastRatio(resolved.borderColor, backdrop)
                        assertTrue(
                            "${pack.key}/${palette.key} $label (hc=$highContrast) contrast vs container $vsContainer < $chromeFloor",
                            vsContainer >= chromeFloor - 0.01,
                        )
                        assertTrue(
                            "${pack.key}/${palette.key} $label (hc=$highContrast) contrast vs backdrop $vsBackdrop < $chromeFloor",
                            vsBackdrop >= chromeFloor - 0.01,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun terminalCrtInactiveAndMinimizedBordersDifferFromNeutralStandardProfileOnInkPalette() {
        val ink = Palettes.byKey("ink")
        for (highContrast in listOf(false, true)) {
            val cs = buildLinkpointColorScheme(ink, LayoutPacks.TERMINAL, highContrast = highContrast)
            val backdrop = cs.surfaceContainer

            val terminalInactive = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.surfaceContainerHigh,
                taskbarBackdrop = backdrop,
                isActive = false,
                isMinimized = false,
                highContrast = highContrast,
                chromeProfile = ChromeProfile.TERMINAL_CRT,
            )
            val standardInactive = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.surfaceContainerHigh,
                taskbarBackdrop = backdrop,
                isActive = false,
                isMinimized = false,
                highContrast = highContrast,
            )
            assertNotEquals(
                "TERMINAL_CRT inactive taskbar border must be phosphor-seeded rather than neutral outlineVariant (hc=$highContrast)",
                standardInactive.borderColor,
                terminalInactive.borderColor,
            )

            val terminalMinimized = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
                taskbarBackdrop = backdrop,
                isActive = false,
                isMinimized = true,
                highContrast = highContrast,
                chromeProfile = ChromeProfile.TERMINAL_CRT,
            )
            val standardMinimized = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
                taskbarBackdrop = backdrop,
                isActive = false,
                isMinimized = true,
                highContrast = highContrast,
            )
            assertNotEquals(
                "TERMINAL_CRT minimized taskbar border must be phosphor-seeded rather than neutral composited outlineVariant (hc=$highContrast)",
                standardMinimized.borderColor,
                terminalMinimized.borderColor,
            )
        }
    }

    @Test
    fun defaultAndBrutalistProfilesPreserveExistingOutlineVariantSeeding() {
        val ink = Palettes.byKey("ink")
        val cs = buildLinkpointColorScheme(ink, LayoutPacks.BRUTALIST, highContrast = false)
        val backdrop = cs.surfaceContainer

        for (isMinimized in listOf(false, true)) {
            val container = if (isMinimized) cs.surfaceContainerLow else cs.surfaceContainerHigh
            val omittedProfile = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = container,
                taskbarBackdrop = backdrop,
                isActive = false,
                isMinimized = isMinimized,
                highContrast = false,
            )
            val explicitStandard = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = container,
                taskbarBackdrop = backdrop,
                isActive = false,
                isMinimized = isMinimized,
                highContrast = false,
                chromeProfile = ChromeProfile.STANDARD,
            )
            val explicitBrutalist = resolveDesktopTaskbarControlBorderColors(
                colorScheme = cs,
                containerColor = container,
                taskbarBackdrop = backdrop,
                isActive = false,
                isMinimized = isMinimized,
                highContrast = false,
                chromeProfile = ChromeProfile.BRUTALIST,
            )
            assertEquals(omittedProfile, explicitStandard)
            assertEquals(omittedProfile, explicitBrutalist)
            assertTrue(omittedProfile.borderColor.alpha == 1f)
            assertEquals(1.dp, resolveDesktopTaskbarControlBorderWidth(LookResolver.resolve(LayoutPacks.BRUTALIST, cs, buildLinkpointExtraColors(ink, LayoutPacks.BRUTALIST, cs)), isActive = false))
        }
    }
}
