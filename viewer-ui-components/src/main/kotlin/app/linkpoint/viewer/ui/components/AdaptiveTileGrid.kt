package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
import app.linkpoint.viewer.ui.resolveAdaptiveTileColumnCount

/**
 * Shared width-driven adaptive tile grid scaling smoothly from `1` up to [maxColumns] columns
 * based on available container width and [minColumnWidth], collapsing to a single vertical column
 * on ultra-compact widths or when [currentEffectiveFontScale] reaches [collapseFontScale]
 * (default `1.5f`).
 */
@Composable
fun <T> AdaptiveTileGrid(
    items: List<T>,
    minColumnWidth: Dp,
    modifier: Modifier = Modifier,
    maxColumns: Int = 4,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
    itemContent: @Composable (item: T, itemModifier: Modifier) -> Unit,
) {
    val effectiveFontScale = currentEffectiveFontScale()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = resolveAdaptiveTileColumnCount(
            containerWidth = maxWidth,
            effectiveFontScale = effectiveFontScale,
            minColumnWidth = minColumnWidth,
            horizontalSpacing = horizontalSpacing,
            maxColumns = maxColumns,
            collapseFontScale = collapseFontScale,
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
        ) {
            if (columns == 1) {
                for (item in items) {
                    itemContent(item, Modifier.fillMaxWidth())
                }
            } else {
                for (rowItems in items.chunked(columns)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                    ) {
                        for (item in rowItems) {
                            itemContent(item, Modifier.weight(1f))
                        }
                        repeat(columns - rowItems.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Column cap for full-width [PanelContentWidthPolicy.WIDE_GRID] galleries (Inventory, Outfits,
 * Starters, and Offline Companion Hub) so tablet viewports scale up to 6–8 columns instead of
 * stretching tile cards past 280dp.
 */
const val WIDE_GRID_MAX_COLUMNS = 8

/**
 * Shared lazy width-driven adaptive tile grid scaling from `1` up to [maxColumns] columns based
 * on available container width minus horizontal [contentPadding] and [minColumnWidth], collapsing
 * to a single vertical column on narrow widths or when [currentEffectiveFontScale] reaches
 * [collapseFontScale] (default `1.5f`).
 *
 * The caller [modifier] is applied to the outer [BoxWithConstraints] so weighted parents such as
 * [Column] work cleanly, while [gridModifier] (for example `Modifier.testTag(...)`) is applied
 * directly to the inner [LazyVerticalGrid] alongside [Modifier.fillMaxSize].
 */
@Composable
fun ResponsiveLazyTileGrid(
    minColumnWidth: Dp,
    modifier: Modifier = Modifier,
    gridModifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalArrangement: Arrangement.Horizontal =
        Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    verticalArrangement: Arrangement.Vertical =
        Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    maxColumns: Int = 4,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
    content: LazyGridScope.() -> Unit,
) {
    val effectiveFontScale = currentEffectiveFontScale()
    val layoutDirection = LocalLayoutDirection.current
    val horizontalContentPadding =
        contentPadding.calculateStartPadding(layoutDirection) +
            contentPadding.calculateEndPadding(layoutDirection)
    BoxWithConstraints(modifier = modifier) {
        val availableWidth = (maxWidth - horizontalContentPadding).coerceAtLeast(0.dp)
        val columns = resolveAdaptiveTileColumnCount(
            containerWidth = availableWidth,
            effectiveFontScale = effectiveFontScale,
            minColumnWidth = minColumnWidth,
            horizontalSpacing = horizontalArrangement.spacing,
            maxColumns = maxColumns,
            collapseFontScale = collapseFontScale,
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            modifier = Modifier
                .fillMaxSize()
                .then(gridModifier),
            contentPadding = contentPadding,
            horizontalArrangement = horizontalArrangement,
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}
