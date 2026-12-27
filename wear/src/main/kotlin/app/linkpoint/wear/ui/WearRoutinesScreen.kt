package app.linkpoint.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.wear.R

@Composable
internal fun WearRoutinesScreen(
    routinesSnapshot: WearRoutinesSnapshot,
    listState: TransformingLazyColumnState,
    isSending: Boolean,
    feedbackBanner: (@Composable (Modifier, SurfaceTransformation?) -> Unit)?,
    onRunRoutine: (WearCommand.RunQuickRoutine) -> Unit,
    onStopRoutine: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val norm = routinesSnapshot.normalized()
    val isRunning = norm.runState == WearRoutineRunState.RUNNING
    val transformationSpec = rememberTransformationSpec()

    TransformingLazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(WearCompanionTestTags.ROUTINES_LIST),
        state = listState,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            ListHeader(
                modifier = Modifier.transformedHeight(this, transformationSpec),
                transformation = SurfaceTransformation(transformationSpec),
            ) {
                Text(
                    text = stringResource(R.string.wear_routines_title),
                    color = WearStatusPalette.TextPrimary,
                    maxLines = 1,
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

        if (norm.runState != WearRoutineRunState.IDLE) {
            item {
                val statusHeader = when (norm.runState) {
                    WearRoutineRunState.RUNNING -> stringResource(
                        R.string.wear_routines_running,
                        norm.stepIndex.coerceAtLeast(1),
                        norm.totalSteps.coerceAtLeast(1),
                    )

                    WearRoutineRunState.COMPLETED -> stringResource(R.string.wear_routines_completed)

                    WearRoutineRunState.CANCELLED -> stringResource(R.string.wear_routines_cancelled)

                    WearRoutineRunState.FAILED -> stringResource(R.string.wear_routines_failed)

                    WearRoutineRunState.IDLE -> ""
                }
                val statusColor = when (norm.runState) {
                    WearRoutineRunState.RUNNING,
                    WearRoutineRunState.COMPLETED,
                    -> WearStatusPalette.Online

                    WearRoutineRunState.CANCELLED -> WearStatusPalette.Away

                    WearRoutineRunState.FAILED -> WearStatusPalette.Error

                    WearRoutineRunState.IDLE -> WearStatusPalette.TextSecondary
                }
                TitleCard(
                    onClick = {},
                    enabled = false,
                    colors = CardDefaults.cardColors(
                        containerColor = WearStatusPalette.CardSurface,
                        contentColor = WearStatusPalette.TextSecondary,
                        titleColor = WearStatusPalette.TextPrimary,
                        timeColor = statusColor,
                    ),
                    transformation = SurfaceTransformation(transformationSpec),
                    title = {
                        Text(
                            text = norm.activeRoutineName ?: stringResource(R.string.wear_routines_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    time = {
                        Text(
                            text = statusHeader,
                            color = statusColor,
                            maxLines = 1,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.ROUTINES_STATUS_CARD),
                ) {
                    norm.statusMessage?.let { msg ->
                        Text(
                            text = msg,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (isRunning) {
            item {
                WearAudioButton(
                    onClick = onStopRoutine,
                    enabled = !isSending,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WearStatusPalette.Danger,
                        contentColor = WearStatusPalette.TextPrimary,
                    ),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = stringResource(R.string.wear_action_stop_routine),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag(WearCompanionTestTags.ROUTINES_STOP_CHIP),
                )
            }
        }

        if (norm.routines.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.wear_routines_empty),
                    color = WearStatusPalette.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(WearCompanionTestTags.ROUTINES_EMPTY_TEXT),
                )
            }
        } else {
            items(norm.routines, key = { it.id }) { routine ->
                WearAudioButton(
                    onClick = { onRunRoutine(WearCommand.RunQuickRoutine(routine.id)) },
                    enabled = !isSending && !isRunning,
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = routine.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    secondaryLabel = routine.summary.takeIf { it.isNotEmpty() }?.let { summary ->
                        {
                            Text(
                                text = summary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec)
                        .testTag("${WearCompanionTestTags.ROUTINE_ITEM_PREFIX}${routine.id}"),
                )
            }
        }

        item {
            WearAudioCompactButton(
                onClick = onBack,
                colors = ButtonDefaults.filledTonalButtonColors(),
                transformation = SurfaceTransformation(transformationSpec),
                label = {
                    Text(
                        text = stringResource(R.string.wear_action_back),
                        maxLines = 1,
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
