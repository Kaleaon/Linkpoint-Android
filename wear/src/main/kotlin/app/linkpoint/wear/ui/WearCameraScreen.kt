package app.linkpoint.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.linkpoint.core.wear.WearCameraCaptureState
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.wear.R
import kotlinx.coroutines.delay

@Composable
internal fun WearCameraScreen(
    isConnected: Boolean,
    cameraStatus: WearCameraStatusSnapshot,
    listState: TransformingLazyColumnState,
    isSending: Boolean,
    feedbackBanner: (@Composable (Modifier, SurfaceTransformation?) -> Unit)?,
    onCapture: (WearCommand.CaptureSnapshot) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val norm = cameraStatus.normalized()
    var localCountdown by remember { mutableIntStateOf(0) }
    var lastHandledStatus by remember { mutableStateOf(norm) }
    val currentEmitFeedback by rememberUpdatedState(rememberWearFeedback())
    val palette = LocalWearStatusColors.current
    val transformationSpec = rememberTransformationSpec()

    LaunchedEffect(localCountdown) {
        if (localCountdown > 0) {
            currentEmitFeedback(WearFeedbackCue.COUNTDOWN_TICK)
            delay(1_000L)
            localCountdown -= 1
        }
    }

    LaunchedEffect(norm) {
        if (norm == lastHandledStatus) return@LaunchedEffect
        lastHandledStatus = norm
        when (norm.state) {
            WearCameraCaptureState.SAVED -> currentEmitFeedback(WearFeedbackCue.SUCCESS)

            WearCameraCaptureState.ERROR -> currentEmitFeedback(WearFeedbackCue.ERROR)

            WearCameraCaptureState.IDLE,
            WearCameraCaptureState.CAPTURING,
            -> Unit
        }
    }

    val isCapturing = norm.state == WearCameraCaptureState.CAPTURING || localCountdown > 0

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.CAMERA_LIST),
        state = listState,
        contentPadding = WearSpacingTokens.ScreenContentPadding,
        verticalArrangement = Arrangement.spacedBy(WearSpacingTokens.ListItemSpacing),
    ) {
        item {
            ListHeader(
                modifier = Modifier.transformedHeight(this, transformationSpec),
                transformation = SurfaceTransformation(transformationSpec),
            ) {
                Text(
                    text = stringResource(R.string.wear_camera_title),
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (feedbackBanner != null) {
            item {
                feedbackBanner(
                    Modifier.transformedHeight(this, transformationSpec),
                    SurfaceTransformation(transformationSpec),
                )
            }
        }

        if (!isConnected) {
            item {
                WearOfflineBanner(
                    transformation = SurfaceTransformation(transformationSpec),
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.CAMERA_OFFLINE_BANNER),
                )
            }
        }

        item {
            val statusText = when {
                localCountdown > 0 -> stringResource(R.string.wear_camera_countdown, localCountdown)

                norm.state == WearCameraCaptureState.CAPTURING ->
                    stringResource(R.string.wear_camera_capturing)

                norm.state == WearCameraCaptureState.SAVED ->
                    stringResource(
                        R.string.wear_camera_saved,
                        norm.fileName ?: stringResource(R.string.wear_region_unknown),
                    )

                norm.state == WearCameraCaptureState.ERROR ->
                    norm.errorMessage ?: stringResource(R.string.wear_camera_error_viewport)

                else -> stringResource(R.string.wear_camera_ready_hint)
            }
            val statusColor = when {
                localCountdown > 0 || norm.state == WearCameraCaptureState.CAPTURING -> palette.away
                norm.state == WearCameraCaptureState.SAVED -> palette.positive
                norm.state == WearCameraCaptureState.ERROR -> palette.error
                else -> palette.textSecondary
            }
            val statusLiveRegion = when {
                localCountdown > 0 ||
                    norm.state == WearCameraCaptureState.CAPTURING ||
                    norm.state == WearCameraCaptureState.SAVED -> LiveRegionMode.Polite

                norm.state == WearCameraCaptureState.ERROR -> LiveRegionMode.Assertive

                else -> null
            }

            WearInfoCard(
                containerColor = palette.cardSurface,
                contentColor = statusColor,
                titleColor = palette.textPrimary,
                transformation = SurfaceTransformation(transformationSpec),
                liveRegionMode = statusLiveRegion,
                title = {
                    Text(
                        text = stringResource(R.string.wear_camera_title),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .transformedHeight(this, transformationSpec)
                    .testTag(WearCompanionTestTags.CAMERA_STATUS_CARD),
            ) {
                Text(
                    text = statusText,
                    color = statusColor,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        item {
            WearAudioButton(
                onClick = {
                    localCountdown = 0
                    onCapture(WearCommand.CaptureSnapshot(countdownSeconds = 0))
                },
                enabled = isConnected && !isSending && !isCapturing,
                colors = ButtonDefaults.buttonColors(),
                transformation = SurfaceTransformation(transformationSpec),
                label = {
                    Text(
                        text = stringResource(R.string.wear_camera_take_snapshot),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .transformedHeight(this, transformationSpec)
                    .testTag(WearCompanionTestTags.CAMERA_SHUTTER_CHIP),
            )
        }

        item {
            WearAudioButton(
                onClick = {
                    localCountdown = 3
                    onCapture(WearCommand.CaptureSnapshot(countdownSeconds = 3))
                },
                enabled = isConnected && !isSending && !isCapturing,
                colors = ButtonDefaults.filledTonalButtonColors(),
                transformation = SurfaceTransformation(transformationSpec),
                label = {
                    Text(
                        text = stringResource(R.string.wear_camera_timer_3s),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .transformedHeight(this, transformationSpec)
                    .testTag(WearCompanionTestTags.CAMERA_TIMER_CHIP),
            )
        }

        item {
            WearAudioCompactButton(
                onClick = onBack,
                colors = ButtonDefaults.filledTonalButtonColors(),
                transformation = SurfaceTransformation(transformationSpec),
                audioCue = null,
                label = {
                    Text(
                        text = stringResource(R.string.wear_action_back),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .transformedHeight(this, transformationSpec)
                    .testTag(WearCompanionTestTags.BACK_CHIP),
            )
        }
    }
}
