package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import app.linkpoint.viewer.theme.LocalLinkpointDensity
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
 * Resolves the effective maximum content width for a responsive screen container by taking the
 * smaller of [maxWidth] and the active layout pack's reading [lookMeasure] (such as Press's
 * `520.dp`) whenever [respectLookMeasure] is `true` and both are specified. Multi-column splits,
 * adaptive grids, and full-width workspaces can pass `respectLookMeasure = false` to preserve
 * [maxWidth] without single-column reading-measure clamping.
 */
fun effectiveResponsiveMaxWidth(
    maxWidth: Dp,
    lookMeasure: Dp?,
    respectLookMeasure: Boolean = true,
): Dp = when {
    !respectLookMeasure -> maxWidth
    lookMeasure != null && maxWidth != Dp.Unspecified -> minOf(maxWidth, lookMeasure)
    lookMeasure != null -> lookMeasure
    else -> maxWidth
}

/**
 * Shared responsive screen container that centers its child on wide viewports and applies
 * `Modifier.widthIn(max = effectiveMaxWidth)` BEFORE `fillMaxWidth()`, honoring both the screen's
 * [maxWidth] cap and `LocalLinkpointLook.current.measure` (e.g. Press `520.dp`) unless
 * [respectLookMeasure] is explicitly set to `false` for multi-column splits, wide grids, or
 * full-width workspaces.
 */
@Composable
fun ResponsiveScreenContainer(
    modifier: Modifier = Modifier,
    maxWidth: Dp = DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH,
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
    val resolvedVerticalArrangement = verticalArrangement ?: Arrangement.spacedBy(densityTokens.listSpacing)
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

/**
 * Lightweight density-aware [Column] whose default vertical arrangement reads
 * [LocalLinkpointDensity.current] (`listArrangement`), matching [ResponsiveLazyColumn].
 */
@Composable
fun DensityColumn(
    modifier: Modifier = Modifier,
    verticalArrangement: Arrangement.Vertical? = null,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalLinkpointDensity.current
    Column(
        modifier = modifier,
        verticalArrangement = verticalArrangement ?: density.listArrangement,
        horizontalAlignment = horizontalAlignment,
        content = content,
    )
}

/**
 * Lightweight density-aware [Row] whose default horizontal arrangement reads
 * [LocalLinkpointDensity.current] (`itemArrangement`).
 */
@Composable
fun DensityRow(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal? = null,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    content: @Composable RowScope.() -> Unit,
) {
    val density = LocalLinkpointDensity.current
    Row(
        modifier = modifier,
        horizontalArrangement = horizontalArrangement ?: density.itemArrangement,
        verticalAlignment = verticalAlignment,
        content = content,
    )
}
