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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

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
 * Resets [path] and builds a closed 45-degree chamfered octagon within `[left, left + width]` by
 * `[top, top + height]` so callers can reuse a remembered [Path] instance per Canvas draw frame.
 */
fun buildChamferedRectPath(
    path: Path,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cutPx: Float,
) {
    path.reset()
    val safeW = width.coerceAtLeast(0f)
    val safeH = height.coerceAtLeast(0f)
    val cut = cutPx.coerceIn(0f, minOf(safeW, safeH) * 0.25f)
    val right = left + safeW
    val bottom = top + safeH
    path.moveTo(left + cut, top)
    path.lineTo(right - cut, top)
    path.lineTo(right, top + cut)
    path.lineTo(right, bottom - cut)
    path.lineTo(right - cut, bottom)
    path.lineTo(left + cut, bottom)
    path.lineTo(left, bottom - cut)
    path.lineTo(left, top + cut)
    path.close()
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
