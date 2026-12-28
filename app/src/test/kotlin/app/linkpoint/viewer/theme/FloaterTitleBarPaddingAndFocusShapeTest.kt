package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.FLOATER_RESIZE_CORNER_SIZE
import app.linkpoint.viewer.ui.floaterBottomRightCornerSize
import app.linkpoint.viewer.ui.floaterResizeCornerInset
import app.linkpoint.viewer.ui.shouldCollapseFloaterCaptionActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class FloaterTitleBarPaddingAndFocusShapeTest {

    private val palette = Palettes.byKey("ink")

    private fun resolveChrome(layout: LayoutPack, isShaded: Boolean, isActive: Boolean = true): ResolvedFloaterChrome {
        val colorScheme = buildLinkpointColorScheme(palette, layout)
        return resolveFloaterChromeInternal(
            layout = layout,
            colorScheme = colorScheme,
            isActive = isActive,
            isShaded = isShaded,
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

        val compactDefaultPacks = listOf(
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.POLISHED,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.PSP_XMB,
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.COMPACT,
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

        // Required inline width for 4 buttons (192dp) + 1 gap (7dp) + 64dp title = 263dp + horizontalPadding.
        // Polished horizontalPadding = 14dp -> 277dp (fits at 280dp).
        // Orbital expanded horizontalPadding = 26dp -> 289dp (collapses at 280dp, fits at 292dp).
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
        assertFalse(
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
    }

    @Test
    fun bottomCornerRadiusReflectsResolvedFloaterShapeAcrossPacksAndShadedState() {
        val orbitalExpanded = resolveChrome(LayoutPacks.ORBITAL, isShaded = false)
        assertEquals(26.dp, orbitalExpanded.bottomCornerRadius)
        assertEquals(14.dp, resolveChrome(LayoutPacks.ORBITAL, isShaded = true).bottomCornerRadius)

        val m3Expanded = resolveChrome(LayoutPacks.M3_EXPRESSIVE, isShaded = false)
        assertEquals(24.dp, m3Expanded.bottomCornerRadius)

        val liquidGlassExpanded = resolveChrome(LayoutPacks.LIQUID_GLASS, isShaded = false)
        assertEquals(22.dp, liquidGlassExpanded.bottomCornerRadius)
        assertEquals(14.dp, resolveChrome(LayoutPacks.LIQUID_GLASS, isShaded = true).bottomCornerRadius)

        // Asymmetric LCARS sweep desk reports its smaller bottom radius when expanded and top radius when shaded.
        val lcarsExpanded = resolveChrome(LayoutPacks.LCARS, isShaded = false)
        assertEquals(14.dp, lcarsExpanded.bottomCornerRadius)
        assertEquals(22.dp, resolveChrome(LayoutPacks.LCARS, isShaded = true).bottomCornerRadius)

        // Asymmetric PILL cornerStyle reports bottomRadius = (topRadius - 8.dp).coerceAtLeast(8.dp) when expanded.
        val pillAdaptation = LayoutPacks.POLISHED.desktopAdaptation.copy(
            windowChrome = LayoutPacks.POLISHED.desktopAdaptation.windowChrome.copy(
                cornerStyle = DesktopCornerStyle.PILL,
                panelRadius = 20.dp,
            ),
        )
        val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val pillExpanded = resolveFloaterChromeInternal(
            layout = LayoutPacks.POLISHED,
            colorScheme = colorScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = pillAdaptation,
        )
        val pillShaded = resolveFloaterChromeInternal(
            layout = LayoutPacks.POLISHED,
            colorScheme = colorScheme,
            isActive = true,
            isShaded = true,
            desktopAdaptation = pillAdaptation,
        )
        assertEquals(12.dp, pillExpanded.bottomCornerRadius)
        assertEquals(20.dp, pillShaded.bottomCornerRadius)

        // Standard 10.dp pack reports 10.dp and incurs 0.dp extra resize corner inset.
        val polishedExpanded = resolveChrome(LayoutPacks.POLISHED, isShaded = false)
        assertEquals(10.dp, polishedExpanded.bottomCornerRadius)
        assertEquals(0.dp, floaterResizeCornerInset(polishedExpanded.bottomCornerRadius))
        assertEquals(FLOATER_RESIZE_CORNER_SIZE, floaterBottomRightCornerSize(polishedExpanded.bottomCornerRadius))

        // Sharp, bevel, chamfer, and geometric stepped packs report 0.dp bottomCornerRadius.
        for (sharpPack in listOf(
            LayoutPacks.WIN95,
            LayoutPacks.BRUTALIST,
            LayoutPacks.SWISS,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.STARGATE,
        )) {
            val chrome = resolveChrome(sharpPack, isShaded = false)
            assertEquals(
                "${sharpPack.key} must report 0.dp bottomCornerRadius",
                0.dp,
                chrome.bottomCornerRadius,
            )
            assertEquals(0.dp, floaterResizeCornerInset(chrome.bottomCornerRadius))
            assertEquals(FLOATER_RESIZE_CORNER_SIZE, floaterBottomRightCornerSize(chrome.bottomCornerRadius))
        }

        // High-radius packs compute r * (1 - 1 / sqrt(2)) inset and expand the bottom-right corner size.
        val expectedOrbitalInset = 26f * (1f - 1f / sqrt(2f))
        assertEquals(expectedOrbitalInset, floaterResizeCornerInset(26.dp).value, 0.01f)
        assertEquals(4f + expectedOrbitalInset + 12f, floaterBottomRightCornerSize(26.dp).value, 0.01f)
    }
}
