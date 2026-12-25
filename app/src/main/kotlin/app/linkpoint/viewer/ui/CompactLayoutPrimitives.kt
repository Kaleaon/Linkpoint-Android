package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale

/**
 * Effective font scale threshold at or above which compact layout primitives stack controls
 * vertically to prevent crowding and label clipping on phones.
 */
internal const val COMPACT_FONT_SCALE_BREAKPOINT: Float = 1.5f

/**
 * Height threshold below which modal sheets and compact footers switch to space-saving
 * vertical layouts (e.g. `320x533dp` flip phones and short landscape viewports).
 */
internal val COMPACT_VIEWPORT_HEIGHT_BREAKPOINT: Dp = 600.dp

/**
 * Returns `true` when the active window width is strictly below
 * [SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT] (`360.dp`) or when [currentEffectiveFontScale] is at
 * least [COMPACT_FONT_SCALE_BREAKPOINT] (`1.5f`).
 */
@Composable
internal fun rememberIsUltraCompactWidth(): Boolean {
    val windowWidth = rememberWindowWidthDp()
    val fontScale = currentEffectiveFontScale()
    return (windowWidth > 0.dp && windowWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT) ||
        fontScale >= COMPACT_FONT_SCALE_BREAKPOINT
}

/**
 * Returns `true` when the active window is narrower than [minWidth] (`360.dp`), shorter than
 * [minHeight] (`600.dp`), or when [currentEffectiveFontScale] is at least
 * [COMPACT_FONT_SCALE_BREAKPOINT] (`1.5f`). Viewports at or above both thresholds with standard
 * font scale preserve their standard layout.
 */
@Composable
internal fun rememberIsCompactViewport(
    minWidth: Dp = SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT,
    minHeight: Dp = COMPACT_VIEWPORT_HEIGHT_BREAKPOINT,
): Boolean {
    val windowWidth = rememberWindowWidthDp()
    val windowHeight = rememberWindowHeightDp()
    val fontScale = currentEffectiveFontScale()
    return (windowWidth > 0.dp && windowWidth < minWidth) ||
        (windowHeight > 0.dp && windowHeight < minHeight) ||
        fontScale >= COMPACT_FONT_SCALE_BREAKPOINT
}

/**
 * Shared viewport-aware bottom-sheet body primitive.
 *
 * Bounds the sheet content height to a fraction of the active window height (capped at
 * [maxHeight]) and passes a `Modifier.fillMaxWidth().weight(1f, fill = false)` modifier to [body]
 * so scrollable lists always receive positive height on compact viewports (such as `320x533dp`)
 * without clipping headers or overflowing the sheet.
 */
@Composable
internal fun ViewportBoundedSheetBody(
    modifier: Modifier = Modifier,
    maxHeight: Dp = 620.dp,
    maxViewportHeightFraction: Float = 0.85f,
    horizontalPadding: Dp = 16.dp,
    verticalSpacing: Dp = 0.dp,
    header: @Composable ColumnScope.() -> Unit,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    body: @Composable ColumnScope.(listModifier: Modifier) -> Unit,
) {
    val windowHeight = rememberWindowHeightDp()
    val effectiveMaxHeight = if (windowHeight > 0.dp) {
        (windowHeight * maxViewportHeightFraction)
            .coerceAtMost(maxHeight)
            .coerceAtLeast(240.dp)
    } else {
        maxHeight
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = effectiveMaxHeight)
            .padding(horizontal = horizontalPadding),
        verticalArrangement = Arrangement.spacedBy(verticalSpacing),
    ) {
        header()
        body(Modifier.fillMaxWidth().weight(1f, fill = false))
        footer?.invoke(this)
    }
}

/**
 * Shared compact-aware entity header / card row primitive.
 *
 * On standard viewports (`>= 360.dp`), renders [leading], [title] (`weight(1f)`), and [trailing]
 * in a single horizontal [Row], preserving existing layouts. Below
 * [SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT] (`360.dp`), stacks [trailing] controls or metadata onto a
 * second row beneath [leading] + [title] so the title retains wide, readable space (`>= 160.dp`)
 * and all trailing buttons preserve `48.dp` touch targets and natural D-pad focus order.
 */
@Composable
internal fun AdaptiveCompactEntityHeader(
    modifier: Modifier = Modifier,
    isUltraCompact: Boolean = rememberIsUltraCompactWidth(),
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    trailingSpacing: Dp = 0.dp,
    trailingHorizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(trailingSpacing),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    leading: (@Composable RowScope.() -> Unit)? = null,
    title: @Composable ColumnScope.() -> Unit,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    // Pane-aware: a narrow pane (split-screen / foldable dual-pane sheet) stacks
    // trailing content even when the window itself is wide, so an uncapped
    // trailing slot can never starve the weighted title column to zero width.
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val effectiveUltraCompact =
            isUltraCompact || maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
        if (!effectiveUltraCompact || trailing == null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = verticalAlignment,
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            ) {
                leading?.invoke(this)
                Column(modifier = Modifier.weight(1f)) {
                    title()
                }
                if (trailing != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = trailingHorizontalArrangement,
                    ) {
                        trailing()
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = verticalAlignment,
                    horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                ) {
                    leading?.invoke(this)
                    Column(modifier = Modifier.weight(1f)) {
                        title()
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = trailingHorizontalArrangement,
                ) {
                    trailing()
                }
            }
        }
    }
}

/**
 * Shared compact-aware paired action row primitive.
 *
 * On standard viewports (`>= 360.dp`), places [primaryAction] and [secondaryAction] side-by-side
 * in an equal-width [Row] (`weight(1f)`). Below [SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT] (`360.dp`),
 * stacks them vertically at full width so button labels never clip while keeping `>= 48.dp` touch
 * targets and natural top-to-bottom D-pad focus order.
 */
@Composable
internal fun AdaptiveCompactActionRow(
    modifier: Modifier = Modifier,
    isUltraCompact: Boolean = rememberIsUltraCompactWidth(),
    spacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    primaryAction: @Composable (Modifier) -> Unit,
    secondaryAction: @Composable (Modifier) -> Unit,
) {
    if (!isUltraCompact) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing),
        ) {
            primaryAction(Modifier.weight(1f).defaultMinSize(minHeight = 48.dp))
            secondaryAction(Modifier.weight(1f).defaultMinSize(minHeight = 48.dp))
        }
    } else {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            primaryAction(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp))
            secondaryAction(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp))
        }
    }
}
