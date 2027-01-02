package app.linkpoint.viewer.ui

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.NonModalPanelFocusEffect
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.ViewportVideoMediaStore

internal const val TIMELAPSE_DIM_SCREEN_BRIGHTNESS = 0.05f

/**
 * Optional low-glare dim-screen overlay displayed during active time-lapse or sky hyperlapse
 * capture. Shows elapsed capture time, sampled frame count, and estimated output clip duration,
 * plus controls to wake the screen or stop capture cleanly.
 */
@Composable
fun TimelapseDimScreenOverlay(
    videoRecordingState: VideoRecordingSnapshot,
    onWakeScreen: () -> Unit,
    onStopCapture: () -> Unit,
    modifier: Modifier = Modifier,
    shellOverlayInsets: PaddingValues = LocalShellOverlayInsets.current,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val wakeLabel = stringResource(R.string.phototools_timelapse_dim_overlay_wake)
    val performUiAudio = rememberUiAudioPerformer()
    val wakeFocusRequester = remember { FocusRequester() }
    val inputModeManager = LocalInputModeManager.current
    var overlayHasFocus by remember { mutableStateOf(false) }
    val activity = LocalActivity.current

    DisposableEffect(activity) {
        val window = activity?.window
        val previousBrightness = window?.attributes?.screenBrightness
        if (window != null && previousBrightness != null) {
            val targetBrightness = if (previousBrightness >= 0f) {
                minOf(previousBrightness, TIMELAPSE_DIM_SCREEN_BRIGHTNESS)
            } else {
                TIMELAPSE_DIM_SCREEN_BRIGHTNESS
            }
            window.attributes = WindowManager.LayoutParams().apply {
                copyFrom(window.attributes)
                screenBrightness = targetBrightness
            }
        }
        onDispose {
            if (window != null && previousBrightness != null) {
                window.attributes = WindowManager.LayoutParams().apply {
                    copyFrom(window.attributes)
                    screenBrightness = previousBrightness
                }
            }
        }
    }

    BackHandlerWithSoftKey(
        softKeyRightLabel = wakeLabel,
        softKeyRightSound = null,
        priority = SoftKeyPriority.TOP_OVERLAY,
        onBack = {
            performUiAudio(UiInteractionSound.DRAWER_CLOSE)
            onWakeScreen()
        },
    )
    NonModalPanelFocusEffect(
        panelFocusRequester = wakeFocusRequester,
        focusKey = inputModeManager.inputMode,
        panelHasFocus = { overlayHasFocus },
    )
    val elapsedLabel = ViewportVideoMediaStore.formatDurationLabel(videoRecordingState.elapsedMs)
    val outputLabel = ViewportVideoMediaStore.formatDurationLabel(videoRecordingState.estimatedOutputDurationMs)
    val titleText = if (videoRecordingState.captureMode == VideoCaptureMode.SKY_HYPERLAPSE) {
        stringResource(R.string.phototools_hyperlapse_dim_overlay_title)
    } else {
        stringResource(R.string.phototools_timelapse_dim_overlay_title)
    }
    val framesText = if (videoRecordingState.timelapseTargetFrames > 0) {
        stringResource(
            R.string.phototools_timelapse_dim_overlay_frames_target,
            videoRecordingState.encodedFrames,
            videoRecordingState.timelapseTargetFrames,
        )
    } else {
        stringResource(
            R.string.phototools_timelapse_dim_overlay_frames,
            videoRecordingState.encodedFrames,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(cs.scrim.copy(alpha = 0.90f))
            .onFocusChanged { overlayHasFocus = it.hasFocus }
            .linkpointFocusable()
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                    onWakeScreen()
                    true
                } else {
                    false
                }
            }
            .pointerInput(Unit) {
                // ui-audio-quiet: scrim absorbs background viewport touches without triggering an action
                detectTapGestures {}
            }
            .testTag("timelapse_dim_screen_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        HingeSafeOverlayFrame(
            verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            paneContentAlignment = Alignment.Center,
            paneTestTag = "timelapse_dim_screen_hinge_pane",
            modifier = Modifier
                .fillMaxSize()
                .worldHudOverlayInsetPadding(shellOverlayInsets),
        ) {
            ThemedViewportOverlay(
                shape = look.cardShape,
                modifier = Modifier
                    .padding(density.sectionSpacing)
                    .testTag("timelapse_dim_overlay_card"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(density.sectionSpacing),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                ) {
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleMedium,
                        color = contentCs.onSurface,
                        modifier = Modifier.testTag("timelapse_dim_overlay_title"),
                    )
                    Text(
                        text = stringResource(R.string.phototools_timelapse_dim_overlay_elapsed, elapsedLabel),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("timelapse_dim_overlay_elapsed"),
                    )
                    Text(
                        text = framesText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("timelapse_dim_overlay_frames"),
                    )
                    Text(
                        text = stringResource(R.string.phototools_timelapse_dim_overlay_output, outputLabel),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.primary,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("timelapse_dim_overlay_output_duration"),
                    )
                    ThemedFlowActionRow(
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 8.dp,
                    ) {
                        ThemedChip(
                            label = wakeLabel,
                            icon = LinkpointIcons.Action.VisibilityOn,
                            onClick = onWakeScreen,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .focusRequester(wakeFocusRequester)
                                .testTag("timelapse_dim_overlay_wake"),
                        )
                        ThemedChip(
                            label = stringResource(R.string.phototools_timelapse_dim_overlay_stop),
                            icon = LinkpointIcons.Media.Stop,
                            active = true,
                            accent = contentCs.error,
                            onClick = onStopCapture,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("timelapse_dim_overlay_stop"),
                        )
                    }
                }
            }
        }
    }
}
