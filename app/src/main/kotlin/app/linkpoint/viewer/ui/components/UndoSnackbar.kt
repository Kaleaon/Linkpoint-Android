package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.DEFAULT_MIN_PANE_SIZE_DP
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.HingeSafeOverlayVerticalAnchor
import app.linkpoint.viewer.ui.LocalWindowPosture
import app.linkpoint.viewer.ui.ModalSafePanePx
import app.linkpoint.viewer.ui.resolveHingeSafeOverlayConsumedBottomInsetPx
import app.linkpoint.viewer.ui.resolveHingeSafeOverlayPane
import app.linkpoint.viewer.ui.resolveMinHingeGapDp
import app.linkpoint.viewer.ui.safeSnackbarInsets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.WeakHashMap
import kotlin.math.roundToInt
import androidx.compose.ui.platform.AccessibilityManager as ComposeAccessibilityManager

/** Default 5-second Undo window for local state resets and reversible removals. */
const val UNDO_SNACKBAR_TIMEOUT_MS: Long = 5_000L

/**
 * Shell-level [SnackbarHostState] provided by `Root` so Undo snackbars survive
 * recompositions and empty-state transitions within child screens.
 */
val LocalSnackbarHostState = staticCompositionLocalOf<SnackbarHostState?> { null }

/**
 * Computes an accessible auto-dismiss timeout honoring Android's accessibility timeout preferences
 * (WCAG 2.2 SC 2.2.1, Techniques G180 & G198) by querying Compose
 * [ComposeAccessibilityManager.calculateRecommendedTimeoutMillis] (backed by Android API 29+
 * `AccessibilityManager.getRecommendedTimeoutMillis`).
 *
 * Clamps the returned duration to at least `baseTimeoutMs.coerceAtLeast(0L)` and preserves
 * [Long.MAX_VALUE] when the OS indicates that transient UI should not auto-dismiss.
 */
fun resolveAccessibleTimeoutMs(
    baseTimeoutMs: Long,
    accessibilityManager: ComposeAccessibilityManager? = null,
    containsIcons: Boolean = false,
    containsText: Boolean = true,
    containsControls: Boolean = false,
): Long {
    val safeBase = baseTimeoutMs.coerceAtLeast(0L)
    val recommended =
        accessibilityManager?.calculateRecommendedTimeoutMillis(
            originalTimeoutMillis = safeBase,
            containsIcons = containsIcons,
            containsText = containsText,
            containsControls = containsControls,
        ) ?: safeBase
    return recommended.coerceAtLeast(safeBase)
}

/**
 * Runs an OS-accessibility-aware auto-dismiss timer while [active] is `true` for the given [key].
 *
 * Queries [LocalAccessibilityManager.current] via [resolveAccessibleTimeoutMs] with explicit
 * [containsIcons], [containsText], and [containsControls] flags:
 * - Preserves [baseTimeoutMs] when no accessibility timeout extension is active.
 * - Scales the duration when the user configures an Android accessibility timeout extension.
 * - Skips auto-dismiss when the OS returns [Long.MAX_VALUE] (WCAG 2.2 Technique G198); notices
 *   without an explicit close button then remain visible until the next user action or screen exit.
 */
@Composable
fun AccessibleAutoDismissEffect(
    key: Any?,
    active: Boolean = key != null,
    baseTimeoutMs: Long,
    containsIcons: Boolean = false,
    containsText: Boolean = true,
    containsControls: Boolean = false,
    onDismiss: () -> Unit,
) {
    val accessibilityManager = LocalAccessibilityManager.current
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val effectiveTimeoutMs =
        resolveAccessibleTimeoutMs(
            baseTimeoutMs = baseTimeoutMs,
            accessibilityManager = accessibilityManager,
            containsIcons = containsIcons,
            containsText = containsText,
            containsControls = containsControls,
        )
    LaunchedEffect(key, active, effectiveTimeoutMs) {
        if (!active) return@LaunchedEffect
        if (effectiveTimeoutMs == Long.MAX_VALUE) return@LaunchedEffect
        delay(effectiveTimeoutMs)
        currentOnDismiss()
    }
}

/**
 * Computes the effective Undo snackbar timeout honoring Android's accessibility timeout
 * preferences (WCAG 2.2 SC 2.2.1) by querying Compose
 * [ComposeAccessibilityManager.calculateRecommendedTimeoutMillis] (backed by Android API 29+
 * `AccessibilityManager.getRecommendedTimeoutMillis`) with `containsText = true` and
 * `containsControls = true`, clamping to at least [baseTimeoutMs].
 */
internal fun resolveUndoSnackbarTimeoutMs(
    baseTimeoutMs: Long = UNDO_SNACKBAR_TIMEOUT_MS,
    composeAccessibilityManager: ComposeAccessibilityManager? = null,
): Long = resolveAccessibleTimeoutMs(
    baseTimeoutMs = baseTimeoutMs,
    accessibilityManager = composeAccessibilityManager,
    containsIcons = false,
    containsText = true,
    containsControls = true,
)

/**
 * Associates mounted [LinkpointSnackbarHost] instances with their live accessibility timeout
 * resolver so all shared [showUndoSnackbar] call sites inherit OS timeout scaling automatically
 * without per-screen timeout logic.
 */
internal object UndoSnackbarTimeoutRegistry {
    private val lock = Any()
    private val resolvers = WeakHashMap<SnackbarHostState, MutableList<(Long) -> Long>>()

    fun register(
        hostState: SnackbarHostState,
        resolver: (Long) -> Long,
    ) {
        synchronized(lock) {
            val stack = resolvers.getOrPut(hostState) { mutableListOf() }
            stack.add(resolver)
        }
    }

    fun unregister(
        hostState: SnackbarHostState,
        resolver: (Long) -> Long,
    ) {
        synchronized(lock) {
            val stack = resolvers[hostState] ?: return
            stack.removeAll { it === resolver }
            if (stack.isEmpty()) {
                resolvers.remove(hostState)
            }
        }
    }

    fun resolve(
        hostState: SnackbarHostState,
        baseTimeoutMs: Long,
    ): Long {
        val resolver = synchronized(lock) { resolvers[hostState]?.lastOrNull() }
        return resolver?.invoke(baseTimeoutMs) ?: baseTimeoutMs
    }
}

/**
 * Associates mounted [LinkpointSnackbarHost] instances with the localized
 * Undo action label for their locale, so [showUndoSnackbar] call sites that
 * do not pass an explicit label announce the host locale's
 * `shell_undo_action` instead of hardcoded English.
 */
internal object UndoSnackbarLabelRegistry {
    private val lock = Any()
    private val labels = WeakHashMap<SnackbarHostState, MutableList<String>>()

    fun register(
        hostState: SnackbarHostState,
        label: String,
    ) {
        synchronized(lock) {
            val stack = labels.getOrPut(hostState) { mutableListOf() }
            stack.add(label)
        }
    }

    fun unregister(
        hostState: SnackbarHostState,
        label: String,
    ) {
        synchronized(lock) {
            val stack = labels[hostState] ?: return
            val index = stack.lastIndexOf(label)
            if (index >= 0) stack.removeAt(index)
            if (stack.isEmpty()) {
                labels.remove(hostState)
            }
        }
    }

    fun resolve(hostState: SnackbarHostState): String? = synchronized(lock) { labels[hostState]?.lastOrNull() }
}

/**
 * Displays a [Snackbar] with an `Undo` action that automatically dismisses after the effective
 * OS-scaled accessibility timeout (default 5 seconds when no accessibility extension is active).
 * When the resolved timeout exceeds [UNDO_SNACKBAR_TIMEOUT_MS], an explicit Dismiss action is
 * enabled so users can close the snackbar early. If the user taps `Undo` before dismissal,
 * [onUndo] is invoked and this function returns `true`.
 */
suspend fun showUndoSnackbar(
    hostState: SnackbarHostState,
    message: String,
    undoLabel: String? = null,
    timeoutMs: Long = UNDO_SNACKBAR_TIMEOUT_MS,
    accessibilityManager: ComposeAccessibilityManager? = null,
    defaultUndoLabel: String = "Undo",
    onUndo: () -> Unit,
): Boolean = coroutineScope {
    val effectiveTimeoutMs =
        if (accessibilityManager != null) {
            resolveUndoSnackbarTimeoutMs(
                baseTimeoutMs = timeoutMs,
                composeAccessibilityManager = accessibilityManager,
            )
        } else {
            UndoSnackbarTimeoutRegistry.resolve(hostState, timeoutMs)
        }
    val withDismissAction = effectiveTimeoutMs > UNDO_SNACKBAR_TIMEOUT_MS
    val resolvedUndoLabel = undoLabel ?: UndoSnackbarLabelRegistry.resolve(hostState) ?: defaultUndoLabel
    hostState.currentSnackbarData?.dismiss()
    val dismissJob =
        if (effectiveTimeoutMs < Long.MAX_VALUE) {
            launch {
                delay(effectiveTimeoutMs)
                hostState.currentSnackbarData?.dismiss()
            }
        } else {
            null
        }
    try {
        val result =
            hostState.showSnackbar(
                message = message,
                actionLabel = resolvedUndoLabel,
                withDismissAction = withDismissAction,
                duration = SnackbarDuration.Indefinite,
            )
        dismissJob?.cancel()
        if (result == SnackbarResult.ActionPerformed) {
            onUndo()
            true
        } else {
            false
        }
    } catch (e: CancellationException) {
        dismissJob?.cancel()
        throw e
    } finally {
        dismissJob?.cancel()
    }
}

@Immutable
internal data class LinkpointSnackbarStyle(
    val shape: Shape,
    val containerColor: Color,
    val contentColor: Color,
    val actionContentColor: Color,
    val border: BorderStroke?,
    val elevation: Dp,
    val tonalElevation: Dp = elevation,
)

internal fun resolveLinkpointSnackbarStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    pack: LayoutPack = LayoutPacks.byKey(look.layoutKey),
): LinkpointSnackbarStyle {
    val containerColor = colorScheme.inverseSurface
    val contrastBackgrounds = when (look.surfaceTreatment) {
        SurfaceTreatment.FROSTED -> {
            val opaqueContainer = containerColor.copy(alpha = 1f)
            val isLightBackdrop = ColorContrast.relativeLuminance(opaqueContainer) >= 0.35
            val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLightBackdrop)
            val frostedTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = opaqueContainer,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                highlight = highlight,
                isLight = isLightBackdrop,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
            listOf(containerColor) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = frostedTint,
                highlight = highlight,
                isLight = isLightBackdrop,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
        }

        SurfaceTreatment.GLOSS -> {
            val glossHighlight = ColorContrast.specularHighlightFor(colorScheme)
            listOf(
                containerColor,
                ColorContrast.aeroGlossCompositedSurface(
                    base = containerColor,
                    highlight = glossHighlight,
                ),
            )
        }

        else -> listOf(containerColor)
    }
    val contentColor = ColorContrast.ensureMinContrastAgainstAll(
        colorScheme.inverseOnSurface,
        contrastBackgrounds,
        ColorContrast.WCAG_AA_TEXT,
    )
    val actionContentColor = ColorContrast.ensureMinContrastAgainstAll(
        colorScheme.inversePrimary,
        contrastBackgrounds,
        ColorContrast.WCAG_AA_TEXT,
    )
    val baseBorder = look.panelBorder ?: look.cardBorder ?: look.viewportOverlayBorder
    val contrastSafeBorder = baseBorder?.let { stroke ->
        val rawColor = (stroke.brush as? SolidColor)?.value ?: colorScheme.outlineVariant
        val safeColor = ColorContrast.ensureMinContrastAgainstAll(
            rawColor,
            contrastBackgrounds,
            ColorContrast.WCAG_AA_CHROME,
        )
        look.borderStroke(color = safeColor, width = stroke.width)
    }
    val border = resolveChromeSurfaceFramingSpec(
        pack = pack,
        colorScheme = colorScheme,
        containerColor = containerColor,
        border = contrastSafeBorder,
        chamferSize = 8.dp,
        strokeWidth = 1.25.dp,
        showChevronNotches = false,
        showTopEdgeTicks = false,
    ).surfaceBorder
    val elevation = when (look.overlayShadowPolicy) {
        ShadowPolicy.NONE -> 0.dp
        ShadowPolicy.BEVEL -> look.cardElevation
        ShadowPolicy.ELEVATED -> look.cardElevation.coerceAtLeast(6.dp)
    }
    val tonalElevation = if (look.cardTonalElevation == 0.dp) 0.dp else elevation
    return LinkpointSnackbarStyle(
        shape = look.panelShape,
        containerColor = containerColor,
        contentColor = contentColor,
        actionContentColor = actionContentColor,
        border = border,
        elevation = elevation,
        tonalElevation = tonalElevation,
    )
}

/**
 * Resolved tabletop placement for [LinkpointSnackbarHost] when bottom insets (including IME from
 * [safeSnackbarInsets]) would push the snackbar onto the horizontal hinge.
 */
internal data class SnackbarTabletopPlacement(
    val relocateToUpperPane: Boolean,
    val bottomPaddingPx: Int,
    val consumedBottomInsetPx: Int,
)

internal const val DEFAULT_SNACKBAR_MIN_HEIGHT_DP: Float = 80f

/**
 * Pure, JVM-testable resolver determining whether a bottom-anchored snackbar in
 * [DevicePostureKind.TABLETOP] posture would collide with the horizontal hinge under [bottomInsetPx]
 * and, if so, computing the upper-pane lift padding and lower-pane consumed inset via
 * [resolveHingeSafeOverlayConsumedBottomInsetPx].
 */
internal fun resolveSnackbarTabletopPlacement(
    bottomSafePane: ModalSafePanePx,
    topSafePane: ModalSafePanePx,
    windowHeightPx: Float,
    hostBottomInWindowPx: Float,
    bottomInsetPx: Int,
    snackbarHeightPx: Float,
): SnackbarTabletopPlacement {
    if (!bottomSafePane.isConstrained ||
        bottomSafePane.postureKind != DevicePostureKind.TABLETOP ||
        !topSafePane.isConstrained ||
        topSafePane.postureKind != DevicePostureKind.TABLETOP ||
        windowHeightPx <= 0f
    ) {
        return SnackbarTabletopPlacement(
            relocateToUpperPane = false,
            bottomPaddingPx = 0,
            consumedBottomInsetPx = 0,
        )
    }

    val safeAnchorBottomPx = if (hostBottomInWindowPx > 0f) hostBottomInWindowPx else windowHeightPx
    val safeInsetPx = bottomInsetPx.coerceAtLeast(0)
    val safeCardHeightPx = snackbarHeightPx.coerceAtLeast(0f)
    val candidateTopPx = safeAnchorBottomPx - safeInsetPx - safeCardHeightPx
    val collidesWithHinge = candidateTopPx < bottomSafePane.topPx
    if (!collidesWithHinge) {
        return SnackbarTabletopPlacement(
            relocateToUpperPane = false,
            bottomPaddingPx = 0,
            consumedBottomInsetPx = 0,
        )
    }

    val consumedLowerInsetPx = resolveHingeSafeOverlayConsumedBottomInsetPx(
        safePanePx = topSafePane,
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        containerHeightPx = windowHeightPx,
        containerOriginY = 0f,
        windowHeightPx = windowHeightPx,
    )
    val liftToUpperPanePx = (safeAnchorBottomPx - topSafePane.bottomPx).roundToInt().coerceAtLeast(0)
    val excessBottomInsetPx = (safeInsetPx - consumedLowerInsetPx).coerceAtLeast(0)
    return SnackbarTabletopPlacement(
        relocateToUpperPane = true,
        bottomPaddingPx = liftToUpperPanePx + excessBottomInsetPx,
        consumedBottomInsetPx = consumedLowerInsetPx,
    )
}

/**
 * Linkpoint [SnackbarHost] whose container adopts [LocalLinkpointLook] shape, border, elevation,
 * and [app.linkpoint.viewer.theme.SurfaceTreatment], whose action and optional dismiss buttons
 * enforce a minimum 48dp touch target size for thumb-zone ergonomics across mobile shells, and
 * which bridges [LocalAccessibilityManager] into [showUndoSnackbar].
 */
@Composable
fun LinkpointSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = safeSnackbarInsets(),
) {
    val composeAccessibilityManager = LocalAccessibilityManager.current
    val undoLabel = stringResource(R.string.shell_undo_action)
    DisposableEffect(hostState, composeAccessibilityManager, undoLabel) {
        val resolver: (Long) -> Long = { baseMs ->
            resolveUndoSnackbarTimeoutMs(
                baseTimeoutMs = baseMs,
                composeAccessibilityManager = composeAccessibilityManager,
            )
        }
        UndoSnackbarTimeoutRegistry.register(hostState, resolver)
        UndoSnackbarLabelRegistry.register(hostState, undoLabel)
        onDispose {
            UndoSnackbarTimeoutRegistry.unregister(hostState, resolver)
            UndoSnackbarLabelRegistry.unregister(hostState, undoLabel)
        }
    }

    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val style = resolveLinkpointSnackbarStyle(look, cs, pack)

    val posture = LocalWindowPosture.current
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val windowContainerSize = LocalWindowInfo.current.containerSize
    var hostOriginX by remember { mutableIntStateOf(0) }
    var hostWidthPx by remember { mutableIntStateOf(0) }
    var hostBottomInWindowPx by remember { mutableIntStateOf(0) }
    var measuredCardHeightPx by remember { mutableIntStateOf(0) }
    var hasHostBounds by remember { mutableStateOf(false) }

    val effectiveContainerWidthPx = if (hasHostBounds && hostWidthPx > 0) {
        hostWidthPx.toFloat()
    } else {
        windowContainerSize.width.toFloat()
    }
    val effectiveOriginX = if (hasHostBounds) hostOriginX.toFloat() else 0f
    val effectiveWindowHeightPx = windowContainerSize.height.toFloat().coerceAtLeast(1f)

    val safePane = remember(
        posture,
        effectiveContainerWidthPx,
        effectiveWindowHeightPx,
        layoutDirection,
        density,
        effectiveOriginX,
    ) {
        val minHingeGapPx = with(density) { resolveMinHingeGapDp(posture).dp.toPx() }
        val minPaneSizePx = with(density) { DEFAULT_MIN_PANE_SIZE_DP.dp.toPx() }
        resolveHingeSafeOverlayPane(
            posture = posture,
            containerWidthPx = effectiveContainerWidthPx,
            containerHeightPx = effectiveWindowHeightPx,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            layoutDirection = layoutDirection,
            density = density.density,
            minHingeGapPx = minHingeGapPx,
            minPaneSizePx = minPaneSizePx,
            containerOriginX = effectiveOriginX,
            containerOriginY = 0f,
        )
    }
    val topSafePane = remember(
        posture,
        effectiveContainerWidthPx,
        effectiveWindowHeightPx,
        layoutDirection,
        density,
        effectiveOriginX,
    ) {
        val minHingeGapPx = with(density) { resolveMinHingeGapDp(posture).dp.toPx() }
        val minPaneSizePx = with(density) { DEFAULT_MIN_PANE_SIZE_DP.dp.toPx() }
        resolveHingeSafeOverlayPane(
            posture = posture,
            containerWidthPx = effectiveContainerWidthPx,
            containerHeightPx = effectiveWindowHeightPx,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            layoutDirection = layoutDirection,
            density = density.density,
            minHingeGapPx = minHingeGapPx,
            minPaneSizePx = minPaneSizePx,
            containerOriginX = effectiveOriginX,
            containerOriginY = 0f,
        )
    }
    val bottomInsetPx = windowInsets.getBottom(density)
    val requiredCardHeightPx = maxOf(
        measuredCardHeightPx.toFloat(),
        with(density) { DEFAULT_SNACKBAR_MIN_HEIGHT_DP.dp.toPx() },
    )
    val tabletopPlacement = resolveSnackbarTabletopPlacement(
        bottomSafePane = safePane,
        topSafePane = topSafePane,
        windowHeightPx = effectiveWindowHeightPx,
        hostBottomInWindowPx = if (hasHostBounds && hostBottomInWindowPx > 0) {
            hostBottomInWindowPx.toFloat()
        } else {
            effectiveWindowHeightPx
        },
        bottomInsetPx = bottomInsetPx,
        snackbarHeightPx = requiredCardHeightPx,
    )
    val constrainToBookPane = safePane.isConstrained && safePane.postureKind == DevicePostureKind.BOOK

    val insetsModifier = if (tabletopPlacement.relocateToUpperPane) {
        Modifier
            .windowInsetsPadding(windowInsets.only(WindowInsetsSides.Horizontal))
            .padding(bottom = with(density) { tabletopPlacement.bottomPaddingPx.toDp() })
            .consumeWindowInsets(WindowInsets(bottom = tabletopPlacement.consumedBottomInsetPx))
            .consumeWindowInsets(windowInsets)
    } else {
        Modifier
            .windowInsetsPadding(windowInsets)
            .consumeWindowInsets(windowInsets)
    }

    SnackbarHost(
        hostState = hostState,
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                val pos = coords.positionInWindow()
                val nextOriginX = pos.x.roundToInt()
                val nextWidthPx = coords.size.width
                val nextBottomInWindowPx = (pos.y + coords.size.height).roundToInt()
                if (
                    !hasHostBounds ||
                    nextOriginX != hostOriginX ||
                    nextWidthPx != hostWidthPx ||
                    (nextBottomInWindowPx > 0 && nextBottomInWindowPx != hostBottomInWindowPx)
                ) {
                    hostOriginX = nextOriginX
                    hostWidthPx = nextWidthPx
                    if (nextBottomInWindowPx > 0) {
                        hostBottomInWindowPx = nextBottomInWindowPx
                    }
                    hasHostBounds = true
                }
            }
            .then(insetsModifier),
    ) { data ->
        val actionLabel = data.visuals.actionLabel
        val hasTrailingControls = actionLabel != null || data.visuals.withDismissAction
        val snackbarCard: @Composable () -> Unit = {
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = style.shape,
                containerColor = style.containerColor,
                contentColor = style.contentColor,
                border = style.border,
                useDefaultBorder = style.border != null,
                tonalElevation = style.tonalElevation,
                shadowElevation = style.elevation,
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { size ->
                        if (size.height > 0 && size.height != measuredCardHeightPx) {
                            measuredCardHeightPx = size.height
                        }
                    }
                    // guardrail-allow-literal-padding: snackbar surface clearance invariant across IME and nav bar insets
                    .padding(12.dp)
                    .rememberChromeSurfaceFrame(
                        pack = pack,
                        colorScheme = cs,
                        containerColor = style.containerColor,
                        chamferSize = 8.dp,
                        strokeWidth = 1.25.dp,
                        showChevronNotches = false,
                        showTopEdgeTicks = false,
                        includeCyberpunkCornerTicks = true,
                    )
                    .testTag("linkpoint_snackbar_surface"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = LocalLinkpointDensity.current.sectionSpacing,
                            end = if (hasTrailingControls) LocalLinkpointDensity.current.textButtonHorizontalPadding else LocalLinkpointDensity.current.sectionSpacing,
                            top = 4.dp,
                            bottom = 4.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = data.visuals.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = style.contentColor,
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                    )
                    if (actionLabel != null) {
                        ThemedButton(
                            onClick = { data.performAction() },
                            variant = ThemedButtonVariant.TEXT,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = style.actionContentColor,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("undo_snackbar_action"),
                        ) {
                            Text(
                                text = actionLabel,
                                color = style.actionContentColor,
                            )
                        }
                    }
                    if (data.visuals.withDismissAction) {
                        ThemedIconButton(
                            onClick = { data.dismiss() },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("undo_snackbar_dismiss"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(R.string.shell_notification_center_dismiss),
                                tint = style.contentColor,
                            )
                        }
                    }
                }
            }
        }
        if (constrainToBookPane) {
            Layout(
                content = snackbarCard,
                modifier = Modifier.fillMaxWidth(),
            ) { measurables, constraints ->
                val maxW = constraints.maxWidth
                val paneWidth = safePane.widthPx.roundToInt().coerceIn(0, maxW)
                val paneLeft = safePane.leftPx.roundToInt().coerceIn(0, (maxW - paneWidth).coerceAtLeast(0))
                val placeable = measurables.first().measure(
                    constraints.copy(minWidth = paneWidth, maxWidth = paneWidth),
                )
                layout(maxW, placeable.height) {
                    placeable.place(x = paneLeft, y = 0)
                }
            }
        } else {
            snackbarCard()
        }
    }
}
