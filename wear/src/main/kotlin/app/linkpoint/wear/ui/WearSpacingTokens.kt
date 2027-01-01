package app.linkpoint.wear.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.protolayout.DimensionBuilders

/**
 * Named Wear OS spacing and corner dimension tokens backed by [GeneratedWearDesignTokens].
 *
 * All `:wear` Compose screens and ProtoLayout tiles consume these tokens instead of inline
 * `.dp` or `DimensionBuilders.dp(...)` literals.
 */
object WearSpacingTokens {
    val ScreenHorizontalPadding: Dp = GeneratedWearDesignTokens.SCREEN_HORIZONTAL_PADDING_DP.dp
    val ScreenVerticalPadding: Dp = GeneratedWearDesignTokens.SCREEN_VERTICAL_PADDING_DP.dp
    val ScreenContentPadding: PaddingValues = PaddingValues(
        horizontal = ScreenHorizontalPadding,
        vertical = ScreenVerticalPadding,
    )
    val ListItemSpacing: Dp = GeneratedWearDesignTokens.LIST_ITEM_SPACING_DP.dp
    val ActionRowSpacing: Dp = GeneratedWearDesignTokens.ACTION_ROW_SPACING_DP.dp
    val OfferActionRowMinWidth: Dp = 180.dp

    val TilePillCornerRadius: DimensionBuilders.DpProp =
        DimensionBuilders.dp(GeneratedWearDesignTokens.TILE_PILL_CORNER_RADIUS_DP)
    val TilePillHorizontalPadding: DimensionBuilders.DpProp =
        DimensionBuilders.dp(GeneratedWearDesignTokens.TILE_PILL_HORIZONTAL_PADDING_DP)
    val TilePillVerticalPadding: DimensionBuilders.DpProp =
        DimensionBuilders.dp(GeneratedWearDesignTokens.TILE_PILL_VERTICAL_PADDING_DP)
    val TileSpacer: DimensionBuilders.DpProp =
        DimensionBuilders.dp(GeneratedWearDesignTokens.TILE_SPACER_DP)
    val TileActionIconSize: DimensionBuilders.DpProp = DimensionBuilders.dp(20f)
    val TileActionIconGap: DimensionBuilders.DpProp = DimensionBuilders.dp(4f)
}
