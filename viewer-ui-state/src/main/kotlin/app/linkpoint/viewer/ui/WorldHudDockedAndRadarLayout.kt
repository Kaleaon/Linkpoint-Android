package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.DensityProfile
import kotlin.math.abs

/**
 * Three-detent vertical sizing model for the unified non-modal docked viewport host on [WorldScreen].
 */
enum class DockedViewportDetent {
    /** Collapsed to header-only peek bar so almost the entire 3D viewport is unobstructed. */
    PEEK,

    /** Compact docked height (~36% of viewport height) for live tweaking while orbiting the 3D scene. */
    COMPACT,

    /** Expanded docked height (~56% of viewport height) for deeper editing without covering the upper viewport. */
    EXPANDED,
}

/**
 * Outcome of a completed vertical drag or fling gesture on the docked viewport sheet handle.
 */
sealed interface DockedViewportDragOutcome {
    /** Snap the docked sheet to [detent]. */
    data class Snap(val detent: DockedViewportDetent) : DockedViewportDragOutcome

    /** Dismiss the active docked tool after a downward fling or deep drag from [DockedViewportDetent.PEEK]. */
    data object Dismiss : DockedViewportDragOutcome
}

/**
 * Pure, JVM-testable detent math for the interactive vertical drag handle on the unified
 * docked viewport host.
 */
object DockedViewportDetentMath {
    const val COMPACT_HEIGHT_FRACTION: Float = 0.36f
    const val EXPANDED_HEIGHT_FRACTION: Float = 0.56f
    const val DEFAULT_PEEK_HEIGHT_DP: Float = 112f
    const val MIN_COMPACT_HEIGHT_DP: Float = 180f
    const val MIN_EXPANDED_HEIGHT_DP: Float = 240f
    const val COMPACT_LANDSCAPE_MAX_HEIGHT_DP: Float = 480f
    const val MIN_COMPACT_LANDSCAPE_PEEK_HEIGHT_DP: Float = 72f
    const val MIN_COMPACT_LANDSCAPE_COMPACT_HEIGHT_DP: Float = 112f
    const val MIN_COMPACT_LANDSCAPE_EXPANDED_HEIGHT_DP: Float = 160f
    const val FLING_VELOCITY_THRESHOLD_PX_PER_SEC: Float = 600f
    const val DISMISS_FLING_VELOCITY_THRESHOLD_PX_PER_SEC: Float = 1400f
    const val DISMISS_DRAG_THRESHOLD_DP: Float = 56f

    fun heightForDetent(
        detent: DockedViewportDetent,
        viewportHeight: Dp,
        peekHeight: Dp = DEFAULT_PEEK_HEIGHT_DP.dp,
    ): Dp {
        val safePeek = peekHeight.coerceAtLeast(MIN_COMPACT_LANDSCAPE_PEEK_HEIGHT_DP.dp)
        val expanded = if (viewportHeight > 0.dp) {
            val expandedFloor = if (viewportHeight < COMPACT_LANDSCAPE_MAX_HEIGHT_DP.dp) {
                val scale = (viewportHeight.value / COMPACT_LANDSCAPE_MAX_HEIGHT_DP).coerceIn(0f, 1f)
                (MIN_EXPANDED_HEIGHT_DP * scale).coerceAtLeast(MIN_COMPACT_LANDSCAPE_EXPANDED_HEIGHT_DP).dp
            } else {
                MIN_EXPANDED_HEIGHT_DP.dp
            }
            (viewportHeight * EXPANDED_HEIGHT_FRACTION)
                .coerceAtLeast(expandedFloor)
                .coerceAtMost(viewportHeight)
        } else {
            420.dp
        }
        val compact = if (viewportHeight > 0.dp) {
            val compactFloor = if (viewportHeight < COMPACT_LANDSCAPE_MAX_HEIGHT_DP.dp) {
                val scale = (viewportHeight.value / COMPACT_LANDSCAPE_MAX_HEIGHT_DP).coerceIn(0f, 1f)
                (MIN_COMPACT_HEIGHT_DP * scale).coerceAtLeast(MIN_COMPACT_LANDSCAPE_COMPACT_HEIGHT_DP).dp
            } else {
                MIN_COMPACT_HEIGHT_DP.dp
            }
            (viewportHeight * COMPACT_HEIGHT_FRACTION)
                .coerceAtLeast(compactFloor)
                .coerceAtMost(expanded)
        } else {
            280.dp
        }
        val effectivePeek = if (viewportHeight > 0.dp && viewportHeight < COMPACT_LANDSCAPE_MAX_HEIGHT_DP.dp) {
            val scale = (viewportHeight.value / COMPACT_LANDSCAPE_MAX_HEIGHT_DP).coerceIn(0f, 1f)
            (safePeek.value * scale).coerceAtLeast(MIN_COMPACT_LANDSCAPE_PEEK_HEIGHT_DP).dp
        } else {
            safePeek
        }
        return when (detent) {
            DockedViewportDetent.PEEK -> effectivePeek.coerceAtMost(compact)
            DockedViewportDetent.COMPACT -> compact
            DockedViewportDetent.EXPANDED -> expanded
        }
    }

    /**
     * Resolves a completed vertical drag/fling from [startDetent].
     *
     * Returns [DockedViewportDragOutcome.Dismiss] on a downward fling from [DockedViewportDetent.PEEK]
     * (`velocityPxPerSec >= FLING_VELOCITY_THRESHOLD_PX_PER_SEC`), a high-velocity downward dismiss
     * fling from any detent (`velocityPxPerSec >= DISMISS_FLING_VELOCITY_THRESHOLD_PX_PER_SEC`), or
     * a downward drag past [DockedViewportDetent.PEEK] by at least [DISMISS_DRAG_THRESHOLD_DP].
     * Moderate downward flings from [DockedViewportDetent.EXPANDED] or [DockedViewportDetent.COMPACT]
     * preserve step-down snapping via [resolveSnapDetent].
     */
    fun resolveDragOutcome(
        startDetent: DockedViewportDetent,
        dragDeltaDp: Dp,
        velocityPxPerSec: Float,
        viewportHeight: Dp,
        peekHeight: Dp = DEFAULT_PEEK_HEIGHT_DP.dp,
    ): DockedViewportDragOutcome {
        val startHeight = heightForDetent(startDetent, viewportHeight, peekHeight)
        val peekH = heightForDetent(DockedViewportDetent.PEEK, viewportHeight, peekHeight)
        val expandedH = heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight, peekHeight)
        val unclampedHeight = startHeight - dragDeltaDp

        val isPeekDownwardFling = startDetent == DockedViewportDetent.PEEK &&
            velocityPxPerSec >= FLING_VELOCITY_THRESHOLD_PX_PER_SEC &&
            dragDeltaDp >= 0.dp
        val isFastDownwardDismissFling = velocityPxPerSec >= DISMISS_FLING_VELOCITY_THRESHOLD_PX_PER_SEC &&
            dragDeltaDp >= 0.dp
        val isDraggedPastPeekDismissThreshold = unclampedHeight <= peekH - DISMISS_DRAG_THRESHOLD_DP.dp
        if (isPeekDownwardFling || isFastDownwardDismissFling || isDraggedPastPeekDismissThreshold) {
            return DockedViewportDragOutcome.Dismiss
        }

        val finalHeight = unclampedHeight.coerceIn(peekH, expandedH)
        return DockedViewportDragOutcome.Snap(
            resolveSnapDetent(
                currentHeight = finalHeight,
                velocityPxPerSec = velocityPxPerSec,
                viewportHeight = viewportHeight,
                peekHeight = peekHeight,
            ),
        )
    }

    /**
     * Snaps a vertical drag/fling to the target [DockedViewportDetent].
     *
     * Negative [velocityPxPerSec] means dragging upward (expanding the panel);
     * positive [velocityPxPerSec] means dragging downward (collapsing the panel).
     */
    fun resolveSnapDetent(
        currentHeight: Dp,
        velocityPxPerSec: Float,
        viewportHeight: Dp,
        peekHeight: Dp = DEFAULT_PEEK_HEIGHT_DP.dp,
    ): DockedViewportDetent {
        val peekH = heightForDetent(DockedViewportDetent.PEEK, viewportHeight, peekHeight).value
        val compactH = heightForDetent(DockedViewportDetent.COMPACT, viewportHeight, peekHeight).value
        val expandedH = heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight, peekHeight).value
        val h = currentHeight.value

        if (velocityPxPerSec <= -FLING_VELOCITY_THRESHOLD_PX_PER_SEC) {
            return if (h < (peekH + compactH) * 0.5f) {
                DockedViewportDetent.COMPACT
            } else {
                DockedViewportDetent.EXPANDED
            }
        }
        if (velocityPxPerSec >= FLING_VELOCITY_THRESHOLD_PX_PER_SEC) {
            return if (h > (compactH + expandedH) * 0.5f) {
                DockedViewportDetent.COMPACT
            } else {
                DockedViewportDetent.PEEK
            }
        }

        val peekMid = (peekH + compactH) * 0.5f
        val compactMid = (compactH + expandedH) * 0.5f
        return when {
            h < peekMid -> DockedViewportDetent.PEEK
            h < compactMid -> DockedViewportDetent.COMPACT
            else -> DockedViewportDetent.EXPANDED
        }
    }

    fun nextCycleDetent(current: DockedViewportDetent): DockedViewportDetent = when (current) {
        DockedViewportDetent.EXPANDED -> DockedViewportDetent.COMPACT
        DockedViewportDetent.COMPACT -> DockedViewportDetent.PEEK
        DockedViewportDetent.PEEK -> DockedViewportDetent.EXPANDED
    }

    fun togglePeek(
        current: DockedViewportDetent,
        lastNonPeekDetent: DockedViewportDetent,
    ): DockedViewportDetent = if (current == DockedViewportDetent.PEEK) {
        if (lastNonPeekDetent == DockedViewportDetent.PEEK) {
            DockedViewportDetent.EXPANDED
        } else {
            lastNonPeekDetent
        }
    } else {
        DockedViewportDetent.PEEK
    }
}

/**
 * Responsive placement mode for `world_docked_tool_host` across phone and tablet breakpoints.
 */
enum class DockedToolHostPlacement {
    /** Compact phone (`< 600.dp`): bottom-center docked sheet with 3 vertical detents. */
    BOTTOM_SHEET,

    /** Tablet / wide viewport (`>= 600.dp`): trailing side drawer (`340.dp` standard, up to `480.dp` content reader, or up to `720.dp` creative studio) leaving the 3D center unobstructed. */
    TRAILING_SIDE_DRAWER,
}

/**
 * Resolved responsive geometry and HUD clearance for `world_docked_tool_host`.
 */
data class DockedToolHostLayout(
    val placement: DockedToolHostPlacement,
    val widthDp: Dp,
    val maxHeightDp: Dp,
    val topClearanceDp: Dp,
    val trailingReservedWidthDp: Dp,
    val isShortViewport: Boolean,
    val widthTier: DockedToolHostWidthTier = DockedToolHostWidthTier.STANDARD_DRAWER,
)

/**
 * Minimum viewport width required for a trailing side drawer on short landscape viewports
 * (`< HUD_SHORT_VIEWPORT_MAX_HEIGHT`). Below `720.dp` (e.g., `640x360dp` phones), a `340.dp`
 * trailing drawer plus margins (`360.dp`) consumes more than half of the horizontal 3D viewport,
 * so docked tools fall back to [DockedToolHostPlacement.BOTTOM_SHEET] with zero trailing reserve.
 */
val HUD_SHORT_LANDSCAPE_DRAWER_MIN_WIDTH: Dp = 720.dp

/**
 * Returns `true` when `world_docked_tool_host` should present as a bottom sheet rather than a
 * trailing side drawer: on compact phones (`< 600.dp` width) or short phone-landscape viewports
 * (`0 < height < 480.dp` and width `< 720.dp`).
 */
fun shouldUseDockedBottomSheet(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
): Boolean {
    val isShortViewport = viewportHeightDp > 0.dp && viewportHeightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT
    return viewportWidthDp < HUD_COMPACT_PHONE_MAX_WIDTH ||
        (isShortViewport && viewportWidthDp < HUD_SHORT_LANDSCAPE_DRAWER_MIN_WIDTH)
}

/**
 * Computes responsive placement, size, and trailing clearance for `world_docked_tool_host`:
 * - Compact phones (`< HUD_COMPACT_PHONE_MAX_WIDTH` / `600.dp`) and short phone-landscape
 *   viewports (`< 480.dp` height and `< 720.dp` width): bottom-center sheet capped at
 *   [HUD_DOCKED_BOTTOM_SHEET_MAX_WIDTH] (`560.dp`) and `56%` expanded viewport height with zero
 *   trailing reserve and a `160.dp` short-viewport floor.
 * - Tablets and wide viewports (`>= 600.dp` with `>= 480.dp` height, or `>= 720.dp` landscape):
 *   trailing side drawer docked cleanly below the top-end HUD control bar, sized at [drawerWidth]
 *   (`340.dp`) for [DockedToolHostWidthTier.STANDARD_DRAWER] (or when [preferCompactWidth] is
 *   active, e.g. peek-collapsed), targeting [HUD_DOCKED_CONTENT_READER_DRAWER_WIDTH] (`480.dp`)
 *   for [DockedToolHostWidthTier.CONTENT_READER_DRAWER], and scaling smoothly from `384.dp`–`460.dp`
 *   on medium tablets (`600.dp..839.dp`) up to `720.dp` on wide tablets/desktops (`>= 840.dp`) for
 *   [DockedToolHostWidthTier.CREATIVE_STUDIO] while preserving a live 3D viewport clearance floor
 *   and foldable hinge-safe pane clamping.
 */
fun computeDockedToolHostLayout(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    hudTopClearance: Dp,
    extraTopPadding: Dp = 0.dp,
    extraHorizontalPadding: Dp = 0.dp,
    extraBottomPadding: Dp = 0.dp,
    expandedFullWidth: Boolean = false,
    widthTier: DockedToolHostWidthTier = DockedToolHostWidthTier.STANDARD_DRAWER,
    preferCompactWidth: Boolean = false,
    drawerWidth: Dp = HUD_DOCKED_SIDE_DRAWER_WIDTH,
    bottomSheetMaxWidth: Dp = HUD_DOCKED_BOTTOM_SHEET_MAX_WIDTH,
    edgeMargin: Dp = HUD_DOCKED_SIDE_DRAWER_MARGIN,
    gutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
    foldableSafePanes: WorldHudFoldableSafePaneMetrics = WorldHudFoldableSafePaneMetrics.unconstrained(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
    ),
): DockedToolHostLayout {
    val isShortViewport = viewportHeightDp > 0.dp && viewportHeightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT
    if (shouldUseDockedBottomSheet(viewportWidthDp = viewportWidthDp, viewportHeightDp = viewportHeightDp)) {
        val constrainedWidthDp = if (foldableSafePanes.isBookConstrained) {
            minOf(viewportWidthDp, foldableSafePanes.bottomPaneWidthDp)
        } else {
            viewportWidthDp
        }
        val constrainedHeightDp = if (foldableSafePanes.isTabletopConstrained) {
            minOf(viewportHeightDp, foldableSafePanes.bottomPaneHeightDp)
        } else {
            viewportHeightDp
        }
        val availableWidth = (constrainedWidthDp - edgeMargin * 2).coerceAtLeast(0.dp)
        val width = if (expandedFullWidth) {
            availableWidth
        } else {
            minOf(bottomSheetMaxWidth, availableWidth)
        }
        val expandedHeightFloor = if (isShortViewport) {
            DockedViewportDetentMath.MIN_COMPACT_LANDSCAPE_EXPANDED_HEIGHT_DP.dp
        } else {
            DockedViewportDetentMath.MIN_EXPANDED_HEIGHT_DP.dp
        }
        val maxHeightFloor = if (isShortViewport) {
            DockedViewportDetentMath.MIN_COMPACT_LANDSCAPE_EXPANDED_HEIGHT_DP.dp
        } else {
            DockedViewportDetentMath.MIN_COMPACT_HEIGHT_DP.dp
        }
        val expandedMaxHeight = if (expandedFullWidth && constrainedHeightDp > 0.dp) {
            val topAllowance = if (foldableSafePanes.isTabletopConstrained) edgeMargin else hudTopClearance
            (constrainedHeightDp - topAllowance - edgeMargin - extraBottomPadding)
                .coerceAtLeast(expandedHeightFloor)
                .coerceAtMost((constrainedHeightDp - edgeMargin).coerceAtLeast(maxHeightFloor))
        } else {
            DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, constrainedHeightDp)
        }
        return DockedToolHostLayout(
            placement = DockedToolHostPlacement.BOTTOM_SHEET,
            widthDp = width,
            maxHeightDp = expandedMaxHeight,
            topClearanceDp = edgeMargin,
            trailingReservedWidthDp = 0.dp,
            isShortViewport = isShortViewport,
            widthTier = widthTier,
        )
    }

    // Trailing side drawer sits under Slot 2 (Top-End), which is a single 48dp control row
    // (HUD_MIN_TOP_BAR_HEIGHT = 58.dp + 8.dp gutter), so a tall Top-Start stats stack never crushes
    // the drawer on short landscape viewports (< 480.dp).
    // In TABLETOP posture the drawer is hosted inside the lower hinge-safe pane below the hinge,
    // so only the inner edge margin is needed at the top of that pane.
    val topEndClearance = computeHudTopClearance(0.dp) + extraTopPadding
    val topClearance = when {
        foldableSafePanes.isTabletopConstrained -> edgeMargin
        isShortViewport -> topEndClearance
        else -> maxOf(topEndClearance, minOf(hudTopClearance, topEndClearance))
    }
    val bottomMargin = edgeMargin + extraBottomPadding
    val horizontalEdge = edgeMargin + extraHorizontalPadding
    val reservedOverhead = horizontalEdge + gutter
    val targetDrawerWidth = resolveDockedTrailingDrawerTargetWidthDp(
        viewportWidthDp = viewportWidthDp,
        widthTier = widthTier,
        preferCompactWidth = preferCompactWidth,
        standardDrawerWidth = drawerWidth,
    )
    val maxUnclampedWidth = (viewportWidthDp - horizontalEdge * 2).coerceAtLeast(0.dp)
    val width = if (foldableSafePanes.isBookConstrained) {
        val paneAvailableWidth = (foldableSafePanes.bottomPaneWidthDp - horizontalEdge * 2).coerceAtLeast(0.dp)
        if (expandedFullWidth) {
            paneAvailableWidth
        } else {
            targetDrawerWidth.coerceAtMost(paneAvailableWidth)
        }
    } else if (expandedFullWidth) {
        maxUnclampedWidth.coerceAtLeast(drawerWidth)
    } else if (widthTier != DockedToolHostWidthTier.STANDARD_DRAWER && !preferCompactWidth) {
        val liveViewportFloor = if (viewportWidthDp >= HUD_DESKTOP_MIN_WIDTH) {
            HUD_DOCKED_CREATIVE_STUDIO_WIDE_LIVE_VIEWPORT_FLOOR
        } else {
            HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_LIVE_VIEWPORT_FLOOR
        }
        val liveViewportBudget = (viewportWidthDp - liveViewportFloor - reservedOverhead).coerceAtLeast(0.dp)
        minOf(targetDrawerWidth, liveViewportBudget, maxUnclampedWidth)
    } else {
        targetDrawerWidth.coerceAtMost(maxUnclampedWidth)
    }
    val effectiveHeightDp = if (foldableSafePanes.isTabletopConstrained) {
        foldableSafePanes.bottomPaneHeightDp.coerceAtLeast(0.dp)
    } else {
        viewportHeightDp
    }
    val maxHeight = if (foldableSafePanes.isTabletopConstrained) {
        (effectiveHeightDp - topClearance - bottomMargin).coerceAtLeast(0.dp)
    } else if (effectiveHeightDp > 0.dp) {
        val rawAvailable = effectiveHeightDp - topClearance - bottomMargin
        rawAvailable.coerceAtLeast(
            minOf(DockedViewportDetentMath.MIN_COMPACT_HEIGHT_DP.dp, (effectiveHeightDp - edgeMargin).coerceAtLeast(120.dp)),
        )
    } else {
        560.dp
    }
    val rawTrailingReserved = width + reservedOverhead
    val trailingReserved = if (foldableSafePanes.isBookConstrained) {
        minOf(rawTrailingReserved, foldableSafePanes.bottomPaneWidthDp.coerceAtLeast(0.dp))
    } else {
        rawTrailingReserved
    }
    return DockedToolHostLayout(
        placement = DockedToolHostPlacement.TRAILING_SIDE_DRAWER,
        widthDp = width,
        maxHeightDp = maxHeight,
        topClearanceDp = topClearance,
        trailingReservedWidthDp = trailingReserved,
        isShortViewport = isShortViewport,
        widthTier = widthTier,
    )
}

private fun resolveDockedTrailingDrawerTargetWidthDp(
    viewportWidthDp: Dp,
    widthTier: DockedToolHostWidthTier,
    preferCompactWidth: Boolean,
    standardDrawerWidth: Dp,
): Dp {
    if (preferCompactWidth) {
        return standardDrawerWidth
    }
    return when (widthTier) {
        DockedToolHostWidthTier.STANDARD_DRAWER -> standardDrawerWidth

        DockedToolHostWidthTier.CONTENT_READER_DRAWER -> HUD_DOCKED_CONTENT_READER_DRAWER_WIDTH

        DockedToolHostWidthTier.CREATIVE_STUDIO -> if (viewportWidthDp >= HUD_DESKTOP_MIN_WIDTH) {
            (viewportWidthDp * HUD_DOCKED_CREATIVE_STUDIO_WIDE_WIDTH_FRACTION)
                .coerceIn(
                    HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_MAX_WIDTH,
                    HUD_DOCKED_CREATIVE_STUDIO_MAX_WIDTH,
                )
        } else {
            (viewportWidthDp * HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_WIDTH_FRACTION)
                .coerceIn(
                    HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_MIN_WIDTH,
                    HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_MAX_WIDTH,
                )
        }
    }
}

const val WORLD_ACTION_SHEET_VERTICAL_MARGIN_DP: Float = 16f

/**
 * Computes a viewport-proportional max-height cap for [WorldActionSheet] so long object/avatar
 * action lists scroll internally without obscuring the upper 3D scene or overflowing short
 * viewports.
 */
fun computeWorldActionSheetMaxHeight(windowHeight: Dp): Dp = if (windowHeight > 0.dp) {
    val maxAllowed = (windowHeight - (WORLD_ACTION_SHEET_VERTICAL_MARGIN_DP * 2f).dp).coerceAtLeast(0.dp)
    (windowHeight * DockedViewportDetentMath.EXPANDED_HEIGHT_FRACTION)
        .coerceAtLeast(DockedViewportDetentMath.MIN_EXPANDED_HEIGHT_DP.dp)
        .coerceAtMost(maxAllowed)
} else {
    420.dp
}

const val ANALOG_TURN_THRESHOLD = 0.01f

fun analogTurnDirection(turnRate: Float): Int = when {
    turnRate > ANALOG_TURN_THRESHOLD -> 1
    turnRate < -ANALOG_TURN_THRESHOLD -> -1
    else -> 0
}

/**
 * Persists accumulated decoupled avatar yaw across 16ms/33ms control ticks in [WorldScreen]
 * so intermediate ticks between 96ms simulator dispatches are never discarded, and discrete
 * turn pulses apply deltas without zeroing active forward/strafe/vertical movement.
 */
class DecoupledYawAccumulator(initialYaw: Float = 0f) {
    var yaw: Float = CameraRig.wrapAngle(initialYaw)
        private set
    private var lastSyncedSessionYaw: Float = yaw
    private var hasUnflushedDelta: Boolean = false

    fun reset(sessionBodyYaw: Float) {
        val wrapped = CameraRig.wrapAngle(sessionBodyYaw)
        yaw = wrapped
        lastSyncedSessionYaw = wrapped
        hasUnflushedDelta = false
    }

    fun applyPulse(deltaYaw: Float, sessionBodyYaw: Float): Float {
        syncExternalIfChanged(sessionBodyYaw)
        if (deltaYaw != 0f) {
            yaw = CameraRig.wrapAngle(yaw + deltaYaw)
            hasUnflushedDelta = true
        }
        return yaw
    }

    fun step(
        sessionBodyYaw: Float,
        coupled: Boolean,
        activeTurnRate: Float,
        turnSpeedRadPerSec: Float,
        dt: Float,
        decoupledTurnActive: Boolean,
    ): Float {
        val wrappedSession = CameraRig.wrapAngle(sessionBodyYaw)
        val externalChanged = abs(CameraRig.wrapAngle(wrappedSession - lastSyncedSessionYaw)) > 1e-4f
        if (coupled || externalChanged) {
            yaw = wrappedSession
            lastSyncedSessionYaw = wrappedSession
            hasUnflushedDelta = false
            return yaw
        }
        if (!decoupledTurnActive && !hasUnflushedDelta) {
            yaw = wrappedSession
            lastSyncedSessionYaw = wrappedSession
            return yaw
        }
        if (abs(activeTurnRate) > ANALOG_TURN_THRESHOLD) {
            yaw = CameraRig.wrapAngle(yaw + activeTurnRate * turnSpeedRadPerSec * dt)
            hasUnflushedDelta = true
        }
        return yaw
    }

    fun onDispatched(dispatchedYaw: Float) {
        val wrapped = CameraRig.wrapAngle(dispatchedYaw)
        lastSyncedSessionYaw = wrapped
        hasUnflushedDelta = false
    }

    private fun syncExternalIfChanged(sessionBodyYaw: Float) {
        val wrappedSession = CameraRig.wrapAngle(sessionBodyYaw)
        if (abs(CameraRig.wrapAngle(wrappedSession - lastSyncedSessionYaw)) > 1e-4f) {
            yaw = wrappedSession
            lastSyncedSessionYaw = wrappedSession
            hasUnflushedDelta = false
        }
    }
}

/**
 * Evaluates whether [SoundRadarOverlay] and background radar telemetry should be suppressed.
 *
 * Returns `true` during Zen mode, 360 capture, docked viewport tool hosts, AR passthrough,
 * soft keyboard (IME) input, or any open non-edit modal sheet/prompt/inspector overlay.
 * During `hud2dEditLayoutMode` with no other blocking overlay active (`anyNonEditOverlayOpen == false`),
 * [SoundRadarOverlay] remains unsuppressed so it can render a dimmed, non-interactive live preview
 * of its radar ring and edge caption lanes.
 */
fun resolveSoundRadarOverlaySuppressed(
    zenMode: Boolean,
    capturing360: Boolean,
    dockedViewportHostActive: Boolean,
    showArPassthroughHud: Boolean,
    imeVisible: Boolean,
    anyNonEditOverlayOpen: Boolean,
): Boolean = zenMode ||
    capturing360 ||
    dockedViewportHostActive ||
    showArPassthroughHud ||
    imeVisible ||
    anyNonEditOverlayOpen

/**
 * Resolves the physical foldable hinge rectangle in viewport dp coordinates so [SoundRadarOverlay]
 * obstacle-aware edge caption lanes and radar ring layout avoid crossing the fold in `BOOK` and
 * `TABLETOP` postures.
 *
 * Returns `null` when [posture] is `FLAT` or has no usable separating hinge bounds.
 */
fun resolveSoundRadarHingeObstacleRect(
    posture: WindowPostureState,
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    density: Float = 1f,
    containerOriginXPx: Float = 0f,
    containerOriginYPx: Float = 0f,
): HudRect? {
    if (!posture.isBook && !posture.isTabletop) return null
    val hinge = posture.hingeBoundsPx ?: return null
    if (!viewportWidthDp.isFinite() || !viewportHeightDp.isFinite() || viewportWidthDp <= 0f || viewportHeightDp <= 0f) {
        return null
    }
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val minGapPx = resolveMinHingeGapDp(posture) * safeDensity
    val localLeftPx = hinge.left - containerOriginXPx
    val localTopPx = hinge.top - containerOriginYPx
    val localRightPx = hinge.right - containerOriginXPx
    val localBottomPx = hinge.bottom - containerOriginYPx

    val leftDp: Float
    val topDp: Float
    val rightDp: Float
    val bottomDp: Float
    if (posture.isBook) {
        val rawGapPx = (localRightPx - localLeftPx).coerceAtLeast(0f)
        val effectiveGapPx = maxOf(rawGapPx, minGapPx)
        val midpointPx = (localLeftPx + localRightPx) * 0.5f
        val safeStartPx = if (rawGapPx < effectiveGapPx) midpointPx - effectiveGapPx * 0.5f else localLeftPx
        val safeEndPx = safeStartPx + effectiveGapPx
        leftDp = (safeStartPx / safeDensity).coerceIn(0f, viewportWidthDp)
        rightDp = (safeEndPx / safeDensity).coerceIn(0f, viewportWidthDp)
        topDp = (localTopPx / safeDensity).coerceIn(0f, viewportHeightDp)
        bottomDp = (localBottomPx / safeDensity).coerceIn(0f, viewportHeightDp)
    } else {
        val rawGapPx = (localBottomPx - localTopPx).coerceAtLeast(0f)
        val effectiveGapPx = maxOf(rawGapPx, minGapPx)
        val midpointPx = (localTopPx + localBottomPx) * 0.5f
        val safeStartPx = if (rawGapPx < effectiveGapPx) midpointPx - effectiveGapPx * 0.5f else localTopPx
        val safeEndPx = safeStartPx + effectiveGapPx
        leftDp = (localLeftPx / safeDensity).coerceIn(0f, viewportWidthDp)
        rightDp = (localRightPx / safeDensity).coerceIn(0f, viewportWidthDp)
        topDp = (safeStartPx / safeDensity).coerceIn(0f, viewportHeightDp)
        bottomDp = (safeEndPx / safeDensity).coerceIn(0f, viewportHeightDp)
    }
    if (rightDp <= leftDp || bottomDp <= topDp) return null
    return HudRect(left = leftDp, top = topDp, right = rightDp, bottom = bottomDp)
}

/**
 * Collects active HUD obstacle rectangles in viewport dp coordinates for [SoundRadarOverlay]
 * obstacle-aware edge lane and center ring layout.
 *
 * Includes top banners, the expanded or collapsed minimap, Movement Pad, Action Cluster,
 * One-Handed Utility Rail (and stacked one-handed thumb dock), macro strip, Desktop Camera HUD,
 * inline Camera & Graphics strip, Hop Itinerary pill, Voice Live Captions card,
 * performance/lag telemetry, physical foldable hinge bounds, and any custom 2D cluster placements
 * from [resolved2dClusterPlacements].
 */
fun collectSoundRadarHudObstacles(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
    effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    resolved2dClusterPlacements: Map<Hud2dClusterId, WorldHudSlotLayout.Hud2dResolvedClusterPlacement> = emptyMap(),
    topBannerBounds: HudRect? = null,
    minimapBounds: HudRect? = null,
    movementPadVisible: Boolean = false,
    movementPadSizeDp: Pair<Float, Float> = 0f to 0f,
    actionClusterVisible: Boolean = false,
    actionClusterSizeDp: Pair<Float, Float> = 0f to 0f,
    perfLagVisible: Boolean = false,
    perfLagSizeDp: Pair<Float, Float> = 0f to 0f,
    oneHandedGeometry: WorldHudOneHandedLayoutGeometry? = null,
    macroStripBounds: HudRect? = null,
    desktopCameraHudObstacles: List<HudRect> = emptyList(),
    desktopTaskbarToggleObstacles: List<HudRect> = emptyList(),
    topStartEndPaddingDp: Float = 0f,
    perfLagTopOffsetDp: Float = 8f,
    perfLagEndPaddingDp: Float = topStartEndPaddingDp,
    minimapTopClearanceDp: Float = HUD_MIN_TOP_BAR_HEIGHT.value,
    hudBottomClearanceDp: Float = HUD_MIN_BOTTOM_BAR_HEIGHT.value,
    extraHudPadHDp: Float = 0f,
    extraHudPadTopDp: Float = 0f,
    extraHudPadBottomDp: Float = 0f,
    trailingDrawerClearanceDp: Float = 0f,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
    hingeObstacleBounds: HudRect? = null,
    sideToolbarRailObstacles: List<HudRect> = emptyList(),
    sideToolbarStartClearanceDp: Float = 0f,
    sideToolbarEndClearanceDp: Float = 0f,
    inlineSubViewBounds: HudRect? = null,
    hopItineraryVisible: Boolean = false,
    hopItinerarySizeDp: Pair<Float, Float> = 0f to 0f,
    voiceCaptionsVisible: Boolean = false,
    voiceCaptionsSizeDp: Pair<Float, Float> = 0f to 0f,
    voiceCaptionsOffsetYDp: Float = 0f,
    hudTopClearanceDp: Float = minimapTopClearanceDp,
    activeTopBanner: Boolean = false,
    measuredBannerHeightDp: Float = 0f,
    topBannerLayout: TopBannerSlotLayout? = null,
    voiceCaptionsBottomLayout: VoiceCaptionsBottomLayout? = null,
    isRtl: Boolean = false,
): List<HudRect> {
    if (!viewportWidthDp.isFinite() || !viewportHeightDp.isFinite() || viewportWidthDp <= 0f || viewportHeightDp <= 0f) {
        return emptyList()
    }
    val obstacles = ArrayList<HudRect>(18)
    fun addIfValid(rect: HudRect?) {
        if (rect == null) return
        if (
            rect.left.isFinite() &&
            rect.top.isFinite() &&
            rect.right.isFinite() &&
            rect.bottom.isFinite() &&
            rect.width > 0f &&
            rect.height > 0f
        ) {
            val _ = obstacles.add(rect)
        }
    }

    fun addDefaultPerfLagIfVisible() {
        if (
            (effectiveOneHandedMode.isActive || !resolved2dClusterPlacements.containsKey(Hud2dClusterId.PERF_LAG)) &&
            perfLagVisible &&
            perfLagSizeDp.first > 0f &&
            perfLagSizeDp.second > 0f
        ) {
            addIfValid(
                WorldHudSlotLayout.computeDefaultClusterBounds(
                    clusterId = Hud2dClusterId.PERF_LAG,
                    viewportWidthDp = viewportWidthDp,
                    viewportHeightDp = viewportHeightDp,
                    clusterWidthDp = perfLagSizeDp.first,
                    clusterHeightDp = perfLagSizeDp.second,
                    thumbstickPlacement = thumbstickPlacement,
                    topStartEndPaddingDp = topStartEndPaddingDp,
                    perfLagTopOffsetDp = perfLagTopOffsetDp,
                    perfLagEndPaddingDp = perfLagEndPaddingDp,
                    minimapTopClearanceDp = minimapTopClearanceDp,
                    hudBottomClearanceDp = hudBottomClearanceDp,
                    extraHudPadHDp = extraHudPadHDp,
                    extraHudPadTopDp = extraHudPadTopDp,
                    extraHudPadBottomDp = extraHudPadBottomDp,
                    trailingDrawerClearanceDp = trailingDrawerClearanceDp,
                    densityProfile = densityProfile,
                    sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
                    sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
                    isRtl = isRtl,
                ),
            )
        }
    }

    fun addDefaultVoiceCaptionsIfVisible() {
        if (
            (effectiveOneHandedMode.isActive || !resolved2dClusterPlacements.containsKey(Hud2dClusterId.VOICE_CAPTIONS)) &&
            voiceCaptionsVisible
        ) {
            val fallbackWidthDp = voiceCaptionsBottomLayout?.maxWidthDp?.value?.takeIf { it.isFinite() && it > 0f }
                ?: VOICE_CAPTIONS_DEFAULT_MAX_WIDTH.value
            val effectiveWidthDp = voiceCaptionsSizeDp.first.takeIf { it.isFinite() && it > 0f } ?: fallbackWidthDp
            val effectiveHeightDp = voiceCaptionsSizeDp.second.takeIf { it.isFinite() && it > 0f }
                ?: HUD_MIN_BOTTOM_BAR_HEIGHT.value
            val baseRect = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                clusterWidthDp = effectiveWidthDp,
                clusterHeightDp = effectiveHeightDp,
                thumbstickPlacement = thumbstickPlacement,
                topStartEndPaddingDp = topStartEndPaddingDp,
                perfLagTopOffsetDp = perfLagTopOffsetDp,
                perfLagEndPaddingDp = perfLagEndPaddingDp,
                minimapTopClearanceDp = minimapTopClearanceDp,
                hudBottomClearanceDp = hudBottomClearanceDp,
                extraHudPadHDp = extraHudPadHDp,
                extraHudPadTopDp = extraHudPadTopDp,
                extraHudPadBottomDp = extraHudPadBottomDp,
                trailingDrawerClearanceDp = trailingDrawerClearanceDp,
                densityProfile = densityProfile,
                voiceCaptionsBottomLayout = voiceCaptionsBottomLayout,
                sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
                sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
                isRtl = isRtl,
            )
            val safeOffsetY = voiceCaptionsOffsetYDp.takeIf { it.isFinite() } ?: 0f
            val finalRect = if (safeOffsetY != 0f) {
                val rectHeight = baseRect.height
                val shiftedTop = (baseRect.top + safeOffsetY).coerceIn(0f, (viewportHeightDp - rectHeight).coerceAtLeast(0f))
                val shiftedBottom = (shiftedTop + rectHeight).coerceAtMost(viewportHeightDp)
                HudRect(
                    left = baseRect.left,
                    top = shiftedTop,
                    right = baseRect.right,
                    bottom = shiftedBottom,
                )
            } else {
                baseRect
            }
            addIfValid(finalRect)
        }
    }

    addIfValid(hingeObstacleBounds)
    addIfValid(topBannerBounds)
    addIfValid(inlineSubViewBounds)
    if (effectiveOneHandedMode.isActive || !resolved2dClusterPlacements.containsKey(Hud2dClusterId.MACRO_STRIP)) {
        addIfValid(macroStripBounds)
    }
    if (effectiveOneHandedMode.isActive || !resolved2dClusterPlacements.containsKey(Hud2dClusterId.DESKTOP_CAMERA_HUD)) {
        for (desktopObstacle in desktopCameraHudObstacles) {
            addIfValid(desktopObstacle)
        }
    }
    for (taskbarObstacle in desktopTaskbarToggleObstacles) {
        if (taskbarObstacle !in obstacles) {
            addIfValid(taskbarObstacle)
        }
    }
    for (railObstacle in sideToolbarRailObstacles) {
        addIfValid(railObstacle)
    }

    if (effectiveOneHandedMode.isActive && oneHandedGeometry != null) {
        if (movementPadVisible) {
            addIfValid(oneHandedGeometry.movementPadBounds)
        }
        if (actionClusterVisible) {
            addIfValid(oneHandedGeometry.actionClusterBounds)
        }
        addIfValid(oneHandedGeometry.utilityRailBounds)
        addIfValid(oneHandedGeometry.bannerBounds)
        addIfValid(oneHandedGeometry.chatBarBounds)
        addIfValid(minimapBounds)
        addDefaultPerfLagIfVisible()
        addDefaultVoiceCaptionsIfVisible()
        return obstacles
    }

    for (placement in resolved2dClusterPlacements.values) {
        addIfValid(placement.bounds)
    }

    if (!resolved2dClusterPlacements.containsKey(Hud2dClusterId.MINIMAP)) {
        addIfValid(minimapBounds)
    }
    if (
        !resolved2dClusterPlacements.containsKey(Hud2dClusterId.MOVEMENT_PAD) &&
        movementPadVisible &&
        movementPadSizeDp.first > 0f &&
        movementPadSizeDp.second > 0f
    ) {
        addIfValid(
            WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                clusterWidthDp = movementPadSizeDp.first,
                clusterHeightDp = movementPadSizeDp.second,
                thumbstickPlacement = thumbstickPlacement,
                topStartEndPaddingDp = topStartEndPaddingDp,
                perfLagTopOffsetDp = perfLagTopOffsetDp,
                perfLagEndPaddingDp = perfLagEndPaddingDp,
                minimapTopClearanceDp = minimapTopClearanceDp,
                hudBottomClearanceDp = hudBottomClearanceDp,
                extraHudPadHDp = extraHudPadHDp,
                extraHudPadTopDp = extraHudPadTopDp,
                extraHudPadBottomDp = extraHudPadBottomDp,
                trailingDrawerClearanceDp = trailingDrawerClearanceDp,
                densityProfile = densityProfile,
                sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
                sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
                isRtl = isRtl,
            ),
        )
    }
    if (
        !resolved2dClusterPlacements.containsKey(Hud2dClusterId.ACTION_CLUSTER) &&
        actionClusterVisible &&
        actionClusterSizeDp.first > 0f &&
        actionClusterSizeDp.second > 0f
    ) {
        addIfValid(
            WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                clusterWidthDp = actionClusterSizeDp.first,
                clusterHeightDp = actionClusterSizeDp.second,
                thumbstickPlacement = thumbstickPlacement,
                topStartEndPaddingDp = topStartEndPaddingDp,
                perfLagTopOffsetDp = perfLagTopOffsetDp,
                perfLagEndPaddingDp = perfLagEndPaddingDp,
                minimapTopClearanceDp = minimapTopClearanceDp,
                hudBottomClearanceDp = hudBottomClearanceDp,
                extraHudPadHDp = extraHudPadHDp,
                extraHudPadTopDp = extraHudPadTopDp,
                extraHudPadBottomDp = extraHudPadBottomDp,
                trailingDrawerClearanceDp = trailingDrawerClearanceDp,
                densityProfile = densityProfile,
                sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
                sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
                isRtl = isRtl,
            ),
        )
    }
    addDefaultPerfLagIfVisible()
    if (!resolved2dClusterPlacements.containsKey(Hud2dClusterId.HOP_ITINERARY) && hopItineraryVisible) {
        val fallbackHopWidthDp = topBannerLayout?.maxWidthDp?.value?.takeIf { it.isFinite() && it > 0f }
            ?: viewportWidthDp
        val effectiveHopWidthDp = hopItinerarySizeDp.first.takeIf { it.isFinite() && it > 0f } ?: fallbackHopWidthDp
        val effectiveHopHeightDp = hopItinerarySizeDp.second.takeIf { it.isFinite() && it > 0f }
            ?: HUD_MIN_TOP_BANNER_HEIGHT.value
        addIfValid(
            WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.HOP_ITINERARY,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                clusterWidthDp = effectiveHopWidthDp,
                clusterHeightDp = effectiveHopHeightDp,
                thumbstickPlacement = thumbstickPlacement,
                topStartEndPaddingDp = topStartEndPaddingDp,
                perfLagTopOffsetDp = perfLagTopOffsetDp,
                perfLagEndPaddingDp = perfLagEndPaddingDp,
                minimapTopClearanceDp = minimapTopClearanceDp,
                hudBottomClearanceDp = hudBottomClearanceDp,
                extraHudPadHDp = extraHudPadHDp,
                extraHudPadTopDp = extraHudPadTopDp,
                extraHudPadBottomDp = extraHudPadBottomDp,
                trailingDrawerClearanceDp = trailingDrawerClearanceDp,
                densityProfile = densityProfile,
                hudTopClearanceDp = hudTopClearanceDp,
                activeTopBanner = activeTopBanner,
                measuredBannerHeightDp = measuredBannerHeightDp,
                topBannerLayout = topBannerLayout,
                sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
                sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
                isRtl = isRtl,
            ),
        )
    }
    addDefaultVoiceCaptionsIfVisible()

    return obstacles
}
