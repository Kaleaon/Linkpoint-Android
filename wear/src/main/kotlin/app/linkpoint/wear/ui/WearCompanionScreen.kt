package app.linkpoint.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.AutoCenteringParams
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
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

object WearCompanionTestTags {
    const val CONTROLS_LIST = "wear_controls_list"
    const val REGION_CARD = "wear_region_card"
    const val STATUS_BADGE = "wear_status_badge"
    const val VOICE_MUTE_CHIP = "wear_voice_mute_chip"
    const val AWAY_CHIP = "wear_away_chip"
    const val BUSY_CHIP = "wear_busy_chip"
    const val TELEPORT_HOME_CHIP = "wear_teleport_home_chip"
    const val SYNC_CHIP = "wear_sync_chip"
    const val TELEPORT_CONFIRM_DIALOG = "wear_teleport_confirm_dialog"
    const val TELEPORT_CONFIRM_YES = "wear_teleport_confirm_yes"
    const val TELEPORT_CONFIRM_CANCEL = "wear_teleport_confirm_cancel"
}

private val WearColorOnline = Color(0xFF2E7D32)
private val WearColorAway = Color(0xFF9A5800)
private val WearColorOffline = Color(0xFF454E5E)
private val WearColorVoiceLive = Color(0xFF238650)
private val WearColorVoiceMuted = Color(0xFF5A6577)
private val WearColorDanger = Color(0xFFB71C1C)

/**
 * Wear Compose quick-controls companion screen supporting both round and square watch viewports.
 *
 * Displays current region summary, online friends & unread IM counts, Voice Mute toggle,
 * Away/Busy presence controls, and Teleport Home guarded by an explicit confirmation dialog.
 */
@Composable
fun WearCompanionScreen(
    snapshot: WearPresenceSnapshot,
    onCommand: (WearCommand) -> Unit,
    modifier: Modifier = Modifier,
) {
    val norm = snapshot.normalized()
    val listState = rememberScalingLazyListState()
    var showTeleportConfirm by remember { mutableStateOf(false) }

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
                    val statusColor = when {
                        !norm.connected -> WearColorOffline
                        norm.isAway -> WearColorAway
                        else -> WearColorOnline
                    }
                    val regionTitle = if (norm.connected) {
                        norm.regionName ?: stringResource(R.string.wear_region_unknown)
                    } else {
                        stringResource(R.string.wear_presence_offline)
                    }

                    TitleCard(
                        onClick = { onCommand(WearCommand.RequestSync) },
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

                if (norm.connected) {
                    item {
                        val voiceLabel = when {
                            !norm.voiceActive -> stringResource(R.string.wear_voice_off)
                            norm.voiceMuted -> stringResource(R.string.wear_voice_muted)
                            else -> stringResource(R.string.wear_voice_live)
                        }
                        val voiceSecondary = when {
                            !norm.voiceActive -> null
                            norm.voiceMuted -> stringResource(R.string.wear_action_unmute)
                            else -> stringResource(R.string.wear_action_mute)
                        }
                        val voiceColors = when {
                            !norm.voiceActive -> ChipDefaults.secondaryChipColors()
                            norm.voiceMuted -> ChipDefaults.chipColors(backgroundColor = WearColorVoiceMuted)
                            else -> ChipDefaults.chipColors(backgroundColor = WearColorVoiceLive)
                        }
                        Chip(
                            onClick = { onCommand(WearCommand.ToggleVoiceMute) },
                            enabled = norm.voiceActive,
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
                        Chip(
                            onClick = { onCommand(WearCommand.SetPresence(awayTarget)) },
                            colors = if (isAway) {
                                ChipDefaults.chipColors(backgroundColor = WearColorAway)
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(WearCompanionTestTags.AWAY_CHIP),
                        )
                    }

                    item {
                        val isBusy = norm.presenceStatus == PresenceStatus.BUSY
                        val busyTarget = if (isBusy) PresenceStatus.ONLINE else PresenceStatus.BUSY
                        Chip(
                            onClick = { onCommand(WearCommand.SetPresence(busyTarget)) },
                            colors = if (isBusy) {
                                ChipDefaults.chipColors(backgroundColor = WearColorAway)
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(WearCompanionTestTags.BUSY_CHIP),
                        )
                    }

                    item {
                        Chip(
                            onClick = { showTeleportConfirm = true },
                            colors = ChipDefaults.chipColors(backgroundColor = WearColorDanger),
                            label = {
                                Text(
                                    text = stringResource(R.string.wear_action_teleport_home),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(WearCompanionTestTags.TELEPORT_HOME_CHIP),
                        )
                    }
                } else {
                    item {
                        Chip(
                            onClick = { onCommand(WearCommand.RequestSync) },
                            colors = ChipDefaults.primaryChipColors(),
                            label = {
                                Text(
                                    text = stringResource(R.string.wear_action_sync),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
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
                    content = {
                        item {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.wear_teleport_confirm_body),
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Button(
                                        onClick = { showTeleportConfirm = false },
                                        colors = ButtonDefaults.secondaryButtonColors(),
                                        modifier = Modifier.testTag(WearCompanionTestTags.TELEPORT_CONFIRM_CANCEL),
                                    ) {
                                        Text(text = stringResource(R.string.wear_action_cancel))
                                    }
                                    Button(
                                        onClick = {
                                            showTeleportConfirm = false
                                            onCommand(WearCommand.TeleportHome)
                                        },
                                        colors = ButtonDefaults.buttonColors(backgroundColor = WearColorDanger),
                                        modifier = Modifier.testTag(WearCompanionTestTags.TELEPORT_CONFIRM_YES),
                                    ) {
                                        Text(text = stringResource(R.string.wear_action_confirm_tp))
                                    }
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}
