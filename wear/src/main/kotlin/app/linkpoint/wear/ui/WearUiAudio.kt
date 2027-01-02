package app.linkpoint.wear.ui

import android.view.HapticFeedbackConstants
import android.view.SoundEffectConstants
import android.view.View
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import app.linkpoint.core.wear.WearPresenceSnapshot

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
 * Defaults to `null` so [rememberWearUiAudioFeedback] fails closed as a no-op when unhosted,
 * preventing composables from bypassing [WearAudioPolicyGate]. [ProvideWearAudioFeedback] supplies
 * the policy-gated dispatcher in production, and tests may override this local to assert invocations.
 */
val LocalWearUiAudioFeedback = staticCompositionLocalOf<((WearUiAudioCue) -> Unit)?> { null }

/**
 * Lightweight Wear OS semantic audio-haptic feedback provider.
 *
 * Defaults to `null` so [rememberWearFeedback] fails closed as a no-op when unhosted, preventing
 * composables from bypassing [WearAudioPolicyGate]. [ProvideWearAudioFeedback] supplies the
 * policy-gated dispatcher in production, and tests may override this local to assert emitted
 * [WearFeedbackCue] values.
 */
val LocalWearFeedback = staticCompositionLocalOf<((WearFeedbackCue) -> Unit)?> { null }

private val NoOpWearUiAudioFeedback: (WearUiAudioCue) -> Unit = {}
private val NoOpWearFeedback: (WearFeedbackCue) -> Unit = {}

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
 * Provides both [LocalWearUiAudioFeedback] and [LocalWearFeedback] backed by [audioPolicyGate]
 * so all Wear OS UI audio and semantic audio-haptic cues obey user mute toggles, active voice
 * state, haptic preferences, and Android OS DND/ringer policy.
 */
@Composable
fun ProvideWearAudioFeedback(
    audioPolicyGate: WearAudioPolicyGate,
    snapshot: WearPresenceSnapshot,
    localUiAudioMuted: Boolean,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val latestSnapshot by rememberUpdatedState(snapshot)
    val latestLocalUiAudioMuted by rememberUpdatedState(localUiAudioMuted)

    val uiAudioFeedback = remember(view, audioPolicyGate) {
        { cue: WearUiAudioCue ->
            val decision = audioPolicyGate.evaluateFeedback(
                snapshot = latestSnapshot,
                localUiAudioMuted = latestLocalUiAudioMuted,
            )
            if (decision.allowAudio) {
                performWearUiAudioCue(view, cue)
            } else if (decision.allowHapticFallback) {
                performWearUiHapticFallback(view, cue)
            }
        }
    }

    val semanticFeedback = remember(view, audioPolicyGate) {
        { cue: WearFeedbackCue ->
            val decision = audioPolicyGate.evaluateFeedback(
                snapshot = latestSnapshot,
                localUiAudioMuted = latestLocalUiAudioMuted,
            )
            performWearFeedback(view, cue, decision)
        }
    }

    CompositionLocalProvider(
        LocalWearUiAudioFeedback provides uiAudioFeedback,
        LocalWearFeedback provides semanticFeedback,
        content = content,
    )
}

/**
 * Returns the active Wear UI feedback callback, failing closed to a no-op when no
 * [LocalWearUiAudioFeedback] provider is present in the composition.
 */
@Composable
fun rememberWearUiAudioFeedback(): (WearUiAudioCue) -> Unit = LocalWearUiAudioFeedback.current ?: NoOpWearUiAudioFeedback

/**
 * Returns the active Wear semantic feedback callback, failing closed to a no-op when no
 * [LocalWearFeedback] provider is present in the composition.
 */
@Composable
fun rememberWearFeedback(): (WearFeedbackCue) -> Unit = LocalWearFeedback.current ?: NoOpWearFeedback

internal fun resolveWearHapticConstant(cue: WearFeedbackCue): Int = when (cue) {
    WearFeedbackCue.COUNTDOWN_TICK -> HapticFeedbackConstants.CLOCK_TICK
    WearFeedbackCue.SUCCESS -> HapticFeedbackConstants.CONFIRM
    WearFeedbackCue.ERROR -> HapticFeedbackConstants.REJECT
}

internal fun performWearFeedback(
    view: View,
    cue: WearFeedbackCue,
    decision: WearAudioDecision,
) {
    if (decision.allowAudio) {
        try {
            view.playSoundEffect(SoundEffectConstants.CLICK)
        } catch (_: Throwable) {
            // Ignore audio errors on headless or restricted environments.
        }
    }
    if (decision.allowHaptics) {
        val hapticConstant = resolveWearHapticConstant(cue)
        try {
            val _ = view.performHapticFeedback(hapticConstant)
        } catch (_: Throwable) {
            // Ignore haptic errors on devices without a vibrator.
        }
    }
}

/**
 * Audio-aware Wear Material 3 [Button] wrapper that optionally emits [audioCue] via
 * [LocalWearUiAudioFeedback] before invoking [onClick]. Pass `audioCue = null` when the action
 * already emits a semantic navigation, modal, or post-state cue.
 */
@Composable
fun WearAudioButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    icon: (@Composable BoxScope.() -> Unit)? = null,
    secondaryLabel: (@Composable RowScope.() -> Unit)? = null,
    transformation: SurfaceTransformation? = null,
    audioCue: WearUiAudioCue? = WearUiAudioCue.CLICK,
    label: @Composable RowScope.() -> Unit,
) {
    val performClickAudio = rememberWearUiAudioFeedback()
    // ui-audio-primitive: WearAudioButton wraps Wear Material3 Button with click audio
    Button(
        onClick = {
            if (audioCue != null) {
                performClickAudio(audioCue)
            }
            onClick()
        },
        modifier = modifier,
        enabled = enabled,
        colors = colors,
        contentPadding = contentPadding,
        icon = icon,
        secondaryLabel = secondaryLabel,
        transformation = transformation,
        label = label,
    )
}

/**
 * Audio-aware Wear Material 3 [CompactButton] wrapper that optionally emits [audioCue] via
 * [LocalWearUiAudioFeedback] before invoking [onClick]. Pass `audioCue = null` when the action
 * already emits a semantic navigation or modal cue.
 */
@Composable
fun WearAudioCompactButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    icon: (@Composable BoxScope.() -> Unit)? = null,
    transformation: SurfaceTransformation? = null,
    audioCue: WearUiAudioCue? = WearUiAudioCue.CLICK,
    label: (@Composable RowScope.() -> Unit)? = null,
) {
    val performClickAudio = rememberWearUiAudioFeedback()
    // ui-audio-primitive: WearAudioCompactButton wraps Wear Material3 CompactButton with click audio
    CompactButton(
        onClick = {
            if (audioCue != null) {
                performClickAudio(audioCue)
            }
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
 * Audio-aware Wear Material 3 [TitleCard] wrapper for interactive cards that optionally emits
 * [audioCue] via [LocalWearUiAudioFeedback] before invoking [onClick]. Pass `audioCue = null`
 * when the action already emits a semantic navigation cue.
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
    audioCue: WearUiAudioCue? = WearUiAudioCue.CLICK,
    content: (@Composable () -> Unit)? = null,
) {
    val performClickAudio = rememberWearUiAudioFeedback()
    val chrome = LocalWearChromeStyle.current
    val palette = LocalWearStatusColors.current
    val cardShape = when (chrome.mode) {
        WearLayoutPackMode.RULE_RAIL -> RoundedCornerShape(chrome.containerCornerRadius)
        WearLayoutPackMode.LCARS, WearLayoutPackMode.DEFAULT -> CardDefaults.shape
    }
    val cardBorder = when (chrome.mode) {
        WearLayoutPackMode.RULE_RAIL -> CardDefaults.outlinedCardBorder(
            outlineColor = palette.outline,
            borderWidth = chrome.hairlineWidth,
        )

        WearLayoutPackMode.LCARS, WearLayoutPackMode.DEFAULT -> null
    }
    // ui-audio-primitive: WearAudioTitleCard wraps interactive Wear Material3 TitleCard with click audio
    TitleCard(
        onClick = {
            if (audioCue != null) {
                performClickAudio(audioCue)
            }
            onClick()
        },
        title = title,
        modifier = modifier,
        enabled = enabled,
        shape = cardShape,
        border = cardBorder,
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
