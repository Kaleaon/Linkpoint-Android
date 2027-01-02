package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.ADAPTIVE_TWO_COLUMN_MIN_WIDTH
import app.linkpoint.viewer.ui.LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
import app.linkpoint.viewer.ui.resolveAdaptiveColumnCount

val ADAPTIVE_TWO_COLUMN_FORM_ROW_MIN_WIDTH: Dp = 300.dp

/**
 * Pure width- and font-scale-aware predicate deciding whether a two-column form field row
 * should stack vertically to prevent mid-word label wrapping.
 */
fun shouldStackTwoColumnFormRow(
    maxWidth: Dp,
    fontScale: Float = 1f,
    minTwoColumnWidth: Dp = ADAPTIVE_TWO_COLUMN_FORM_ROW_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Boolean = maxWidth < minTwoColumnWidth || fontScale >= collapseFontScale

/**
 * Shared adaptive two-column form row that renders [first] and [second] side by side when
 * available width and font scale allow readable labels, and stacks them vertically in a single
 * column on narrow viewports or large font scales (`>= 1.5x`) without disposing focused inputs.
 *
 * Optional [firstWeight] and [secondWeight] control horizontal proportions in two-column row
 * mode while stacked vertical mode always gives both slots full container width.
 */
@Composable
fun AdaptiveTwoColumnFormRow(
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    firstWeight: Float = 1f,
    secondWeight: Float = 1f,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    minTwoColumnWidth: Dp = ADAPTIVE_TWO_COLUMN_FORM_ROW_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
    itemVerticalAlignment: Alignment.Vertical = Alignment.Top,
) {
    require(firstWeight.isFinite() && firstWeight > 0f) {
        "firstWeight must be finite and > 0f, got $firstWeight"
    }
    require(secondWeight.isFinite() && secondWeight > 0f) {
        "secondWeight must be finite and > 0f, got $secondWeight"
    }
    val effectiveFontScale = currentEffectiveFontScale()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val stacked = shouldStackTwoColumnFormRow(
            maxWidth = maxWidth,
            fontScale = effectiveFontScale,
            minTwoColumnWidth = minTwoColumnWidth,
            collapseFontScale = collapseFontScale,
        )
        MovableReflowRowOrColumn(
            useRow = !stacked,
            primaryContent = first,
            secondaryContent = second,
            horizontalSpacing = horizontalSpacing,
            verticalSpacing = verticalSpacing,
            rowVerticalAlignment = itemVerticalAlignment,
            primaryRowModifier = { Modifier.weight(firstWeight) },
            secondaryRowModifier = { Modifier.weight(secondWeight) },
            primaryColumnModifier = { Modifier.fillMaxWidth() },
            secondaryColumnModifier = { Modifier.fillMaxWidth() },
        )
    }
}

/**
 * Shared two-column adaptive grid that collapses to a single vertical column when the available
 * container width drops below [minTwoColumnWidth] or [currentEffectiveFontScale] reaches
 * [collapseFontScale] (default `1.5f`).
 *
 * Replaces fixed `.chunked(2)` row loops so tiles and labels remain readable on narrow phones
 * (`320dp`) and under `1.5x`–`2.0x` accessibility text scaling.
 */
@Composable
fun <T> AdaptiveTwoColumnGrid(
    items: List<T>,
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    minTwoColumnWidth: Dp = ADAPTIVE_TWO_COLUMN_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
    itemContent: @Composable (item: T, itemModifier: Modifier) -> Unit,
) {
    val effectiveFontScale = currentEffectiveFontScale()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = resolveAdaptiveColumnCount(
            containerWidth = maxWidth,
            effectiveFontScale = effectiveFontScale,
            maxColumns = 2,
            minTwoColumnWidth = minTwoColumnWidth,
            collapseFontScale = collapseFontScale,
        )
        // Keep each item's composition and focus target in the same slot when a live
        // width/font-scale change moves the item between rows. Switching Column/Row
        // subtrees would dispose the focused control on a fold or split-pane resize.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            maxItemsInEachRow = columns,
        ) {
            for (item in items) {
                itemContent(item, Modifier.weight(1f))
            }
            val remainder = items.size % columns
            if (remainder != 0) {
                Spacer(Modifier.weight((columns - remainder).toFloat()))
            }
        }
    }
}
