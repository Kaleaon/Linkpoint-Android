package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.tools.DanceBarInterval
import app.linkpoint.core.tools.DanceDeckState
import app.linkpoint.core.tools.DanceSyncParticipant
import app.linkpoint.core.tools.DanceSyncRole
import app.linkpoint.core.tools.SyncedGroupDanceState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.audio.BeatClockConfidence
import app.linkpoint.viewer.audio.BeatClockSnapshot
import app.linkpoint.viewer.audio.BeatClockSource
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.audioClickable
import java.util.UUID

/**
 * Active local-only 3D pose preview banner shown across both AO Slots and Dance Deck tabs
 * whenever a client-side preview animation is active on the self avatar.
 */
@Composable
internal fun AoLocalPreviewBanner(
    previewName: String,
    onStopPreview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val tokens = LocalLinkpointLook.current.densityTokens
    val primaryColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)

    ThemedSurface(
        shape = MaterialTheme.shapes.medium,
        containerColor = primaryColors.container,
        contentColor = primaryColors.content,
        useDefaultBorder = true,
        modifier = modifier
            .fillMaxWidth()
            .testTag("ao_local_preview_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = tokens.listSpacing, vertical = tokens.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.VisibilityOn,
                contentDescription = null,
                tint = primaryColors.content,
            )
            Text(
                text = stringResource(R.string.world_ao_preview_banner_text, previewName),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = primaryColors.content,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ThemedButton(
                onClick = onStopPreview,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("ao_stop_preview_button"),
            ) {
                Text(stringResource(R.string.world_ao_preview_stop_action))
            }
        }
    }
}

/**
 * Subtitle string for the Dance Deck tab showing live BPM and lock state.
 */
@Composable
internal fun resolveDanceDeckSubtitle(beatClock: BeatClockSnapshot): String = when {
    beatClock.source == BeatClockSource.MANUAL_TAP && beatClock.hasTempo ->
        stringResource(R.string.world_ao_dance_subtitle_manual, beatClock.roundedBpm)

    beatClock.hasTempo && beatClock.confidence == BeatClockConfidence.LOCKED ->
        stringResource(R.string.world_ao_dance_subtitle_locked, beatClock.roundedBpm)

    beatClock.hasTempo ->
        stringResource(R.string.world_ao_dance_subtitle_locked, beatClock.roundedBpm)

    else -> stringResource(R.string.world_ao_dance_subtitle_waiting)
}

/**
 * Beat-locked Dance Deck tab inside [WorldAoDrawer], presenting the live Beat Clock card,
 * Synced Group Dance card, and beat-quantized Dance Queue with local preview and live playback.
 */
@Composable
internal fun AoDanceDeckPane(
    beatClock: BeatClockSnapshot,
    danceDeck: DanceDeckState,
    syncedDance: SyncedGroupDanceState,
    activePreviewAnimId: UUID?,
    onTapTempo: () -> Unit,
    onClearManualTempo: () -> Unit,
    onSelectBarInterval: (DanceBarInterval) -> Unit,
    onTogglePlayback: () -> Unit,
    onStartSyncedGroup: () -> Unit,
    onOpenInviteNearby: () -> Unit,
    onAcceptSyncInvite: () -> Unit,
    onDeclineSyncInvite: () -> Unit,
    onLeaveSyncedGroup: () -> Unit,
    onAddDance: () -> Unit,
    onPlayDanceNow: (UUID) -> Unit,
    onTogglePreviewDance: (assetId: UUID, name: String) -> Unit,
    onMoveDance: (fromIndex: Int, toIndex: Int) -> Unit,
    onRemoveDance: (UUID) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val tokens = LocalLinkpointLook.current.densityTokens

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ao_dance_deck_pane"),
        verticalArrangement = Arrangement.spacedBy(tokens.listSpacing),
    ) {
        // 1. Live Beat Clock Card
        ThemedSurface(
            shape = MaterialTheme.shapes.medium,
            containerColor = cs.surfaceContainer,
            useDefaultBorder = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ao_dance_beat_clock_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(tokens.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
                    ) {
                        val bpmLabel = when {
                            beatClock.source == BeatClockSource.MANUAL_TAP && beatClock.hasTempo ->
                                stringResource(R.string.world_ao_dance_bpm_manual, beatClock.roundedBpm)

                            beatClock.hasTempo ->
                                stringResource(R.string.world_ao_dance_bpm_parcel_stream, beatClock.roundedBpm)

                            else -> stringResource(R.string.world_ao_dance_bpm_waiting)
                        }
                        Text(
                            text = bpmLabel,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("ao_dance_bpm_label"),
                        )
                        // 4-beat horizontal pulse bar
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ao_dance_beat_bar"),
                        ) {
                            val activeBeat = if (beatClock.beatCount > 0L) beatClock.beatInBar else -1
                            for (slot in 0 until 4) {
                                val isLit = slot == activeBeat
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(6.dp)
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .background(if (isLit) cs.primary else cs.surfaceContainerHighest),
                                )
                            }
                        }
                    }
                    ThemedButton(
                        onClick = onTapTempo,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("ao_dance_tap_tempo_button"),
                    ) {
                        Text(stringResource(R.string.world_ao_dance_tap_tempo))
                    }
                }

                // Transport + Manual/Auto tempo controls
                ThemedFlowActionRow(horizontalSpacing = tokens.compactSpacing) {
                    val transportLabel = when {
                        !danceDeck.isPlaying -> stringResource(R.string.world_ao_dance_play)
                        danceDeck.isPaused -> stringResource(R.string.world_ao_dance_resume)
                        else -> stringResource(R.string.world_ao_dance_pause)
                    }
                    ThemedButton(
                        onClick = onTogglePlayback,
                        variant = if (danceDeck.isActivelyTrackingBeats) {
                            ThemedButtonVariant.TONAL
                        } else {
                            ThemedButtonVariant.PRIMARY
                        },
                        checked = danceDeck.isPlaying,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("ao_dance_play_pause_button"),
                    ) {
                        Text(transportLabel)
                    }
                    if (beatClock.source == BeatClockSource.MANUAL_TAP) {
                        ThemedChip(
                            selected = false,
                            onClick = onClearManualTempo,
                            label = { Text(stringResource(R.string.world_ao_dance_auto_tempo)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ao_dance_auto_tempo_chip"),
                        )
                    }
                }

                // Selectable Beat Interval Chips (4, 8, 16, 32 Beats)
                ThemedFlowActionRow(horizontalSpacing = tokens.compactSpacing) {
                    for (interval in DanceBarInterval.entries) {
                        ThemedChip(
                            selected = danceDeck.barInterval == interval,
                            onClick = { onSelectBarInterval(interval) },
                            label = {
                                Text(
                                    pluralStringResource(
                                        R.plurals.world_ao_dance_beats_chip,
                                        interval.beats,
                                        interval.beats,
                                    ),
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ao_dance_interval_${interval.beats}"),
                        )
                    }
                }
            }
        }

        // 2. Synced Group Dance Card
        ThemedSurface(
            shape = MaterialTheme.shapes.medium,
            containerColor = cs.surfaceContainer,
            useDefaultBorder = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ao_dance_sync_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.world_ao_dance_sync_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )
                        val syncSubtitle = when {
                            syncedDance.isActive -> pluralStringResource(
                                R.plurals.world_ao_dance_sync_status,
                                syncedDance.participants.size,
                                syncedDance.participants.size,
                                syncedDance.nextSwitchBar,
                            )

                            syncedDance.fallbackToSoloNotice ->
                                stringResource(R.string.world_ao_dance_sync_fallback_solo)

                            else -> stringResource(R.string.world_ao_dance_sync_idle_summary)
                        }
                        Text(
                            text = syncSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("ao_dance_sync_subtitle"),
                        )
                    }
                    if (syncedDance.isActive) {
                        ThemedButton(
                            onClick = onLeaveSyncedGroup,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ao_dance_leave_sync_button"),
                        ) {
                            Text(stringResource(R.string.world_ao_dance_sync_leave))
                        }
                    } else {
                        ThemedButton(
                            onClick = onStartSyncedGroup,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ao_dance_start_sync_button"),
                        ) {
                            Text(stringResource(R.string.world_ao_dance_sync_start))
                        }
                    }
                }

                // Opt-in pending invite banner
                val pendingInvite = syncedDance.pendingInvite
                if (pendingInvite != null && !syncedDance.isActive) {
                    ThemedSurface(
                        shape = MaterialTheme.shapes.small,
                        containerColor = cs.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ao_dance_pending_invite"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(tokens.compactSpacing),
                            verticalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.world_ao_dance_sync_invite_received,
                                    pendingInvite.hostName,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurface,
                            )
                            ThemedFlowActionRow(horizontalSpacing = tokens.compactSpacing) {
                                ThemedButton(
                                    onClick = onAcceptSyncInvite,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("ao_dance_accept_invite_button"),
                                ) {
                                    Text(stringResource(R.string.world_ao_dance_sync_join))
                                }
                                ThemedButton(
                                    onClick = onDeclineSyncInvite,
                                    variant = ThemedButtonVariant.TEXT,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("ao_dance_decline_invite_button"),
                                ) {
                                    Text(stringResource(R.string.world_ao_dance_sync_decline))
                                }
                            }
                        }
                    }
                }

                // Participant chips + Invite Nearby action for host
                if (syncedDance.isActive) {
                    ThemedFlowActionRow(horizontalSpacing = tokens.compactSpacing) {
                        for (participant in syncedDance.participants) {
                            DanceSyncParticipantPill(participant = participant)
                        }
                        if (syncedDance.role == DanceSyncRole.HOST) {
                            ThemedHudChip(
                                label = stringResource(R.string.world_ao_dance_sync_invite_nearby),
                                icon = LinkpointIcons.Avatar.NearbyGroup,
                                onClick = onOpenInviteNearby,
                                modifier = Modifier.testTag("ao_dance_invite_nearby_button"),
                            )
                        }
                    }
                }
            }
        }

        // 3. Dance Queue Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.world_ao_dance_queue_header, danceDeck.queue.size),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ThemedHudChip(
                label = stringResource(R.string.world_ao_dance_add_chip),
                icon = LinkpointIcons.Action.Add,
                onClick = onAddDance,
                modifier = Modifier.testTag("ao_dance_add_button"),
            )
        }

        // 4. Dance Queue Rows
        if (danceDeck.queue.isEmpty()) {
            Text(
                text = stringResource(R.string.world_ao_dance_queue_empty),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .padding(vertical = tokens.microSpacing)
                    .testTag("ao_dance_queue_empty"),
            )
        } else {
            val playingColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(tokens.microSpacing),
            ) {
                danceDeck.queue.forEachIndexed { index, dance ->
                    val isPlaying = danceDeck.activePlayingAssetId == dance.assetId
                    val isPreviewing = activePreviewAnimId == dance.assetId
                    ThemedSurface(
                        shape = MaterialTheme.shapes.small,
                        containerColor = if (isPlaying) playingColors.container else cs.surfaceContainerLow,
                        contentColor = if (isPlaying) playingColors.content else cs.onSurface,
                        useDefaultBorder = isPlaying || isPreviewing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ao_dance_row_${dance.assetId}"),
                    ) {
                        AdaptiveCompactEntityHeader(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .audioClickable(
                                    role = Role.Button,
                                    onClickLabel = stringResource(R.string.world_ao_play_anim_cd, dance.name),
                                ) { onPlayDanceNow(dance.assetId) }
                                .padding(start = tokens.listSpacing, end = 2.dp, top = 4.dp, bottom = 4.dp)
                                .testTag("ao_dance_play_${dance.assetId}"),
                            horizontalSpacing = tokens.compactSpacing,
                            verticalSpacing = 2.dp,
                            leading = {
                                Icon(
                                    imageVector = LinkpointIcons.Media.Play,
                                    contentDescription = null,
                                    tint = if (isPlaying) playingColors.content else cs.onSurfaceVariant,
                                )
                            },
                            title = {
                                Text(
                                    text = dance.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ao_dance_title_${dance.assetId}"),
                                )
                                val statusLabel = when {
                                    isPlaying -> stringResource(R.string.world_world_ao_playing_now)
                                    isPreviewing -> stringResource(R.string.world_ao_dance_status_previewing)
                                    else -> stringResource(R.string.world_ao_dance_status_queued)
                                }
                                val statusColor = when {
                                    isPlaying -> playingColors.content
                                    isPreviewing -> cs.tertiary
                                    else -> cs.onSurfaceVariant
                                }
                                Text(
                                    text = statusLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = statusColor,
                                )
                            },
                            trailing = {
                                ThemedIconButton(
                                    onClick = { onTogglePreviewDance(dance.assetId, dance.name) },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("ao_dance_preview_${dance.assetId}"),
                                ) {
                                    Icon(
                                        imageVector = if (isPreviewing) {
                                            LinkpointIcons.Action.VisibilityOff
                                        } else {
                                            LinkpointIcons.Action.VisibilityOn
                                        },
                                        contentDescription = if (isPreviewing) {
                                            stringResource(R.string.world_ao_stop_preview_anim_cd, dance.name)
                                        } else {
                                            stringResource(R.string.world_ao_preview_anim_cd, dance.name)
                                        },
                                        tint = if (isPreviewing) cs.primary else cs.onSurfaceVariant,
                                    )
                                }
                                if (danceDeck.queue.size > 1) {
                                    ThemedIconButton(
                                        onClick = { onMoveDance(index, index - 1) },
                                        enabled = index > 0,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("ao_dance_move_up_${dance.assetId}"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Nav.ChevronUp,
                                            contentDescription = stringResource(R.string.world_ao_move_up_cd, dance.name),
                                        )
                                    }
                                    ThemedIconButton(
                                        onClick = { onMoveDance(index, index + 1) },
                                        enabled = index < danceDeck.queue.lastIndex,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("ao_dance_move_down_${dance.assetId}"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Nav.ChevronDown,
                                            contentDescription = stringResource(R.string.world_ao_move_down_cd, dance.name),
                                        )
                                    }
                                }
                                ThemedIconButton(
                                    onClick = { onRemoveDance(dance.assetId) },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("ao_dance_remove_${dance.assetId}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = stringResource(R.string.world_ao_dance_remove_cd, dance.name),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DanceSyncParticipantPill(participant: DanceSyncParticipant) {
    val cs = MaterialTheme.colorScheme
    val initial = participant.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "—"
    ThemedSurface(
        shape = MaterialTheme.shapes.small,
        containerColor = cs.surfaceContainerHigh,
        useDefaultBorder = true,
        modifier = Modifier.testTag("ao_dance_participant_${participant.agentId}"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(20.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(if (participant.isHost) cs.primaryContainer else cs.secondaryContainer),
            ) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (participant.isHost) cs.onPrimaryContainer else cs.onSecondaryContainer,
                )
            }
            Text(
                text = participant.displayName,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Dialog listing nearby residents in the current parcel to invite into the Synced Group Dance session.
 */
@Composable
internal fun DanceSyncInviteNearbyDialog(
    nearbyAvatars: List<NearbyAvatar>,
    selfId: UUID?,
    alreadyJoinedIds: Set<UUID>,
    onInvite: (peerId: UUID, peerName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val candidates = nearbyAvatars.filter { avatar ->
        avatar.id != selfId && avatar.id !in alreadyJoinedIds
    }
    ThemedDialog(
        title = stringResource(R.string.world_ao_dance_sync_invite_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("ao_dance_invite_dialog"),
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.world_world_ao_done))
            }
        },
    ) {
        if (candidates.isEmpty()) {
            Text(
                text = stringResource(R.string.world_ao_dance_sync_no_nearby),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                for (avatar in candidates.take(40)) {
                    val displayName = avatar.name?.takeIf { it.isNotBlank() } ?: "—"
                    SafeListItem(
                        headlineContent = {
                            Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        modifier = Modifier
                            .audioClickable(role = Role.Button) {
                                onInvite(avatar.id, displayName)
                                onDismiss()
                            }
                            .testTag("ao_dance_invite_peer_${avatar.id}"),
                    )
                }
            }
        }
    }
}
