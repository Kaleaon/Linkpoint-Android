package app.linkpoint.viewer.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook

/**
 * Height threshold below which modal sheets and compact footers switch to space-saving
 * vertical layouts (e.g. `320x533dp` flip phones and short landscape viewports).
 */
internal val COMPACT_VIEWPORT_HEIGHT_BREAKPOINT: Dp = 600.dp

@SuppressLint("ConfigurationScreenWidthHeight")
@Composable
internal fun rememberEffectiveViewportWidthDp(): Dp {
    val windowWidth = rememberWindowWidthDp()
    val configWidth = LocalConfiguration.current.screenWidthDp.dp
    return when {
        windowWidth > 0.dp && configWidth > 0.dp -> minOf(windowWidth, configWidth)
        windowWidth > 0.dp -> windowWidth
        else -> configWidth
    }
}

@SuppressLint("ConfigurationScreenWidthHeight")
@Composable
private fun rememberEffectiveViewportHeightDp(): Dp {
    val windowHeight = rememberWindowHeightDp()
    val configHeight = LocalConfiguration.current.screenHeightDp.dp
    return when {
        windowHeight > 0.dp && configHeight > 0.dp -> minOf(windowHeight, configHeight)
        windowHeight > 0.dp -> windowHeight
        else -> configHeight
    }
}

/**
 * Returns `true` when the active window width is strictly below
 * [SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT] (`360.dp`).
 */
@Composable
internal fun rememberIsUltraCompactWidth(): Boolean {
    val windowWidth = rememberEffectiveViewportWidthDp()
    return windowWidth > 0.dp && windowWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
}

/**
 * Returns `true` when the active window is narrower than [minWidth] (`360.dp`) or shorter than
 * [minHeight] (`600.dp`). Viewports at or above both thresholds preserve their standard layout.
 */
@Composable
internal fun rememberIsCompactViewport(
    minWidth: Dp = SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT,
    minHeight: Dp = COMPACT_VIEWPORT_HEIGHT_BREAKPOINT,
): Boolean {
    val windowWidth = rememberEffectiveViewportWidthDp()
    val windowHeight = rememberEffectiveViewportHeightDp()
    return (windowWidth > 0.dp && windowWidth < minWidth) ||
        (windowHeight > 0.dp && windowHeight < minHeight)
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
    val windowHeight = rememberEffectiveViewportHeightDp()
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
    if (!isUltraCompact || trailing == null) {
        Row(
            modifier = modifier.fillMaxWidth(),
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
            modifier = modifier.fillMaxWidth(),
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
