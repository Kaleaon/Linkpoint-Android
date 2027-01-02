package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.withShellOverlayBottom
import kotlin.math.roundToInt

/**
 * Semantic look-driven content column that enforces the active layout pack's reading
 * [app.linkpoint.viewer.theme.ResolvedLook.measure] (centered max width when non-null, such as
 * Press's 520dp column), [app.linkpoint.viewer.theme.ResolvedLook.spacingUnit] default padding,
 * [app.linkpoint.viewer.theme.ResolvedLook.cardStackSpacing] vertical spacing, and optional tonal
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
    val resolvedSpacing = verticalSpacing ?: look.cardStackSpacing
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
 * Shared content-width policy for [ResponsiveScreenContainer], [ResponsiveLazyColumn], and
 * [ThemedToolPanel].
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
 * `LocalLinkpointLook.current.measure` unless [respectLookMeasure] is `false` or [widthPolicy]
 * opts into [PanelContentWidthPolicy.WIDE_GRID] or [PanelContentWidthPolicy.FULL_WORKSPACE].
 */
@Composable
fun ResponsiveLazyColumn(
    modifier: Modifier = Modifier,
    listModifier: Modifier = Modifier,
    widthPolicy: PanelContentWidthPolicy = PanelContentWidthPolicy.READING,
    maxWidth: Dp = widthPolicy.defaultMaxWidth,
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

private val LocalParentMovableFocusController = compositionLocalOf<MovableFocusController?> { null }

class MovableFocusController(initialKey: Any?) {
    val focusRequester = FocusRequester()
    var hasFocus: Boolean = false
    var isCurrentlyFocused: Boolean = false
    var isRestoreDeferred: Boolean = false
    var lastKnownKey: Any? = initialKey
    var restoreFocusPending by mutableStateOf(false)
    var transitionToken by mutableIntStateOf(0)
    internal var focusedChildController: MovableFocusController? = null

    fun onTransitionKey(nextKey: Any?) {
        if (nextKey != lastKnownKey) {
            if (hasFocus) {
                val _ = focusRequester.saveFocusedChildSafely()
                restoreFocusPending = true
                transitionToken++
            }
            lastKnownKey = nextKey
        }
    }

    fun onDeferRestore(deferRestore: Boolean) {
        if (deferRestore && !isRestoreDeferred && hasFocus) {
            val _ = focusRequester.saveFocusedChildSafely()
        }
        isRestoreDeferred = deferRestore
    }

    internal fun restoreDeepestFocusedChild(): Boolean {
        val child = focusedChildController
        if (child != null) {
            if (child.restoreDeepestFocusedChild()) {
                return true
            }
            if (child.focusRequester.requestFocusSafely()) {
                return true
            }
        }
        return focusRequester.restoreFocusedChildSafely()
    }
}

/**
 * Coordinates nested [MovableFocusController] scopes so an outer movable slot (such as a root
 * `destinationBody` or `worldViewport` container) can defer focus restoration while an inner
 * [app.linkpoint.viewer.ui.FoldableTwoPaneScaffold] pane is actively restoring focus.
 */
class NestedMovableFocusCoordinator {
    var activeInnerRestoreCount by mutableIntStateOf(0)
}

val LocalNestedMovableFocusCoordinator = compositionLocalOf<NestedMovableFocusCoordinator?> { null }

@Composable
fun rememberMovableFocusController(transitionKey: Any?): MovableFocusController? {
    if (transitionKey == null) return null
    val controller = remember { MovableFocusController(transitionKey) }
    controller.onTransitionKey(transitionKey)
    return controller
}

@Composable
fun Modifier.movableFocusPreserving(
    controller: MovableFocusController?,
    deferRestore: Boolean = false,
): Modifier {
    if (controller == null) return this
    val parentController = LocalParentMovableFocusController.current
    LaunchedEffect(controller.transitionToken, controller.restoreFocusPending, deferRestore) {
        if (controller.restoreFocusPending && !deferRestore) {
            // Wait until after the current frame's measure/layout pass so a soon-to-be-deactivated
            // LazyColumn item does not consume restoreFocusPending while it still holds focus
            // before the destination pane composes its slot.
            withFrameNanos { }
            if (controller.restoreFocusPending && !deferRestore) {
                controller.restoreFocusPending = false
                if (!controller.isCurrentlyFocused && !controller.restoreDeepestFocusedChild()) {
                    val _ = controller.focusRequester.requestFocusSafely()
                }
            }
        }
    }
    return this
        .focusRequester(controller.focusRequester)
        .onFocusChanged { state ->
            controller.isCurrentlyFocused = state.hasFocus
            val restoreDeferred = deferRestore || controller.isRestoreDeferred
            if (state.hasFocus) {
                controller.hasFocus = true
                parentController?.focusedChildController = controller
                if (!controller.restoreFocusPending && !restoreDeferred) {
                    val _ = controller.focusRequester.saveFocusedChildSafely()
                }
            } else if (!controller.restoreFocusPending && !restoreDeferred) {
                controller.hasFocus = false
            }
        }
        .focusGroup()
}

/**
 * Keeps a newly folded header item at index 0 visible on the same frame when the scrollable list
 * or grid was scrolled to the top before folding, preventing `LazyListState` / `LazyGridState`
 * key-anchoring from pushing the folded header off-screen above the viewport.
 */
@Composable
fun PreserveScrollTopOnFold(
    folded: Boolean,
    enabled: Boolean = true,
    isAtTop: () -> Boolean,
    requestScrollToTop: () -> Unit,
) {
    var wasFolded by remember { mutableStateOf(folded) }
    var wasAtTopWhenUnfolded by remember { mutableStateOf(true) }
    if (!folded) {
        wasAtTopWhenUnfolded = isAtTop()
    }
    if (enabled && folded && !wasFolded && wasAtTopWhenUnfolded) {
        requestScrollToTop()
    }
    SideEffect {
        wasFolded = folded
    }
}

/**
 * Wraps [content] in [movableContentOf] backed by [rememberUpdatedState] so callers can move a
 * header slot between a sticky top container and a scrollable list/grid item without dropping
 * keyboard focus, cursor position, or local state. Callers must invoke the returned composable at
 * most once per composition frame.
 */
@Composable
fun rememberMovableHeaderSlot(
    transitionKey: Any? = null,
    content: @Composable () -> Unit,
): @Composable () -> Unit {
    val currentContent = rememberUpdatedState(content)
    val focusController = rememberMovableFocusController(transitionKey)
    val currentFocusController = rememberUpdatedState(focusController)
    return remember {
        movableContentOf {
            Box(modifier = Modifier.movableFocusPreserving(currentFocusController.value)) {
                CompositionLocalProvider(LocalParentMovableFocusController provides currentFocusController.value) {
                    currentContent.value()
                }
            }
        }
    }
}

/**
 * Zero-argument movable slot helper wrapping [content] in [movableContentOf] backed by
 * [rememberUpdatedState]. Callers must invoke the returned composable at most once per composition
 * frame.
 */
@Composable
fun rememberMovableSlot(
    content: @Composable () -> Unit,
): @Composable () -> Unit {
    val currentContent = rememberUpdatedState(content)
    return remember {
        movableContentOf {
            currentContent.value()
        }
    }
}

/**
 * Parameterized movable slot helper wrapping [content] in [movableContentOf] backed by
 * [rememberUpdatedState]. Callers must invoke the returned composable at most once per composition
 * frame.
 */
@Composable
fun <T> rememberMovableSlot(
    content: @Composable (T) -> Unit,
): @Composable (T) -> Unit {
    val currentContent = rememberUpdatedState(content)
    return remember {
        movableContentOf<T> { param ->
            currentContent.value(param)
        }
    }
}

/**
 * Parameterized focus-preserving movable slot helper wrapping [content] in [movableContentOf]
 * backed by [rememberUpdatedState] and [rememberMovableFocusController]. The slot receives its
 * typed parameter [T] alongside a focus-preserving [Modifier] to attach to the slot's root
 * container so reparenting across host or posture branches preserves focus and node identity.
 * Callers must invoke the returned composable at most once per composition frame.
 */
@Composable
fun <T> rememberMovableSlot(
    transitionKey: Any?,
    deferRestore: Boolean = false,
    content: @Composable (T, Modifier) -> Unit,
): @Composable (T) -> Unit {
    val focusController = rememberMovableFocusController(transitionKey)
    focusController?.onDeferRestore(deferRestore)
    val currentContent = rememberUpdatedState(content)
    val currentFocusController = rememberUpdatedState(focusController)
    val currentDeferRestore = rememberUpdatedState(deferRestore)
    return remember {
        movableContentOf<T> { param ->
            val focusModifier = Modifier.movableFocusPreserving(
                controller = currentFocusController.value,
                deferRestore = currentDeferRestore.value,
            )
            CompositionLocalProvider(LocalParentMovableFocusController provides currentFocusController.value) {
                currentContent.value(param, focusModifier)
            }
        }
    }
}

/**
 * Modifier-parameterized movable slot helper wrapping [content] in [movableContentOf] backed by
 * [rememberUpdatedState] and [rememberMovableFocusController] so reparenting a focused text field
 * across responsive layout branches (e.g., `Column` <-> `Row`) preserves keyboard focus and node
 * identity. Callers must invoke the returned composable at most once per composition frame.
 */
@Composable
fun rememberMovableSlot(
    transitionKey: Any?,
    content: @Composable (Modifier) -> Unit,
): @Composable (Modifier) -> Unit {
    val focusController = rememberMovableFocusController(transitionKey)
    val currentContent = rememberUpdatedState(content)
    val currentFocusController = rememberUpdatedState(focusController)
    return remember {
        movableContentOf<Modifier> { slotModifier ->
            val focusModifier = slotModifier.movableFocusPreserving(currentFocusController.value)
            CompositionLocalProvider(LocalParentMovableFocusController provides currentFocusController.value) {
                currentContent.value(focusModifier)
            }
        }
    }
}

/**
 * Modifier-parameterized movable slot helper backed by an externally driven
 * [MovableFocusController] for call sites whose transition key is computed inside a
 * `BoxWithConstraints` scope. Callers must invoke the returned composable at most once per
 * composition frame.
 */
@Composable
fun rememberMovableSlot(
    focusController: MovableFocusController,
    content: @Composable (Modifier) -> Unit,
): @Composable (Modifier) -> Unit {
    val currentContent = rememberUpdatedState(content)
    val currentFocusController = rememberUpdatedState(focusController)
    return remember {
        movableContentOf<Modifier> { slotModifier ->
            val focusModifier = slotModifier.movableFocusPreserving(currentFocusController.value)
            CompositionLocalProvider(LocalParentMovableFocusController provides currentFocusController.value) {
                currentContent.value(focusModifier)
            }
        }
    }
}

/**
 * Shared foldable header-list container that owns a single [LazyColumn] with a hoisted
 * [LazyListState] and wraps [headerContent] in [movableContentOf] backed by [rememberUpdatedState].
 * When [foldHeaderIntoList] toggles across compact-height or large-font breakpoints, active search
 * inputs keep focus and cursor position and the list preserves its scroll offset.
 */
@Composable
fun MovableFoldableHeaderList(
    foldHeaderIntoList: Boolean,
    headerContent: @Composable (foldedInList: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    headerKey: Any = "movable_foldable_header",
    listState: LazyListState = rememberLazyListState(),
    listModifier: ColumnScope.() -> Modifier = { Modifier.weight(1f).fillMaxWidth() },
    contentPadding: PaddingValues? = null,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    columnHorizontalAlignment: Alignment.Horizontal = Alignment.Start,
    leadingListContent: (LazyListScope.() -> Unit)? = null,
    listContent: LazyListScope.() -> Unit,
) {
    val resolvedContentPadding = contentPadding ?: LocalLinkpointLook.current.densityTokens.screenContentPadding
    val currentHeader = rememberUpdatedState(headerContent)
    val focusController = rememberMovableFocusController(foldHeaderIntoList)
    val currentFocusController = rememberUpdatedState(focusController)
    val movableHeader = remember {
        movableContentOf<Boolean> { folded ->
            Box(modifier = Modifier.movableFocusPreserving(currentFocusController.value)) {
                CompositionLocalProvider(LocalParentMovableFocusController provides currentFocusController.value) {
                    currentHeader.value(folded)
                }
            }
        }
    }
    PreserveScrollTopOnFold(
        folded = foldHeaderIntoList,
        enabled = showHeader,
        isAtTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
        requestScrollToTop = { listState.requestScrollToItem(0) },
    )

    Column(
        modifier = modifier,
        horizontalAlignment = columnHorizontalAlignment,
    ) {
        if (showHeader && !foldHeaderIntoList) {
            movableHeader(false)
        }
        LazyColumn(
            state = listState,
            modifier = listModifier(),
            contentPadding = resolvedContentPadding,
            verticalArrangement = verticalArrangement,
            horizontalAlignment = horizontalAlignment,
        ) {
            leadingListContent?.invoke(this)
            if (showHeader && foldHeaderIntoList) {
                item(key = headerKey, contentType = "movable_foldable_header") {
                    movableHeader(true)
                }
            }
            listContent()
        }
    }
}

/**
 * Low-level movable two-pane slot host that wraps [primaryContent] and [secondaryContent] with
 * [movableContentOf] backed by [rememberUpdatedState]. Callers arrange the provided movable slot
 * lambdas across responsive layout branches while keeping each slot's composition state (scroll
 * position, focus, local editor state) alive and ensuring each slot is invoked at most once per
 * composition frame.
 */
@Composable
fun MovableTwoPaneLayout(
    primaryContent: @Composable (Modifier) -> Unit,
    secondaryContent: @Composable (Modifier) -> Unit,
    layoutKey: Any? = null,
    secondaryLayoutKey: Any? = layoutKey,
    deferPrimaryFocusRestore: Boolean = false,
    deferSecondaryFocusRestore: Boolean = false,
    content: @Composable (
        primaryPane: @Composable (Modifier) -> Unit,
        secondaryPane: @Composable (Modifier) -> Unit,
    ) -> Unit,
) {
    val currentPrimaryContent = rememberUpdatedState(primaryContent)
    val currentSecondaryContent = rememberUpdatedState(secondaryContent)
    val primaryFocusController = rememberMovableFocusController(layoutKey)
    val secondaryFocusController = rememberMovableFocusController(secondaryLayoutKey)
    primaryFocusController?.onDeferRestore(deferPrimaryFocusRestore)
    secondaryFocusController?.onDeferRestore(deferSecondaryFocusRestore)
    val currentPrimaryFocusController = rememberUpdatedState(primaryFocusController)
    val currentSecondaryFocusController = rememberUpdatedState(secondaryFocusController)
    val currentDeferPrimaryFocusRestore = rememberUpdatedState(deferPrimaryFocusRestore)
    val currentDeferSecondaryFocusRestore = rememberUpdatedState(deferSecondaryFocusRestore)
    val movablePrimary = remember {
        movableContentOf<Modifier> { paneModifier ->
            val focusModifier = paneModifier.movableFocusPreserving(
                controller = currentPrimaryFocusController.value,
                deferRestore = currentDeferPrimaryFocusRestore.value,
            )
            CompositionLocalProvider(LocalParentMovableFocusController provides currentPrimaryFocusController.value) {
                currentPrimaryContent.value(focusModifier)
            }
        }
    }
    val movableSecondary = remember {
        movableContentOf<Modifier> { paneModifier ->
            val focusModifier = paneModifier.movableFocusPreserving(
                controller = currentSecondaryFocusController.value,
                deferRestore = currentDeferSecondaryFocusRestore.value,
            )
            CompositionLocalProvider(LocalParentMovableFocusController provides currentSecondaryFocusController.value) {
                currentSecondaryContent.value(focusModifier)
            }
        }
    }
    content(movablePrimary, movableSecondary)
}

/**
 * Shared internal two-pane container for side-by-side (`Row`) to stacked (`Column`) responsive
 * transitions. Wraps [primaryContent] and [secondaryContent] via [MovableTwoPaneLayout] so pane
 * state, text focus, and local state survive width/orientation transitions across foldable and
 * tablet breakpoints without duplicating hinge geometry logic from `FoldableTwoPaneScaffold`.
 */
@Composable
fun MovableTwoPaneContainer(
    useTwoPane: Boolean,
    layoutKey: Any?,
    modifier: Modifier = Modifier,
    twoPaneModifier: Modifier = Modifier,
    stackedModifier: Modifier = Modifier,
    primaryTwoPaneModifier: RowScope.() -> Modifier = { Modifier.weight(1f) },
    secondaryTwoPaneModifier: RowScope.() -> Modifier = { Modifier.weight(1f) },
    primaryStackedModifier: ColumnScope.() -> Modifier = { Modifier.fillMaxWidth() },
    secondaryStackedModifier: ColumnScope.() -> Modifier = { Modifier.fillMaxWidth() },
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    divider: (@Composable RowScope.() -> Unit)? = null,
    primaryContent: @Composable (Modifier) -> Unit,
    secondaryContent: @Composable (Modifier) -> Unit,
) {
    MovableTwoPaneLayout(
        primaryContent = primaryContent,
        secondaryContent = secondaryContent,
        layoutKey = layoutKey,
    ) { movablePrimary, movableSecondary ->
        if (useTwoPane) {
            Row(
                modifier = modifier.then(twoPaneModifier),
                horizontalArrangement = horizontalArrangement,
                verticalAlignment = verticalAlignment,
            ) {
                movablePrimary(primaryTwoPaneModifier())
                divider?.invoke(this)
                movableSecondary(secondaryTwoPaneModifier())
            }
        } else {
            Column(
                modifier = modifier.then(stackedModifier),
                verticalArrangement = verticalArrangement,
                horizontalAlignment = horizontalAlignment,
            ) {
                movablePrimary(primaryStackedModifier())
                movableSecondary(secondaryStackedModifier())
            }
        }
    }
}

/**
 * Shared internal list-detail container that preserves both primary list and secondary detail pane
 * composition state as the secondary pane moves between an inline side pane (when [useTwoPane] is
 * `true`) and [ThemedBottomSheet] (when [useTwoPane] is `false`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MovableListDetailContainer(
    useTwoPane: Boolean,
    showDetail: Boolean,
    onDismissDetail: () -> Unit,
    detailSheetTitle: String,
    modifier: Modifier = Modifier,
    layoutKey: Any? = useTwoPane,
    primaryTwoPaneModifier: RowScope.() -> Modifier = { Modifier.weight(1f).fillMaxHeight() },
    detailTwoPaneModifier: RowScope.() -> Modifier = { Modifier.weight(1f).fillMaxHeight() },
    primarySinglePaneModifier: Modifier = Modifier.fillMaxSize(),
    detailSheetContentModifier: Modifier = Modifier,
    showVerticalDivider: Boolean = true,
    wrapExpandedEmptyListInResponsiveContainer: Boolean = false,
    expandedEmptyListContentModifier: Modifier = Modifier,
    sheetDelegateHeaderFocus: Boolean = true,
    sheetScrollableBody: Boolean = true,
    sheetCompactHeightScrollAdaptive: Boolean = false,
    sheetArchetype: AdaptiveSheetArchetype = AdaptiveSheetArchetype.CONTENT_READER,
    primaryContent: @Composable (Modifier) -> Unit,
    detailContent: @Composable (Modifier) -> Unit,
) {
    val wantSheet = !useTwoPane && showDetail
    var slotInSheet by remember { mutableStateOf(wantSheet) }
    var mountSheetHost by remember { mutableStateOf(wantSheet) }
    var wasShowingDetail by remember { mutableStateOf(showDetail) }

    if (!showDetail) {
        slotInSheet = false
        mountSheetHost = false
    } else if (!wasShowingDetail) {
        slotInSheet = wantSheet
        mountSheetHost = wantSheet
    }
    SideEffect {
        wasShowingDetail = showDetail
    }

    LaunchedEffect(wantSheet, slotInSheet, showDetail) {
        if (!showDetail) {
            slotInSheet = false
            mountSheetHost = false
        } else if (wantSheet) {
            if (!mountSheetHost) {
                mountSheetHost = true
            }
        } else if (slotInSheet) {
            slotInSheet = false
        } else if (mountSheetHost) {
            mountSheetHost = false
        }
    }

    val showInlineDetail = showDetail && !slotInSheet
    val detailTransitionInFlight = showDetail && (wantSheet != slotInSheet || mountSheetHost != wantSheet)
    val primaryFocusKey = layoutKey?.let { Pair(it, showInlineDetail) }
    val secondaryFocusKey = if (showDetail) {
        layoutKey?.let { Triple(it, slotInSheet, showInlineDetail) }
    } else {
        null
    }

    MovableTwoPaneLayout(
        primaryContent = primaryContent,
        secondaryContent = detailContent,
        layoutKey = primaryFocusKey,
        secondaryLayoutKey = secondaryFocusKey,
        deferPrimaryFocusRestore = detailTransitionInFlight,
        deferSecondaryFocusRestore = detailTransitionInFlight,
    ) { movablePrimary, movableDetail ->
        Box(modifier = modifier.fillMaxSize()) {
            if (showInlineDetail) {
                Row(Modifier.fillMaxSize()) {
                    movablePrimary(primaryTwoPaneModifier())
                    if (showVerticalDivider) {
                        ThemedVerticalDivider()
                    }
                    Box(modifier = detailTwoPaneModifier()) {
                        movableDetail(Modifier)
                    }
                }
            } else if (wrapExpandedEmptyListInResponsiveContainer) {
                ResponsiveScreenContainer(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(),
                    contentModifier = expandedEmptyListContentModifier,
                ) {
                    movablePrimary(primarySinglePaneModifier)
                }
            } else {
                movablePrimary(primarySinglePaneModifier)
            }

            if (mountSheetHost) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {
                        if (slotInSheet) {
                            onDismissDetail()
                        }
                    },
                    paneTitleText = detailSheetTitle,
                    sheetState = sheetState,
                    scrollableBody = sheetScrollableBody,
                    delegateHeaderFocus = sheetDelegateHeaderFocus,
                    compactHeightScrollAdaptive = sheetCompactHeightScrollAdaptive,
                    archetype = sheetArchetype,
                ) {
                    LaunchedEffect(wantSheet) {
                        if (wantSheet && !slotInSheet) {
                            slotInSheet = true
                        }
                    }
                    if (slotInSheet && showDetail) {
                        movableDetail(detailSheetContentModifier)
                    }
                }
            }
        }
    }
}

/**
 * Sizes the element's width to `minOf(availableWidth * fraction, maxWidth)` when the parent
 * provides bounded width constraints, avoiding the double-shrinking bug caused by chaining
 * `widthIn(max = maxWidth).fillMaxWidth(fraction)`.
 *
 * When parent width constraints are unbounded (`!constraints.hasBoundedWidth`), falls back to
 * clamping `maxWidth` (if specified) without overflowing or failing.
 */
fun Modifier.cappedFractionalWidth(
    fraction: Float,
    maxWidth: Dp = Dp.Unspecified,
): Modifier {
    val safeFraction = fraction.coerceIn(0f, 1f)
    return layout { measurable, constraints ->
        val capPx = if (maxWidth.isSpecified) maxWidth.roundToPx().coerceAtLeast(0) else Int.MAX_VALUE
        val childConstraints = if (constraints.hasBoundedWidth) {
            val targetWidth = minOf(
                (constraints.maxWidth * safeFraction).roundToInt(),
                capPx,
            ).coerceIn(constraints.minWidth, constraints.maxWidth)
            constraints.copy(minWidth = targetWidth, maxWidth = targetWidth)
        } else if (maxWidth.isSpecified) {
            val clampedMax = capPx.coerceAtLeast(constraints.minWidth)
            constraints.copy(maxWidth = clampedMax)
        } else {
            constraints
        }
        val placeable = measurable.measure(childConstraints)
        layout(placeable.width, placeable.height) {
            placeable.placeRelative(0, 0)
        }
    }
}
