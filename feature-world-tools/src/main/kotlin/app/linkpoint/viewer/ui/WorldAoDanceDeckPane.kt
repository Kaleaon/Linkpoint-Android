package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import app.linkpoint.viewer.RlvaPrivacyPolicy
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.audio.BeatClockConfidence
import app.linkpoint.viewer.audio.BeatClockSnapshot
import app.linkpoint.viewer.audio.BeatClockSource
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSingleSelectChipGroup
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.rememberBevelRaised
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.usesFlatThemedAccordionBody
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Active local-only 3D pose preview banner shown across both AO Slots and Dance Deck tabs
 * whenever a client-side preview animation is active on the self avatar.
 */
@Composable
fun AoLocalPreviewBanner(
    previewName: String,
    onStopPreview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedInlineStatusBanner(
        message = stringResource(FeatureWorldToolsR.string.world_ao_preview_banner_text, previewName),
        tone = StatusBadgeTone.PRIMARY,
        icon = LinkpointIcons.Action.VisibilityOn,
        liveRegionMode = null,
        modifier = modifier.testTag("ao_local_preview_banner"),
        trailingAction = {
            ThemedButton(
                onClick = onStopPreview,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("ao_stop_preview_button"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_ao_preview_stop_action))
            }
        },
    )
}

/**
 * Subtitle string for the Dance Deck tab showing live BPM and lock state.
 */
@Composable
fun resolveDanceDeckSubtitle(beatClock: BeatClockSnapshot): String = when {
    beatClock.source == BeatClockSource.MANUAL_TAP && beatClock.hasTempo ->
        stringResource(FeatureWorldToolsR.string.world_ao_dance_subtitle_manual, beatClock.roundedBpm)

    beatClock.hasTempo && beatClock.confidence == BeatClockConfidence.LOCKED ->
        stringResource(FeatureWorldToolsR.string.world_ao_dance_subtitle_locked, beatClock.roundedBpm)

    beatClock.hasTempo ->
        stringResource(FeatureWorldToolsR.string.world_ao_dance_subtitle_locked, beatClock.roundedBpm)

    else -> stringResource(FeatureWorldToolsR.string.world_ao_dance_subtitle_waiting)
}

/**
 * Beat-locked Dance Deck tab inside [WorldAoDrawer], presenting the live Beat Clock card,
 * Synced Group Dance card, and beat-quantized Dance Queue with local preview and live playback.
 */
@Composable
fun AoDanceDeckPane(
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
    val look = LocalLinkpointLook.current
    val tokens = look.densityTokens

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ao_dance_deck_pane"),
        verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
    ) {
        // 1. Live Beat Clock Card
        ThemedCard(
            containerColor = cs.surfaceContainer,
            useDefaultBorder = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ao_dance_beat_clock_card"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth(),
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
                                stringResource(FeatureWorldToolsR.string.world_ao_dance_bpm_manual, beatClock.roundedBpm)

                            beatClock.hasTempo ->
                                stringResource(FeatureWorldToolsR.string.world_ao_dance_bpm_parcel_stream, beatClock.roundedBpm)

                            else -> stringResource(FeatureWorldToolsR.string.world_ao_dance_bpm_waiting)
                        }
                        Text(
                            text = bpmLabel,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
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
                                        .clip(LocalLinkpointLook.current.badgeShape)
                                        .background(if (isLit) contentCs.primary else contentCs.surfaceContainerHighest),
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
                        Text(stringResource(FeatureWorldToolsR.string.world_ao_dance_tap_tempo))
                    }
                }

                // Transport + Manual/Auto tempo controls
                ThemedFlowActionRow(horizontalSpacing = tokens.compactSpacing) {
                    val transportLabel = when {
                        !danceDeck.isPlaying -> stringResource(FeatureWorldToolsR.string.world_ao_dance_play)
                        danceDeck.isPaused -> stringResource(FeatureWorldToolsR.string.world_ao_dance_resume)
                        else -> stringResource(FeatureWorldToolsR.string.world_ao_dance_pause)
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
                        ThemedActionChip(
                            onClick = onClearManualTempo,
                            label = { Text(stringResource(FeatureWorldToolsR.string.world_ao_dance_auto_tempo)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ao_dance_auto_tempo_chip"),
                        )
                    }
                }

                // Selectable Beat Interval Chips (4, 8, 16, 32 Beats)
                ThemedSingleSelectChipGroup(
                    options = DanceBarInterval.entries,
                    isSelected = { danceDeck.barInterval == it },
                    onSelect = onSelectBarInterval,
                    optionLabel = { interval ->
                        Text(
                            pluralStringResource(
                                FeatureWorldToolsR.plurals.world_ao_dance_beats_chip,
                                interval.beats,
                                interval.beats,
                            ),
                        )
                    },
                    optionModifier = { interval ->
                        Modifier.testTag("ao_dance_interval_${interval.beats}")
                    },
                    horizontalSpacing = tokens.compactSpacing,
                )
            }
        }

        // 2. Synced Group Dance Accordion (collapsed by default)
        val syncSubtitle = when {
            syncedDance.isActive -> pluralStringResource(
                FeatureWorldToolsR.plurals.world_ao_dance_sync_status,
                syncedDance.participants.size,
                syncedDance.participants.size,
                syncedDance.nextSwitchBar,
            )

            syncedDance.fallbackToSoloNotice ->
                stringResource(FeatureWorldToolsR.string.world_ao_dance_sync_fallback_solo)

            else -> stringResource(FeatureWorldToolsR.string.world_ao_dance_sync_idle_summary)
        }
        var syncExpanded by rememberSaveable {
            mutableStateOf(isWorldAoSectionDefaultExpanded(WorldAoSectionIds.DANCE_SYNCED_GROUP))
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_ao_dance_sync_title),
            expanded = syncExpanded,
            onToggle = { syncExpanded = !syncExpanded },
            modifier = Modifier.testTag("ao_dance_sync_accordion_header"),
            containerModifier = Modifier.testTag("ao_dance_sync_card"),
            count = if (syncedDance.isActive) syncedDance.participants.size else null,
            hasActiveOverride = syncedDance.isActive || syncedDance.pendingInvite != null,
            activeBadgeTestTag = "ao_dance_sync_accordion_override_badge",
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = syncSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = frostedCs.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ao_dance_sync_subtitle"),
                    )
                    if (syncedDance.isActive) {
                        ThemedButton(
                            onClick = onLeaveSyncedGroup,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ao_dance_leave_sync_button"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.world_ao_dance_sync_leave))
                        }
                    } else {
                        ThemedButton(
                            onClick = onStartSyncedGroup,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("ao_dance_start_sync_button"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.world_ao_dance_sync_start))
                        }
                    }
                }

                // Opt-in pending invite banner
                val pendingInvite = syncedDance.pendingInvite
                if (pendingInvite != null && !syncedDance.isActive) {
                    ThemedAccordionBodyContainer(
                        shape = LocalLinkpointLook.current.tileShape,
                        containerColor = frostedCs.surfaceContainerHigh,
                        boxedContentPadding = PaddingValues(tokens.compactSpacing),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ao_dance_pending_invite"),
                    ) { contentPadding ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(contentPadding),
                            verticalArrangement = Arrangement.spacedBy(tokens.compactSpacing),
                        ) {
                            Text(
                                text = stringResource(
                                    FeatureWorldToolsR.string.world_ao_dance_sync_invite_received,
                                    pendingInvite.hostName,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = frostedCs.onSurface,
                            )
                            ThemedFlowActionRow(horizontalSpacing = tokens.compactSpacing) {
                                ThemedButton(
                                    onClick = onAcceptSyncInvite,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("ao_dance_accept_invite_button"),
                                ) {
                                    Text(stringResource(FeatureWorldToolsR.string.world_ao_dance_sync_join))
                                }
                                ThemedButton(
                                    onClick = onDeclineSyncInvite,
                                    variant = ThemedButtonVariant.TEXT,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("ao_dance_decline_invite_button"),
                                ) {
                                    Text(stringResource(FeatureWorldToolsR.string.world_ao_dance_sync_decline))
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
                            ThemedChip(
                                label = stringResource(FeatureWorldToolsR.string.world_ao_dance_sync_invite_nearby),
                                icon = LinkpointIcons.Avatar.NearbyGroup,
                                onClick = onOpenInviteNearby,
                                modifier = Modifier.testTag("ao_dance_invite_nearby_button"),
                            )
                        }
                    }
                }
            }
        }

        // 3. Dance Queue Accordion (collapsed by default)
        var queueExpanded by rememberSaveable {
            mutableStateOf(isWorldAoSectionDefaultExpanded(WorldAoSectionIds.DANCE_QUEUE_DETAILS))
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_ao_dance_queue_header, danceDeck.queue.size),
            expanded = queueExpanded,
            onToggle = { queueExpanded = !queueExpanded },
            modifier = Modifier.testTag("ao_dance_queue_accordion_header"),
            containerModifier = Modifier.testTag("ao_dance_queue_accordion"),
            count = danceDeck.queue.size,
            hasActiveOverride = danceDeck.queue.isNotEmpty(),
            activeBadgeTestTag = "ao_dance_queue_accordion_override_badge",
        ) {
            ThemedFlowActionRow(horizontalSpacing = tokens.compactSpacing) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.world_ao_dance_add_chip),
                    icon = LinkpointIcons.Action.Add,
                    onClick = onAddDance,
                    modifier = Modifier.testTag("ao_dance_add_button"),
                )
            }

            // 4. Dance Queue Rows
            if (danceDeck.queue.isEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_ao_dance_queue_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = tokens.microSpacing)
                        .testTag("ao_dance_queue_empty"),
                )
            } else {
                val playingColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                val isFlatAccordionBody = usesFlatThemedAccordionBody(LocalLinkpointLook.current)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(tokens.microSpacing),
                ) {
                    danceDeck.queue.forEachIndexed { index, dance ->
                        val isPlaying = danceDeck.activePlayingAssetId == dance.assetId
                        val isPreviewing = activePreviewAnimId == dance.assetId
                        val look = LocalLinkpointLook.current
                        val rowInteractionSource = remember(dance.assetId) { MutableInteractionSource() }
                        val rowBevelRaised = rememberBevelRaised(
                            look = look,
                            interactionSource = rowInteractionSource,
                            selectedOrActive = isPlaying,
                        )
                        ThemedAccordionBodyContainer(
                            shape = look.tileShape,
                            containerColor = if (isPlaying) playingColors.container else cs.surfaceContainerLow,
                            contentColor = if (isPlaying) playingColors.content else cs.onSurface,
                            borderColor = when {
                                isPlaying -> cs.primary
                                isPreviewing -> cs.tertiary
                                else -> null
                            },
                            bevelRaised = rowBevelRaised,
                            boxedContentPadding = PaddingValues(
                                start = tokens.listSpacing,
                                end = 2.dp,
                                top = LocalLinkpointDensity.current.microSpacing,
                                bottom = LocalLinkpointDensity.current.microSpacing,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ao_dance_row_${dance.assetId}"),
                        ) { contentPadding ->
                            val innerCs = MaterialTheme.colorScheme
                            val playingContentColor = if (isFlatAccordionBody) innerCs.primary else playingColors.content
                            AdaptiveCompactEntityHeader(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .themedAudioClickable(
                                        drawBorder = false,
                                        role = Role.Button,
                                        interactionSource = rowInteractionSource,
                                        onClickLabel = stringResource(FeatureWorldToolsR.string.world_ao_play_anim_cd, dance.name),
                                    ) { onPlayDanceNow(dance.assetId) }
                                    .padding(contentPadding)
                                    .testTag("ao_dance_play_${dance.assetId}"),
                                horizontalSpacing = tokens.compactSpacing,
                                verticalSpacing = 2.dp,
                                leading = {
                                    Icon(
                                        imageVector = LinkpointIcons.Media.Play,
                                        contentDescription = null,
                                        tint = if (isPlaying) playingContentColor else innerCs.onSurfaceVariant,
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
                                        isPlaying -> stringResource(FeatureWorldToolsR.string.world_world_ao_playing_now)
                                        isPreviewing -> stringResource(FeatureWorldToolsR.string.world_ao_dance_status_previewing)
                                        else -> stringResource(FeatureWorldToolsR.string.world_ao_dance_status_queued)
                                    }
                                    val statusColor = when {
                                        isPlaying -> playingContentColor
                                        isPreviewing -> innerCs.tertiary
                                        else -> innerCs.onSurfaceVariant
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
                                                stringResource(FeatureWorldToolsR.string.world_ao_stop_preview_anim_cd, dance.name)
                                            } else {
                                                stringResource(FeatureWorldToolsR.string.world_ao_preview_anim_cd, dance.name)
                                            },
                                            tint = if (isPreviewing) innerCs.primary else innerCs.onSurfaceVariant,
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
                                                contentDescription = stringResource(FeatureWorldToolsR.string.world_ao_move_up_cd, dance.name),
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
                                                contentDescription = stringResource(FeatureWorldToolsR.string.world_ao_move_down_cd, dance.name),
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
                                            contentDescription = stringResource(FeatureWorldToolsR.string.world_ao_dance_remove_cd, dance.name),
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
}

@Composable
private fun DanceSyncParticipantPill(participant: DanceSyncParticipant) {
    val cs = MaterialTheme.colorScheme
    val initial = participant.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "—"
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerHigh,
        useDefaultBorder = true,
        modifier = Modifier.testTag("ao_dance_participant_${participant.agentId}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.padding(horizontal = LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            ThemedInitialsBadge(
                text = initial,
                baseSize = 20.dp,
                containerColor = if (participant.isHost) contentCs.primaryContainer else contentCs.secondaryContainer,
                contentColor = if (participant.isHost) contentCs.onPrimaryContainer else contentCs.onSecondaryContainer,
                textStyle = MaterialTheme.typography.labelSmall,
            )
            Text(
                text = participant.displayName,
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurface,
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
fun DanceSyncInviteNearbyDialog(
    nearbyAvatars: List<NearbyAvatar>,
    selfId: UUID?,
    alreadyJoinedIds: Set<UUID>,
    onInvite: (peerId: UUID, peerName: String) -> Unit,
    onDismiss: () -> Unit,
    canShowNames: Boolean = true,
) {
    val candidates = nearbyAvatars.filter { avatar ->
        avatar.id != selfId && avatar.id !in alreadyJoinedIds
    }
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.world_ao_dance_sync_invite_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("ao_dance_invite_dialog"),
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_world_ao_done")))
            }
        },
    ) {
        if (candidates.isEmpty()) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_ao_dance_sync_no_nearby),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .compactChromeAdaptiveVerticalScroll(columnScope = this),
            ) {
                for (avatar in candidates.take(40)) {
                    val rawName = avatar.name?.takeIf { it.isNotBlank() } ?: "—"
                    val displayName = RlvaPrivacyRedactor.redactResidentName(
                        rawName = rawName,
                        policy = RlvaPrivacyPolicy(canShowNames = canShowNames),
                    )
                    SafeListItem(
                        headlineContent = {
                            Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        modifier = Modifier.testTag("ao_dance_invite_peer_${avatar.id}"),
                        role = Role.Button,
                        onClick = {
                            onInvite(avatar.id, displayName)
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}
