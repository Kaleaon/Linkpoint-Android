package app.linkpoint.wear.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.SoundEffectConstants
import android.view.View
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonColors
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CardColors
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.TitleCard

/**
 * Semantic audio-haptic feedback cues emitted by Wear OS companion flows.
 */
enum class WearFeedbackCue {
    COUNTDOWN_TICK,
    SUCCESS,
    ERROR,
}

/**
 * Lightweight Wear OS UI click audio feedback provider.
 *
 * Defaults to `null` so [rememberWearUiAudioFeedback] plays Android's system
 * [SoundEffectConstants.CLICK] via [LocalView] without pulling `:core` or native audio engines
 * into the `:wear` module. Tests may override this local to assert audio invocations.
 */
val LocalWearUiAudioFeedback = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * Lightweight Wear OS semantic audio-haptic feedback provider.
 *
 * Defaults to `null` so [rememberWearFeedback] dispatches Android system sound and haptic cues
 * via [LocalView] without pulling `:core` or native audio engines into `:wear`. Tests may
 * override this local to assert emitted [WearFeedbackCue] values.
 */
val LocalWearFeedback = staticCompositionLocalOf<((WearFeedbackCue) -> Unit)?> { null }

/**
 * Returns the active Wear UI click feedback callback, falling back to
 * `LocalView.current.playSoundEffect(SoundEffectConstants.CLICK)`.
 */
@Composable
fun rememberWearUiAudioFeedback(): () -> Unit {
    val override = LocalWearUiAudioFeedback.current
    if (override != null) return override
    val view = LocalView.current
    return { view.playSoundEffect(SoundEffectConstants.CLICK) }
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
 * Audio-aware Wear Material 3 [Button] wrapper that emits [LocalWearUiAudioFeedback]
 * (system [SoundEffectConstants.CLICK] by default) before invoking [onClick].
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
            performClickAudio()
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
 * Audio-aware Wear Material 3 [CompactButton] wrapper that emits [LocalWearUiAudioFeedback]
 * (system [SoundEffectConstants.CLICK] by default) before invoking [onClick].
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
            performClickAudio()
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
 * [LocalWearUiAudioFeedback] (system [SoundEffectConstants.CLICK] by default) before invoking
 * [onClick].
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
            performClickAudio()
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
