package app.linkpoint.viewer.theme

import androidx.compose.ui.unit.dp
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
            assertTrue("${layout.key} sectionCapWidth must be > 0", tokens.sectionCapWidth > 0.dp)
            assertTrue("${layout.key} settingsCapWidth must be > 0", tokens.settingsCapWidth > 0.dp)
            assertTrue("${layout.key} dragHandlePrimaryWidth must be > 0", tokens.dragHandlePrimaryWidth > 0.dp)
            assertTrue("${layout.key} dragHandleSecondaryWidth must be > 0", tokens.dragHandleSecondaryWidth > 0.dp)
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
                scheme.background.copy(alpha = 0.94f),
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
}
