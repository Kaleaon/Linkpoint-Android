package app.linkpoint.wear.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.protolayout.DimensionBuilders

/**
 * Named Wear OS spacing, safe-inset, and corner dimension tokens backed by
 * [GeneratedWearDesignTokens] and the canonical wearable ergonomics contract
 * (`wearable-ergonomics.v1.json`).
 *
 * All `:wear` Compose screens and ProtoLayout tiles consume these tokens instead of inline
 * `.dp` or `DimensionBuilders.dp(...)` literals.
 */
object WearSpacingTokens {
    const val HorizontalInsetPercent: Float = 5.2f
    const val TopInsetPercent: Float = 12.5f
    const val BottomInsetPercent: Float = 16.0f
    const val ReferenceViewportDp: Int = 192
    const val BinaryActionStackThresholdDp: Int = 210

    val ListItemSpacing: Dp = 4.dp
    val SectionSpacing: Dp = 8.dp
    val SectionHeaderTopSpacing: Dp = SectionSpacing - ListItemSpacing
    val ActionRowSpacing: Dp = GeneratedWearDesignTokens.ACTION_ROW_SPACING_DP.dp
    val BinaryActionGap: Dp = 6.dp
    val MinTouchTarget: Dp = 48.dp
    val LeadingIconSize: Dp = 18.dp
    val LeadingIconGap: Dp = 8.dp
    val LeadingIconEndPadding: Dp = 2.dp
    val OfferActionRowMinWidth: Dp = BinaryActionStackThresholdDp.dp

    val ScreenHorizontalPadding: Dp = (ReferenceViewportDp * (HorizontalInsetPercent / 100f)).dp
    val ScreenVerticalPadding: Dp = (ReferenceViewportDp * (TopInsetPercent / 100f)).dp
    val ScreenContentPadding: PaddingValues = screenContentPadding(
        screenWidthDp = ReferenceViewportDp,
        screenHeightDp = ReferenceViewportDp,
    )

    /**
     * Computes percentage-based round safe insets (`5.2%` horizontal, `12.5%` top, `16.0%` bottom)
     * for the given Wear OS viewport dimensions in dp.
     */
    fun screenContentPadding(
        screenWidthDp: Int,
        screenHeightDp: Int,
    ): PaddingValues {
        val effectiveWidth = if (screenWidthDp > 0) screenWidthDp else ReferenceViewportDp
        val effectiveHeight = if (screenHeightDp > 0) screenHeightDp else ReferenceViewportDp
        val horizontal = (effectiveWidth * (HorizontalInsetPercent / 100f)).dp
        val top = (effectiveHeight * (TopInsetPercent / 100f)).dp
        val bottom = (effectiveHeight * (BottomInsetPercent / 100f)).dp
        return PaddingValues(
            start = horizontal,
            top = top,
            end = horizontal,
            bottom = bottom,
        )
    }

    /**
     * Remembers percentage-based round safe insets for the active Wear OS viewport configuration.
     */
    @Composable
    fun rememberScreenContentPadding(): PaddingValues {
        val configuration = LocalConfiguration.current
        val widthDp = configuration.screenWidthDp
        val heightDp = configuration.screenHeightDp
        return remember(widthDp, heightDp) {
            screenContentPadding(
                screenWidthDp = widthDp,
                screenHeightDp = heightDp,
            )
        }
    }

    val TilePillCornerRadius: DimensionBuilders.DpProp =
        DimensionBuilders.dp(GeneratedWearDesignTokens.TILE_PILL_CORNER_RADIUS_DP)
    val TileRuleRailCornerRadius: DimensionBuilders.DpProp =
        DimensionBuilders.dp(GeneratedWearDesignTokens.TILE_RULE_RAIL_CORNER_RADIUS_DP)
    val TileRuleRailHairlineWidth: DimensionBuilders.DpProp = DimensionBuilders.dp(72f)
    val TileRuleRailHairlineThickness: DimensionBuilders.DpProp =
        DimensionBuilders.dp(GeneratedWearDesignTokens.RULE_RAIL_HAIRLINE_DP)
    val TileLcarsAccentBarWidth: DimensionBuilders.DpProp = DimensionBuilders.dp(64f)
    val TileLcarsAccentBarHeight: DimensionBuilders.DpProp = DimensionBuilders.dp(4f)
    val TileLcarsAccentBarCornerRadius: DimensionBuilders.DpProp = DimensionBuilders.dp(2f)
    val TilePillHorizontalPadding: DimensionBuilders.DpProp =
        DimensionBuilders.dp(GeneratedWearDesignTokens.TILE_PILL_HORIZONTAL_PADDING_DP)
    val TilePillVerticalPadding: DimensionBuilders.DpProp =
        DimensionBuilders.dp(GeneratedWearDesignTokens.TILE_PILL_VERTICAL_PADDING_DP)
    val TileSpacer: DimensionBuilders.DpProp =
        DimensionBuilders.dp(GeneratedWearDesignTokens.TILE_SPACER_DP)
    val TileActionIconSize: DimensionBuilders.DpProp = DimensionBuilders.dp(20f)
    val TileActionIconGap: DimensionBuilders.DpProp = DimensionBuilders.dp(4f)

    val RuleRailHairlineWidth: Dp = GeneratedWearDesignTokens.RULE_RAIL_HAIRLINE_DP.dp
    val RuleRailContainerCornerRadius: Dp = GeneratedWearDesignTokens.TILE_RULE_RAIL_CORNER_RADIUS_DP.dp
    val DefaultContainerCornerRadius: Dp = GeneratedWearDesignTokens.TILE_PILL_CORNER_RADIUS_DP.dp
    val RuleRailHeaderRuleGap: Dp = 3.dp
    const val LcarsHeaderAccentWidthFraction: Float = 0.6f
    val LcarsHeaderAccentGap: Dp = 3.dp
    val LcarsHeaderAccentHeight: Dp = 4.dp
    val LcarsAccentBarCornerRadius: Dp = 2.dp
    val ZeroDp: Dp = 0.dp
}
