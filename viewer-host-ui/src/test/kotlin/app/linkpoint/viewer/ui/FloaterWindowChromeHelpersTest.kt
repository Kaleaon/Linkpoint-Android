package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure JVM unit tests for [FloaterWindowChromeHelpers] titlebar formatting and width budgets.
 */
class FloaterWindowChromeHelpersTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveFloaterTitleTextStyleAppliesLightWeightForMetroAndPreservesEditorialAndMonospace() {
        val palette = Palettes.ALL.first()
        val baseStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)

        val metroCs = buildLinkpointColorScheme(palette, LayoutPacks.METRO)
        val metroExtra = buildLinkpointExtraColors(palette, LayoutPacks.METRO, metroCs)
        val metroLook = LookResolver.resolve(LayoutPacks.METRO, metroCs, metroExtra)
        val metroChrome = metroLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val metroTitleStyle = resolveFloaterTitleTextStyle(metroChrome, metroLook, baseStyle)
        assertEquals(FontWeight.Light, metroTitleStyle.fontWeight)
        assertEquals(metroChrome.titleLetterSpacingEm.em, metroTitleStyle.letterSpacing)

        val pressCs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS, pressCs)
        val pressLook = LookResolver.resolve(LayoutPacks.PRESS, pressCs, pressExtra)
        val pressChrome = pressLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val pressTitleStyle = resolveFloaterTitleTextStyle(pressChrome, pressLook, baseStyle)
        assertEquals(pressLook.bodyFontFamily, pressTitleStyle.fontFamily)
        assertEquals(FontWeight.SemiBold, pressTitleStyle.fontWeight)
        assertEquals((-0.25f).sp, pressTitleStyle.letterSpacing)

        val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
        val terminalExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, terminalCs)
        val terminalLook = LookResolver.resolve(LayoutPacks.TERMINAL, terminalCs, terminalExtra)
        val terminalChrome = terminalLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val terminalTitleStyle = resolveFloaterTitleTextStyle(terminalChrome, terminalLook, baseStyle)
        assertEquals(terminalLook.monoFontFamily, terminalTitleStyle.fontFamily)
        assertEquals(FontWeight.SemiBold, terminalTitleStyle.fontWeight)

        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, brutalistCs)
        val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra)
        val brutalistChrome = brutalistLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val brutalistTitleStyle = resolveFloaterTitleTextStyle(brutalistChrome, brutalistLook, baseStyle)
        assertEquals(FontWeight.SemiBold, brutalistTitleStyle.fontWeight)
    }

    @Test
    fun resolveFloaterDisplayTitleAppliesResolvedCasingWhilePreservingTerminalBar() {
        val palette = Palettes.ALL.first()

        val metroCs = buildLinkpointColorScheme(palette, LayoutPacks.METRO)
        val metroChrome = LookResolver.resolve(
            LayoutPacks.METRO,
            metroCs,
            buildLinkpointExtraColors(palette, LayoutPacks.METRO, metroCs),
        ).resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals("inventory", resolveFloaterDisplayTitle("Inventory", metroChrome))

        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistChrome = LookResolver.resolve(
            LayoutPacks.BRUTALIST,
            brutalistCs,
            buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, brutalistCs),
        ).resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals("INVENTORY", resolveFloaterDisplayTitle("Inventory", brutalistChrome))

        val terminalCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL)
        val terminalChrome = LookResolver.resolve(
            LayoutPacks.TERMINAL,
            terminalCs,
            buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, terminalCs),
        ).resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals("RADAR", resolveFloaterDisplayTitle("Radar", terminalChrome))

        val polishedCs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedChrome = LookResolver.resolve(
            LayoutPacks.POLISHED,
            polishedCs,
            buildLinkpointExtraColors(palette, LayoutPacks.POLISHED, polishedCs),
        ).resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals("Inventory", resolveFloaterDisplayTitle("Inventory", polishedChrome))
    }

    @Test
    fun resolveEffectiveShadedFloaterOuterHeightDpPreservesSingleRowAndAddsFallbackOrMeasuredWrappedRow() {
        val padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)

        // Single-row shaded clamping height is unchanged when not wrapping.
        assertEquals(
            48.dp,
            resolveEffectiveShadedFloaterOuterHeightDp(
                singleRowOuterHeightDp = 48.dp,
                wrapExtraActionToSecondRow = false,
                measuredWrappedExtraActionRowHeightDp = 56.dp,
                minTouchTarget = 48.dp,
                titleBarPadding = padding,
            ),
        )

        // Before first layout measurement completes, adds safe minimum fallback (minTouchTarget + vertical padding).
        assertEquals(
            48.dp + 48.dp + 8.dp,
            resolveEffectiveShadedFloaterOuterHeightDp(
                singleRowOuterHeightDp = 48.dp,
                wrapExtraActionToSecondRow = true,
                measuredWrappedExtraActionRowHeightDp = null,
                minTouchTarget = 48.dp,
                titleBarPadding = padding,
            ),
        )

        // Once measured, adds the exact rendered height of the wrapped row.
        assertEquals(
            56.dp + 60.dp,
            resolveEffectiveShadedFloaterOuterHeightDp(
                singleRowOuterHeightDp = 56.dp,
                wrapExtraActionToSecondRow = true,
                measuredWrappedExtraActionRowHeightDp = 60.dp,
                minTouchTarget = 48.dp,
                titleBarPadding = padding,
            ),
        )
    }

    @Test
    fun shouldWrapFloaterExtraActionToSecondRow_budgetsOrbitalBeaconForExpandedAndShadedFloaters() {
        val orbitalPalette = Palettes.byKey("liquid_glass_dark")
        val orbitalCs = buildLinkpointColorScheme(orbitalPalette, LayoutPacks.ORBITAL)
        val orbitalLook = LookResolver.resolve(
            layout = LayoutPacks.ORBITAL,
            colorScheme = orbitalCs,
            extra = buildLinkpointExtraColors(orbitalPalette, LayoutPacks.ORBITAL, orbitalCs),
        )
        val minTouchTarget = orbitalLook.densityTokens.minTouchTarget
        val orbitalExpanded = orbitalLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val orbitalShaded = orbitalLook.resolveFloaterChrome(isActive = true, isShaded = true)
        val beaconReservationDp = ORBITAL_BEACON_DIAMETER.value.toInt()

        // Expanded Orbital with 48dp extra action: wraps across 216dp..222dp, fits at 223dp.
        val expandedCompactBaseline = (180..320).first { width ->
            !shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = width.dp,
                chrome = orbitalExpanded.copy(isOrbitalHudChrome = false),
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = 48.dp,
                measuredElbowBadgeWidth = null,
            )
        }
        val expandedCompactOrbital = (180..320).first { width ->
            !shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = width.dp,
                chrome = orbitalExpanded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = 48.dp,
                measuredElbowBadgeWidth = null,
            )
        }
        assertEquals(
            "Expanded Orbital 48dp action wrap threshold must reserve ORBITAL_BEACON_DIAMETER (${beaconReservationDp}dp)",
            expandedCompactBaseline + beaconReservationDp,
            expandedCompactOrbital,
        )
        for (width in LayoutPackStateController.MIN_FLOATER_WIDTH_DP..222) {
            assertTrue(
                "Expanded Orbital floater with 48dp action must wrap at ${width}dp",
                shouldWrapFloaterExtraActionToSecondRow(
                    floaterWidthDp = width.dp,
                    chrome = orbitalExpanded,
                    minTouchTarget = minTouchTarget,
                    useTrafficLightControls = false,
                    canClose = true,
                    extraActionWidth = 48.dp,
                    measuredElbowBadgeWidth = null,
                ),
            )
        }
        assertFalse(
            "Expanded Orbital floater with 48dp action must fit at 223dp",
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 223.dp,
                chrome = orbitalExpanded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = 48.dp,
                measuredElbowBadgeWidth = null,
            ),
        )

        // Expanded Orbital with 112dp extra action: wraps across 279dp..286dp, fits at 287dp.
        val expandedDefaultBaseline = (200..360).first { width ->
            !shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = width.dp,
                chrome = orbitalExpanded.copy(isOrbitalHudChrome = false),
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            )
        }
        val expandedDefaultOrbital = (200..360).first { width ->
            !shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = width.dp,
                chrome = orbitalExpanded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            )
        }
        assertEquals(
            "Expanded Orbital 112dp action wrap threshold must reserve ORBITAL_BEACON_DIAMETER (${beaconReservationDp}dp)",
            expandedDefaultBaseline + beaconReservationDp,
            expandedDefaultOrbital,
        )
        assertTrue(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 279.dp,
                chrome = orbitalExpanded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )
        assertTrue(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 286.dp,
                chrome = orbitalExpanded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )
        assertFalse(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 287.dp,
                chrome = orbitalExpanded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )

        // Shaded Orbital with 112dp extra action: wraps across 267dp..274dp, fits at 275dp.
        val shadedDefaultBaseline = (200..360).first { width ->
            !shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = width.dp,
                chrome = orbitalShaded.copy(isOrbitalHudChrome = false),
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            )
        }
        val shadedDefaultOrbital = (200..360).first { width ->
            !shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = width.dp,
                chrome = orbitalShaded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            )
        }
        assertEquals(
            "Shaded Orbital 112dp action wrap threshold must reserve ORBITAL_BEACON_DIAMETER (${beaconReservationDp}dp)",
            shadedDefaultBaseline + beaconReservationDp,
            shadedDefaultOrbital,
        )
        assertTrue(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 267.dp,
                chrome = orbitalShaded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )
        assertTrue(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 274.dp,
                chrome = orbitalShaded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )
        assertFalse(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 275.dp,
                chrome = orbitalShaded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )

        // Floaters without an extra action never wrap even at MIN_FLOATER_WIDTH_DP.
        assertFalse(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = LayoutPackStateController.MIN_FLOATER_WIDTH_DP.dp,
                chrome = orbitalExpanded,
                minTouchTarget = minTouchTarget,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = 0.dp,
                measuredElbowBadgeWidth = null,
            ),
        )
    }

    @Test
    fun shouldWrapFloaterExtraActionToSecondRow_budgetsStargateChevronBadgeAndPreservesNonDecoratedBaseline() {
        val stargatePalette = Palettes.byKey("sgc_slate")
        val stargateCs = buildLinkpointColorScheme(stargatePalette, LayoutPacks.STARGATE)
        val stargateLook = LookResolver.resolve(
            layout = LayoutPacks.STARGATE,
            colorScheme = stargateCs,
            extra = buildLinkpointExtraColors(stargatePalette, LayoutPacks.STARGATE, stargateCs),
        )
        val stargateChrome = stargateLook.resolveFloaterChrome(isActive = true, isShaded = false)
        assertEquals(DesktopHeaderStyle.STARGATE_TACTICAL, stargateChrome.headerStyle)

        val stargateMinTouch = stargateLook.densityTokens.minTouchTarget
        val badgeReservationDp = STARGATE_CHEVRON_BADGE_WIDTH.value.toInt()
        val stargateBaseline = (200..360).first { width ->
            !shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = width.dp,
                chrome = stargateChrome.copy(headerStyle = DesktopHeaderStyle.FLAT),
                minTouchTarget = stargateMinTouch,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            )
        }
        val stargateBoundary = (200..360).first { width ->
            !shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = width.dp,
                chrome = stargateChrome,
                minTouchTarget = stargateMinTouch,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            )
        }
        assertEquals(
            "Stargate 112dp action wrap threshold must reserve STARGATE_CHEVRON_BADGE_WIDTH (${badgeReservationDp}dp)",
            stargateBaseline + badgeReservationDp,
            stargateBoundary,
        )
        assertTrue(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 267.dp,
                chrome = stargateChrome,
                minTouchTarget = stargateMinTouch,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )
        assertTrue(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 282.dp,
                chrome = stargateChrome,
                minTouchTarget = stargateMinTouch,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )
        assertFalse(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 283.dp,
                chrome = stargateChrome,
                minTouchTarget = stargateMinTouch,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )

        // Non-decorated packs (e.g. Polished) reserve 0dp leading chrome and keep baseline wrap thresholds.
        val polishedPalette = Palettes.byKey("ink")
        val polishedCs = buildLinkpointColorScheme(polishedPalette, LayoutPacks.POLISHED)
        val polishedLook = LookResolver.resolve(
            layout = LayoutPacks.POLISHED,
            colorScheme = polishedCs,
            extra = buildLinkpointExtraColors(polishedPalette, LayoutPacks.POLISHED, polishedCs),
        )
        val polishedChrome = polishedLook.resolveFloaterChrome(isActive = true, isShaded = false)
        assertFalse(polishedChrome.isOrbitalHudChrome)
        assertNotEquals(DesktopHeaderStyle.STARGATE_TACTICAL, polishedChrome.headerStyle)

        val polishedMinTouch = polishedLook.densityTokens.minTouchTarget
        assertTrue(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 266.dp,
                chrome = polishedChrome,
                minTouchTarget = polishedMinTouch,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )
        assertFalse(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = 267.dp,
                chrome = polishedChrome,
                minTouchTarget = polishedMinTouch,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp,
                measuredElbowBadgeWidth = null,
            ),
        )
        assertFalse(
            shouldWrapFloaterExtraActionToSecondRow(
                floaterWidthDp = LayoutPackStateController.MIN_FLOATER_WIDTH_DP.dp,
                chrome = polishedChrome,
                minTouchTarget = polishedMinTouch,
                useTrafficLightControls = false,
                canClose = true,
                extraActionWidth = 0.dp,
                measuredElbowBadgeWidth = null,
            ),
        )
    }

    @Test
    fun shouldCollapseFloaterCaptionActions_reservesOrbitalBeaconAndStargateBadgeViaSharedBudget() {
        val orbitalPalette = Palettes.byKey("liquid_glass_dark")
        val orbitalCs = buildLinkpointColorScheme(orbitalPalette, LayoutPacks.ORBITAL)
        val orbitalLook = LookResolver.resolve(
            layout = LayoutPacks.ORBITAL,
            colorScheme = orbitalCs,
            extra = buildLinkpointExtraColors(orbitalPalette, LayoutPacks.ORBITAL, orbitalCs),
        )
        val orbitalChrome = orbitalLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val orbitalBaseline = (180..420).first { width ->
            !shouldCollapseFloaterCaptionActions(
                floaterWidthDp = width.dp,
                chrome = orbitalChrome.copy(isOrbitalHudChrome = false),
                minTouchTarget = orbitalLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = orbitalLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            )
        }
        val orbitalActual = (180..440).first { width ->
            !shouldCollapseFloaterCaptionActions(
                floaterWidthDp = width.dp,
                chrome = orbitalChrome,
                minTouchTarget = orbitalLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = orbitalLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            )
        }
        assertEquals(
            orbitalBaseline + (ORBITAL_BEACON_DIAMETER + orbitalChrome.titleBarGap).value.toInt(),
            orbitalActual,
        )

        val stargatePalette = Palettes.byKey("sgc_slate")
        val stargateCs = buildLinkpointColorScheme(stargatePalette, LayoutPacks.STARGATE)
        val stargateLook = LookResolver.resolve(
            layout = LayoutPacks.STARGATE,
            colorScheme = stargateCs,
            extra = buildLinkpointExtraColors(stargatePalette, LayoutPacks.STARGATE, stargateCs),
        )
        val stargateChrome = stargateLook.resolveFloaterChrome(isActive = true, isShaded = false)
        val stargateBaseline = (180..420).first { width ->
            !shouldCollapseFloaterCaptionActions(
                floaterWidthDp = width.dp,
                chrome = stargateChrome.copy(headerStyle = DesktopHeaderStyle.FLAT),
                minTouchTarget = stargateLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = stargateLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            )
        }
        val stargateActual = (180..440).first { width ->
            !shouldCollapseFloaterCaptionActions(
                floaterWidthDp = width.dp,
                chrome = stargateChrome,
                minTouchTarget = stargateLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = stargateLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            )
        }
        assertEquals(
            stargateBaseline + (STARGATE_CHEVRON_BADGE_WIDTH + stargateChrome.titleBarGap).value.toInt(),
            stargateActual,
        )
    }
}
