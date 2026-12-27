package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.ui.components.hudChipBackgroundColor
import org.junit.Assert.assertEquals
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
            assertTrue("${layout.key} toolHeaderHorizontalPadding must be > 0", tokens.toolHeaderHorizontalPadding > 0.dp)
            assertTrue("${layout.key} toolHeaderVerticalPadding must be > 0", tokens.toolHeaderVerticalPadding > 0.dp)
            assertTrue(
                "${layout.key} slimRailLabelLetterSpacing must be > 0.sp",
                tokens.slimRailLabelLetterSpacing.isSp && tokens.slimRailLabelLetterSpacing.value > 0f,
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
        assertEquals(0.2.sp, standard.slimRailLabelLetterSpacing)
        assertEquals(0.8.sp, standard.labelLetterSpacing)
        assertEquals(1.2.sp, standard.headerTitleLetterSpacing)
        assertEquals(1.6.sp, standard.sweepTitleLetterSpacing)
    }

    @Test
    fun canonicalLcarsShapeAndFloaterTokensPreserveGeometry() {
        val lcars = LayoutPacks.LCARS
        val defaults = LcarsChromeTokens.Default

        assertEquals(
            RoundedCornerShape(topStart = 24.dp, topEnd = 10.dp, bottomStart = 24.dp, bottomEnd = 10.dp),
            LookResolver.panelShapeFor(lcars),
        )
        assertEquals(defaults.panelShape, LookResolver.panelShapeFor(lcars))
        assertEquals(
            RoundedCornerShape(topStart = 24.dp, topEnd = 10.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
            LookResolver.sheetTopShapeFor(lcars),
        )
        assertEquals(defaults.sheetTopShape, LookResolver.sheetTopShapeFor(lcars))
        assertEquals(
            RoundedCornerShape(topStart = 24.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 10.dp),
            LookResolver.sheetLeadingEdgeShapeFor(lcars),
        )
        assertEquals(defaults.sheetLeadingEdgeShape, LookResolver.sheetLeadingEdgeShapeFor(lcars))
        assertEquals(
            RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 999.dp, bottomEnd = 999.dp),
            LookResolver.inputShapeFor(lcars),
        )
        assertEquals(defaults.inputShape, LookResolver.inputShapeFor(lcars))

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
}
