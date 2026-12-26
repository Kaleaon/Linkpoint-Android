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
import app.linkpoint.viewer.ui.ADAPTIVE_TWO_COLUMN_MIN_WIDTH
import app.linkpoint.viewer.ui.LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
import app.linkpoint.viewer.ui.resolveAdaptiveColumnCount

/**
 * Shared two-column adaptive grid that collapses to a single vertical column when the available
 * container width drops below [minTwoColumnWidth] or [currentEffectiveFontScale] reaches
 * [collapseFontScale] (default `1.5f`).
 *
 * Replaces fixed `.chunked(2)` row loops so tiles and labels remain readable on narrow phones
 * (`320dp`) and under `1.5x`–`2.0x` accessibility text scaling.
 */
@Composable
internal fun <T> AdaptiveTwoColumnGrid(
    items: List<T>,
    modifier: Modifier = Modifier.fillMaxWidth(),
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    minTwoColumnWidth: Dp = ADAPTIVE_TWO_COLUMN_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
    itemContent: @Composable (item: T, itemModifier: Modifier) -> Unit,
) {
    val effectiveFontScale = currentEffectiveFontScale()
    BoxWithConstraints(modifier = modifier) {
        val columns = resolveAdaptiveColumnCount(
            containerWidth = maxWidth,
            effectiveFontScale = effectiveFontScale,
            maxColumns = 2,
            minTwoColumnWidth = minTwoColumnWidth,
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
                        if (rowItems.size < columns) {
                            Spacer(Modifier.weight((columns - rowItems.size).toFloat()))
                        }
                    }
                }
            }
        }
    }
}
