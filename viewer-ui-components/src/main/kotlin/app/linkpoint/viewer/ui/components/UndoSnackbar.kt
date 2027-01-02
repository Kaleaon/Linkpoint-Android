package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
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
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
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
 * Shell-level or modal-scoped [SnackbarHostState] provided by `Root` and shared modal primitives
 * ([ThemedBottomSheet], [ThemedDialog], [ThemedModalDialog], [AccessibleModalOverlayHost]) so
 * undo and retry snackbars render inside the active window and survive recompositions and
 * empty-state transitions within child screens.
 */
val LocalSnackbarHostState = staticCompositionLocalOf<SnackbarHostState?> { null }

/**
 * Remembers a modal-scoped [SnackbarHostState] whose active snackbar is dismissed cleanly when the
 * modal window leaves composition so stale undo/retry callbacks do not linger after dismissal.
 */
@Composable
internal fun rememberModalSnackbarHostState(): SnackbarHostState {
    val hostState = remember { SnackbarHostState() }
    DisposableEffect(hostState) {
        onDispose {
            hostState.currentSnackbarData?.dismiss()
        }
    }
    return hostState
}

/**
 * Renders [content] with a bottom-aligned [LinkpointSnackbarHost] overlay scoped to [hostState].
 */
@Composable
internal fun ModalSnackbarContainer(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = WindowInsets(0, 0, 0, 0),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier) {
        content()
        LinkpointSnackbarHost(
            hostState = hostState,
            windowInsets = windowInsets,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .testTag("modal_snackbar_host"),
        )
    }
}

/**
 * Renders a bottom-aligned [LinkpointSnackbarHost] overlay inside an existing [BoxScope].
 */
@Composable
internal fun BoxScope.ModalSnackbarOverlay(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = WindowInsets(0, 0, 0, 0),
) {
    LinkpointSnackbarHost(
        hostState = hostState,
        windowInsets = windowInsets,
        modifier = modifier
            .align(Alignment.BottomCenter)
            .testTag("modal_snackbar_host"),
    )
}

/**
 * Mutable bottom-clearance state reported by `WorldHudBottomControlsOverlay` whenever
 * `WorldChatBar` is visible and the IME is closed, allowing shell-level [LinkpointSnackbarHost]
 * instances to float cleanly above `WorldChatBar` without overlapping chat controls.
 */
@Stable
class WorldSnackbarBottomClearanceState {
    var clearanceDp: Dp by mutableStateOf(0.dp)
}

/**
 * Shared [WorldSnackbarBottomClearanceState] provided by `Root` (or standalone shells) so
 * `WorldHudBottomControlsOverlay` and shell-level [LinkpointSnackbarHost] share live bottom
 * clearance above `WorldChatBar`.
 */
val LocalWorldSnackbarBottomClearanceState =
    staticCompositionLocalOf<WorldSnackbarBottomClearanceState?> { null }

/**
 * Resolves the effective bottom clearance (in [Dp]) applied by [LinkpointSnackbarHost] above
 * `WorldChatBar`. Returns `0.dp` only when the host is constrained to the upper tabletop pane.
 * When the IME is open (`imeBottomInsetPx > 0`), preserves the measured `WorldChatBar` clearance
 * while subtracting any [appliedNavigationBarBottomPaddingDp] already accounted for by IME insets.
 */
fun resolveLinkpointSnackbarWorldBottomClearanceDp(
    reportedWorldBottomClearanceDp: Dp,
    imeBottomInsetPx: Int,
    isTabletopConstrained: Boolean = false,
    appliedNavigationBarBottomPaddingDp: Dp = 0.dp,
): Dp = if (isTabletopConstrained) {
    0.dp
} else if (imeBottomInsetPx > 0) {
    (reportedWorldBottomClearanceDp - appliedNavigationBarBottomPaddingDp.coerceAtLeast(0.dp))
        .coerceAtLeast(0.dp)
} else {
    reportedWorldBottomClearanceDp.coerceAtLeast(0.dp)
}

/**
 * True when composed inside a separate modal Android window (such as [ThemedDialog],
 * [ThemedModalDialog], [ThemedBottomSheet], or [AccessibleModalOverlayHost]).
 *
 * Shared modal primitives provide a modal-scoped [LocalSnackbarHostState] backed by an in-window
 * [LinkpointSnackbarHost] overlay so undo and retry snackbars triggered inside an open modal
 * render above the modal content rather than behind it in the root Activity window. Callers that
 * still need to know whether they are hosted inside a modal window (for example to choose an
 * inline status banner alongside or instead of a snackbar) can read this composition local.
 */
val LocalInsideModalWindow = staticCompositionLocalOf { false }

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
fun resolveUndoSnackbarTimeoutMs(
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
object UndoSnackbarTimeoutRegistry {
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
object UndoSnackbarLabelRegistry {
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
data class LinkpointSnackbarStyle(
    val shape: Shape,
    val containerColor: Color,
    val contentColor: Color,
    val actionContentColor: Color,
    val border: BorderStroke?,
    val elevation: Dp,
    val tonalElevation: Dp = elevation,
)

fun resolveLinkpointSnackbarStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    pack: LayoutPack = LayoutPacks.byKey(look.layoutKey),
    highContrast: Boolean = look.highContrast,
): LinkpointSnackbarStyle {
    val effectiveHighContrast = highContrast || look.highContrast
    val textFloor = ColorContrast.textFloor(effectiveHighContrast)
    val chromeFloor = ColorContrast.chromeFloor(effectiveHighContrast)
    val useBevelChassis = look.surfaceTreatment == SurfaceTreatment.BEVEL &&
        LookResolver.isSharpBevel(pack) &&
        (pack.navChrome == NavChrome.WINAMP_CLASSIC || !ColorContrast.isLightSurface(colorScheme.surface))
    val containerColor = if (useBevelChassis) {
        colorScheme.surfaceContainerHigh.takeIf { it != Color.Unspecified && it.alpha > 0f }
            ?: colorScheme.surface
    } else {
        colorScheme.inverseSurface
    }
    val contrastBackgrounds = if (effectiveHighContrast) {
        listOf(containerColor)
    } else {
        when (look.surfaceTreatment) {
            SurfaceTreatment.FROSTED -> resolveFrostedSurfaceTreatment(
                resolvedContainer = containerColor,
                isLight = ColorContrast.isLightSurface(containerColor),
                colorScheme = colorScheme,
                overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                overlayBlendMode = look.paletteOverlayBlendMode,
                minTextContrast = look.textFloor,
                minChromeContrast = look.chromeFloor,
            ).compositeEnvelope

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

            SurfaceTreatment.AQUA_PORCELAIN -> {
                val opaqueContainer = containerColor.copy(alpha = 1f)
                val isLightBackdrop = ColorContrast.isLightSurface(opaqueContainer)
                val porcelainHighlight = ColorContrast.aquaPorcelainHighlightFor(
                    colorScheme = colorScheme,
                    isLightBackdrop = isLightBackdrop,
                    specularHighlight = look.specularHighlight,
                )
                ColorContrast.aquaPorcelainCompositeEnvelope(
                    base = opaqueContainer,
                    highlight = porcelainHighlight,
                    shadow = colorScheme.scrim,
                    isLightBackdrop = isLightBackdrop,
                )
            }

            else -> listOf(containerColor)
        }
    }
    val baseContentColor = if (useBevelChassis) {
        colorScheme.onSurface
    } else {
        colorScheme.inverseOnSurface
    }
    val baseActionColor = if (useBevelChassis) {
        colorScheme.primary
    } else {
        colorScheme.inversePrimary
    }
    val contentColor = ColorContrast.ensureMinContrastAgainstAll(
        baseContentColor,
        contrastBackgrounds,
        textFloor,
    )
    val actionContentColor = ColorContrast.ensureMinContrastAgainstAll(
        baseActionColor,
        contrastBackgrounds,
        textFloor,
    )
    val baseBorder = look.panelBorder ?: look.cardBorder ?: look.viewportOverlayBorder
    val contrastSafeBorder = baseBorder?.let { stroke ->
        val rawColor = (stroke.brush as? SolidColor)?.value ?: colorScheme.outlineVariant
        val safeColor = ColorContrast.ensureMinContrastAgainstAll(
            rawColor,
            contrastBackgrounds,
            chromeFloor,
        )
        look.borderStroke(color = safeColor, width = stroke.width, enforceContrast = false)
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
        highContrast = effectiveHighContrast,
    ).surfaceBorder
    val elevation = when (look.overlayShadowPolicy) {
        ShadowPolicy.NONE -> 0.dp

        ShadowPolicy.BEVEL -> look.cardElevation

        ShadowPolicy.ELEVATED -> if (look.overlayShadowElevation > 0.dp) {
            look.overlayShadowElevation.coerceAtLeast(6.dp)
        } else {
            0.dp
        }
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
 * Resolved vertical placement for [LinkpointSnackbarHost] in `FLAT`, `BOOK`, and `TABLETOP`
 * postures. When [useUpperPane] is true, the snackbar is lifted into the upper tabletop pane above
 * the horizontal hinge and [consumedBottomInsetPx] reflects the lower-pane height + hinge gap
 * already cleared below it.
 */
data class TabletopSnackbarPlacement(
    val useUpperPane: Boolean,
    val bottomPaddingPx: Int,
    val consumedBottomInsetPx: Int,
)

/**
 * Pure, JVM-testable resolver for [LinkpointSnackbarHost] vertical placement.
 *
 * In `FLAT` or `BOOK` posture, preserves [rawBottomInsetPx] verbatim. In `TABLETOP` posture, keeps
 * the snackbar in the lower pane when `rawBottomInsetPx + snackbarHeightPx` stays strictly below
 * [lowerPane] top (the horizontal hinge gap); otherwise moves it into [upperPane] above the hinge
 * and consumes lower-pane insets via [resolveHingeSafeOverlayConsumedBottomInsetPx].
 */
fun resolveTabletopSnackbarPlacement(
    lowerPane: ModalSafePanePx,
    upperPane: ModalSafePanePx,
    hostBottomInWindowPx: Float,
    windowHeightPx: Float,
    rawBottomInsetPx: Int,
    snackbarHeightPx: Int,
): TabletopSnackbarPlacement {
    val safeRawBottomInsetPx = rawBottomInsetPx.coerceAtLeast(0)
    val safeSnackbarHeightPx = snackbarHeightPx.coerceAtLeast(0)
    if (!lowerPane.isConstrained || lowerPane.postureKind != DevicePostureKind.TABLETOP) {
        return TabletopSnackbarPlacement(
            useUpperPane = false,
            bottomPaddingPx = safeRawBottomInsetPx,
            consumedBottomInsetPx = 0,
        )
    }
    val effectiveWindowHeightPx = windowHeightPx.coerceAtLeast(1f)
    val effectiveHostBottomPx = hostBottomInWindowPx.coerceIn(0f, effectiveWindowHeightPx)
    val lowerCandidateTopPx = effectiveHostBottomPx - safeRawBottomInsetPx - safeSnackbarHeightPx
    if (lowerCandidateTopPx >= lowerPane.topPx - 0.5f) {
        return TabletopSnackbarPlacement(
            useUpperPane = false,
            bottomPaddingPx = safeRawBottomInsetPx,
            consumedBottomInsetPx = 0,
        )
    }
    val consumedBottomInsetPx = resolveHingeSafeOverlayConsumedBottomInsetPx(
        safePanePx = upperPane,
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        containerHeightPx = effectiveWindowHeightPx,
        containerOriginY = 0f,
        windowHeightPx = effectiveWindowHeightPx,
    )
    val remainingUpperPaneBottomInsetPx = (safeRawBottomInsetPx - consumedBottomInsetPx).coerceAtLeast(0)
    val liftToUpperPanePx = (effectiveHostBottomPx - upperPane.bottomPx).roundToInt().coerceAtLeast(0)
    return TabletopSnackbarPlacement(
        useUpperPane = true,
        bottomPaddingPx = liftToUpperPanePx + remainingUpperPaneBottomInsetPx,
        consumedBottomInsetPx = consumedBottomInsetPx,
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
    applyWorldBottomClearance: Boolean = false,
) {
    val composeAccessibilityManager = LocalAccessibilityManager.current
    val undoLabel = viewerStringResource(ViewerHostStringKey.SHELL_UNDO_ACTION)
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
    val effectiveHighContrast = LocalHighContrastEnabled.current || look.highContrast
    val style = resolveLinkpointSnackbarStyle(
        look = look,
        colorScheme = cs,
        pack = pack,
        highContrast = effectiveHighContrast,
    )

    val posture = LocalWindowPosture.current
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val windowContainerSize = LocalWindowInfo.current.containerSize
    var hostOriginX by remember { mutableIntStateOf(0) }
    var hostWidthPx by remember { mutableIntStateOf(0) }
    var hostBottomInWindowPx by remember { mutableIntStateOf(0) }
    var hasHostBounds by remember { mutableStateOf(false) }

    val effectiveContainerWidthPx = if (hasHostBounds && hostWidthPx > 0) {
        hostWidthPx.toFloat()
    } else {
        windowContainerSize.width.toFloat()
    }
    val effectiveWindowHeightPx = windowContainerSize.height.toFloat().coerceAtLeast(1f)
    val effectiveOriginX = if (hasHostBounds) hostOriginX.toFloat() else 0f
    val effectiveHostBottomPx = if (hasHostBounds && hostBottomInWindowPx > 0) {
        hostBottomInWindowPx.toFloat()
    } else {
        effectiveWindowHeightPx
    }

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
    val upperTabletopPane = remember(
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
    val constrainToBookPane = safePane.isConstrained && safePane.postureKind == DevicePostureKind.BOOK
    val isTabletopConstrained = safePane.isConstrained && safePane.postureKind == DevicePostureKind.TABLETOP
    val horizontalInsets = windowInsets.only(WindowInsetsSides.Horizontal)
    val rawBottomInsetPx = windowInsets.getBottom(density)
    val imeBottomInsetPx = WindowInsets.ime.getBottom(density)
    val reportedWorldBottomClearanceDp = if (applyWorldBottomClearance) {
        LocalWorldSnackbarBottomClearanceState.current?.clearanceDp ?: 0.dp
    } else {
        0.dp
    }
    val effectiveWorldBottomClearanceDp = resolveLinkpointSnackbarWorldBottomClearanceDp(
        reportedWorldBottomClearanceDp = reportedWorldBottomClearanceDp,
        imeBottomInsetPx = imeBottomInsetPx,
        isTabletopConstrained = isTabletopConstrained,
    )
    val upperPaneConsumedBottomInsetPx = remember(upperTabletopPane, effectiveWindowHeightPx) {
        resolveHingeSafeOverlayConsumedBottomInsetPx(
            safePanePx = upperTabletopPane,
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            containerHeightPx = effectiveWindowHeightPx,
            containerOriginY = 0f,
            windowHeightPx = effectiveWindowHeightPx,
        )
    }

    SnackbarHost(
        hostState = hostState,
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(if (isTabletopConstrained) horizontalInsets else windowInsets)
            .padding(bottom = effectiveWorldBottomClearanceDp)
            .consumeWindowInsets(windowInsets)
            .onGloballyPositioned { coords ->
                val posInWindow = coords.positionInWindow()
                val nextOriginX = posInWindow.x.roundToInt()
                val nextWidthPx = coords.size.width
                val nextBottomInWindowPx = (posInWindow.y + coords.size.height).roundToInt()
                if (
                    !hasHostBounds ||
                    nextOriginX != hostOriginX ||
                    nextWidthPx != hostWidthPx ||
                    nextBottomInWindowPx != hostBottomInWindowPx
                ) {
                    hostOriginX = nextOriginX
                    hostWidthPx = nextWidthPx
                    hostBottomInWindowPx = nextBottomInWindowPx
                    hasHostBounds = true
                }
            },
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
                    .padding(LocalLinkpointDensity.current.screenPadding)
                    .rememberChromeSurfaceFrame(
                        pack = pack,
                        colorScheme = cs,
                        containerColor = style.containerColor,
                        chamferSize = 8.dp,
                        strokeWidth = 1.25.dp,
                        showChevronNotches = false,
                        showTopEdgeTicks = false,
                        includeCyberpunkCornerTicks = true,
                        highContrast = effectiveHighContrast,
                    )
                    .testTag("linkpoint_snackbar_surface"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = LocalLinkpointDensity.current.sectionSpacing,
                            end = if (hasTrailingControls) LocalLinkpointDensity.current.textButtonHorizontalPadding else LocalLinkpointDensity.current.sectionSpacing,
                            top = LocalLinkpointDensity.current.microSpacing,
                            bottom = LocalLinkpointDensity.current.microSpacing,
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
                                contentDescription = viewerStringResource("shell_notification_center_dismiss", "Dismiss"),
                                tint = style.contentColor,
                            )
                        }
                    }
                }
            }
        }
        when {
            constrainToBookPane -> {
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
            }

            isTabletopConstrained -> {
                Layout(
                    content = snackbarCard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (upperPaneConsumedBottomInsetPx > 0) {
                                Modifier.consumeWindowInsets(WindowInsets(bottom = upperPaneConsumedBottomInsetPx))
                            } else {
                                Modifier
                            },
                        ),
                ) { measurables, constraints ->
                    val maxW = constraints.maxWidth
                    val placeable = measurables.first().measure(
                        constraints.copy(minWidth = maxW, maxWidth = maxW),
                    )
                    val placement = resolveTabletopSnackbarPlacement(
                        lowerPane = safePane,
                        upperPane = upperTabletopPane,
                        hostBottomInWindowPx = effectiveHostBottomPx,
                        windowHeightPx = effectiveWindowHeightPx,
                        rawBottomInsetPx = rawBottomInsetPx,
                        snackbarHeightPx = placeable.height,
                    )
                    val totalHeight = (placeable.height + placement.bottomPaddingPx)
                        .coerceAtMost(constraints.maxHeight)
                        .coerceAtLeast(placeable.height)
                    layout(maxW, totalHeight) {
                        placeable.place(x = 0, y = 0)
                    }
                }
            }

            else -> snackbarCard()
        }
    }
}
