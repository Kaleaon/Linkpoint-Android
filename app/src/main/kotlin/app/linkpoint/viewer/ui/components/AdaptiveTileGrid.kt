package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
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
internal fun <T> AdaptiveTileGrid(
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
