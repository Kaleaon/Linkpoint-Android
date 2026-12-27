package app.linkpoint.wear.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.SoundEffectConstants
import android.view.View
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonColors
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CardColors
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.TitleCard

/**
 * Distinct semantic UI interaction cues supported by the Wear OS companion app.
 */
enum class WearUiAudioCue {
    CLICK,
    MODAL_OPEN,
    MODAL_DISMISS,
    NAVIGATION,
}

/**
 * Semantic audio-haptic feedback cues emitted by Wear OS companion flows.
 */
enum class WearFeedbackCue {
    COUNTDOWN_TICK,
    SUCCESS,
    ERROR,
}

/**
 * Lightweight Wear OS UI interaction audio feedback provider.
 *
 * Defaults to `null` so [rememberWearUiAudioFeedback] falls back to Android system sound effects
 * via [LocalView] without pulling `:core` or `:media-audio` into `:wear`. [WearMainActivity]
 * provides a policy-gated dispatcher, and tests may override this local to assert invocations.
 */
val LocalWearUiAudioFeedback = staticCompositionLocalOf<((WearUiAudioCue) -> Unit)?> { null }

/**
 * Lightweight Wear OS semantic audio-haptic feedback provider.
 *
 * Defaults to `null` so [rememberWearFeedback] dispatches Android system sound and haptic cues
 * via [LocalView] without pulling `:core` or native audio engines into `:wear`. Tests may
 * override this local to assert emitted [WearFeedbackCue] values.
 */
val LocalWearFeedback = staticCompositionLocalOf<((WearFeedbackCue) -> Unit)?> { null }

/**
 * Plays the Android system sound effect corresponding to [cue] on [view].
 */
fun performWearUiAudioCue(view: View, cue: WearUiAudioCue) {
    val effectConstant = when (cue) {
        WearUiAudioCue.CLICK -> SoundEffectConstants.CLICK
        WearUiAudioCue.MODAL_OPEN -> SoundEffectConstants.NAVIGATION_UP
        WearUiAudioCue.MODAL_DISMISS -> SoundEffectConstants.NAVIGATION_DOWN
        WearUiAudioCue.NAVIGATION -> SoundEffectConstants.NAVIGATION_RIGHT
    }
    view.playSoundEffect(effectConstant)
}

/**
 * Performs a subtle tactile fallback corresponding to [cue] on [view] when audio is suppressed
 * by policy and haptic feedback remains enabled.
 */
fun performWearUiHapticFallback(view: View, cue: WearUiAudioCue) {
    val feedbackConstant = when (cue) {
        WearUiAudioCue.CLICK -> HapticFeedbackConstants.CONTEXT_CLICK
        WearUiAudioCue.MODAL_OPEN -> HapticFeedbackConstants.CONFIRM
        WearUiAudioCue.MODAL_DISMISS -> HapticFeedbackConstants.CLOCK_TICK
        WearUiAudioCue.NAVIGATION -> HapticFeedbackConstants.CLOCK_TICK
    }
    val _ = view.performHapticFeedback(feedbackConstant)
}

/**
 * Returns the active Wear UI feedback callback, caching the fallback lambda on [LocalView]
 * so recompositions do not allocate new closures.
 */
@Composable
fun rememberWearUiAudioFeedback(): (WearUiAudioCue) -> Unit {
    val override = LocalWearUiAudioFeedback.current
    if (override != null) return override
    val view = LocalView.current
    return remember(view) {
        { cue -> performWearUiAudioCue(view, cue) }
    }
}

/**
 * Returns the active Wear semantic feedback callback, falling back to system sound and haptic
 * feedback via [LocalView].
 */
@Composable
fun rememberWearFeedback(): (WearFeedbackCue) -> Unit {
    val override = LocalWearFeedback.current
    if (override != null) return override
    val view = LocalView.current
    return remember(view) {
        { cue -> performDefaultWearFeedback(view, cue) }
    }
}

internal fun resolveWearHapticConstant(
    cue: WearFeedbackCue,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Int = when (cue) {
    WearFeedbackCue.COUNTDOWN_TICK -> HapticFeedbackConstants.CLOCK_TICK

    WearFeedbackCue.SUCCESS ->
        if (sdkInt >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.CONTEXT_CLICK
        }

    WearFeedbackCue.ERROR ->
        if (sdkInt >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
}

internal fun performDefaultWearFeedback(
    view: View,
    cue: WearFeedbackCue,
    sdkInt: Int = Build.VERSION.SDK_INT,
) {
    try {
        view.playSoundEffect(SoundEffectConstants.CLICK)
    } catch (_: Throwable) {
        // Ignore audio errors on headless or restricted environments.
    }
    val hapticConstant = resolveWearHapticConstant(cue, sdkInt)
    try {
        val _ = view.performHapticFeedback(hapticConstant)
    } catch (_: Throwable) {
        // Ignore haptic errors on devices without a vibrator.
    }
}

/**
 * Audio-aware Wear Material 3 [Button] wrapper that emits [WearUiAudioCue.CLICK] via
 * [LocalWearUiAudioFeedback] before invoking [onClick].
 */
@Composable
fun WearAudioButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    icon: (@Composable BoxScope.() -> Unit)? = null,
    secondaryLabel: (@Composable RowScope.() -> Unit)? = null,
    transformation: SurfaceTransformation? = null,
    label: @Composable RowScope.() -> Unit,
) {
    val performClickAudio = rememberWearUiAudioFeedback()
    // ui-audio-primitive: WearAudioButton wraps Wear Material3 Button with click audio
    Button(
        onClick = {
            performClickAudio(WearUiAudioCue.CLICK)
            onClick()
        },
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        icon = icon,
        secondaryLabel = secondaryLabel,
        transformation = transformation,
        label = label,
    )
}

/**
 * Audio-aware Wear Material 3 [CompactButton] wrapper that emits [WearUiAudioCue.CLICK] via
 * [LocalWearUiAudioFeedback] before invoking [onClick].
 */
@Composable
fun WearAudioCompactButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    icon: (@Composable BoxScope.() -> Unit)? = null,
    transformation: SurfaceTransformation? = null,
    label: (@Composable RowScope.() -> Unit)? = null,
) {
    val performClickAudio = rememberWearUiAudioFeedback()
    // ui-audio-primitive: WearAudioCompactButton wraps Wear Material3 CompactButton with click audio
    CompactButton(
        onClick = {
            performClickAudio(WearUiAudioCue.CLICK)
            onClick()
        },
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        icon = icon,
        transformation = transformation,
        label = label,
    )
}

/**
 * Audio-aware Wear Material 3 [TitleCard] wrapper for interactive cards that emits
 * [WearUiAudioCue.CLICK] via [LocalWearUiAudioFeedback] before invoking [onClick].
 */
@Composable
fun WearAudioTitleCard(
    onClick: () -> Unit,
    title: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    subtitle: (@Composable ColumnScope.() -> Unit)? = null,
    time: (@Composable () -> Unit)? = null,
    colors: CardColors = CardDefaults.cardColors(),
    transformation: SurfaceTransformation? = null,
    content: (@Composable () -> Unit)? = null,
) {
    val performClickAudio = rememberWearUiAudioFeedback()
    // ui-audio-primitive: WearAudioTitleCard wraps interactive Wear Material3 TitleCard with click audio
    TitleCard(
        onClick = {
            performClickAudio(WearUiAudioCue.CLICK)
            onClick()
        },
        title = title,
        modifier = modifier,
        enabled = enabled,
        subtitle = subtitle,
        time = time,
        colors = colors,
        transformation = transformation,
        content = content,
    )
}

/**
 * Audio-aware Wear Material 3 [AlertDialog] wrapper that emits [WearUiAudioCue.MODAL_OPEN]
 * when [visible] transitions to `true` and [WearUiAudioCue.MODAL_DISMISS] when [visible]
 * transitions back to `false`.
 */
@Composable
fun WearAudioAlertDialog(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    text: (@Composable () -> Unit)? = null,
    content: (ScalingLazyListScope.() -> Unit)? = null,
) {
    val performAudio = rememberWearUiAudioFeedback()
    val latestPerformAudio by rememberUpdatedState(performAudio)
    var wasVisible by remember { mutableStateOf(false) }

    LaunchedEffect(visible) {
        if (visible && !wasVisible) {
            latestPerformAudio(WearUiAudioCue.MODAL_OPEN)
        } else if (!visible && wasVisible) {
            latestPerformAudio(WearUiAudioCue.MODAL_DISMISS)
        }
        wasVisible = visible
    }

    // ui-audio-primitive: WearAudioAlertDialog wraps Wear Material3 AlertDialog with modal open/dismiss audio
    AlertDialog(
        visible = visible,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        title = title,
        text = text,
        content = content,
    )
}
