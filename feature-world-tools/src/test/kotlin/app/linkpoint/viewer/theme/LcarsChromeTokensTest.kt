package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.ui.components.HUD_CHIP_DUAL_RING_SEPARATOR_WIDTH
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.hudChipActiveBorderColor
import app.linkpoint.viewer.ui.components.hudChipBackgroundColor
import app.linkpoint.viewer.ui.components.hudChipBorder
import app.linkpoint.viewer.ui.components.hudChipBorderColor
import app.linkpoint.viewer.ui.components.hudChipBorderColors
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.hudChipDualRingSeparatorBorder
import app.linkpoint.viewer.ui.components.hudChipSolidBackgroundColor
import app.linkpoint.viewer.ui.components.hudSurfaceColors
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveHudFloatingButtonBorderColor
import app.linkpoint.viewer.ui.components.resolveHudIconButtonTokens
import app.linkpoint.viewer.ui.components.resolveHudSurfaceTopStripColor
import app.linkpoint.viewer.ui.components.resolvePanelChromeBorder
import app.linkpoint.viewer.ui.components.resolvePanelHeaderContainerContrastColor
import app.linkpoint.viewer.ui.components.resolveThemedContainerOutlinedButtonBorder
import app.linkpoint.viewer.ui.components.resolveThemedContainerOutlinedButtonColors
import app.linkpoint.viewer.ui.components.resolveThemedContainerPrimaryButtonColors
import app.linkpoint.viewer.ui.components.resolveThemedContainerTextButtonColors
import app.linkpoint.viewer.ui.components.resolveThemedContainerTonalButtonColors
import app.linkpoint.viewer.ui.components.resolveThemedDropdownContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.resolveToolPanelCloseIconTint
import app.linkpoint.viewer.ui.resolveLcarsChromeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests verifying [LcarsChromeTokens] attachment on [ResolvedLook],
 * theme-derived `CardStyle.CAP` panel surfaces (no hardcoded `Color.Black`),
 * and tokenized HUD chip alpha resolution.
 */
class LcarsChromeTokensTest {

    @Test
    fun resolvedLookPopulatesPositiveLcarsChromeTokensForAllLayouts() {
        val palette = Palettes.ALL.first()
        for (layout in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, scheme, extra)
            val tokens = resolved.lcars

            assertTrue("${layout.key} elbowOuterRadius must be > 0", tokens.elbowOuterRadius > 0.dp)
            assertTrue("${layout.key} elbowInnerRadius must be > 0", tokens.elbowInnerRadius > 0.dp)
            assertTrue("${layout.key} compactElbowOuterRadius must be > 0", tokens.compactElbowOuterRadius > 0.dp)
            assertTrue("${layout.key} compactElbowInnerRadius must be > 0", tokens.compactElbowInnerRadius > 0.dp)
            assertTrue("${layout.key} sweepBarHeight must be > 0", tokens.sweepBarHeight > 0.dp)
            assertTrue("${layout.key} compactSweepBarHeight must be > 0", tokens.compactSweepBarHeight > 0.dp)
            assertTrue("${layout.key} wideSpineWidth must be > 0", tokens.wideSpineWidth > 0.dp)
            assertTrue("${layout.key} compactSpineWidth must be > 0", tokens.compactSpineWidth > 0.dp)
            assertTrue(
                "${layout.key} compactSweepAccentBlockWidth must be > 0",
                tokens.compactSweepAccentBlockWidth > 0.dp,
            )
            assertTrue(
                "${layout.key} compactSweepEndCapWidth must be > 0",
                tokens.compactSweepEndCapWidth > 0.dp,
            )
            assertEquals(
                "${layout.key} panelSpineTotalWidth must equal wideSpineWidth + panelSpineSweepBarHeight",
                tokens.wideSpineWidth + tokens.panelSpineSweepBarHeight,
                tokens.panelSpineTotalWidth,
            )
            assertTrue(
                "${layout.key} panelSpineTotalWidth must exceed wideSpineWidth",
                tokens.panelSpineTotalWidth > tokens.wideSpineWidth,
            )
            assertTrue("${layout.key} panelSpineInnerRadius must be > 0", tokens.panelSpineInnerRadius > 0.dp)
            assertTrue(
                "${layout.key} panelSpineInnerRadius (${tokens.panelSpineInnerRadius}) must be < panelSpineSweepBarHeight (${tokens.panelSpineSweepBarHeight})",
                tokens.panelSpineInnerRadius < tokens.panelSpineSweepBarHeight,
            )
            assertTrue("${layout.key} panelSpineVerticalPadding must be > 0", tokens.panelSpineVerticalPadding > 0.dp)
            assertTrue("${layout.key} sectionCapWidth must be > 0", tokens.sectionCapWidth > 0.dp)
            assertTrue("${layout.key} settingsCapWidth must be > 0", tokens.settingsCapWidth > 0.dp)
            assertTrue("${layout.key} dragHandlePrimaryWidth must be > 0", tokens.dragHandlePrimaryWidth > 0.dp)
            assertTrue("${layout.key} dragHandleSecondaryWidth must be > 0", tokens.dragHandleSecondaryWidth > 0.dp)
            assertTrue("${layout.key} dialogSweepBodyVerticalPadding must be > 0", tokens.dialogSweepBodyVerticalPadding > 0.dp)
            assertTrue(
                "${layout.key} dialogSweepBodyVerticalPadding must not exceed 18.dp",
                tokens.dialogSweepBodyVerticalPadding <= 18.dp,
            )
            assertTrue("${layout.key} cardAccentBarWidth must be > 0", tokens.cardAccentBarWidth > 0.dp)
            assertTrue("${layout.key} sweepDeskTitleBarEndPadding must be > 0", tokens.sweepDeskTitleBarEndPadding > 0.dp)
            assertTrue(
                "${layout.key} pillInputEndClearance (${tokens.pillInputEndClearance}) must be >= 12.dp",
                tokens.pillInputEndClearance >= 12.dp,
            )
            assertTrue("${layout.key} toolHeaderHorizontalPadding must be > 0", tokens.toolHeaderHorizontalPadding > 0.dp)
            assertTrue("${layout.key} toolHeaderVerticalPadding must be > 0", tokens.toolHeaderVerticalPadding > 0.dp)
            assertTrue(
                "${layout.key} slimRailLabelLetterSpacing must be >= 0.sp",
                tokens.slimRailLabelLetterSpacing.isSp && tokens.slimRailLabelLetterSpacing.value >= 0f,
            )
            assertTrue(
                "${layout.key} labelLetterSpacing must be > 0.sp",
                tokens.labelLetterSpacing.isSp && tokens.labelLetterSpacing.value > 0f,
            )
            assertTrue(
                "${layout.key} headerTitleLetterSpacing must be > 0.sp",
                tokens.headerTitleLetterSpacing.isSp && tokens.headerTitleLetterSpacing.value > 0f,
            )
            assertTrue(
                "${layout.key} sweepTitleLetterSpacing must be > 0.sp",
                tokens.sweepTitleLetterSpacing.isSp && tokens.sweepTitleLetterSpacing.value > 0f,
            )
            assertTrue(
                "${layout.key} tracking tokens must be strictly ordered",
                tokens.slimRailLabelLetterSpacing.value < tokens.labelLetterSpacing.value &&
                    tokens.labelLetterSpacing.value < tokens.headerTitleLetterSpacing.value &&
                    tokens.headerTitleLetterSpacing.value < tokens.sweepTitleLetterSpacing.value,
            )
            assertTrue("${layout.key} sliderSegmentGap must be > 0", tokens.sliderSegmentGap > 0.dp)
            assertTrue("${layout.key} sliderSegmentHeight must be > 0", tokens.sliderSegmentHeight > 0.dp)
            assertTrue(
                "${layout.key} sliderSegmentHeight must not exceed 14.dp slider track height",
                tokens.sliderSegmentHeight <= 14.dp,
            )
            assertTrue("${layout.key} activeTabIndicatorHeight must be > 0", tokens.activeTabIndicatorHeight > 0.dp)
            assertTrue("${layout.key} desktopBarSweepHeight must be > 0", tokens.desktopBarSweepHeight > 0.dp)
            assertTrue("${layout.key} desktopCameraHudSweepHeight must be > 0", tokens.desktopCameraHudSweepHeight > 0.dp)
            assertTrue("${layout.key} desktopTaskbarPillCapHeight must be > 0", tokens.desktopTaskbarPillCapHeight > 0.dp)
            assertTrue("${layout.key} railMergedBadgeHeight must be > 0", tokens.railMergedBadgeHeight > 0.dp)
            assertTrue("${layout.key} railMergedBadgeVerticalPadding must be > 0", tokens.railMergedBadgeVerticalPadding > 0.dp)
            assertTrue("${layout.key} worldBottomBarVerticalPadding must be > 0", tokens.worldBottomBarVerticalPadding > 0.dp)
            assertTrue("${layout.key} terminatorMaxHeight must be > 0", tokens.terminatorMaxHeight > 0.dp)
            assertTrue("${layout.key} terminatorVerticalPadding must be > 0", tokens.terminatorVerticalPadding > 0.dp)
            assertTrue("${layout.key} slimRailMaxWidth must be > 0", tokens.slimRailMaxWidth > 0.dp)
            assertTrue("${layout.key} worldRailGap must be > 0", tokens.worldRailGap > 0.dp)
            assertTrue("${layout.key} worldTopBarCompactHeight must be >= 48.dp", tokens.worldTopBarCompactHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET)
            assertTrue("${layout.key} worldTopBarHeight must be >= 48.dp", tokens.worldTopBarHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET)
            assertTrue("${layout.key} worldBottomBarHeight must be >= 48.dp", tokens.worldBottomBarHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET)
            assertTrue("${layout.key} compactNavActiveIndicatorWidth must be > 0", tokens.compactNavActiveIndicatorWidth > 0.dp)
            assertTrue("${layout.key} compactNavTabIconSize must be > 0", tokens.compactNavTabIconSize > 0.dp)
            assertTrue("${layout.key} railBaseItemHeight must be >= 48.dp", tokens.railBaseItemHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET)
            assertTrue("${layout.key} railBaseSubItemHeight must be >= 48.dp", tokens.railBaseSubItemHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET)
            assertTrue("${layout.key} railSubViewExtraFixedHeight must be > 0", tokens.railSubViewExtraFixedHeight > 0.dp)
            assertTrue("${layout.key} slimRailItemHorizontalPadding must be > 0", tokens.slimRailItemHorizontalPadding > 0.dp)
            assertTrue("${layout.key} wideRailItemHorizontalPadding must be > 0", tokens.wideRailItemHorizontalPadding > 0.dp)
            assertTrue("${layout.key} slimRailIconSize must be > 0", tokens.slimRailIconSize > 0.dp)
            assertTrue("${layout.key} wideRailIconSize must be > 0", tokens.wideRailIconSize > 0.dp)
            assertTrue("${layout.key} railItemCompactVerticalPadding must be > 0", tokens.railItemCompactVerticalPadding > 0.dp)
            assertTrue("${layout.key} railItemMediumVerticalPadding must be > 0", tokens.railItemMediumVerticalPadding > 0.dp)
            assertTrue("${layout.key} railItemExpandedVerticalPadding must be > 0", tokens.railItemExpandedVerticalPadding > 0.dp)
            assertTrue("${layout.key} railItemMediumHeightThreshold must be >= 48.dp", tokens.railItemMediumHeightThreshold >= ResolvedDensityTokens.MIN_TOUCH_TARGET)
            assertTrue("${layout.key} railActiveIndicatorSlimWidth must be > 0", tokens.railActiveIndicatorSlimWidth > 0.dp)
            assertTrue("${layout.key} railActiveIndicatorWideWidth must be > 0", tokens.railActiveIndicatorWideWidth > 0.dp)
            assertTrue("${layout.key} railActiveIndicatorCompactHeight must be > 0", tokens.railActiveIndicatorCompactHeight > 0.dp)
            assertTrue("${layout.key} railActiveIndicatorExpandedHeight must be > 0", tokens.railActiveIndicatorExpandedHeight > 0.dp)
            assertTrue("${layout.key} slimRailSubViewStartIndent must be > 0", tokens.slimRailSubViewStartIndent > 0.dp)
            assertTrue("${layout.key} subViewBadgeMinSize must be > 0", tokens.subViewBadgeMinSize > 0.dp)
            assertTrue("${layout.key} subViewBadgeVerticalPadding must be > 0", tokens.subViewBadgeVerticalPadding > 0.dp)
            assertTrue("${layout.key} dualRingSeparatorWidth must be > 0", tokens.dualRingSeparatorWidth > 0.dp)
            assertTrue(
                "${layout.key} hudChipInactiveAlpha must be in (0, 1]",
                tokens.hudChipInactiveAlpha > 0f && tokens.hudChipInactiveAlpha <= 1f,
            )
            assertEquals(LookResolver.lcarsTokensFor(layout), tokens)
        }
    }

    @Test
    fun lcarsPanelSurfaceDerivesFromActivePaletteBackgroundAcrossAllPalettes() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        assertEquals(CardStyle.CAP, lcarsLayout.look.card)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, lcarsLayout)
            val extra = buildLinkpointExtraColors(palette, lcarsLayout)
            val resolved = LookResolver.resolve(lcarsLayout, scheme, extra)

            assertEquals(
                "LCARS panelSurface for palette ${palette.key} must derive from colorScheme.background",
                scheme.background.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA),
                resolved.panelSurface,
            )
        }
    }

    @Test
    fun hudChipBackgroundColorUsesLcarsInactiveAlphaTokenForCapStyle() {
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, lcarsLayout)
        val extra = buildLinkpointExtraColors(palette, lcarsLayout)
        val resolved = LookResolver.resolve(lcarsLayout, scheme, extra)

        val inactiveBg = hudChipBackgroundColor(
            pack = lcarsLayout,
            isActive = false,
            enabled = true,
            activeBaseBg = scheme.primary,
            resolvedLook = resolved,
            colorScheme = scheme,
        )

        assertEquals(
            scheme.background.copy(alpha = resolved.lcars.hudChipInactiveAlpha),
            inactiveBg,
        )
    }

    @Test
    fun lcarsTokensScaleMonotonicallyAcrossDensityProfiles() {
        val base = LayoutPacks.LCARS
        val compact = LookResolver.lcarsTokensFor(base.copy(densityProfile = DensityProfile.COMPACT))
        val standard = LookResolver.lcarsTokensFor(base.copy(densityProfile = DensityProfile.STANDARD))
        val comfortable = LookResolver.lcarsTokensFor(base.copy(densityProfile = DensityProfile.COMFORTABLE))

        fun assertMonotonic(name: String, c: androidx.compose.ui.unit.Dp, s: androidx.compose.ui.unit.Dp, f: androidx.compose.ui.unit.Dp) {
            assertTrue("$name must satisfy COMPACT ($c) < STANDARD ($s)", c < s)
            assertTrue("$name must satisfy STANDARD ($s) < COMFORTABLE ($f)", s < f)
        }

        assertMonotonic("elbowOuterRadius", compact.elbowOuterRadius, standard.elbowOuterRadius, comfortable.elbowOuterRadius)
        assertMonotonic("elbowInnerRadius", compact.elbowInnerRadius, standard.elbowInnerRadius, comfortable.elbowInnerRadius)
        assertMonotonic("compactElbowOuterRadius", compact.compactElbowOuterRadius, standard.compactElbowOuterRadius, comfortable.compactElbowOuterRadius)
        assertMonotonic("compactElbowInnerRadius", compact.compactElbowInnerRadius, standard.compactElbowInnerRadius, comfortable.compactElbowInnerRadius)
        assertMonotonic("worldElbowOuterRadius", compact.worldElbowOuterRadius, standard.worldElbowOuterRadius, comfortable.worldElbowOuterRadius)
        assertMonotonic("worldElbowInnerRadius", compact.worldElbowInnerRadius, standard.worldElbowInnerRadius, comfortable.worldElbowInnerRadius)
        assertMonotonic("sweepBarHeight", compact.sweepBarHeight, standard.sweepBarHeight, comfortable.sweepBarHeight)
        assertMonotonic("compactSweepBarHeight", compact.compactSweepBarHeight, standard.compactSweepBarHeight, comfortable.compactSweepBarHeight)
        assertMonotonic("worldSweepBarHeight", compact.worldSweepBarHeight, standard.worldSweepBarHeight, comfortable.worldSweepBarHeight)
        assertMonotonic("elbowOverhang", compact.elbowOverhang, standard.elbowOverhang, comfortable.elbowOverhang)
        assertMonotonic("wideHeaderMinHeight", compact.wideHeaderMinHeight, standard.wideHeaderMinHeight, comfortable.wideHeaderMinHeight)
        assertMonotonic("compactHeaderMinHeight", compact.compactHeaderMinHeight, standard.compactHeaderMinHeight, comfortable.compactHeaderMinHeight)
        assertMonotonic("wideSpineWidth", compact.wideSpineWidth, standard.wideSpineWidth, comfortable.wideSpineWidth)
        assertMonotonic("compactSpineWidth", compact.compactSpineWidth, standard.compactSpineWidth, comfortable.compactSpineWidth)
        assertMonotonic(
            "compactSweepAccentBlockWidth",
            compact.compactSweepAccentBlockWidth,
            standard.compactSweepAccentBlockWidth,
            comfortable.compactSweepAccentBlockWidth,
        )
        assertMonotonic(
            "compactSweepEndCapWidth",
            compact.compactSweepEndCapWidth,
            standard.compactSweepEndCapWidth,
            comfortable.compactSweepEndCapWidth,
        )
        assertMonotonic(
            "pillInputEndClearance",
            compact.pillInputEndClearance,
            standard.pillInputEndClearance,
            comfortable.pillInputEndClearance,
        )
        assertTrue(compact.pillInputEndClearance >= 12.dp)
        assertEquals(16.dp, standard.pillInputEndClearance)
        assertMonotonic("dragHandleGap", compact.dragHandleGap, standard.dragHandleGap, comfortable.dragHandleGap)
        assertMonotonic("panelSpineGap", compact.panelSpineGap, standard.panelSpineGap, comfortable.panelSpineGap)
        assertMonotonic(
            "panelSpineSweepBarHeight",
            compact.panelSpineSweepBarHeight,
            standard.panelSpineSweepBarHeight,
            comfortable.panelSpineSweepBarHeight,
        )
        assertMonotonic(
            "panelSpineInnerRadius",
            compact.panelSpineInnerRadius,
            standard.panelSpineInnerRadius,
            comfortable.panelSpineInnerRadius,
        )
        assertMonotonic(
            "panelSpineVerticalPadding",
            compact.panelSpineVerticalPadding,
            standard.panelSpineVerticalPadding,
            comfortable.panelSpineVerticalPadding,
        )
        assertMonotonic("headerHorizontalPadding", compact.headerHorizontalPadding, standard.headerHorizontalPadding, comfortable.headerHorizontalPadding)
        assertMonotonic("headerVerticalPadding", compact.headerVerticalPadding, standard.headerVerticalPadding, comfortable.headerVerticalPadding)
        assertMonotonic("worldHeaderHorizontalPadding", compact.worldHeaderHorizontalPadding, standard.worldHeaderHorizontalPadding, comfortable.worldHeaderHorizontalPadding)
        assertMonotonic("worldBadgeHorizontalPadding", compact.worldBadgeHorizontalPadding, standard.worldBadgeHorizontalPadding, comfortable.worldBadgeHorizontalPadding)
        assertMonotonic("worldBadgeVerticalPadding", compact.worldBadgeVerticalPadding, standard.worldBadgeVerticalPadding, comfortable.worldBadgeVerticalPadding)
        assertMonotonic(
            "dialogSweepBodyVerticalPadding",
            compact.dialogSweepBodyVerticalPadding,
            standard.dialogSweepBodyVerticalPadding,
            comfortable.dialogSweepBodyVerticalPadding,
        )
        assertMonotonic("cardAccentBarWidth", compact.cardAccentBarWidth, standard.cardAccentBarWidth, comfortable.cardAccentBarWidth)
        assertMonotonic(
            "sweepDeskTitleBarEndPadding",
            compact.sweepDeskTitleBarEndPadding,
            standard.sweepDeskTitleBarEndPadding,
            comfortable.sweepDeskTitleBarEndPadding,
        )
        assertMonotonic(
            "toolHeaderHorizontalPadding",
            compact.toolHeaderHorizontalPadding,
            standard.toolHeaderHorizontalPadding,
            comfortable.toolHeaderHorizontalPadding,
        )
        assertMonotonic(
            "toolHeaderVerticalPadding",
            compact.toolHeaderVerticalPadding,
            standard.toolHeaderVerticalPadding,
            comfortable.toolHeaderVerticalPadding,
        )
        assertMonotonic("hudSurfaceBorderWidth", compact.hudSurfaceBorderWidth, standard.hudSurfaceBorderWidth, comfortable.hudSurfaceBorderWidth)
        assertMonotonic("sliderSegmentGap", compact.sliderSegmentGap, standard.sliderSegmentGap, comfortable.sliderSegmentGap)
        assertMonotonic("sliderSegmentHeight", compact.sliderSegmentHeight, standard.sliderSegmentHeight, comfortable.sliderSegmentHeight)
        assertMonotonic("desktopBarSweepHeight", compact.desktopBarSweepHeight, standard.desktopBarSweepHeight, comfortable.desktopBarSweepHeight)
        assertMonotonic("desktopCameraHudSweepHeight", compact.desktopCameraHudSweepHeight, standard.desktopCameraHudSweepHeight, comfortable.desktopCameraHudSweepHeight)
        assertMonotonic("desktopTaskbarPillCapHeight", compact.desktopTaskbarPillCapHeight, standard.desktopTaskbarPillCapHeight, comfortable.desktopTaskbarPillCapHeight)
        assertMonotonic("railMergedBadgeHeight", compact.railMergedBadgeHeight, standard.railMergedBadgeHeight, comfortable.railMergedBadgeHeight)
        assertMonotonic("railMergedBadgeVerticalPadding", compact.railMergedBadgeVerticalPadding, standard.railMergedBadgeVerticalPadding, comfortable.railMergedBadgeVerticalPadding)
        assertMonotonic("worldBottomBarVerticalPadding", compact.worldBottomBarVerticalPadding, standard.worldBottomBarVerticalPadding, comfortable.worldBottomBarVerticalPadding)
        assertMonotonic("terminatorMaxHeight", compact.terminatorMaxHeight, standard.terminatorMaxHeight, comfortable.terminatorMaxHeight)
        assertMonotonic("terminatorVerticalPadding", compact.terminatorVerticalPadding, standard.terminatorVerticalPadding, comfortable.terminatorVerticalPadding)
        assertMonotonic("worldRailGap", compact.worldRailGap, standard.worldRailGap, comfortable.worldRailGap)
        assertMonotonic("worldTopBarHeight", compact.worldTopBarHeight, standard.worldTopBarHeight, comfortable.worldTopBarHeight)
        assertMonotonic("worldBottomBarHeight", compact.worldBottomBarHeight, standard.worldBottomBarHeight, comfortable.worldBottomBarHeight)
        assertMonotonic("compactNavActiveIndicatorWidth", compact.compactNavActiveIndicatorWidth, standard.compactNavActiveIndicatorWidth, comfortable.compactNavActiveIndicatorWidth)
        assertMonotonic("compactNavTabIconSize", compact.compactNavTabIconSize, standard.compactNavTabIconSize, comfortable.compactNavTabIconSize)
        assertMonotonic("railBaseItemHeight", compact.railBaseItemHeight, standard.railBaseItemHeight, comfortable.railBaseItemHeight)
        assertMonotonic("railSubViewExtraFixedHeight", compact.railSubViewExtraFixedHeight, standard.railSubViewExtraFixedHeight, comfortable.railSubViewExtraFixedHeight)
        assertMonotonic("slimRailItemHorizontalPadding", compact.slimRailItemHorizontalPadding, standard.slimRailItemHorizontalPadding, comfortable.slimRailItemHorizontalPadding)
        assertMonotonic("wideRailItemHorizontalPadding", compact.wideRailItemHorizontalPadding, standard.wideRailItemHorizontalPadding, comfortable.wideRailItemHorizontalPadding)
        assertMonotonic("slimRailIconSize", compact.slimRailIconSize, standard.slimRailIconSize, comfortable.slimRailIconSize)
        assertMonotonic("wideRailIconSize", compact.wideRailIconSize, standard.wideRailIconSize, comfortable.wideRailIconSize)
        assertMonotonic("railItemCompactVerticalPadding", compact.railItemCompactVerticalPadding, standard.railItemCompactVerticalPadding, comfortable.railItemCompactVerticalPadding)
        assertMonotonic("railItemMediumVerticalPadding", compact.railItemMediumVerticalPadding, standard.railItemMediumVerticalPadding, comfortable.railItemMediumVerticalPadding)
        assertMonotonic("railItemExpandedVerticalPadding", compact.railItemExpandedVerticalPadding, standard.railItemExpandedVerticalPadding, comfortable.railItemExpandedVerticalPadding)
        assertMonotonic("railItemMediumHeightThreshold", compact.railItemMediumHeightThreshold, standard.railItemMediumHeightThreshold, comfortable.railItemMediumHeightThreshold)
        assertMonotonic("railActiveIndicatorSlimWidth", compact.railActiveIndicatorSlimWidth, standard.railActiveIndicatorSlimWidth, comfortable.railActiveIndicatorSlimWidth)
        assertMonotonic("railActiveIndicatorWideWidth", compact.railActiveIndicatorWideWidth, standard.railActiveIndicatorWideWidth, comfortable.railActiveIndicatorWideWidth)
        assertMonotonic("railActiveIndicatorCompactHeight", compact.railActiveIndicatorCompactHeight, standard.railActiveIndicatorCompactHeight, comfortable.railActiveIndicatorCompactHeight)
        assertMonotonic("railActiveIndicatorExpandedHeight", compact.railActiveIndicatorExpandedHeight, standard.railActiveIndicatorExpandedHeight, comfortable.railActiveIndicatorExpandedHeight)
        assertMonotonic("slimRailSubViewStartIndent", compact.slimRailSubViewStartIndent, standard.slimRailSubViewStartIndent, comfortable.slimRailSubViewStartIndent)
        assertMonotonic("subViewBadgeMinSize", compact.subViewBadgeMinSize, standard.subViewBadgeMinSize, comfortable.subViewBadgeMinSize)
        assertMonotonic("subViewBadgeVerticalPadding", compact.subViewBadgeVerticalPadding, standard.subViewBadgeVerticalPadding, comfortable.subViewBadgeVerticalPadding)
        assertMonotonic("dualRingSeparatorWidth", compact.dualRingSeparatorWidth, standard.dualRingSeparatorWidth, comfortable.dualRingSeparatorWidth)

        assertTrue("slimRailMaxWidth must satisfy COMPACT <= STANDARD <= COMFORTABLE", compact.slimRailMaxWidth <= standard.slimRailMaxWidth && standard.slimRailMaxWidth < comfortable.slimRailMaxWidth)
        assertTrue("worldTopBarCompactHeight must satisfy COMPACT <= STANDARD < COMFORTABLE", compact.worldTopBarCompactHeight <= standard.worldTopBarCompactHeight && standard.worldTopBarCompactHeight < comfortable.worldTopBarCompactHeight)
        assertTrue("railBaseSubItemHeight must satisfy COMPACT <= STANDARD < COMFORTABLE", compact.railBaseSubItemHeight <= standard.railBaseSubItemHeight && standard.railBaseSubItemHeight < comfortable.railBaseSubItemHeight)
        assertTrue("worldTopBarCompactHeight must preserve >= 48.dp touch target floor even in COMPACT density", compact.worldTopBarCompactHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET)
        assertTrue("worldTopBarHeight must preserve >= 48.dp touch target floor even in COMPACT density", compact.worldTopBarHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET)
        assertTrue("worldBottomBarHeight must preserve >= 48.dp touch target floor even in COMPACT density", compact.worldBottomBarHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET)
        assertTrue("railBaseItemHeight must preserve >= 48.dp touch target floor even in COMPACT density", compact.railBaseItemHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET)
        assertTrue("railBaseSubItemHeight must preserve >= 48.dp touch target floor even in COMPACT density", compact.railBaseSubItemHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET)

        assertTrue(
            "wideHeaderMinHeight must preserve >= 48.dp touch target floor even in COMPACT density",
            compact.wideHeaderMinHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET,
        )
        assertTrue(
            "compactHeaderMinHeight must preserve >= 48.dp touch target floor even in COMPACT density",
            compact.compactHeaderMinHeight >= ResolvedDensityTokens.MIN_TOUCH_TARGET,
        )
        assertEquals(48.dp, compact.compactHeaderMinHeight)
        assertEquals(52.dp, standard.compactHeaderMinHeight)
        assertEquals(59.8.dp, comfortable.compactHeaderMinHeight)
        assertEquals(14.dp, compact.dialogSweepBodyVerticalPadding)
        assertEquals(16.dp, standard.dialogSweepBodyVerticalPadding)
        assertEquals(18.dp, comfortable.dialogSweepBodyVerticalPadding)
        assertTrue(
            "hudSurfaceBorderWidth must remain >= 1.dp in COMPACT density",
            compact.hudSurfaceBorderWidth >= 1.dp,
        )
        assertTrue(
            "sliderSegmentHeight must remain <= 14.dp even in COMFORTABLE density (got ${comfortable.sliderSegmentHeight})",
            comfortable.sliderSegmentHeight <= 14.dp,
        )
        assertTrue(
            "cardAccentBarWidth must remain > 1.dp in COMPACT density (got ${compact.cardAccentBarWidth})",
            compact.cardAccentBarWidth > 1.dp,
        )
        assertTrue(
            "sweepDeskTitleBarEndPadding must remain > 1.dp in COMPACT density (got ${compact.sweepDeskTitleBarEndPadding})",
            compact.sweepDeskTitleBarEndPadding > 1.dp,
        )
        assertTrue(
            "toolHeaderHorizontalPadding must remain > 1.dp in COMPACT density (got ${compact.toolHeaderHorizontalPadding})",
            compact.toolHeaderHorizontalPadding > 1.dp,
        )
        assertTrue(
            "toolHeaderVerticalPadding must remain > 1.dp in COMPACT density (got ${compact.toolHeaderVerticalPadding})",
            compact.toolHeaderVerticalPadding > 1.dp,
        )
        assertEquals(10.dp, standard.cardAccentBarWidth)
        assertEquals(5.dp, standard.sweepDeskTitleBarEndPadding)
        assertEquals(12.dp, standard.toolHeaderHorizontalPadding)
        assertEquals(6.dp, standard.toolHeaderVerticalPadding)
        assertEquals(
            RoundedCornerShape(topStart = 16.dp, topEnd = 8.dp, bottomStart = 8.dp, bottomEnd = 8.dp),
            standard.feedCardShape,
        )
        assertEquals(0.sp, standard.slimRailLabelLetterSpacing)
        assertEquals(0.8.sp, standard.labelLetterSpacing)
        assertEquals(1.2.sp, standard.headerTitleLetterSpacing)
        assertEquals(1.6.sp, standard.sweepTitleLetterSpacing)
    }

    @Test
    fun lcarsActiveSubViewBadgeMeetsHostContrastAndTextFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val textFloor = ColorContrast.textFloor(highContrast)
            val mode = if (highContrast) "hc" else "normal"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = highContrast)
                val lcars = resolveLcarsChromeColors(cs, highContrast = highContrast)
                val activeSub = lcars.activeSubViewBlock

                val badgeVsHost = ColorContrast.contrastRatio(activeSub.badgeBackground, activeSub.background)
                if (badgeVsHost < chromeFloor) {
                    failures += "${palette.key}($mode): activeSubBadgeBg vs activeSubBg = ${"%.2f".format(badgeVsHost)}:1 < $chromeFloor"
                }
                val fgVsBadge = ColorContrast.contrastRatio(activeSub.badgeForeground, activeSub.badgeBackground)
                if (fgVsBadge < textFloor) {
                    failures += "${palette.key}($mode): activeSubBadgeFg vs activeSubBadgeBg = ${"%.2f".format(fgVsBadge)}:1 < $textFloor"
                }
            }
        }

        assertTrue(
            "LCARS active sub-view badge contrast failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsActivePrimaryDualRingBorderMeetsContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val textFloor = ColorContrast.textFloor(highContrast)
            val mode = if (highContrast) "hc" else "normal"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = highContrast)
                val lcars = resolveLcarsChromeColors(cs, highContrast = highContrast)
                val active = lcars.activePrimaryBlock
                val backdrops = listOf(cs.background.copy(alpha = 1f), cs.surface.copy(alpha = 1f))

                val fgRatio = ColorContrast.contrastRatio(active.foreground, active.background)
                if (fgRatio < textFloor) {
                    failures += "${palette.key}($mode): activePrimaryFg vs activePrimaryBg = ${"%.2f".format(fgRatio)}:1 < $textFloor"
                }

                if (highContrast) {
                    assertNotEquals(
                        "${palette.key}(hc): active primary borderSeparatorColor must be specified",
                        Color.Unspecified,
                        active.borderSeparatorColor,
                    )
                }

                if (active.borderSeparatorColor != Color.Unspecified) {
                    val sepVsFill = ColorContrast.contrastRatio(active.borderSeparatorColor, active.background)
                    if (sepVsFill < chromeFloor) {
                        failures += "${palette.key}($mode): borderSeparatorColor vs activePrimaryBg = ${"%.2f".format(sepVsFill)}:1 < $chromeFloor"
                    }
                    val outerVsSep = ColorContrast.contrastRatio(active.borderColor, active.borderSeparatorColor)
                    if (outerVsSep < chromeFloor) {
                        failures += "${palette.key}($mode): borderColor vs borderSeparatorColor = ${"%.2f".format(outerVsSep)}:1 < $chromeFloor"
                    }
                    backdrops.forEachIndexed { idx, backdrop ->
                        val outerVsBackdrop = ColorContrast.contrastRatio(active.borderColor, backdrop)
                        if (outerVsBackdrop < chromeFloor) {
                            failures += "${palette.key}($mode): borderColor vs backdrop[$idx] = ${"%.2f".format(outerVsBackdrop)}:1 < $chromeFloor"
                        }
                    }
                } else {
                    (backdrops + active.background).forEachIndexed { idx, surface ->
                        val borderRatio = ColorContrast.contrastRatio(active.borderColor, surface)
                        if (borderRatio < chromeFloor) {
                            failures += "${palette.key}($mode): single-band borderColor vs surface[$idx] = ${"%.2f".format(borderRatio)}:1 < $chromeFloor"
                        }
                    }
                }
            }
        }

        assertTrue(
            "LCARS active primary border contrast failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsFloaterElbowSeparatorMeetsContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val textFloor = ColorContrast.textFloor(highContrast)
            val mode = if (highContrast) "hc" else "normal"

            for (isActive in listOf(true, false)) {
                val state = if (isActive) "active" else "inactive"
                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = highContrast)
                    val chrome = resolveFloaterChromeInternal(
                        layout = LayoutPacks.LCARS,
                        colorScheme = cs,
                        isActive = isActive,
                        isShaded = false,
                        highContrast = highContrast,
                    )
                    val badge = chrome.elbowBadge
                    val opaqueTitleBar = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)

                    if (!badge.visible) {
                        failures += "${palette.key}($mode/$state): expected LCARS elbowBadge.visible == true"
                        continue
                    }
                    if (badge.separatorColor == Color.Unspecified) {
                        failures += "${palette.key}($mode/$state): expected elbowBadge.separatorColor != Color.Unspecified"
                        continue
                    }
                    val expectedSeparatorWidth = LookResolver.lcarsTokensFor(LayoutPacks.LCARS).floaterElbowSeparatorWidth
                    if (badge.separatorWidth != expectedSeparatorWidth || badge.separatorWidth < 1.dp || badge.separatorWidth > 3.dp) {
                        failures += "${palette.key}($mode/$state): separatorWidth=${badge.separatorWidth} != expected $expectedSeparatorWidth"
                    }

                    val sepVsBadge = ColorContrast.contrastRatio(badge.separatorColor, badge.background)
                    if (sepVsBadge < chromeFloor) {
                        failures += "${palette.key}($mode/$state): separator vs elbowBadge.bg = ${"%.2f".format(sepVsBadge)}:1 < $chromeFloor"
                    }
                    val sepVsTitleBar = ColorContrast.contrastRatio(badge.separatorColor, opaqueTitleBar)
                    if (sepVsTitleBar < chromeFloor) {
                        failures += "${palette.key}($mode/$state): separator vs titleBarBg = ${"%.2f".format(sepVsTitleBar)}:1 < $chromeFloor"
                    }
                    val badgeFgRatio = ColorContrast.contrastRatio(badge.foreground, badge.background)
                    if (badgeFgRatio < textFloor) {
                        failures += "${palette.key}($mode/$state): elbowBadge.fg vs bg = ${"%.2f".format(badgeFgRatio)}:1 < $textFloor"
                    }
                    val titleFgRatio = ColorContrast.contrastRatio(chrome.titleBarForeground, opaqueTitleBar)
                    if (titleFgRatio < textFloor) {
                        failures += "${palette.key}($mode/$state): titleBarForeground vs titleBarBg = ${"%.2f".format(titleFgRatio)}:1 < $textFloor"
                    }
                }
            }
        }

        assertTrue(
            "LCARS floater elbow separator contrast failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )

        // Non-LCARS layouts must remain unaffected.
        val samplePalette = Palettes.ALL.first()
        for (layout in LayoutPacks.ALL.filter { it.navChrome != NavChrome.LCARS_SPLIT_FRAME }) {
            val cs = buildLinkpointColorScheme(samplePalette, layout)
            val chrome = resolveFloaterChromeInternal(
                layout = layout,
                colorScheme = cs,
                isActive = true,
                isShaded = false,
            )
            assertEquals(
                "${layout.key} non-LCARS layout must leave elbowBadge.separatorColor Unspecified",
                Color.Unspecified,
                chrome.elbowBadge.separatorColor,
            )
            assertEquals(
                "${layout.key} non-LCARS layout must leave elbowBadge.separatorWidth == 0.dp",
                0.dp,
                chrome.elbowBadge.separatorWidth,
            )
        }
    }

    @Test
    fun hudChipBackgroundColorClampsCapInactiveAlphaToOpaqueInHighContrastMode() {
        val lcarsLayout = LayoutPacks.LCARS
        assertEquals(CardStyle.CAP, lcarsLayout.look.card)

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, lcarsLayout)
            val extra = buildLinkpointExtraColors(palette, lcarsLayout)
            val normalLook = LookResolver.resolve(lcarsLayout, scheme, extra, highContrast = false)
            val hcLook = LookResolver.resolve(lcarsLayout, scheme, extra, highContrast = true)

            val normalBg = hudChipBackgroundColor(
                pack = lcarsLayout,
                isActive = false,
                enabled = true,
                activeBaseBg = scheme.primary,
                resolvedLook = normalLook,
                colorScheme = scheme,
                highContrast = false,
            )
            val hcBg = hudChipBackgroundColor(
                pack = lcarsLayout,
                isActive = false,
                enabled = true,
                activeBaseBg = scheme.primary,
                resolvedLook = hcLook,
                colorScheme = scheme,
                highContrast = true,
            )

            assertEquals(
                "${palette.key} normal-mode inactive LCARS chip must keep 0.85f alpha",
                0.85f,
                normalBg.alpha,
                0.005f,
            )
            assertEquals(
                "${palette.key} high-contrast inactive LCARS chip must clamp to 1.0f alpha",
                1.0f,
                hcBg.alpha,
                0.001f,
            )
        }
    }

    @Test
    fun hudChipBorderColorAccentAlwaysMeetsDualBackgroundContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val lcarsLayout = LayoutPacks.LCARS
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "hc" else "normal"
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, lcarsLayout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, lcarsLayout, highContrast = highContrast)
                val accents = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                    "error" to cs.error,
                    "info" to extra.info,
                )
                for ((accentName, accent) in accents) {
                    val (_, activeRefBg) = hudChipColors(
                        active = true,
                        accent = accent,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    val activeBorderColors = hudChipBorderColors(
                        active = true,
                        accent = accent,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    val activeBorder = hudChipBorderColor(
                        active = true,
                        accent = accent,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    assertEquals(
                        "${palette.key}($mode/$accentName) hudChipBorderColor must match hudChipBorderColors.borderColor",
                        activeBorderColors.borderColor,
                        activeBorder,
                    )
                    val separator = activeBorderColors.separatorColor
                    if (separator != null) {
                        val sepVsRefBg = ColorContrast.contrastRatio(separator, activeRefBg)
                        val outerVsBackdrop = ColorContrast.contrastRatio(activeBorder, cs.background)
                        val outerVsWhite = ColorContrast.contrastRatio(activeBorder, Color.White)
                        val outerVsSep = ColorContrast.contrastRatio(activeBorder, separator)
                        if (sepVsRefBg < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) separator vs activeRefBg ${"%.2f".format(sepVsRefBg)}:1 < $chromeFloor"
                        }
                        if (outerVsBackdrop < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) outer border vs background ${"%.2f".format(outerVsBackdrop)}:1 < $chromeFloor"
                        }
                        if (outerVsWhite < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) outer border vs white ${"%.2f".format(outerVsWhite)}:1 < $chromeFloor"
                        }
                        if (outerVsSep < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) outer border vs separator ${"%.2f".format(outerVsSep)}:1 < $chromeFloor"
                        }
                    } else {
                        val vsActiveBg = ColorContrast.contrastRatio(activeBorder, activeRefBg)
                        val vsBackdrop = ColorContrast.contrastRatio(activeBorder, cs.background)
                        val vsWhite = ColorContrast.contrastRatio(activeBorder, Color.White)
                        if (vsActiveBg < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) single-ring active border vs activeRefBg ${"%.2f".format(vsActiveBg)}:1 < $chromeFloor"
                        }
                        if (vsBackdrop < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) single-ring active border vs background ${"%.2f".format(vsBackdrop)}:1 < $chromeFloor"
                        }
                        if (vsWhite < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) single-ring active border vs white ${"%.2f".format(vsWhite)}:1 < $chromeFloor"
                        }
                    }

                    val inactiveBorderColors = hudChipBorderColors(
                        active = false,
                        accent = accent,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    if (inactiveBorderColors.separatorColor != null) {
                        failures += "${palette.key}($mode/$accentName) inactive LCARS chip must preserve single-ring border"
                    }
                    val vsInactiveBg = ColorContrast.contrastRatio(inactiveBorderColors.borderColor, cs.background)
                    if (vsInactiveBg < chromeFloor) {
                        failures += "${palette.key}($mode/$accentName) inactive border vs background ${"%.2f".format(vsInactiveBg)}:1 < $chromeFloor"
                    }
                }
            }
        }

        // Preserve single-ring borders for all non-LCARS NavChrome layouts.
        val samplePalette = Palettes.ALL.first()
        for (chrome in NavChrome.entries.filter { it != NavChrome.LCARS_SPLIT_FRAME }) {
            val pack = LayoutPacks.ALL.first { it.navChrome == chrome }
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(samplePalette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(samplePalette, pack, highContrast = highContrast)
                for (active in listOf(false, true)) {
                    val resolved = hudChipBorderColors(
                        active = active,
                        accent = cs.primary,
                        navChrome = chrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    assertNull(
                        "$chrome(hc=$highContrast, active=$active) must preserve single-ring border",
                        resolved.separatorColor,
                    )
                }
            }
        }

        assertTrue(
            "LCARS ACCENT_ALWAYS hudChipBorderColors contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun hudChipBorderStatefulActiveLcarsUsesDualViewportChipBorderAtActiveWidthAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val lcarsLayout = LayoutPacks.LCARS
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "hc" else "normal"
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, lcarsLayout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, lcarsLayout, highContrast = highContrast)
                val look = LookResolver.resolve(lcarsLayout, cs, extra, highContrast = highContrast)
                val accents = listOf(
                    "primary" to cs.primary,
                    "secondary" to cs.secondary,
                    "tertiary" to cs.tertiary,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                    "error" to cs.error,
                    "info" to extra.info,
                )
                for ((accentName, accent) in accents) {
                    val borderColors = hudChipBorderColors(
                        active = true,
                        accent = accent,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    val activeCueColor = hudChipActiveBorderColor(
                        accent = accent,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    val stroke = hudChipBorder(
                        showStatefulActiveCue = true,
                        navChrome = lcarsLayout.navChrome,
                        resolvedLook = look,
                        chipBorderColor = borderColors.borderColor,
                        activeCueColor = activeCueColor,
                    )
                    if (stroke == null) {
                        failures += "${palette.key}($mode/$accentName) stateful active LCARS border must not be null"
                        continue
                    }
                    if (stroke.width != look.hudChipActiveBorderWidth) {
                        failures += "${palette.key}($mode/$accentName) width ${stroke.width} != ${look.hudChipActiveBorderWidth}"
                    }
                    val renderedColor = (stroke.brush as SolidColor).value
                    if (renderedColor != borderColors.borderColor) {
                        failures += "${palette.key}($mode/$accentName) rendered border $renderedColor != chipBorderColor ${borderColors.borderColor}"
                    }
                    val vsBackdrop = ColorContrast.contrastRatio(renderedColor, cs.background)
                    val vsWhite = ColorContrast.contrastRatio(renderedColor, Color.White)
                    if (vsBackdrop < chromeFloor) {
                        failures += "${palette.key}($mode/$accentName) stateful border vs background ${"%.2f".format(vsBackdrop)}:1 < $chromeFloor"
                    }
                    if (vsWhite < chromeFloor) {
                        failures += "${palette.key}($mode/$accentName) stateful border vs white ${"%.2f".format(vsWhite)}:1 < $chromeFloor"
                    }
                    borderColors.separatorColor?.let { sep ->
                        val vsSep = ColorContrast.contrastRatio(renderedColor, sep)
                        if (vsSep < chromeFloor) {
                            failures += "${palette.key}($mode/$accentName) stateful border vs separator ${"%.2f".format(vsSep)}:1 < $chromeFloor"
                        }
                    }
                }
            }
        }

        assertTrue(
            "LCARS stateful active hudChipBorder failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsFloatingButtonsIconButtonsAndVoicePttEnforceNormalAndHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val lcarsLayout = LayoutPacks.LCARS
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "hc" else "normal"
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val textFloor = ColorContrast.textFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, lcarsLayout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, lcarsLayout, highContrast = highContrast)
                val look = LookResolver.resolve(lcarsLayout, cs, extra, highContrast = highContrast)

                for (active in listOf(false, true)) {
                    // 1. Floating HUD button border color
                    val floatingBorder = resolveHudFloatingButtonBorderColor(
                        active = active,
                        accent = cs.primary,
                        navChrome = lcarsLayout.navChrome,
                        colorScheme = cs,
                        highContrast = highContrast,
                    )
                    val floatingVsSurface = ColorContrast.contrastRatio(floatingBorder, cs.surface)
                    val floatingExtreme = if (ColorContrast.relativeLuminance(cs.surface) >= 0.18) {
                        Color.White
                    } else {
                        Color.Black
                    }
                    val floatingVsExtreme = ColorContrast.contrastRatio(floatingBorder, floatingExtreme)
                    if (floatingVsSurface < chromeFloor) {
                        failures += "${palette.key}($mode, active=$active) floatingBorder vs surface ${"%.2f".format(floatingVsSurface)}:1 < $chromeFloor"
                    }
                    if (floatingVsExtreme < chromeFloor) {
                        failures += "${palette.key}($mode, active=$active) floatingBorder vs extreme backdrop ${"%.2f".format(floatingVsExtreme)}:1 < $chromeFloor"
                    }

                    // 2. HUD icon button tokens
                    val iconTokens = resolveHudIconButtonTokens(
                        active = active,
                        accent = cs.primary,
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                    )
                    val containerOpaque = iconTokens.containerColor.copy(alpha = 1f)
                    val iconExtreme = if (ColorContrast.relativeLuminance(containerOpaque) >= 0.18) {
                        Color.White
                    } else {
                        Color.Black
                    }
                    val iconBorderVsContainer = ColorContrast.contrastRatio(iconTokens.borderColor, containerOpaque)
                    val iconBorderVsExtreme = ColorContrast.contrastRatio(iconTokens.borderColor, iconExtreme)
                    if (iconBorderVsContainer < chromeFloor) {
                        failures += "${palette.key}($mode, active=$active) iconButton border vs container ${"%.2f".format(iconBorderVsContainer)}:1 < $chromeFloor"
                    }
                    if (iconBorderVsExtreme < chromeFloor) {
                        failures += "${palette.key}($mode, active=$active) iconButton border vs extreme backdrop ${"%.2f".format(iconBorderVsExtreme)}:1 < $chromeFloor"
                    }
                }

                // 3. Voice direct hold-to-talk pill resolvers (active & idle)
                val (pttActiveFg, pttActiveBg) = hudChipColors(
                    active = true,
                    accent = cs.primary,
                    navChrome = lcarsLayout.navChrome,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                val pttActiveContainer = hudChipSolidBackgroundColor(
                    isActive = true,
                    activeBaseBg = pttActiveBg,
                    resolvedLook = look,
                    colorScheme = cs,
                )
                val pttActiveTextRatio = ColorContrast.contrastRatio(pttActiveFg, pttActiveBg)
                if (pttActiveTextRatio < textFloor) {
                    failures += "${palette.key}($mode) voice PTT active text ${"%.2f".format(pttActiveTextRatio)}:1 < $textFloor"
                }
                val pttActiveBorderColors = hudChipBorderColors(
                    active = true,
                    accent = cs.primary,
                    navChrome = lcarsLayout.navChrome,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                val pttActiveCueColor = hudChipActiveBorderColor(
                    accent = cs.primary,
                    navChrome = lcarsLayout.navChrome,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                val pttActiveStroke = hudChipBorder(
                    showStatefulActiveCue = true,
                    navChrome = lcarsLayout.navChrome,
                    resolvedLook = look,
                    chipBorderColor = pttActiveBorderColors.borderColor,
                    activeCueColor = pttActiveCueColor,
                )
                val pttActiveSeparatorStroke = hudChipDualRingSeparatorBorder(
                    enabled = true,
                    showStatefulActiveCue = true,
                    navChrome = lcarsLayout.navChrome,
                    resolvedLook = look,
                    effectiveBorder = pttActiveStroke,
                    separatorColor = pttActiveBorderColors.separatorColor,
                )
                if (pttActiveStroke == null) {
                    failures += "${palette.key}($mode) voice PTT active border stroke must not be null"
                } else {
                    if (pttActiveStroke.width != look.hudChipActiveBorderWidth) {
                        failures += "${palette.key}($mode) voice PTT active border width ${pttActiveStroke.width} != ${look.hudChipActiveBorderWidth}"
                    }
                    val outerColor = (pttActiveStroke.brush as SolidColor).value
                    val outerVsVoid = ColorContrast.contrastRatio(outerColor, OledVoidTokens.BG)
                    val outerVsWhite = ColorContrast.contrastRatio(outerColor, Color.White)
                    if (outerVsVoid < chromeFloor) {
                        failures += "${palette.key}($mode) voice PTT active outer border vs OledVoidTokens.BG ${"%.2f".format(outerVsVoid)}:1 < $chromeFloor"
                    }
                    if (outerVsWhite < chromeFloor) {
                        failures += "${palette.key}($mode) voice PTT active outer border vs white ${"%.2f".format(outerVsWhite)}:1 < $chromeFloor"
                    }
                    if (pttActiveBorderColors.separatorColor != null) {
                        if (pttActiveSeparatorStroke == null) {
                            failures += "${palette.key}($mode) voice PTT active separator stroke must not be null"
                        } else {
                            val expectedSeparatorWidth = pttActiveStroke.width + HUD_CHIP_DUAL_RING_SEPARATOR_WIDTH
                            if (pttActiveSeparatorStroke.width != expectedSeparatorWidth) {
                                failures += "${palette.key}($mode) voice PTT active separator width ${pttActiveSeparatorStroke.width} != $expectedSeparatorWidth"
                            }
                            val separatorColor = (pttActiveSeparatorStroke.brush as SolidColor).value
                            val sepVsFill = ColorContrast.contrastRatio(separatorColor, pttActiveContainer)
                            val outerVsSep = ColorContrast.contrastRatio(outerColor, separatorColor)
                            if (sepVsFill < chromeFloor) {
                                failures += "${palette.key}($mode) voice PTT active fill vs separator ${"%.2f".format(sepVsFill)}:1 < $chromeFloor"
                            }
                            if (outerVsSep < chromeFloor) {
                                failures += "${palette.key}($mode) voice PTT active separator vs outer border ${"%.2f".format(outerVsSep)}:1 < $chromeFloor"
                            }
                        }
                    } else {
                        if (pttActiveSeparatorStroke != null) {
                            failures += "${palette.key}($mode) voice PTT single-band active pill must not build separator stroke"
                        }
                        val outerVsFill = ColorContrast.contrastRatio(outerColor, pttActiveContainer)
                        if (outerVsFill < chromeFloor) {
                            failures += "${palette.key}($mode) voice PTT single-band active border vs fill ${"%.2f".format(outerVsFill)}:1 < $chromeFloor"
                        }
                    }
                }
                val (pttIdleFg, pttIdleBg) = hudChipColors(
                    active = false,
                    accent = cs.primary,
                    navChrome = lcarsLayout.navChrome,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                val pttIdleContainer = hudChipSolidBackgroundColor(
                    isActive = false,
                    activeBaseBg = pttIdleBg,
                    resolvedLook = look,
                    colorScheme = cs,
                )
                val pttIdleTextRatio = ColorContrast.contrastRatio(pttIdleFg, pttIdleBg)
                if (pttIdleTextRatio < textFloor) {
                    failures += "${palette.key}($mode) voice PTT idle text ${"%.2f".format(pttIdleTextRatio)}:1 < $textFloor"
                }
                val pttIdleBorderColors = hudChipBorderColors(
                    active = false,
                    accent = cs.primary,
                    navChrome = lcarsLayout.navChrome,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                val pttIdleStroke = hudChipBorder(
                    showStatefulActiveCue = false,
                    navChrome = lcarsLayout.navChrome,
                    resolvedLook = look,
                    chipBorderColor = pttIdleBorderColors.borderColor,
                    activeCueColor = pttActiveCueColor,
                )
                val pttIdleSeparatorStroke = hudChipDualRingSeparatorBorder(
                    enabled = true,
                    showStatefulActiveCue = false,
                    navChrome = lcarsLayout.navChrome,
                    resolvedLook = look,
                    effectiveBorder = pttIdleStroke,
                    separatorColor = pttIdleBorderColors.separatorColor,
                )
                if (pttIdleBorderColors.separatorColor != null || pttIdleSeparatorStroke != null) {
                    failures += "${palette.key}($mode) voice PTT idle LCARS pill must keep single-ring border"
                }
                if (pttIdleStroke == null) {
                    failures += "${palette.key}($mode) voice PTT idle border stroke must not be null"
                } else {
                    val expectedIdleWidth = look.lcars.hudSurfaceBorderWidth.coerceAtLeast(look.controlBorderWidth)
                    if (pttIdleStroke.width != expectedIdleWidth) {
                        failures += "${palette.key}($mode) voice PTT idle border width ${pttIdleStroke.width} != $expectedIdleWidth"
                    }
                    val pttIdleBorderColor = (pttIdleStroke.brush as SolidColor).value
                    val pttIdleBorderVsFill = ColorContrast.contrastRatio(pttIdleBorderColor, pttIdleContainer)
                    val pttIdleBorderVsVoid = ColorContrast.contrastRatio(pttIdleBorderColor, OledVoidTokens.BG)
                    if (pttIdleBorderVsFill < chromeFloor) {
                        failures += "${palette.key}($mode) voice PTT idle border vs fill ${"%.2f".format(pttIdleBorderVsFill)}:1 < $chromeFloor"
                    }
                    if (pttIdleBorderVsVoid < chromeFloor) {
                        failures += "${palette.key}($mode) voice PTT idle border vs OledVoidTokens.BG ${"%.2f".format(pttIdleBorderVsVoid)}:1 < $chromeFloor"
                    }
                }
            }
        }

        assertTrue(
            "LCARS floating/icon/voice-PTT contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun hudSurfaceColorsAndTopStripEnforceHighContrastFloorsAcrossSurfaceTreatments() {
        val typo = Typography()
        val samplePacks = listOf(
            LayoutPacks.LCARS, // solid
            LayoutPacks.ORBITAL, // frosted
            LayoutPacks.FRUTIGER_AERO, // gloss
            LayoutPacks.METRO, // solid with topStripHeight > 0
            LayoutPacks.PIP_BOY, // solid with topStripHeight > 0
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in samplePacks) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, pack, highContrast = true)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = true)

                val (fg, refBg) = hudSurfaceColors(
                    pack = pack,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                    resolvedLook = look,
                    glassEnabled = true,
                )
                val textRatio = ColorContrast.contrastRatio(fg, refBg)
                if (textRatio < look.textFloor) {
                    failures += "${palette.key}×${pack.key} hudSurfaceColors HC ${"%.2f".format(textRatio)}:1 < ${look.textFloor}"
                }

                val topStripHc = resolveHudSurfaceTopStripColor(
                    accentColor = cs.primary,
                    surfaceBackground = refBg,
                    chromeFloor = look.chromeFloor,
                )
                val stripHcRatio = ColorContrast.contrastRatio(topStripHc, refBg)
                if (stripHcRatio < look.chromeFloor) {
                    failures += "${palette.key}×${pack.key} topStrip HC ${"%.2f".format(stripHcRatio)}:1 < ${look.chromeFloor}"
                }

                val topStripDefault = resolveHudSurfaceTopStripColor(
                    accentColor = cs.primary,
                    surfaceBackground = refBg,
                )
                val stripDefaultRatio = ColorContrast.contrastRatio(topStripDefault, refBg)
                if (stripDefaultRatio < ColorContrast.WCAG_AA_CHROME) {
                    failures += "${palette.key}×${pack.key} topStrip default ${"%.2f".format(stripDefaultRatio)}:1 < ${ColorContrast.WCAG_AA_CHROME}"
                }
            }
        }

        assertTrue(
            "HUD surface high-contrast floor failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun sweepHeaderPropagatesContainerContrastAndAdaptsPrimaryAndOutlinedButtonsAcrossAll64Palettes() {
        val typo = Typography()
        val lcarsLayout = LayoutPacks.LCARS
        val standardLayout = LayoutPacks.DEFAULT
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "hc" else "normal"
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, lcarsLayout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, lcarsLayout, highContrast = highContrast)
                val look = LookResolver.resolve(lcarsLayout, cs, extra, highContrast = highContrast)
                val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = highContrast)
                val style = panelChromeStyle(
                    pack = lcarsLayout,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typo,
                    extra = extra,
                    resolvedLook = look,
                )

                val contrastColor = resolvePanelHeaderContainerContrastColor(style)
                assertNotNull("${palette.key}($mode) LCARS SWEEP header must propagate container contrast", contrastColor)
                val headerBg = style.headerBackground

                // OUTLINED ("Reset") button contrast against sweep header background
                val outlinedTextRatio = ColorContrast.contrastRatio(contrastColor!!, headerBg)
                if (outlinedTextRatio < look.textFloor) {
                    failures += "${palette.key}($mode) SWEEP OUTLINED text ${"%.2f".format(outlinedTextRatio)}:1 < ${look.textFloor}"
                }
                val outlinedBorder = resolveThemedContainerOutlinedButtonBorder(
                    borderColor = contrastColor,
                    enabled = true,
                    isRetroBevel = false,
                    look = look,
                    stateTokens = stateTokens,
                    containerBackgroundColor = headerBg,
                )
                assertNotNull(outlinedBorder)
                val outlinedBorderRatio = ColorContrast.contrastRatio((outlinedBorder!!.brush as SolidColor).value, headerBg)
                if (outlinedBorderRatio < look.chromeFloor) {
                    failures += "${palette.key}($mode) SWEEP OUTLINED border ${"%.2f".format(outlinedBorderRatio)}:1 < ${look.chromeFloor}"
                }

                // Disabled OUTLINED content and border contrast against sweep header background
                val (outlinedEnabledContent, outlinedDisabledContent) = resolveThemedContainerOutlinedButtonColors(
                    contentColor = contrastColor,
                    stateTokens = stateTokens,
                    containerBackgroundColor = headerBg,
                )
                assertEquals(contrastColor, outlinedEnabledContent)
                val outlinedDisabledContentRatio = ColorContrast.contrastRatio(outlinedDisabledContent, headerBg)
                if (outlinedDisabledContentRatio < look.chromeFloor) {
                    failures += "${palette.key}($mode) SWEEP OUTLINED disabled content " +
                        "${"%.2f".format(outlinedDisabledContentRatio)}:1 < ${look.chromeFloor}"
                }
                val outlinedDisabledBorder = resolveThemedContainerOutlinedButtonBorder(
                    borderColor = contrastColor,
                    enabled = false,
                    isRetroBevel = false,
                    look = look,
                    stateTokens = stateTokens,
                    containerBackgroundColor = headerBg,
                )
                assertNotNull(outlinedDisabledBorder)
                val outlinedDisabledBorderRatio = ColorContrast.contrastRatio(
                    (outlinedDisabledBorder!!.brush as SolidColor).value,
                    headerBg,
                )
                if (outlinedDisabledBorderRatio < look.chromeFloor) {
                    failures += "${palette.key}($mode) SWEEP OUTLINED disabled border " +
                        "${"%.2f".format(outlinedDisabledBorderRatio)}:1 < ${look.chromeFloor}"
                }

                // Disabled close icon tint contrast against sweep header background
                val disabledCloseTint = resolveToolPanelCloseIconTint(
                    tint = style.closeIconTint,
                    closeEnabled = false,
                    closeStyle = style.closeStyle,
                    stateTokens = stateTokens,
                    hostBackgroundColor = headerBg,
                )
                val disabledCloseTintRatio = ColorContrast.contrastRatio(disabledCloseTint, headerBg)
                if (disabledCloseTintRatio < look.chromeFloor) {
                    failures += "${palette.key}($mode) SWEEP CLOSE disabled tint " +
                        "${"%.2f".format(disabledCloseTintRatio)}:1 < ${look.chromeFloor}"
                }

                // PRIMARY ("Done") button adaptation against colliding sweep header background
                val adaptedPrimary = resolveThemedContainerPrimaryButtonColors(
                    containerContrastColor = contrastColor,
                    containerBackgroundColor = headerBg,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )
                assertNotNull("${palette.key}($mode) SWEEP PRIMARY button must adapt on cs.primary header", adaptedPrimary)
                val (primaryFill, primaryText) = adaptedPrimary!!
                val primaryFillRatio = ColorContrast.contrastRatio(primaryFill, headerBg)
                val primaryTextRatio = ColorContrast.contrastRatio(primaryText, primaryFill)
                if (primaryFillRatio < look.chromeFloor) {
                    failures += "${palette.key}($mode) SWEEP PRIMARY fill vs header ${"%.2f".format(primaryFillRatio)}:1 < ${look.chromeFloor}"
                }
                if (primaryTextRatio < look.textFloor) {
                    failures += "${palette.key}($mode) SWEEP PRIMARY text vs fill ${"%.2f".format(primaryTextRatio)}:1 < ${look.textFloor}"
                }

                // TEXT ("Reset") button enabled and disabled contrast against sweep header background
                val (textEnabled, textDisabled) = resolveThemedContainerTextButtonColors(
                    containerContrastColor = contrastColor,
                    containerBackgroundColor = headerBg,
                    stateTokens = stateTokens,
                )
                val textEnabledRatio = ColorContrast.contrastRatio(textEnabled, headerBg)
                val textDisabledRatio = ColorContrast.contrastRatio(textDisabled, headerBg)
                if (textEnabledRatio < look.textFloor) {
                    failures += "${palette.key}($mode) SWEEP TEXT enabled ${"%.2f".format(textEnabledRatio)}:1 < ${look.textFloor}"
                }
                if (textDisabledRatio < look.chromeFloor) {
                    failures += "${palette.key}($mode) SWEEP TEXT disabled ${"%.2f".format(textDisabledRatio)}:1 < ${look.chromeFloor}"
                }

                // TONAL button adaptation against sweep header background
                val defaultTonalFill = if (look.tonalButtonContainer.alpha < 1f) {
                    ColorContrast.compositeOver(look.tonalButtonContainer, headerBg)
                } else {
                    look.tonalButtonContainer.copy(alpha = 1f)
                }
                val defaultTonalRatio = ColorContrast.contrastRatio(defaultTonalFill, headerBg)
                val adaptedTonal = resolveThemedContainerTonalButtonColors(
                    containerContrastColor = contrastColor,
                    containerBackgroundColor = headerBg,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )
                if (defaultTonalRatio >= look.chromeFloor) {
                    assertNull(
                        "${palette.key}($mode) SWEEP TONAL must remain unchanged when default fill passes chromeFloor",
                        adaptedTonal,
                    )
                } else {
                    assertNotNull(
                        "${palette.key}($mode) SWEEP TONAL must adapt when default fill collides (${"%.2f".format(defaultTonalRatio)}:1)",
                        adaptedTonal,
                    )
                    val (tonalFill, tonalText) = adaptedTonal!!
                    val tonalFillRatio = ColorContrast.contrastRatio(tonalFill, headerBg)
                    val tonalTextRatio = ColorContrast.contrastRatio(tonalText, tonalFill)
                    if (tonalFillRatio < look.chromeFloor) {
                        failures += "${palette.key}($mode) SWEEP TONAL fill vs header ${"%.2f".format(tonalFillRatio)}:1 < ${look.chromeFloor}"
                    }
                    if (tonalTextRatio < look.textFloor) {
                        failures += "${palette.key}($mode) SWEEP TONAL text vs fill ${"%.2f".format(tonalTextRatio)}:1 < ${look.textFloor}"
                    }
                }

                // Standard transparent panel header must reset container contrast to null
                val stdCs = buildLinkpointColorScheme(palette, standardLayout, highContrast = highContrast)
                val stdExtra = buildLinkpointExtraColors(palette, standardLayout, highContrast = highContrast)
                val stdLook = LookResolver.resolve(standardLayout, stdCs, stdExtra, highContrast = highContrast)
                val stdStyle = panelChromeStyle(
                    pack = standardLayout,
                    accentColor = stdCs.primary,
                    colorScheme = stdCs,
                    typography = typo,
                    extra = stdExtra,
                    resolvedLook = stdLook,
                )
                assertNull(
                    "${palette.key}($mode) transparent standard header must reset container contrast to null",
                    resolvePanelHeaderContainerContrastColor(stdStyle),
                )
                val stdStateTokens = ThemedControlStateTokens.resolve(stdLook, stdCs, highContrast = highContrast)
                val (_, stdDisabledOutlinedContent) = resolveThemedContainerOutlinedButtonColors(
                    contentColor = stdLook.outlinedButtonContent,
                    stateTokens = stdStateTokens,
                    containerBackgroundColor = stdStyle.headerBackground,
                )
                assertEquals(
                    "${palette.key}($mode) transparent header must preserve default disabled outlined content",
                    stdStateTokens.buttonOutlinedDisabledContentColor,
                    stdDisabledOutlinedContent,
                )
                val stdDisabledOutlinedBorder = resolveThemedContainerOutlinedButtonBorder(
                    borderColor = stdLook.outlinedButtonContent,
                    enabled = false,
                    isRetroBevel = false,
                    look = stdLook,
                    stateTokens = stdStateTokens,
                    containerBackgroundColor = stdStyle.headerBackground,
                )
                assertNotNull(stdDisabledOutlinedBorder)
                assertEquals(
                    "${palette.key}($mode) transparent header must preserve default disabled outlined border",
                    stdStateTokens.buttonOutlinedDisabledBorderColor,
                    (stdDisabledOutlinedBorder!!.brush as SolidColor).value,
                )
                assertEquals(
                    "${palette.key}($mode) transparent header must preserve default disabled close tint",
                    stdStateTokens.iconButtonDisabledContentColor,
                    resolveToolPanelCloseIconTint(
                        tint = stdStyle.closeIconTint,
                        closeEnabled = false,
                        closeStyle = stdStyle.closeStyle,
                        stateTokens = stdStateTokens,
                        hostBackgroundColor = stdStyle.headerBackground,
                    ),
                )

                // PRIMARY button must remain unchanged when host surface already passes chromeFloor
                if (ColorContrast.contrastRatio(stdLook.primaryButtonContainer, stdCs.primaryContainer) >= stdLook.chromeFloor) {
                    assertNull(
                        "${palette.key}($mode) PRIMARY button must not override non-colliding primaryContainer",
                        resolveThemedContainerPrimaryButtonColors(
                            containerContrastColor = stdCs.onPrimaryContainer,
                            containerBackgroundColor = stdCs.primaryContainer,
                            look = stdLook,
                            colorScheme = stdCs,
                            stateTokens = ThemedControlStateTokens.resolve(stdLook, stdCs, highContrast = highContrast),
                        ),
                    )
                }

                // TONAL button must remain unchanged when host surface already passes chromeFloor
                val stdTonalFill = if (stdLook.tonalButtonContainer.alpha < 1f) {
                    ColorContrast.compositeOver(stdLook.tonalButtonContainer, stdCs.primaryContainer)
                } else {
                    stdLook.tonalButtonContainer.copy(alpha = 1f)
                }
                if (ColorContrast.contrastRatio(stdTonalFill, stdCs.primaryContainer) >= stdLook.chromeFloor) {
                    assertNull(
                        "${palette.key}($mode) TONAL button must not override non-colliding primaryContainer",
                        resolveThemedContainerTonalButtonColors(
                            containerContrastColor = stdCs.onPrimaryContainer,
                            containerBackgroundColor = stdCs.primaryContainer,
                            look = stdLook,
                            colorScheme = stdCs,
                            stateTokens = ThemedControlStateTokens.resolve(stdLook, stdCs, highContrast = highContrast),
                        ),
                    )
                }
            }
        }

        assertTrue(
            "LCARS SWEEP header button contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedContainerTonalButtonColorsHandlesGlossTreatmentAcrossAllPalettes() {
        val glossLayout = LayoutPacks.FRUTIGER_AERO
        val failures = mutableListOf<String>()
        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "HC" else "Normal"
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, glossLayout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, glossLayout, highContrast = highContrast)
                val look = LookResolver.resolve(glossLayout, cs, extra, highContrast = highContrast)
                val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = highContrast)
                val collidingHost = look.tonalButtonContainer.copy(alpha = 1f)
                val hostContrast = ColorContrast.bestOnColor(
                    container = collidingHost,
                    preferred = cs.onSecondaryContainer,
                    alternate = cs.onSurface,
                    minRatio = look.textFloor,
                )
                val adapted = resolveThemedContainerTonalButtonColors(
                    containerContrastColor = hostContrast,
                    containerBackgroundColor = collidingHost,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )
                assertNotNull("${palette.key}($mode) GLOSS TONAL must adapt on colliding host", adapted)
                val (fill, content) = adapted!!
                val fillRatio = ColorContrast.contrastRatio(fill, collidingHost)
                val baseTextRatio = ColorContrast.contrastRatio(content, fill)
                if (fillRatio < look.chromeFloor) {
                    failures += "${palette.key}($mode) GLOSS TONAL fill ${"%.2f".format(fillRatio)}:1 < ${look.chromeFloor}"
                }
                if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                    val expectedGlossContent = ColorContrast.bestOnGlossedColor(
                        base = fill,
                        highlight = ColorContrast.specularHighlightFor(cs),
                        preferred = collidingHost,
                        alternate = cs.onSurface,
                        minRatio = look.textFloor,
                    )
                    assertEquals(
                        "${palette.key}($mode) GLOSS TONAL content must delegate to ColorContrast.bestOnGlossedColor",
                        expectedGlossContent,
                        content,
                    )
                    val glossPeak = ColorContrast.aeroGlossCompositedSurface(
                        base = fill,
                        highlight = ColorContrast.specularHighlightFor(cs),
                    )
                    val glossTextRatio = ColorContrast.contrastRatio(content, glossPeak)
                    if (baseTextRatio < look.textFloor || glossTextRatio < look.textFloor) {
                        failures += "${palette.key}($mode) GLOSS TONAL text base=${"%.2f".format(baseTextRatio)}:1 gloss=${"%.2f".format(glossTextRatio)}:1 < ${look.textFloor}"
                    }
                } else if (baseTextRatio < look.textFloor) {
                    failures += "${palette.key}($mode) GLOSS TONAL text base=${"%.2f".format(baseTextRatio)}:1 < ${look.textFloor}"
                }
            }
        }
        assertTrue(
            "GLOSS TONAL container contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun canonicalLcarsShapeAndFloaterTokensPreserveGeometry() {
        val lcarsStandard = LayoutPacks.LCARS.copy(densityProfile = DensityProfile.STANDARD)
        val lcarsCompact = LayoutPacks.LCARS
        val defaults = LcarsChromeTokens.Default

        assertEquals(
            RoundedCornerShape(topStart = 24.dp, topEnd = 10.dp, bottomStart = 24.dp, bottomEnd = 10.dp),
            LookResolver.panelShapeFor(lcarsStandard),
        )
        assertEquals(defaults.panelShape, LookResolver.panelShapeFor(lcarsStandard))
        assertEquals(LookResolver.lcarsTokensFor(lcarsCompact).panelShape, LookResolver.panelShapeFor(lcarsCompact))
        assertEquals(
            RoundedCornerShape(topStart = 24.dp, topEnd = 10.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
            LookResolver.sheetTopShapeFor(lcarsStandard),
        )
        assertEquals(defaults.sheetTopShape, LookResolver.sheetTopShapeFor(lcarsStandard))
        assertEquals(LookResolver.lcarsTokensFor(lcarsCompact).sheetTopShape, LookResolver.sheetTopShapeFor(lcarsCompact))
        assertEquals(
            RoundedCornerShape(topStart = 24.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 10.dp),
            LookResolver.sheetLeadingEdgeShapeFor(lcarsStandard),
        )
        assertEquals(defaults.sheetLeadingEdgeShape, LookResolver.sheetLeadingEdgeShapeFor(lcarsStandard))
        assertEquals(
            LookResolver.lcarsTokensFor(lcarsCompact).sheetLeadingEdgeShape,
            LookResolver.sheetLeadingEdgeShapeFor(lcarsCompact),
        )
        assertEquals(
            RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 999.dp, bottomEnd = 999.dp),
            LookResolver.inputShapeFor(lcarsStandard),
        )
        assertEquals(defaults.inputShape, LookResolver.inputShapeFor(lcarsStandard))
        assertEquals(LookResolver.lcarsTokensFor(lcarsCompact).inputShape, LookResolver.inputShapeFor(lcarsCompact))
        assertEquals(
            RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 12.dp, bottomEnd = 12.dp),
            LookResolver.multilineInputShapeFor(lcarsStandard),
        )
        assertEquals(defaults.multilineInputShape, LookResolver.multilineInputShapeFor(lcarsStandard))
        assertEquals(LookResolver.lcarsTokensFor(lcarsCompact).multilineInputShape, LookResolver.multilineInputShapeFor(lcarsCompact))
        assertEquals(16.dp, defaults.pillInputEndClearance)

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            if (pack.look.card == CardStyle.CAP) {
                val expectedMultiline = LookResolver.lcarsTokensFor(pack).multilineInputShape
                assertEquals(expectedMultiline, LookResolver.multilineInputShapeFor(pack))
                assertEquals(expectedMultiline, resolved.multilineInputShape)
            } else {
                assertEquals(
                    "${pack.key} multilineInputShapeFor must delegate to inputShapeFor",
                    LookResolver.inputShapeFor(pack),
                    LookResolver.multilineInputShapeFor(pack),
                )
                assertEquals(
                    "${pack.key} ResolvedLook.multilineInputShape must equal inputShape",
                    resolved.inputShape,
                    resolved.multilineInputShape,
                )
            }
        }

        assertEquals(8.dp, defaults.sweepDeskBottomCornerDelta)
        assertEquals(24.dp, defaults.floaterElbowBadgeMaxCapRadius)
        assertEquals(RectangleShape, defaults.floaterElbowBadgeShape(0.dp))
        assertEquals(
            RoundedCornerShape(topStart = 16.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            defaults.floaterElbowBadgeShape(16.dp),
        )
        assertEquals(
            RoundedCornerShape(topStart = 24.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            defaults.floaterElbowBadgeShape(32.dp),
        )
    }

    @Test
    fun lcarsSlot3HighContrastSeparationOrDualRingParityMeetsFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        val hcChromeFloor = ColorContrast.WCAG_HIGH_CONTRAST_CHROME
        val hcTextFloor = ColorContrast.WCAG_HIGH_CONTRAST_TEXT

        for (palette in Palettes.ALL) {
            val normalCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = false)
            val normalLcars = resolveLcarsChromeColors(normalCs, highContrast = false)
            val normalSlot3 = normalLcars.inactivePrimaryBlocks[3]
            assertEquals(
                "${palette.key}(normal): slot 3 must not emit borderColor in normal mode",
                Color.Unspecified,
                normalSlot3.borderColor,
            )
            assertEquals(
                "${palette.key}(normal): slot 3 must not emit borderSeparatorColor in normal mode",
                Color.Unspecified,
                normalSlot3.borderSeparatorColor,
            )

            val hcCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = true)
            val hcLcars = resolveLcarsChromeColors(hcCs, highContrast = true)
            val active = hcLcars.activePrimaryBlock
            val slot3 = hcLcars.inactivePrimaryBlocks[3]
            val backdrops = listOf(hcCs.background.copy(alpha = 1f), hcCs.surface.copy(alpha = 1f))

            val fgRatio = ColorContrast.contrastRatio(slot3.foreground, slot3.background)
            if (fgRatio < hcTextFloor) {
                failures += "${palette.key}(hc): slot3 fg vs bg = ${"%.2f".format(fgRatio)}:1 < $hcTextFloor"
            }
            val codeRatio = ColorContrast.contrastRatio(slot3.codeColor, slot3.background)
            if (codeRatio < hcTextFloor) {
                failures += "${palette.key}(hc): slot3 code vs bg = ${"%.2f".format(codeRatio)}:1 < $hcTextFloor"
            }
            backdrops.forEachIndexed { idx, backdrop ->
                val bgRatio = ColorContrast.contrastRatio(slot3.background, backdrop)
                if (bgRatio < hcChromeFloor) {
                    failures += "${palette.key}(hc): slot3 bg vs backdrop[$idx] = ${"%.2f".format(bgRatio)}:1 < $hcChromeFloor"
                }
            }

            val vsActive = ColorContrast.contrastRatio(slot3.background, active.background)
            if (vsActive < hcChromeFloor) {
                if (slot3.borderSeparatorColor == Color.Unspecified || slot3.borderColor == Color.Unspecified) {
                    failures += "${palette.key}(hc): slot3 vs activePrimaryBg = ${"%.2f".format(vsActive)}:1 < $hcChromeFloor without dual-ring separator"
                } else {
                    val sepVsFill = ColorContrast.contrastRatio(slot3.borderSeparatorColor, slot3.background)
                    if (sepVsFill < hcChromeFloor) {
                        failures += "${palette.key}(hc): slot3 borderSeparatorColor vs bg = ${"%.2f".format(sepVsFill)}:1 < $hcChromeFloor"
                    }
                    val outerVsSep = ColorContrast.contrastRatio(slot3.borderColor, slot3.borderSeparatorColor)
                    if (outerVsSep < hcChromeFloor) {
                        failures += "${palette.key}(hc): slot3 borderColor vs borderSeparatorColor = ${"%.2f".format(outerVsSep)}:1 < $hcChromeFloor"
                    }
                    backdrops.forEachIndexed { idx, backdrop ->
                        val outerVsBackdrop = ColorContrast.contrastRatio(slot3.borderColor, backdrop)
                        if (outerVsBackdrop < hcChromeFloor) {
                            failures += "${palette.key}(hc): slot3 borderColor vs backdrop[$idx] = ${"%.2f".format(outerVsBackdrop)}:1 < $hcChromeFloor"
                        }
                    }
                }
            }
        }

        assertTrue(
            "LCARS slot 3 high-contrast separation failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsSweepDeskFloaterBordersEnforce2dpFloorInHighContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        val hcChromeFloor = ColorContrast.WCAG_HIGH_CONTRAST_CHROME

        for (palette in Palettes.ALL) {
            val normalCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = false)
            val normalExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, normalCs, highContrast = false)
            val normalLook = LookResolver.resolve(
                layout = LayoutPacks.LCARS,
                colorScheme = normalCs,
                extra = normalExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = false,
            )
            val hcCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(
                layout = LayoutPacks.LCARS,
                colorScheme = hcCs,
                extra = hcExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = true,
            )

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(false, true)) {
                    val tag = "${palette.key}[active=$isActive,shaded=$isShaded]"
                    val normalChrome = normalLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    if (normalChrome.borderWidth != 0.dp) {
                        failures += "$tag(normal): expected 0.dp borderWidth, got ${normalChrome.borderWidth}"
                    }
                    if (normalChrome.border != null) {
                        failures += "$tag(normal): expected null border for borderless LCARS sweep-desk, got ${normalChrome.border}"
                    }

                    val hcChrome = hcLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    if (hcChrome.borderWidth < 2.dp) {
                        failures += "$tag(hc): borderWidth ${hcChrome.borderWidth} < 2.dp"
                    }
                    val hcBorder = hcChrome.border
                    if (hcBorder == null) {
                        failures += "$tag(hc): border is null"
                    } else {
                        if (hcBorder.width < 2.dp) {
                            failures += "$tag(hc): border.width ${hcBorder.width} < 2.dp"
                        }
                        val borderColor = (hcBorder.brush as? SolidColor)?.value
                        if (borderColor == null) {
                            failures += "$tag(hc): border brush is not SolidColor"
                        } else {
                            val ratio = ColorContrast.contrastRatio(borderColor, hcChrome.windowSurface)
                            if (ratio < hcChromeFloor) {
                                failures += "$tag(hc): border vs windowSurface = ${"%.2f".format(ratio)}:1 < $hcChromeFloor"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "LCARS sweep-desk floater border failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsCardStyleCapEmits2dpHighContrastCardBorderAndErrorStateBlockBorderAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        val hcChromeFloor = ColorContrast.WCAG_HIGH_CONTRAST_CHROME

        for (palette in Palettes.ALL) {
            val normalCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = false)
            val normalExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, normalCs, highContrast = false)
            val normalLook = LookResolver.resolve(
                layout = LayoutPacks.LCARS,
                colorScheme = normalCs,
                extra = normalExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = false,
            )
            assertNull("${palette.key}(normal): CardStyle.CAP cardBorder must stay null", normalLook.cardBorder)
            assertNull("${palette.key}(normal): CardStyle.CAP panelBorder must stay null", normalLook.panelBorder)
            assertNull(
                "${palette.key}(normal): resolvePanelChromeBorder must stay null for LCARS",
                resolvePanelChromeBorder(
                    pack = LayoutPacks.LCARS,
                    resolved = normalLook,
                    colorScheme = normalCs,
                    accentColor = normalCs.primary,
                    containerColor = normalLook.panelSurface,
                    glassEnabled = true,
                ),
            )

            val hcCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(
                layout = LayoutPacks.LCARS,
                colorScheme = hcCs,
                extra = hcExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = true,
            )

            val panelBorder = hcLook.panelBorder
            if (panelBorder == null) {
                failures += "${palette.key}(hc): CardStyle.CAP panelBorder is null"
            } else {
                if (panelBorder.width < 2.dp) {
                    failures += "${palette.key}(hc): CardStyle.CAP panelBorder.width ${panelBorder.width} < 2.dp"
                }
                val color = (panelBorder.brush as? SolidColor)?.value
                if (color == null) {
                    failures += "${palette.key}(hc): CardStyle.CAP panelBorder brush is not SolidColor"
                } else {
                    val panelRatio = ColorContrast.contrastRatio(color, hcLook.panelSurface)
                    if (panelRatio < hcChromeFloor) {
                        failures += "${palette.key}(hc): CardStyle.CAP panelBorder vs panelSurface = ${"%.2f".format(panelRatio)}:1 < $hcChromeFloor"
                    }
                    val cardRatio = ColorContrast.contrastRatio(color, hcLook.cardContrastSurface)
                    if (cardRatio < hcChromeFloor) {
                        failures += "${palette.key}(hc): CardStyle.CAP panelBorder vs cardContrastSurface = ${"%.2f".format(cardRatio)}:1 < $hcChromeFloor"
                    }
                }
                assertEquals(
                    "${palette.key}(hc): resolvePanelChromeBorder must return high-contrast panelBorder for LCARS",
                    panelBorder,
                    resolvePanelChromeBorder(
                        pack = LayoutPacks.LCARS,
                        resolved = hcLook,
                        colorScheme = hcCs,
                        accentColor = hcCs.primary,
                        containerColor = hcLook.panelSurface,
                        glassEnabled = true,
                    ),
                )
                assertEquals(
                    "${palette.key}(hc): viewportOverlayBorder must inherit high-contrast panelBorder for LCARS",
                    panelBorder,
                    hcLook.viewportOverlayBorder,
                )
                assertEquals(
                    "${palette.key}(hc): ThemedSurface(PANEL) must inherit high-contrast panelBorder for LCARS",
                    panelBorder,
                    resolveThemedSurfaceStyle(
                        look = hcLook,
                        colorScheme = hcCs,
                        role = ThemedSurfaceRole.PANEL,
                    ).border,
                )
                assertEquals(
                    "${palette.key}(hc): ThemedDropdownMenu must inherit high-contrast panelBorder for LCARS",
                    panelBorder,
                    resolveThemedDropdownContainerStyle(hcLook).border,
                )
            }

            val cardBorder = hcLook.cardBorder
            if (cardBorder == null) {
                failures += "${palette.key}(hc): CardStyle.CAP cardBorder is null"
            } else {
                if (cardBorder.width < 2.dp) {
                    failures += "${palette.key}(hc): CardStyle.CAP cardBorder.width ${cardBorder.width} < 2.dp"
                }
                val color = (cardBorder.brush as? SolidColor)?.value
                if (color == null) {
                    failures += "${palette.key}(hc): CardStyle.CAP cardBorder brush is not SolidColor"
                } else {
                    val ratio = ColorContrast.contrastRatio(color, hcLook.cardContrastSurface)
                    if (ratio < hcChromeFloor) {
                        failures += "${palette.key}(hc): CardStyle.CAP cardBorder vs cardContrastSurface = ${"%.2f".format(ratio)}:1 < $hcChromeFloor"
                    }
                }
            }

            val errorChrome = resolveFeedbackCardChrome(
                look = hcLook,
                colorScheme = hcCs,
                accentColor = hcCs.error,
                isActive = true,
                containerColor = hcCs.subtleContainerTint(ContainerTone.ERROR, highContrast = true),
            )
            val errorBorder = errorChrome.border
            if (errorBorder == null) {
                failures += "${palette.key}(hc): LCARS ERROR feedback card border is null"
            } else if (errorBorder.width < 2.dp) {
                failures += "${palette.key}(hc): LCARS ERROR feedback card border width ${errorBorder.width} < 2.dp"
            }
        }

        assertTrue(
            "LCARS CardStyle.CAP high-contrast border failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsHighContrastFeedbackIconsMeet7to1AcrossAll7TonesAndAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        val hcTextFloor = ColorContrast.WCAG_HIGH_CONTRAST_TEXT

        for (palette in Palettes.ALL) {
            val hcCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(
                layout = LayoutPacks.LCARS,
                colorScheme = hcCs,
                extra = hcExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = true,
            )
            val tones = listOf(
                "error" to hcCs.error,
                "warn" to hcExtra.warn,
                "ok" to hcExtra.ok,
                "info" to hcExtra.info,
                "primary" to hcCs.primary,
                "secondary" to hcCs.secondary,
                "tertiary" to hcCs.tertiary,
            )
            val containerCases = listOf(
                "default" to null,
                "subtleError" to hcCs.subtleContainerTint(ContainerTone.ERROR, highContrast = true),
            )

            for ((toneName, accent) in tones) {
                for ((containerName, containerColor) in containerCases) {
                    val tag = "${palette.key}[$toneName/$containerName]"
                    val chrome = resolveFeedbackCardChrome(
                        look = hcLook,
                        colorScheme = hcCs,
                        accentColor = accent,
                        isActive = true,
                        containerColor = containerColor,
                    )
                    assertEquals(
                        "$tag: iconBoxContainerColor alpha must remain 0.14f",
                        accent.copy(alpha = 0.14f),
                        chrome.iconBoxContainerColor,
                    )

                    val surfaceHighBg = ColorContrast.compositeOver(
                        chrome.iconBoxContainerColor,
                        hcCs.surfaceContainerHigh.copy(alpha = 1f),
                    )
                    val ratioOnSurfaceHigh = ColorContrast.compositedContrastRatio(chrome.iconTint, surfaceHighBg)
                    if (ratioOnSurfaceHigh < hcTextFloor - 0.01) {
                        failures += "$tag: iconTint vs surfaceContainerHigh+0.14 = ${"%.2f".format(ratioOnSurfaceHigh)}:1 < $hcTextFloor"
                    }

                    val rawCardSurface = containerColor ?: hcLook.cardContrastSurface
                    val effectiveCardSurface = if (rawCardSurface.alpha < 1f) {
                        ColorContrast.compositeOver(rawCardSurface, hcLook.cardContrastSurface)
                    } else {
                        rawCardSurface
                    }
                    val cardSurfaceBg = ColorContrast.compositeOver(chrome.iconBoxContainerColor, effectiveCardSurface)
                    val ratioOnCardSurface = ColorContrast.compositedContrastRatio(chrome.iconTint, cardSurfaceBg)
                    if (ratioOnCardSurface < hcTextFloor - 0.01) {
                        failures += "$tag: iconTint vs cardSurface+0.14 = ${"%.2f".format(ratioOnCardSurface)}:1 < $hcTextFloor"
                    }
                }
            }
        }

        assertTrue(
            "LCARS high-contrast feedback icon contrast failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
