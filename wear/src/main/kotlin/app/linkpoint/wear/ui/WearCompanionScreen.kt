package app.linkpoint.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.TitleCard
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import androidx.wear.compose.material.dialog.Alert
import androidx.wear.compose.material.dialog.Dialog
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.R
import app.linkpoint.wear.data.WearCommandResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object WearCompanionTestTags {
    const val CONTROLS_LIST = "wear_controls_list"
    const val REGION_CARD = "wear_region_card"
    const val STATUS_BADGE = "wear_status_badge"
    const val COMMAND_FEEDBACK_BANNER = "wear_command_feedback_banner"
    const val COMMAND_RETRY_CHIP = "wear_command_retry_chip"
    const val VOICE_MUTE_CHIP = "wear_voice_mute_chip"
    const val AWAY_CHIP = "wear_away_chip"
    const val BUSY_CHIP = "wear_busy_chip"
    const val TELEPORT_HOME_CHIP = "wear_teleport_home_chip"
    const val SYNC_CHIP = "wear_sync_chip"
    const val TELEPORT_CONFIRM_DIALOG = "wear_teleport_confirm_dialog"
    const val TELEPORT_CONFIRM_YES = "wear_teleport_confirm_yes"
    const val TELEPORT_CONFIRM_CANCEL = "wear_teleport_confirm_cancel"
}

private const val SENT_FEEDBACK_DURATION_MS = 2_500L

private sealed interface WearCommandFeedback {
    data class Sending(val command: WearCommand) : WearCommandFeedback

    data class Sent(val command: WearCommand) : WearCommandFeedback

    data class Failed(
        val command: WearCommand,
        val result: WearCommandResult,
    ) : WearCommandFeedback
}

/**
 * Wear Compose quick-controls companion screen supporting both round and square watch viewports.
 *
 * Displays current region summary, online friends & unread IM counts, Voice Mute toggle,
 * Away/Busy presence controls, and Teleport Home guarded by an explicit confirmation dialog.
 */
@Composable
fun WearCompanionScreen(
    snapshot: WearPresenceSnapshot,
    onCommand: suspend (WearCommand) -> WearCommandResult,
    modifier: Modifier = Modifier,
) {
    val norm = snapshot.normalized()
    val listState = rememberScalingLazyListState()
    val scope = rememberCoroutineScope()
    var showTeleportConfirm by rememberSaveable { mutableStateOf(false) }
    var commandFeedback by remember { mutableStateOf<WearCommandFeedback?>(null) }

    val inFlightCommand = (commandFeedback as? WearCommandFeedback.Sending)?.command
    val isSending = inFlightCommand != null

    fun dispatchCommand(command: WearCommand) {
        if (commandFeedback is WearCommandFeedback.Sending) return
        commandFeedback = WearCommandFeedback.Sending(command)
        val _ = scope.launch {
            val result = try {
                onCommand(command)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                WearCommandResult.Failed(error.message)
            }
            commandFeedback = when (result) {
                WearCommandResult.Sent -> WearCommandFeedback.Sent(command)

                WearCommandResult.NoConnectedPhone,
                is WearCommandResult.Failed,
                -> WearCommandFeedback.Failed(command, result)
            }
        }
    }

    LaunchedEffect(commandFeedback) {
        when (commandFeedback) {
            is WearCommandFeedback.Sent -> {
                delay(SENT_FEEDBACK_DURATION_MS)
                commandFeedback = null
            }

            is WearCommandFeedback.Failed -> {
                listState.animateScrollToItem(1)
            }

            is WearCommandFeedback.Sending,
            null,
            -> Unit
        }
    }

    MaterialTheme {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            timeText = { TimeText() },
            vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
            positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
        ) {
            ScalingLazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(WearCompanionTestTags.CONTROLS_LIST),
                state = listState,
                autoCentering = AutoCenteringParams(itemIndex = 0),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item {
                    val statusLabel = when {
                        !norm.connected -> stringResource(R.string.wear_presence_offline)
                        norm.presenceStatus == PresenceStatus.AWAY -> stringResource(R.string.wear_presence_away)
                        norm.presenceStatus == PresenceStatus.BUSY -> stringResource(R.string.wear_presence_busy)
                        else -> stringResource(R.string.wear_presence_online)
                    }
                    val statusColor = WearStatusPalette.statusColor(norm.connected, norm.presenceStatus)
                    val regionTitle = if (norm.connected) {
                        norm.regionName?.let { isolateWearDynamicName(it) }
                            ?: stringResource(R.string.wear_region_unknown)
                    } else {
                        stringResource(R.string.wear_presence_offline)
                    }

                    TitleCard(
                        onClick = { dispatchCommand(WearCommand.RequestSync) },
                        enabled = !isSending,
                        backgroundPainter = ColorPainter(WearStatusPalette.CardSurface),
                        contentColor = WearStatusPalette.TextSecondary,
                        titleColor = WearStatusPalette.TextPrimary,
                        timeColor = statusColor,
                        title = {
                            Text(
                                text = regionTitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        time = {
                            Text(
                                text = statusLabel,
                                color = statusColor,
                                maxLines = 1,
                                modifier = Modifier.testTag(WearCompanionTestTags.STATUS_BADGE),
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(WearCompanionTestTags.REGION_CARD),
                    ) {
                        if (norm.connected) {
                            val friendsText = pluralStringResource(
                                R.plurals.wear_friends_count,
                                norm.onlineFriendsCount,
                                norm.onlineFriendsCount,
                            )
                            val summary = if (norm.unreadImCount > 0) {
                                val imText = stringResource(R.string.wear_unread_im_count, norm.unreadImCount)
                                "$friendsText · $imText"
                            } else {
                                friendsText
                            }
                            Text(
                                text = summary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.wear_status_disconnected_hint),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                when (val feedback = commandFeedback) {
                    is WearCommandFeedback.Sending -> {
                        item {
                            Text(
                                text = stringResource(R.string.wear_command_sending),
                                color = WearStatusPalette.TextSecondary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER),
                            )
                        }
                    }

                    is WearCommandFeedback.Sent -> {
                        item {
                            Text(
                                text = stringResource(R.string.wear_command_sent),
                                color = WearStatusPalette.Online,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(WearCompanionTestTags.COMMAND_FEEDBACK_BANNER),
                            )
                        }
                    }

                    is WearCommandFeedback.Failed -> {
                        item {
                            val errorText = when (feedback.result) {
                                WearCommandResult.NoConnectedPhone ->
                                    stringResource(R.string.wear_command_error_no_phone)

                                WearCommandResult.Sent,
                                is WearCommandResult.Failed,
                                -> stringResource(R.string.wear_command_error_failed)
                            }
                            Chip(
                                onClick = { dispatchCommand(feedback.command) },
                                colors = ChipDefaults.chipColors(
                                    backgroundColor = WearStatusPalette.Danger,
                                    contentColor = WearStatusPalette.TextPrimary,
                                    secondaryContentColor = WearStatusPalette.TextPrimary,
                                ),
                                label = {
                                    Text(
                                        text = errorText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                secondaryLabel = {
                                    Text(
                                        text = stringResource(R.string.wear_command_tap_to_retry),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(WearCompanionTestTags.COMMAND_RETRY_CHIP),
                            )
                        }
                    }

                    null -> Unit
                }

                if (norm.connected) {
                    item {
                        val voiceLabel = when {
                            !norm.voiceActive -> stringResource(R.string.wear_voice_off)
                            norm.voiceMuted -> stringResource(R.string.wear_voice_muted)
                            else -> stringResource(R.string.wear_voice_live)
                        }
                        val voiceSecondary = when {
                            inFlightCommand == WearCommand.ToggleVoiceMute ->
                                stringResource(R.string.wear_command_sending)

                            !norm.voiceActive -> null

                            norm.voiceMuted -> stringResource(R.string.wear_action_unmute)

                            else -> stringResource(R.string.wear_action_mute)
                        }
                        val voiceColors = when {
                            !norm.voiceActive -> ChipDefaults.secondaryChipColors()
                            norm.voiceMuted -> ChipDefaults.chipColors(backgroundColor = WearStatusPalette.VoiceMuted)
                            else -> ChipDefaults.chipColors(backgroundColor = WearStatusPalette.VoiceLive)
                        }
                        Chip(
                            onClick = { dispatchCommand(WearCommand.ToggleVoiceMute) },
                            enabled = norm.voiceActive && !isSending,
                            colors = voiceColors,
                            label = {
                                Text(
                                    text = voiceLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            secondaryLabel = voiceSecondary?.let { hint ->
                                {
                                    Text(
                                        text = hint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(WearCompanionTestTags.VOICE_MUTE_CHIP),
                        )
                    }

                    item {
                        val isAway = norm.presenceStatus == PresenceStatus.AWAY
                        val awayTarget = if (isAway) PresenceStatus.ONLINE else PresenceStatus.AWAY
                        val awayCommand = WearCommand.SetPresence(awayTarget)
                        val awaySecondary = if (inFlightCommand == awayCommand) {
                            stringResource(R.string.wear_command_sending)
                        } else {
                            null
                        }
                        Chip(
                            onClick = { dispatchCommand(awayCommand) },
                            enabled = !isSending,
                            colors = if (isAway) {
                                ChipDefaults.chipColors(
                                    backgroundColor = WearStatusPalette.Away,
                                    contentColor = WearStatusPalette.TextOnAmber,
                                    secondaryContentColor = WearStatusPalette.TextOnAmber,
                                )
                            } else {
                                ChipDefaults.secondaryChipColors()
                            },
                            label = {
                                Text(
                                    text = if (isAway) {
                                        stringResource(R.string.wear_action_online)
                                    } else {
                                        stringResource(R.string.wear_action_away)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            secondaryLabel = awaySecondary?.let { hint ->
                                {
                                    Text(
                                        text = hint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(WearCompanionTestTags.AWAY_CHIP),
                        )
                    }

                    item {
                        val isBusy = norm.presenceStatus == PresenceStatus.BUSY
                        val busyTarget = if (isBusy) PresenceStatus.ONLINE else PresenceStatus.BUSY
                        val busyCommand = WearCommand.SetPresence(busyTarget)
                        val busySecondary = if (inFlightCommand == busyCommand) {
                            stringResource(R.string.wear_command_sending)
                        } else {
                            null
                        }
                        Chip(
                            onClick = { dispatchCommand(busyCommand) },
                            enabled = !isSending,
                            colors = if (isBusy) {
                                ChipDefaults.chipColors(
                                    backgroundColor = WearStatusPalette.Busy,
                                    contentColor = WearStatusPalette.TextOnAmber,
                                    secondaryContentColor = WearStatusPalette.TextOnAmber,
                                )
                            } else {
                                ChipDefaults.secondaryChipColors()
                            },
                            label = {
                                Text(
                                    text = if (isBusy) {
                                        stringResource(R.string.wear_action_online)
                                    } else {
                                        stringResource(R.string.wear_action_busy)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            secondaryLabel = busySecondary?.let { hint ->
                                {
                                    Text(
                                        text = hint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(WearCompanionTestTags.BUSY_CHIP),
                        )
                    }

                    item {
                        val tpSecondary = if (inFlightCommand == WearCommand.TeleportHome) {
                            stringResource(R.string.wear_command_sending)
                        } else {
                            null
                        }
                        Chip(
                            onClick = { showTeleportConfirm = true },
                            enabled = !isSending,
                            colors = ChipDefaults.chipColors(backgroundColor = WearStatusPalette.Danger),
                            label = {
                                Text(
                                    text = stringResource(R.string.wear_action_teleport_home),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            secondaryLabel = tpSecondary?.let { hint ->
                                {
                                    Text(
                                        text = hint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(WearCompanionTestTags.TELEPORT_HOME_CHIP),
                        )
                    }
                } else {
                    item {
                        val syncSecondary = if (inFlightCommand == WearCommand.RequestSync) {
                            stringResource(R.string.wear_command_sending)
                        } else {
                            null
                        }
                        Chip(
                            onClick = { dispatchCommand(WearCommand.RequestSync) },
                            enabled = !isSending,
                            colors = ChipDefaults.primaryChipColors(),
                            label = {
                                Text(
                                    text = stringResource(R.string.wear_action_sync),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            secondaryLabel = syncSecondary?.let { hint ->
                                {
                                    Text(
                                        text = hint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(WearCompanionTestTags.SYNC_CHIP),
                        )
                    }
                }
            }

            Dialog(
                showDialog = showTeleportConfirm,
                onDismissRequest = { showTeleportConfirm = false },
            ) {
                Alert(
                    modifier = Modifier.testTag(WearCompanionTestTags.TELEPORT_CONFIRM_DIALOG),
                    title = {
                        Text(
                            text = stringResource(R.string.wear_teleport_confirm_title),
                            textAlign = TextAlign.Center,
                        )
                    },
                    message = {
                        Text(
                            text = stringResource(R.string.wear_teleport_confirm_body),
                            textAlign = TextAlign.Center,
                        )
                    },
                    content = {
                        item {
                            CompactChip(
                                onClick = {
                                    showTeleportConfirm = false
                                    dispatchCommand(WearCommand.TeleportHome)
                                },
                                colors = ChipDefaults.chipColors(backgroundColor = WearStatusPalette.Danger),
                                label = {
                                    Text(
                                        text = stringResource(R.string.wear_action_confirm_tp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(WearCompanionTestTags.TELEPORT_CONFIRM_YES),
                            )
                        }
                        item {
                            CompactChip(
                                onClick = { showTeleportConfirm = false },
                                colors = ChipDefaults.secondaryChipColors(),
                                label = {
                                    Text(
                                        text = stringResource(R.string.wear_action_cancel),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(WearCompanionTestTags.TELEPORT_CONFIRM_CANCEL),
                            )
                        }
                    },
                )
            }
        }
    }
}
