package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

fun resolveVoiceParticipantDisplayName(
    agentId: UUID,
    rawName: String?,
    selfId: UUID?,
    hideNames: Boolean,
    anonymousResidentLabel: String,
): String {
    val fallback = rawName?.trim()?.takeIf { it.isNotEmpty() } ?: agentId.toString().take(8)
    return if (hideNames && agentId != selfId) {
        anonymousResidentLabel
    } else {
        fallback
    }
}

@Composable
fun ParticipantMixerRow(
    participant: VoiceParticipant,
    displayName: String,
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    canModerate: Boolean = false,
    moderationBusy: Boolean = false,
    onModeratorToggleMute: ((Boolean) -> Unit)? = null,
    hideNames: Boolean = LocalDisplayPrivacyPolicy.current.hideNames,
    isSelf: Boolean = false,
    isFriend: Boolean = false,
    isBlocked: Boolean = false,
    canBlock: Boolean = !isSelf,
    isConnected: Boolean = true,
    onOpenProfile: (() -> Unit)? = null,
    onSendIm: (() -> Unit)? = null,
    onAddFriend: (() -> Unit)? = null,
    onToggleBlock: ((Boolean) -> Unit)? = null,
) {
    val anonymousResidentLabel = stringResource(ViewerResourceBridge.stringResByName("system_dialog_anonymous_resident", "A resident"))
    val effectiveDisplayName = if (hideNames && !isSelf) anonymousResidentLabel else displayName
    val performUiAudio = rememberUiAudioPerformer()
    var muted by remember(participant.agentId, participant.muted) { mutableStateOf(participant.muted) }
    val cs = MaterialTheme.colorScheme
    val initials = remember(effectiveDisplayName) {
        val parts = effectiveDisplayName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        when {
            parts.size >= 2 -> "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> "?"
        }
    }
    val levelDesc = stringResource(FeatureSocialR.string.social_voice_speaker_audio_level_cd, effectiveDisplayName)
    val muteDesc = if (muted) {
        stringResource(FeatureSocialR.string.social_voice_speaker_unmute_cd, effectiveDisplayName)
    } else {
        stringResource(FeatureSocialR.string.social_voice_speaker_mute_cd, effectiveDisplayName)
    }
    val volumeLabel = stringResource(FeatureSocialR.string.social_voice_speaker_volume_label, effectiveDisplayName)

    val participantState = when {
        muted -> stringResource(FeatureSocialR.string.social_voice_badge_muted)
        participant.speaking -> stringResource(FeatureSocialR.string.social_voice_badge_speaking)
        else -> stringResource(FeatureSocialR.string.social_voice_badge_silent)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        shape = LocalLinkpointLook.current.tileShape,
        borderColor = if (participant.speaking) cs.primary else null,
        modifier = modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            val densityTokens = LocalLinkpointLook.current.densityTokens
            val fontScale = currentEffectiveFontScale()
            val hasModerationAction = canModerate && onModeratorToggleMute != null
            val openProfileLabel = stringResource(FeatureSocialR.string.social_chat_open_profile)
            val sendImLabel = stringResource(FeatureSocialR.string.social_voice_speaker_action_im)
            val addFriendLabel = stringResource(FeatureSocialR.string.social_voice_speaker_action_add_friend)
            val blockLabel = stringResource(
                if (isBlocked) {
                    FeatureSocialR.string.social_chat_unblock_resident
                } else {
                    FeatureSocialR.string.social_chat_block_resident
                },
            )
            val moreActionsCd = stringResource(
                FeatureSocialR.string.social_voice_speaker_more_actions_cd,
                effectiveDisplayName,
            )
            val residentMenuActions = buildList {
                if (onOpenProfile != null) {
                    add(
                        OverflowMenuAction(
                            label = openProfileLabel,
                            icon = LinkpointIcons.Avatar.Profile,
                            testTag = personIdTestTag("voice_speaker_profile", participant.agentId),
                            onClick = onOpenProfile,
                        ),
                    )
                }
                if (!isSelf && onSendIm != null) {
                    add(
                        OverflowMenuAction(
                            label = sendImLabel,
                            icon = LinkpointIcons.Comms.ChatThread,
                            testTag = personIdTestTag("voice_speaker_im", participant.agentId),
                            onClick = onSendIm,
                        ),
                    )
                }
                if (!isSelf && !isFriend && onAddFriend != null) {
                    add(
                        OverflowMenuAction(
                            label = addFriendLabel,
                            icon = LinkpointIcons.Avatar.AddFriend,
                            enabled = isConnected,
                            testTag = personIdTestTag("voice_speaker_add_friend", participant.agentId),
                            onClick = onAddFriend,
                        ),
                    )
                }
                if (!isSelf && canBlock && onToggleBlock != null) {
                    add(
                        OverflowMenuAction(
                            label = blockLabel,
                            icon = LinkpointIcons.Action.BlockBan,
                            enabled = isConnected,
                            destructive = !isBlocked,
                            testTag = personIdTestTag("voice_speaker_block", participant.agentId),
                            onClick = { onToggleBlock(!isBlocked) },
                        ),
                    )
                }
            }
            val hasOverflowAction = residentMenuActions.isNotEmpty()
            val speakerActions: @Composable () -> Unit = {
                ThemedFlowActionRow(
                    horizontalSpacing = densityTokens.microSpacing,
                    verticalSpacing = densityTokens.microSpacing,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing, Alignment.End),
                    itemVerticalAlignment = Alignment.CenterVertically,
                    fillMaxWidth = false,
                ) {
                    ThemedEntityIconButton(
                        icon = if (muted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
                        actionLabel = muteDesc,
                        entityName = effectiveDisplayName,
                        playInteractionSound = false,
                        onClick = {
                            val nextMuted = !muted
                            muted = nextMuted
                            LinkpointUiAudio.performToggle(performUiAudio, !nextMuted)
                            onToggleMute(nextMuted)
                        },
                        tint = if (muted) contentCs.error else contentCs.onSurface,
                    )
                    if (hasModerationAction) {
                        val modCd = if (participant.muted) {
                            stringResource(FeatureSocialR.string.social_voice_moderation_unmute_speaker_cd, effectiveDisplayName)
                        } else {
                            stringResource(FeatureSocialR.string.social_voice_moderation_mute_speaker_cd, effectiveDisplayName)
                        }
                        ThemedEntityIconButton(
                            icon = LinkpointIcons.System.Moderation,
                            actionLabel = modCd,
                            entityName = effectiveDisplayName,
                            playInteractionSound = false,
                            onClick = {
                                val nextMuted = !participant.muted
                                LinkpointUiAudio.performToggle(performUiAudio, !nextMuted)
                                onModeratorToggleMute(nextMuted)
                            },
                            enabled = !moderationBusy,
                            modifier = Modifier.testTagForPersonId("voice_moderate_speaker", participant.agentId),
                            tint = if (participant.muted) contentCs.error else contentCs.onSurfaceVariant,
                            iconSize = 18.dp,
                        )
                    }
                    if (hasOverflowAction) {
                        ThemedOverflowActionMenu(
                            actions = residentMenuActions,
                            contentDescription = moreActionsCd,
                            iconTint = contentCs.onSurfaceVariant,
                            triggerTestTag = personIdTestTag("voice_speaker_more", participant.agentId),
                            menuTestTag = personIdTestTag("voice_speaker_more_menu", participant.agentId),
                        )
                    }
                }
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackActions = shouldStackCompactRosterActions(
                    containerWidth = maxWidth,
                    canModerate = hasModerationAction || hasOverflowAction,
                    effectiveFontScale = fontScale,
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        val look = LocalLinkpointLook.current
                        val initialsBadgeShape = look.badgeShape
                        ThemedInitialsBadge(
                            text = initials,
                            baseSize = 36.dp,
                            containerColor = if (participant.speaking) {
                                contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY)
                            } else {
                                contentCs.surfaceContainerHigh
                            },
                            contentColor = if (participant.speaking) contentCs.primary else contentCs.onSurfaceVariant,
                            shape = initialsBadgeShape,
                            textStyle = MaterialTheme.typography.labelMedium,
                            border = look.borderStroke(
                                color = if (participant.speaking) contentCs.primary else contentCs.outlineVariant,
                                width = if (participant.speaking) look.emphasisBorderWidth(2.dp) else 1.dp,
                            ),
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .semantics(
                                    mergeDescendants = true,
                                    properties = AccessibleControlsDefaults.buildStatusSemantics(
                                        label = effectiveDisplayName,
                                        state = participantState,
                                    ),
                                ),
                        ) {
                            ThemedFlowActionRow(
                                horizontalSpacing = densityTokens.compactSpacing,
                                verticalSpacing = densityTokens.microSpacing,
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = effectiveDisplayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (participant.speaking) FontWeight.Medium else FontWeight.Normal,
                                    color = when {
                                        participant.speaking -> contentCs.primary
                                        muted -> contentCs.onSurfaceVariant
                                        else -> contentCs.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (participant.speaking) {
                                    val speakingLabel = stringResource(FeatureSocialR.string.social_voice_badge_speaking)
                                    ThemedStatusBadge(
                                        label = speakingLabel,
                                        icon = LinkpointIcons.Media.AudioEqualizer,
                                        tone = StatusBadgeTone.PRIMARY,
                                        stateDescriptionText = speakingLabel,
                                    )
                                } else if (muted) {
                                    val mutedLabel = stringResource(FeatureSocialR.string.social_voice_badge_muted)
                                    ThemedStatusBadge(
                                        label = mutedLabel,
                                        icon = LinkpointIcons.Media.VolumeMuted,
                                        tone = StatusBadgeTone.ERROR,
                                        stateDescriptionText = mutedLabel,
                                    )
                                }
                            }
                            ThemedLinearTrack(
                                progress = participant.level.coerceIn(0f, 1f),
                                fillColor = if (participant.speaking) contentCs.primary else contentCs.outlineVariant,
                                height = 6.dp,
                                contentDescription = levelDesc,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        if (!stackActions) {
                            speakerActions()
                        }
                    }
                    if (stackActions) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            speakerActions()
                        }
                    }
                }
            }
            ThemedLabeledSlider(
                label = volumeLabel,
                value = volume.coerceIn(0f, 1f),
                onValueChange = onVolumeChange,
                valueRange = 0f..1f,
                unit = SliderValueUnit.PERCENT,
                showHeader = false,
            )
        }
    }
}
