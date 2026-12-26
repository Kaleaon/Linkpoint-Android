package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.withShellOverlayBottom

/**
 * Semantic look-driven content column that enforces the active layout pack's reading
 * [app.linkpoint.viewer.theme.ResolvedLook.measure] (centered max width when non-null, such as
 * Press's 520dp column), [app.linkpoint.viewer.theme.ResolvedLook.spacingUnit] default padding,
 * [app.linkpoint.viewer.theme.ResolvedLook.listSpacing] vertical spacing, and optional tonal
 * [recessed] (`surfaceDim`) or [highlighted] (`surfaceBright`) backdrop.
 */
@Composable
fun ThemedContentColumn(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues? = null,
    verticalSpacing: Dp? = null,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    recessed: Boolean = false,
    highlighted: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val resolvedPadding = contentPadding ?: PaddingValues(look.spacingUnit)
    val resolvedSpacing = verticalSpacing ?: look.listSpacing
    val maxMeasure = look.measure
    val backdropModifier = when {
        highlighted -> Modifier.background(look.highlightedSurface)
        recessed -> Modifier.background(look.recessedSurface)
        else -> Modifier
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(backdropModifier),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .then(if (maxMeasure != null) Modifier.widthIn(max = maxMeasure) else Modifier)
                .fillMaxWidth()
                .padding(resolvedPadding),
            verticalArrangement = Arrangement.spacedBy(resolvedSpacing),
            horizontalAlignment = horizontalAlignment,
            content = content,
        )
    }
}

val DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH: Dp = 760.dp

/**
 * Shared content-width policy for [ResponsiveScreenContainer] and [ThemedToolPanel].
 *
 * - [READING]: Preserves single-column reading-measure clamping (`LocalLinkpointLook.current.measure`,
 *   such as Press's `520.dp`) and the container's `maxWidth` cap (default `760.dp`).
 * - [WIDE_GRID]: Bypasses the layout pack's single-column reading measure so multi-column grids
 *   and tile views fill their container width (or an explicit `maxWidth` cap when provided).
 * - [FULL_WORKSPACE]: Bypasses both the layout pack's reading measure and the default `760.dp`
 *   screen cap so wide tool workspaces, canvases, and embedded web views span the available
 *   viewport width.
 */
enum class PanelContentWidthPolicy(
    val defaultMaxWidth: Dp,
    val respectLookMeasure: Boolean,
) {
    READING(defaultMaxWidth = DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH, respectLookMeasure = true),
    WIDE_GRID(defaultMaxWidth = Dp.Unspecified, respectLookMeasure = false),
    FULL_WORKSPACE(defaultMaxWidth = Dp.Unspecified, respectLookMeasure = false),
}

/**
 * Resolves the effective reading-measure cap for [ThemedToolPanel].
 *
 * Returns [lookMeasure] only when [applyReadingMeasure] is `true` and [widthPolicy] respects
 * the layout pack's single-column reading measure ([PanelContentWidthPolicy.READING]).
 */
fun resolvePanelReadingMeasure(
    lookMeasure: Dp?,
    applyReadingMeasure: Boolean = true,
    widthPolicy: PanelContentWidthPolicy = PanelContentWidthPolicy.READING,
): Dp? = if (applyReadingMeasure && widthPolicy.respectLookMeasure) lookMeasure else null

/**
 * Resolves the effective maximum content width for a responsive screen container by taking the
 * smaller of [maxWidth] and the active layout pack's reading [lookMeasure] (such as Press's
 * `520.dp`) whenever [respectLookMeasure] is `true` and [widthPolicy] is
 * [PanelContentWidthPolicy.READING]. Multi-column splits, adaptive grids
 * ([PanelContentWidthPolicy.WIDE_GRID]), and full-width workspaces
 * ([PanelContentWidthPolicy.FULL_WORKSPACE]) bypass single-column reading-measure clamping;
 * [PanelContentWidthPolicy.FULL_WORKSPACE] also bypasses the screen `maxWidth` cap.
 */
fun effectiveResponsiveMaxWidth(
    maxWidth: Dp,
    lookMeasure: Dp?,
    respectLookMeasure: Boolean = true,
    widthPolicy: PanelContentWidthPolicy = PanelContentWidthPolicy.READING,
): Dp {
    if (widthPolicy == PanelContentWidthPolicy.FULL_WORKSPACE) {
        return Dp.Unspecified
    }
    val effectiveRespectLookMeasure = respectLookMeasure && widthPolicy.respectLookMeasure
    return when {
        !effectiveRespectLookMeasure -> maxWidth
        lookMeasure != null && maxWidth != Dp.Unspecified -> minOf(maxWidth, lookMeasure)
        lookMeasure != null -> lookMeasure
        else -> maxWidth
    }
}

/**
 * Shared responsive screen container that centers its child on wide viewports and applies
 * `Modifier.widthIn(max = effectiveMaxWidth)` BEFORE `fillMaxWidth()`, honoring both the screen's
 * [maxWidth] cap and `LocalLinkpointLook.current.measure` (e.g. Press `520.dp`) unless
 * [respectLookMeasure] is explicitly set to `false` or [widthPolicy] opts into
 * [PanelContentWidthPolicy.WIDE_GRID] or [PanelContentWidthPolicy.FULL_WORKSPACE].
 */
@Composable
fun ResponsiveScreenContainer(
    modifier: Modifier = Modifier,
    widthPolicy: PanelContentWidthPolicy = PanelContentWidthPolicy.READING,
    maxWidth: Dp = widthPolicy.defaultMaxWidth,
    respectLookMeasure: Boolean = true,
    fillMaxHeight: Boolean = true,
    contentPadding: PaddingValues? = null,
    recessed: Boolean = false,
    highlighted: Boolean = false,
    contentModifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val resolvedContentPadding = contentPadding ?: look.densityTokens.screenContentPadding
    val effectiveMaxWidth = effectiveResponsiveMaxWidth(
        maxWidth = maxWidth,
        lookMeasure = look.measure,
        respectLookMeasure = respectLookMeasure,
        widthPolicy = widthPolicy,
    )
    val backdropModifier = when {
        highlighted -> Modifier.background(look.highlightedSurface)
        recessed -> Modifier.background(look.recessedSurface)
        else -> Modifier
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(if (fillMaxHeight) Modifier.fillMaxHeight() else Modifier)
            .then(backdropModifier),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            modifier = Modifier
                .then(if (effectiveMaxWidth != Dp.Unspecified) Modifier.widthIn(max = effectiveMaxWidth) else Modifier)
                .fillMaxWidth()
                .then(if (fillMaxHeight) Modifier.fillMaxHeight() else Modifier)
                .padding(resolvedContentPadding)
                .then(contentModifier),
            content = content,
        )
    }
}

/**
 * Centers top-level chrome (status banners, hub tabs, and filter strips) inside
 * [effectiveResponsiveMaxWidth] on wide viewports while preserving full-bleed surface backgrounds
 * on the outer container when needed and leaving compact/phone widths unchanged.
 */
@Composable
fun ResponsiveReadingChromeContainer(
    modifier: Modifier = Modifier,
    widthPolicy: PanelContentWidthPolicy = PanelContentWidthPolicy.READING,
    maxWidth: Dp = widthPolicy.defaultMaxWidth,
    respectLookMeasure: Boolean = true,
    contentModifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val effectiveMaxWidth = effectiveResponsiveMaxWidth(
        maxWidth = maxWidth,
        lookMeasure = look.measure,
        respectLookMeasure = respectLookMeasure,
        widthPolicy = widthPolicy,
    )

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .then(if (effectiveMaxWidth != Dp.Unspecified) Modifier.widthIn(max = effectiveMaxWidth) else Modifier)
                .fillMaxWidth()
                .then(contentModifier),
            content = content,
        )
    }
}

/**
 * Lazy-list counterpart to [ResponsiveScreenContainer] that centers a [LazyColumn] and enforces
 * `Modifier.widthIn(max = effectiveMaxWidth)` BEFORE `fillMaxWidth()`, honoring
 * `LocalLinkpointLook.current.measure` unless [respectLookMeasure] is `false`.
 */
@Composable
fun ResponsiveLazyColumn(
    modifier: Modifier = Modifier,
    listModifier: Modifier = Modifier,
    maxWidth: Dp = 760.dp,
    respectLookMeasure: Boolean = true,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues? = null,
    verticalArrangement: Arrangement.Vertical? = null,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    recessed: Boolean = false,
    highlighted: Boolean = false,
    applyShellOverlayBottomPadding: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val baseContentPadding = contentPadding ?: densityTokens.screenContentPadding
    val resolvedContentPadding = if (applyShellOverlayBottomPadding) {
        baseContentPadding.withShellOverlayBottom()
    } else {
        baseContentPadding
    }
    val resolvedVerticalArrangement = verticalArrangement ?: Arrangement.spacedBy(look.cardStackSpacing)
    val effectiveMaxWidth = effectiveResponsiveMaxWidth(
        maxWidth = maxWidth,
        lookMeasure = look.measure,
        respectLookMeasure = respectLookMeasure,
    )
    val backdropModifier = when {
        highlighted -> Modifier.background(look.highlightedSurface)
        recessed -> Modifier.background(look.recessedSurface)
        else -> Modifier
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight()
            .then(backdropModifier),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .then(if (effectiveMaxWidth != Dp.Unspecified) Modifier.widthIn(max = effectiveMaxWidth) else Modifier)
                .fillMaxWidth()
                .fillMaxHeight()
                .then(listModifier),
            state = state,
            contentPadding = resolvedContentPadding,
            verticalArrangement = resolvedVerticalArrangement,
            horizontalAlignment = horizontalAlignment,
            content = content,
        )
    }
}
