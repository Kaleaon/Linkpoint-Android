package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ChamferMode

object ChatDraftRecompositionHooks {
    @Volatile
    var onTranscriptListComposed: (() -> Unit)? = null

    @Volatile
    var onTranscriptSearchMatchesEvaluated: (() -> Unit)? = null

    @Volatile
    var onConferencePaneComposed: (() -> Unit)? = null

    @Volatile
    var onOutgoingTranslationEffectLaunched: (() -> Unit)? = null

    @Volatile
    var onQuickReplyToastHostComposed: (() -> Unit)? = null

    fun reset() {
        onTranscriptListComposed = null
        onTranscriptSearchMatchesEvaluated = null
        onConferencePaneComposed = null
        onOutgoingTranslationEffectLaunched = null
        onQuickReplyToastHostComposed = null
    }
}

/**
 * Propagates host-window IME visibility across separate [androidx.compose.ui.window.Dialog],
 * [androidx.compose.ui.window.Popup], and [androidx.compose.material3.ModalBottomSheet] windows
 * whose own [WindowInsets] may lag behind or omit an active host or floating keyboard.
 *
 * Uses [compositionLocalOf] so IME visibility transitions recompose only readers instead of
 * invalidating the entire modal subtree.
 */
val LocalHostImeVisible = compositionLocalOf { false }

/**
 * Returns `true` whenever a docked or floating/undocked software IME is visible, matching
 * `MainActivity.isImeVisible()` (`WindowInsetsCompat.Type.ime()` visibility) while also honoring
 * positive bottom IME insets for legacy test harnesses.
 *
 * Mobile bottom-bar navigation shells, modal soft-key bars, and key-gating handlers rely on this
 * helper so docks hide and hardware soft keys defer whenever an on-screen keyboard is active.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun rememberImeVisible(): Boolean {
    val density = LocalDensity.current
    return WindowInsets.isImeVisible || WindowInsets.ime.getBottom(density) > 0
}

/**
 * Returns `true` whenever either an ancestor host window ([LocalHostImeVisible]) or the current
 * window ([rememberImeVisible]) reports an active docked or floating software IME.
 */
@Composable
fun rememberEffectiveImeVisible(): Boolean {
    val localImeVisible = rememberImeVisible()
    return LocalHostImeVisible.current || localImeVisible
}

/**
 * Applies a scaffold's inner padding, consumes those insets so system bars are never
 * double-counted, and applies [imePadding] so chat composers and text boxes ALWAYS remain
 * visibly above the on-screen soft keyboard in edge-to-edge mode.
 */
fun Modifier.keyboardSafeScaffoldBody(scaffoldPadding: PaddingValues): Modifier = this
    .padding(scaffoldPadding)
    .consumeWindowInsets(scaffoldPadding)
    .imePadding()
    .fillMaxSize()

/**
 * Emits the clockwise vertices of a chamfered rectangle within `[left, left + width]` by
 * `[top, top + height]` with zero heap allocations:
 * - [ChamferMode.SYMMETRIC_FOUR_CORNER]: 8-vertex symmetric octagon.
 * - [ChamferMode.ASYMMETRIC_TWO_CORNER]: 6-vertex diagonal blade cutting physical top-right and
 *   bottom-left in [LayoutDirection.Ltr], mirrored to top-left and bottom-right in
 *   [LayoutDirection.Rtl].
 * - [ChamferMode.NONE]: 4-vertex sharp rectangle.
 */
inline fun forEachChamferedRectVertex(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cutPx: Float,
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    onVertex: (x: Float, y: Float) -> Unit,
) {
    val safeW = width.coerceAtLeast(0f)
    val safeH = height.coerceAtLeast(0f)
    val cut = cutPx.coerceIn(0f, minOf(safeW, safeH) * 0.25f)
    val right = left + safeW
    val bottom = top + safeH
    when (chamferMode) {
        ChamferMode.NONE -> {
            onVertex(left, top)
            onVertex(right, top)
            onVertex(right, bottom)
            onVertex(left, bottom)
        }

        ChamferMode.SYMMETRIC_FOUR_CORNER -> {
            onVertex(left + cut, top)
            onVertex(right - cut, top)
            onVertex(right, top + cut)
            onVertex(right, bottom - cut)
            onVertex(right - cut, bottom)
            onVertex(left + cut, bottom)
            onVertex(left, bottom - cut)
            onVertex(left, top + cut)
        }

        ChamferMode.ASYMMETRIC_TWO_CORNER -> {
            if (layoutDirection == LayoutDirection.Rtl) {
                onVertex(left + cut, top)
                onVertex(right, top)
                onVertex(right, bottom - cut)
                onVertex(right - cut, bottom)
                onVertex(left, bottom)
                onVertex(left, top + cut)
            } else {
                onVertex(left, top)
                onVertex(right - cut, top)
                onVertex(right, top + cut)
                onVertex(right, bottom)
                onVertex(left + cut, bottom)
                onVertex(left, bottom - cut)
            }
        }
    }
}

/**
 * Pure, JVM-testable vertex list matching [buildChamferedRectPath] for the given [chamferMode]
 * and [layoutDirection].
 */
fun resolveChamferedRectVertices(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cutPx: Float,
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): List<Offset> = buildList(8) {
    forEachChamferedRectVertex(
        left = left,
        top = top,
        width = width,
        height = height,
        cutPx = cutPx,
        chamferMode = chamferMode,
        layoutDirection = layoutDirection,
    ) { x, y ->
        val _ = add(Offset(x, y))
    }
}

/**
 * Resets [path] and builds a closed chamfered polygon within `[left, left + width]` by
 * `[top, top + height]` according to [chamferMode] and [layoutDirection] so callers can reuse a
 * remembered [Path] instance per Canvas draw frame with zero allocations.
 */
fun buildChamferedRectPath(
    path: Path,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cutPx: Float,
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
) {
    path.reset()
    var first = true
    forEachChamferedRectVertex(
        left = left,
        top = top,
        width = width,
        height = height,
        cutPx = cutPx,
        chamferMode = chamferMode,
        layoutDirection = layoutDirection,
    ) { x, y ->
        if (first) {
            path.moveTo(x, y)
            first = false
        } else {
            path.lineTo(x, y)
        }
    }
    path.close()
}

/**
 * Emits line segments for corner ticks around `[left, right]` by `[top, bottom]` with zero heap
 * allocations: 45-degree bevel + aligned arms on cut corners, crisp 90-degree L-brackets on
 * uncut corners.
 */
inline fun forEachChamferedCornerTickSegment(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cutPx: Float,
    armEnd: Float,
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    onSegment: (startX: Float, startY: Float, endX: Float, endY: Float) -> Unit,
) {
    val safeCut = cutPx.coerceAtLeast(0f)
    val safeArm = armEnd.coerceAtLeast(0f)
    val cutArm = maxOf(safeArm, safeCut)
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val cutTopLeft = when (chamferMode) {
        ChamferMode.SYMMETRIC_FOUR_CORNER -> true
        ChamferMode.ASYMMETRIC_TWO_CORNER -> isRtl
        ChamferMode.NONE -> false
    }
    val cutTopRight = when (chamferMode) {
        ChamferMode.SYMMETRIC_FOUR_CORNER -> true
        ChamferMode.ASYMMETRIC_TWO_CORNER -> !isRtl
        ChamferMode.NONE -> false
    }
    val cutBottomLeft = when (chamferMode) {
        ChamferMode.SYMMETRIC_FOUR_CORNER -> true
        ChamferMode.ASYMMETRIC_TWO_CORNER -> !isRtl
        ChamferMode.NONE -> false
    }
    val cutBottomRight = when (chamferMode) {
        ChamferMode.SYMMETRIC_FOUR_CORNER -> true
        ChamferMode.ASYMMETRIC_TWO_CORNER -> isRtl
        ChamferMode.NONE -> false
    }

    // Top-left corner
    if (cutTopLeft) {
        onSegment(left, top + safeCut, left + safeCut, top)
        onSegment(left, top + safeCut, left, top + cutArm)
        onSegment(left + safeCut, top, left + cutArm, top)
    } else {
        onSegment(left, top, left, top + safeArm)
        onSegment(left, top, left + safeArm, top)
    }

    // Top-right corner
    if (cutTopRight) {
        onSegment(right - safeCut, top, right, top + safeCut)
        onSegment(right - cutArm, top, right - safeCut, top)
        onSegment(right, top + safeCut, right, top + cutArm)
    } else {
        onSegment(right - safeArm, top, right, top)
        onSegment(right, top, right, top + safeArm)
    }

    // Bottom-left corner
    if (cutBottomLeft) {
        onSegment(left, bottom - safeCut, left + safeCut, bottom)
        onSegment(left, bottom - cutArm, left, bottom - safeCut)
        onSegment(left + safeCut, bottom, left + cutArm, bottom)
    } else {
        onSegment(left, bottom - safeArm, left, bottom)
        onSegment(left, bottom, left + safeArm, bottom)
    }

    // Bottom-right corner
    if (cutBottomRight) {
        onSegment(right - safeCut, bottom, right, bottom - safeCut)
        onSegment(right - cutArm, bottom, right - safeCut, bottom)
        onSegment(right, bottom - cutArm, right, bottom - safeCut)
    } else {
        onSegment(right - safeArm, bottom, right, bottom)
        onSegment(right, bottom - safeArm, right, bottom)
    }
}

/**
 * Pure, JVM-testable line segment list matching [DrawScope.drawChamferedCornerTicks].
 */
fun resolveChamferedCornerTickSegments(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cutPx: Float,
    armEnd: Float,
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): List<Pair<Offset, Offset>> = buildList(12) {
    forEachChamferedCornerTickSegment(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        cutPx = cutPx,
        armEnd = armEnd,
        chamferMode = chamferMode,
        layoutDirection = layoutDirection,
    ) { startX, startY, endX, endY ->
        val _ = add(Offset(startX, startY) to Offset(endX, endY))
    }
}

/**
 * Draws corner guide ticks matching [chamferMode] and [layoutDirection]: 45-degree bevels plus
 * aligned arms on cut corners, and crisp 90-degree L-brackets on uncut corners.
 */
fun DrawScope.drawChamferedCornerTicks(
    color: Color,
    strokeWidth: Float,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cutPx: Float,
    armEnd: Float,
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
    layoutDirection: LayoutDirection = this.layoutDirection,
) {
    forEachChamferedCornerTickSegment(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        cutPx = cutPx,
        armEnd = armEnd,
        chamferMode = chamferMode,
        layoutDirection = layoutDirection,
    ) { startX, startY, endX, endY ->
        drawLine(
            color = color,
            start = Offset(startX, startY),
            end = Offset(endX, endY),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Square,
        )
    }
}

/** Resolved high-contrast colors for VirtualTouchJoystick rings, halos, and direction ticks. */
data class JoystickContrastColors(
    val baseFill: Color,
    val frostedBaseTint: Color,
    val outerBorder: Color,
    val outerHalo: Color,
    val frostedOuterBorder: Color,
    val frostedOuterHalo: Color,
    val runGuideRing: Color,
    val guideHalo: Color,
    val directionTick: Color,
    val tickHalo: Color,
    val knobBorderColor: Color,
    val knobCenterDot: Color,
)

@Composable
fun StargateChevronLockBar(
    active: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(if (active) 18.dp else 8.dp)
            .height(2.5.dp)
            .background(if (active) activeColor else inactiveColor),
    )
}
