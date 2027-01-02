package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.resolveTerminalBarHeaderRuleStrokeWidth
import app.linkpoint.viewer.ui.shouldCollapseFloaterCaptionActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class FloaterTitleBarPaddingAndFocusShapeTest {

    private val palette = Palettes.byKey("ink")

    private fun resolveChrome(
        layout: LayoutPack,
        isShaded: Boolean,
        isActive: Boolean = true,
        highContrast: Boolean = false,
    ): ResolvedFloaterChrome {
        val colorScheme = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
        return resolveFloaterChromeInternal(
            layout = layout,
            colorScheme = colorScheme,
            isActive = isActive,
            isShaded = isShaded,
            highContrast = highContrast,
        )
    }

    private fun title2xChordInsetDp(radiusDp: Float): Float {
        val y = 4f
        if (radiusDp <= y) return 0f
        return radiusDp - sqrt((2f * radiusDp * y) - (y * y))
    }

    @Test
    fun largeRadiusRoundedPacksResolveRadiusAwareTitleBarPaddingClearing2xTitleArc() {
        val orbitalExpanded = resolveChrome(LayoutPacks.ORBITAL, isShaded = false)
        assertEquals(RoundedCornerShape(26.dp), orbitalExpanded.shape)
        val orbitalStart = orbitalExpanded.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr)
        val orbitalEnd = orbitalExpanded.titleBarPadding.calculateRightPadding(LayoutDirection.Ltr)
        assertTrue(
            "Orbital HUD expanded start padding must be >= 14dp to clear 26dp corner arc, was $orbitalStart",
            orbitalStart >= 14.dp,
        )
        assertTrue(
            "Orbital HUD expanded start padding ($orbitalStart) must exceed 2.0x title chord inset (${title2xChordInsetDp(26f)}dp)",
            orbitalStart.value > title2xChordInsetDp(26f),
        )
        assertTrue(
            "Orbital HUD expanded end padding must scale above default 5dp, was $orbitalEnd",
            orbitalEnd > 5.dp,
        )

        val orbitalShaded = resolveChrome(LayoutPacks.ORBITAL, isShaded = true)
        assertEquals(RoundedCornerShape(14.dp), orbitalShaded.shape)
        assertEquals(9.dp, orbitalShaded.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(5.dp, orbitalShaded.titleBarPadding.calculateRightPadding(LayoutDirection.Ltr))

        val m3Expanded = resolveChrome(LayoutPacks.M3_EXPRESSIVE, isShaded = false)
        assertEquals(RoundedCornerShape(24.dp), m3Expanded.shape)
        val m3Start = m3Expanded.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr)
        val m3End = m3Expanded.titleBarPadding.calculateRightPadding(LayoutDirection.Ltr)
        assertTrue(
            "M3 Expressive expanded start padding ($m3Start) must exceed 2.0x title chord inset (${title2xChordInsetDp(24f)}dp)",
            m3Start.value > title2xChordInsetDp(24f),
        )
        assertTrue("M3 Expressive expanded end padding must scale above default 5dp, was $m3End", m3End > 5.dp)

        val liquidGlassExpanded = resolveChrome(LayoutPacks.LIQUID_GLASS, isShaded = false)
        assertEquals(RoundedCornerShape(22.dp), liquidGlassExpanded.shape)
        val lgStart = liquidGlassExpanded.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr)
        val lgEnd = liquidGlassExpanded.titleBarPadding.calculateRightPadding(LayoutDirection.Ltr)
        assertTrue(
            "Liquid Glass expanded start padding ($lgStart) must exceed 2.0x title chord inset (${title2xChordInsetDp(22f)}dp)",
            lgStart.value > title2xChordInsetDp(22f),
        )
        assertTrue("Liquid Glass expanded end padding must scale above default 5dp, was $lgEnd", lgEnd > 5.dp)

        val liquidGlassShaded = resolveChrome(LayoutPacks.LIQUID_GLASS, isShaded = true)
        assertEquals(RoundedCornerShape(14.dp), liquidGlassShaded.shape)
        assertEquals(9.dp, liquidGlassShaded.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(5.dp, liquidGlassShaded.titleBarPadding.calculateRightPadding(LayoutDirection.Ltr))
    }

    @Test
    fun sharpBevelEditorialLcarsAndSmallRadiusPacksRetainExistingTitleBarPadding() {
        val lcars = resolveChrome(LayoutPacks.LCARS, isShaded = false)
        assertEquals(0.dp, lcars.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(
            LookResolver.lcarsTokensFor(LayoutPacks.LCARS).sweepDeskTitleBarEndPadding,
            lcars.titleBarPadding.calculateRightPadding(LayoutDirection.Ltr),
        )

        val win95 = resolveChrome(LayoutPacks.WIN95, isShaded = false)
        assertEquals(8.dp, win95.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(3.dp, win95.titleBarPadding.calculateRightPadding(LayoutDirection.Ltr))

        val press = resolveChrome(LayoutPacks.PRESS, isShaded = false)
        assertEquals(10.dp, press.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(6.dp, press.titleBarPadding.calculateRightPadding(LayoutDirection.Ltr))

        val compact = resolveChrome(LayoutPacks.COMPACT, isShaded = false)
        assertEquals(6.dp, compact.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals(4.dp, compact.titleBarPadding.calculateRightPadding(LayoutDirection.Ltr))

        val compactDefaultPacks = listOf(
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.POLISHED,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.PSP_XMB,
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.TERMINAL,
            LayoutPacks.WINAMP,
            LayoutPacks.SWISS,
            LayoutPacks.BRUTALIST,
            LayoutPacks.METRO,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.STARGATE,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.PIP_BOY,
        )
        for (layout in compactDefaultPacks) {
            val chrome = resolveChrome(layout, isShaded = false)
            assertEquals(
                "${layout.key} must retain 9dp start padding",
                9.dp,
                chrome.titleBarPadding.calculateLeftPadding(LayoutDirection.Ltr),
            )
            assertEquals(
                "${layout.key} must retain 5dp end padding",
                5.dp,
                chrome.titleBarPadding.calculateRightPadding(LayoutDirection.Ltr),
            )
        }
    }

    @Test
    fun titleBarFocusShapeMatchesTopCornersWhenExpandedAndFullShapeWhenShadedAcrossAllPacks() {
        val orbitalExpanded = resolveChrome(LayoutPacks.ORBITAL, isShaded = false)
        assertEquals(
            RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            orbitalExpanded.titleBarFocusShape,
        )

        val m3Expanded = resolveChrome(LayoutPacks.M3_EXPRESSIVE, isShaded = false)
        assertEquals(
            RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            m3Expanded.titleBarFocusShape,
        )

        val liquidGlassExpanded = resolveChrome(LayoutPacks.LIQUID_GLASS, isShaded = false)
        assertEquals(
            RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            liquidGlassExpanded.titleBarFocusShape,
        )

        val lcarsExpanded = resolveChrome(LayoutPacks.LCARS, isShaded = false)
        assertEquals(
            RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            lcarsExpanded.titleBarFocusShape,
        )

        val stargateExpanded = resolveChrome(LayoutPacks.STARGATE, isShaded = false)
        assertEquals(
            CutCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            stargateExpanded.titleBarFocusShape,
        )

        val cyberpunkExpanded = resolveChrome(LayoutPacks.CYBERPUNK, isShaded = false)
        assertEquals(
            CutCornerShape(topStart = 0.dp, topEnd = 8.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            cyberpunkExpanded.titleBarFocusShape,
        )

        val pipBoyExpanded = resolveChrome(LayoutPacks.PIP_BOY, isShaded = false)
        assertEquals(DesktopHeaderStyle.TERMINAL_BAR, pipBoyExpanded.headerStyle)
        assertTrue("PIP_BOY expanded must use monospace title", pipBoyExpanded.useMonospaceTitle)
        assertEquals(RoundedCornerShape(2.dp), pipBoyExpanded.shape)
        assertEquals(
            RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            pipBoyExpanded.titleBarFocusShape,
        )

        val pipBoyShaded = resolveChrome(LayoutPacks.PIP_BOY, isShaded = true)
        assertEquals(DesktopHeaderStyle.TERMINAL_BAR, pipBoyShaded.headerStyle)
        assertTrue("PIP_BOY shaded must use monospace title", pipBoyShaded.useMonospaceTitle)
        assertEquals(RoundedCornerShape(2.dp), pipBoyShaded.shape)
        assertEquals(RoundedCornerShape(2.dp), pipBoyShaded.titleBarFocusShape)

        for (sharpPack in listOf(LayoutPacks.WIN95, LayoutPacks.BRUTALIST, LayoutPacks.SWISS, LayoutPacks.RULE_RAIL)) {
            assertEquals(
                "${sharpPack.key} expanded must keep RectangleShape focus ring",
                RectangleShape,
                resolveChrome(sharpPack, isShaded = false).titleBarFocusShape,
            )
        }

        for (layout in LayoutPacks.ALL) {
            val shaded = resolveChrome(layout, isShaded = true)
            assertEquals(
                "${layout.key} shaded titleBarFocusShape must match chrome.shape",
                shaded.shape,
                shaded.titleBarFocusShape,
            )
        }
    }

    @Test
    fun shouldCollapseFloaterCaptionActionsAccountsForWiderOrbitalTitleBarPadding() {
        val orbitalExpanded = resolveChrome(LayoutPacks.ORBITAL, isShaded = false)
        val polishedExpanded = resolveChrome(LayoutPacks.POLISHED, isShaded = false)

        // Required inline width for 4 buttons (192dp) + 64dp title + gaps + horizontalPadding (+ 8dp Orbital beacon).
        // Polished: 192dp + 7dp + 64dp + 14dp = 277dp (fits at 280dp).
        // Orbital expanded: 192dp + 14dp + 8dp + 64dp + 26dp = 304dp (collapses at 280dp and 292dp, fits at 304dp).
        assertFalse(
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 280.dp,
                chrome = polishedExpanded,
                minTouchTarget = 48.dp,
                elbowBadgeHorizontalPadding = 0.dp,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            ),
        )
        assertTrue(
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 280.dp,
                chrome = orbitalExpanded,
                minTouchTarget = 48.dp,
                elbowBadgeHorizontalPadding = 0.dp,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            ),
        )
        assertTrue(
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 292.dp,
                chrome = orbitalExpanded,
                minTouchTarget = 48.dp,
                elbowBadgeHorizontalPadding = 0.dp,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            ),
        )
        assertFalse(
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 304.dp,
                chrome = orbitalExpanded,
                minTouchTarget = 48.dp,
                elbowBadgeHorizontalPadding = 0.dp,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            ),
        )
    }

    @Test
    fun terminalBarHeaderRuleStrokeMatchesChromeBorderWidthWhenExpandedAndZeroWhenShaded() {
        for (layout in listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
            for (highContrast in listOf(false, true)) {
                val expanded = resolveChrome(layout, isShaded = false, highContrast = highContrast)
                val shaded = resolveChrome(layout, isShaded = true, highContrast = highContrast)
                assertEquals(DesktopHeaderStyle.TERMINAL_BAR, expanded.headerStyle)
                assertEquals(DesktopHeaderStyle.TERMINAL_BAR, shaded.headerStyle)

                val expandedStroke = resolveTerminalBarHeaderRuleStrokeWidth(chrome = expanded, shaded = false)
                assertEquals(
                    "${layout.key}[hc=$highContrast] expanded TERMINAL_BAR rule must match chrome.borderWidth",
                    expanded.borderWidth.coerceAtLeast(1.dp),
                    expandedStroke,
                )
                if (highContrast) {
                    assertTrue(
                        "${layout.key} High Contrast expanded TERMINAL_BAR rule must be >= 2dp, was $expandedStroke",
                        expandedStroke >= 2.dp,
                    )
                }

                val shadedStroke = resolveTerminalBarHeaderRuleStrokeWidth(chrome = shaded, shaded = true)
                assertEquals(
                    "${layout.key}[hc=$highContrast] shaded TERMINAL_BAR rule must be 0.dp",
                    0.dp,
                    shadedStroke,
                )
            }
        }
    }

    @Test
    fun lcarsElbowBadgeTopStartRadiusDoesNotExceedOuterFrameCornerRadius() {
        val density = Density(1f)
        val probeSize = Size(320f, 240f)
        for (isShaded in listOf(false, true)) {
            val chrome = resolveChrome(LayoutPacks.LCARS, isShaded = isShaded)
            assertTrue("LCARS elbow badge must be visible (shaded=$isShaded)", chrome.elbowBadge.visible)
            val frameShape = chrome.shape as RoundedCornerShape
            val badgeShape = chrome.elbowBadge.shape as RoundedCornerShape
            val frameTopStartPx = frameShape.topStart.toPx(probeSize, density)
            val badgeTopStartPx = badgeShape.topStart.toPx(probeSize, density)
            assertTrue(
                "LCARS elbowBadge.shape topStart ($badgeTopStartPx) must not exceed chrome.shape topStart ($frameTopStartPx) when shaded=$isShaded",
                badgeTopStartPx <= frameTopStartPx,
            )
            val expectedBadgeCapRadius = minOf(
                22.dp,
                LookResolver.lcarsTokensFor(LayoutPacks.LCARS).floaterElbowBadgeMaxCapRadius,
            )
            assertEquals(
                "LCARS elbowBadge.shape must clamp to density-scaled cap radius when shaded=$isShaded",
                RoundedCornerShape(topStart = expectedBadgeCapRadius, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
                badgeShape,
            )
            assertEquals(
                "LCARS elbowBadge.titleCapRadius token must remain 999.dp",
                999.dp,
                chrome.elbowBadge.titleCapRadius,
            )
        }

        // Edge case: isSweepDesk with panelRadius = 0.dp must resolve elbowBadge.shape to RectangleShape.
        val zeroPanelRadiusAdaptation = LayoutPacks.LCARS.desktopAdaptation.copy(
            windowChrome = LayoutPacks.LCARS.desktopAdaptation.windowChrome.copy(panelRadius = 0.dp),
        )
        val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
        val zeroRadiusChrome = resolveFloaterChromeInternal(
            layout = LayoutPacks.LCARS,
            colorScheme = colorScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = zeroPanelRadiusAdaptation,
        )
        assertEquals(RectangleShape, zeroRadiusChrome.shape)
        assertEquals(RectangleShape, zeroRadiusChrome.elbowBadge.shape)
    }

    @Test
    fun bottomCornerRadiusMatchesResolvedShapeAcrossHighRadiusAsymmetricAndSharpPacks() {
        assertEquals(26.dp, resolveChrome(LayoutPacks.ORBITAL, isShaded = false).bottomCornerRadius)
        assertEquals(14.dp, resolveChrome(LayoutPacks.ORBITAL, isShaded = true).bottomCornerRadius)

        assertEquals(24.dp, resolveChrome(LayoutPacks.M3_EXPRESSIVE, isShaded = false).bottomCornerRadius)

        assertEquals(22.dp, resolveChrome(LayoutPacks.LIQUID_GLASS, isShaded = false).bottomCornerRadius)
        assertEquals(14.dp, resolveChrome(LayoutPacks.LIQUID_GLASS, isShaded = true).bottomCornerRadius)

        // LCARS (isSweepDesk) is asymmetric: top=22.dp, bottom=(22.dp - delta) when expanded; top=bottom=22.dp when shaded.
        val expectedLcarsExpandedBottom = 22.dp - LookResolver.lcarsTokensFor(LayoutPacks.LCARS).sweepDeskBottomCornerDelta
        assertEquals(expectedLcarsExpandedBottom, resolveChrome(LayoutPacks.LCARS, isShaded = false).bottomCornerRadius)
        assertEquals(22.dp, resolveChrome(LayoutPacks.LCARS, isShaded = true).bottomCornerRadius)

        val zeroPanelRadiusAdaptation = LayoutPacks.LCARS.desktopAdaptation.copy(
            windowChrome = LayoutPacks.LCARS.desktopAdaptation.windowChrome.copy(panelRadius = 0.dp),
        )
        val lcarsColorScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
        val zeroLcarsChrome = resolveFloaterChromeInternal(
            layout = LayoutPacks.LCARS,
            colorScheme = lcarsColorScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = zeroPanelRadiusAdaptation,
        )
        assertEquals(0.dp, zeroLcarsChrome.bottomCornerRadius)

        // PILL cornerStyle is asymmetric: top=24.dp, bottom=16.dp when expanded; top=bottom=24.dp when shaded.
        val pillAdaptation = LayoutPacks.POLISHED.desktopAdaptation.copy(
            windowChrome = LayoutPacks.POLISHED.desktopAdaptation.windowChrome.copy(
                cornerStyle = DesktopCornerStyle.PILL,
                panelRadius = 24.dp,
            ),
        )
        val polishedColorScheme = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val pillExpanded = resolveFloaterChromeInternal(
            layout = LayoutPacks.POLISHED,
            colorScheme = polishedColorScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = pillAdaptation,
        )
        val pillShaded = resolveFloaterChromeInternal(
            layout = LayoutPacks.POLISHED,
            colorScheme = polishedColorScheme,
            isActive = true,
            isShaded = true,
            desktopAdaptation = pillAdaptation,
        )
        assertEquals(16.dp, pillExpanded.bottomCornerRadius)
        assertEquals(24.dp, pillShaded.bottomCornerRadius)

        // Polished uses 16.dp desktop panelRadius; Compact Dock uses 4.dp desktop panelRadius.
        assertEquals(16.dp, resolveChrome(LayoutPacks.POLISHED, isShaded = false).bottomCornerRadius)
        assertEquals(4.dp, resolveChrome(LayoutPacks.COMPACT, isShaded = false).bottomCornerRadius)

        // Sharp, bevel, geometric-stepped, and chamfer packs report 0.dp rounded bottom radius.
        for (sharpPack in listOf(
            LayoutPacks.WIN95,
            LayoutPacks.BRUTALIST,
            LayoutPacks.SWISS,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.STARGATE,
            LayoutPacks.CYBERPUNK,
        )) {
            assertEquals(
                "${sharpPack.key} expanded must report 0.dp bottomCornerRadius",
                0.dp,
                resolveChrome(sharpPack, isShaded = false).bottomCornerRadius,
            )
        }
    }
}
