package app.linkpoint.viewer.theme

import androidx.compose.ui.text.font.FontWeight
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure JVM unit tests verifying unified desktop chrome typography resolution across
 * [resolveFloaterChromeInternal] and [LookResolver.resolveDesktopTaskbarChrome] for all 21
 * canonical [LayoutPacks.ALL] packs.
 */
class DesktopChromeTypographyResolverTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun metroFloaterChromeResolvesLowercaseCasingAndLightTitleWeight() {
        val palette = Palettes.byKey("metro_cyan")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.METRO)

        for (isActive in listOf(true, false)) {
            for (isShaded in listOf(true, false)) {
                val chrome = resolveFloaterChromeInternal(
                    layout = LayoutPacks.METRO,
                    colorScheme = cs,
                    isActive = isActive,
                    isShaded = isShaded,
                )
                assertEquals(
                    "Metro floater (active=$isActive, shaded=$isShaded) must resolve LOWERCASE title casing",
                    ScreenHeaderCasing.LOWERCASE,
                    chrome.titleCasing,
                )
                assertEquals(
                    "Metro floater (active=$isActive, shaded=$isShaded) must resolve FontWeight.Light title weight",
                    FontWeight.Light,
                    chrome.titleFontWeight,
                )
            }
        }
    }

    @Test
    fun nonMetroFloaterChromeRetainsSemiBoldWeightAndCanonicalTitleCasingAcrossAll21Packs() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val chrome = resolveFloaterChromeInternal(
                layout = pack,
                colorScheme = cs,
                isActive = true,
                isShaded = false,
            )
            assertEquals(
                "${pack.key} titleCasing must match resolveHeadStyleTitleCasing",
                resolveHeadStyleTitleCasing(pack),
                chrome.titleCasing,
            )
            val expectedWeight = if (pack.key == LayoutPacks.METRO.key) FontWeight.Light else FontWeight.SemiBold
            assertEquals(
                "${pack.key} titleFontWeight mismatch",
                expectedWeight,
                chrome.titleFontWeight,
            )
        }

        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistChrome = resolveFloaterChromeInternal(
            layout = LayoutPacks.BRUTALIST,
            colorScheme = brutalistCs,
            isActive = true,
            isShaded = false,
        )
        assertEquals(ScreenHeaderCasing.UPPERCASE, brutalistChrome.titleCasing)
        assertEquals(FontWeight.SemiBold, brutalistChrome.titleFontWeight)

        val polishedCs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedChrome = resolveFloaterChromeInternal(
            layout = LayoutPacks.POLISHED,
            colorScheme = polishedCs,
            isActive = true,
            isShaded = false,
        )
        assertEquals(ScreenHeaderCasing.NONE, polishedChrome.titleCasing)
        assertEquals(FontWeight.SemiBold, polishedChrome.titleFontWeight)
    }

    @Test
    fun metroTaskbarChromeResolvesLowercaseSansSerifAndBoldLightWeights() {
        val withLayout = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = LayoutPacks.METRO.desktopAdaptation,
            layout = LayoutPacks.METRO,
        )
        assertEquals(DesktopTextTransform.LOWERCASE, withLayout.labelTextTransform)
        assertFalse(withLayout.useMonospaceDockLabels)
        assertEquals(FontWeight.Bold, withLayout.activeLabelFontWeight)
        assertEquals(FontWeight.Light, withLayout.inactiveLabelFontWeight)

        val fromAdaptationOnly = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = LayoutPacks.METRO.desktopAdaptation,
        )
        assertEquals(DesktopTextTransform.LOWERCASE, fromAdaptationOnly.labelTextTransform)
        assertFalse(fromAdaptationOnly.useMonospaceDockLabels)
        assertEquals(FontWeight.Bold, fromAdaptationOnly.activeLabelFontWeight)
        assertEquals(FontWeight.Light, fromAdaptationOnly.inactiveLabelFontWeight)
    }

    @Test
    fun nonMetroTaskbarChromePreservesExistingDefaultsAcrossAllOther20Packs() {
        for (pack in LayoutPacks.ALL) {
            if (pack.key == LayoutPacks.METRO.key) continue
            val taskbar = LookResolver.resolveDesktopTaskbarChrome(
                desktopAdaptation = pack.desktopAdaptation,
                layout = pack,
            )
            assertEquals(
                "${pack.key} taskbar must keep DesktopTextTransform.NONE",
                DesktopTextTransform.NONE,
                taskbar.labelTextTransform,
            )
            assertTrue(
                "${pack.key} taskbar must keep useMonospaceDockLabels = true",
                taskbar.useMonospaceDockLabels,
            )
            assertEquals(
                "${pack.key} taskbar must keep FontWeight.SemiBold active weight",
                FontWeight.SemiBold,
                taskbar.activeLabelFontWeight,
            )
            assertEquals(
                "${pack.key} taskbar must keep FontWeight.Normal inactive weight",
                FontWeight.Normal,
                taskbar.inactiveLabelFontWeight,
            )
        }
    }

    @Test
    fun nonMetroPackWithLowercasePaletteAdaptationDoesNotInheritMetroTaskbarTypography() {
        val metroAdaptation = LayoutPacks.METRO.desktopAdaptation
        val brutalistWithMetroAdaptation = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = metroAdaptation,
            layout = LayoutPacks.BRUTALIST,
        )
        assertEquals(DesktopTextTransform.NONE, brutalistWithMetroAdaptation.labelTextTransform)
        assertTrue(brutalistWithMetroAdaptation.useMonospaceDockLabels)
        assertEquals(FontWeight.SemiBold, brutalistWithMetroAdaptation.activeLabelFontWeight)
        assertEquals(FontWeight.Normal, brutalistWithMetroAdaptation.inactiveLabelFontWeight)
    }

    @Test
    fun pipBoyDesktopChromeResolvesTelemetryRuleFlagExclusivelyForPipBoyAcrossAll21Packs() {
        val pipBoyMenuWithLayout = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = LayoutPacks.PIP_BOY.desktopAdaptation,
            layout = LayoutPacks.PIP_BOY,
        )
        val pipBoyTaskbarWithLayout = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = LayoutPacks.PIP_BOY.desktopAdaptation,
            layout = LayoutPacks.PIP_BOY,
        )
        assertTrue(pipBoyMenuWithLayout.showPipBoyTelemetryRule)
        assertTrue(pipBoyTaskbarWithLayout.showPipBoyTelemetryRule)

        val pipBoyMenuFromAdaptation = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = LayoutPacks.PIP_BOY.desktopAdaptation,
        )
        val pipBoyTaskbarFromAdaptation = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = LayoutPacks.PIP_BOY.desktopAdaptation,
        )
        assertTrue(pipBoyMenuFromAdaptation.showPipBoyTelemetryRule)
        assertTrue(pipBoyTaskbarFromAdaptation.showPipBoyTelemetryRule)

        // Paired with a non-Pip-Boy palette adaptation, layout = PIP_BOY still activates Pip-Boy telemetry rules.
        val pipBoyWithDefaultAdaptationMenu = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = LayoutPacks.DEFAULT.desktopAdaptation,
            layout = LayoutPacks.PIP_BOY,
        )
        val pipBoyWithDefaultAdaptationTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = LayoutPacks.DEFAULT.desktopAdaptation,
            layout = LayoutPacks.PIP_BOY,
        )
        assertTrue(pipBoyWithDefaultAdaptationMenu.showPipBoyTelemetryRule)
        assertTrue(pipBoyWithDefaultAdaptationTaskbar.showPipBoyTelemetryRule)

        for (pack in LayoutPacks.ALL) {
            if (pack.key == LayoutPacks.PIP_BOY.key) continue
            val menu = LookResolver.resolveDesktopMenuBarChrome(
                desktopAdaptation = pack.desktopAdaptation,
                layout = pack,
            )
            val taskbar = LookResolver.resolveDesktopTaskbarChrome(
                desktopAdaptation = pack.desktopAdaptation,
                layout = pack,
            )
            assertFalse(
                "${pack.key} menu bar must not set showPipBoyTelemetryRule",
                menu.showPipBoyTelemetryRule,
            )
            assertFalse(
                "${pack.key} taskbar must not set showPipBoyTelemetryRule",
                taskbar.showPipBoyTelemetryRule,
            )
            val menuWithoutLayout = LookResolver.resolveDesktopMenuBarChrome(
                desktopAdaptation = pack.desktopAdaptation,
            )
            val taskbarWithoutLayout = LookResolver.resolveDesktopTaskbarChrome(
                desktopAdaptation = pack.desktopAdaptation,
            )
            assertFalse(
                "${pack.key} adaptation-only menu bar must not set showPipBoyTelemetryRule",
                menuWithoutLayout.showPipBoyTelemetryRule,
            )
            assertFalse(
                "${pack.key} adaptation-only taskbar must not set showPipBoyTelemetryRule",
                taskbarWithoutLayout.showPipBoyTelemetryRule,
            )
        }
    }
}
