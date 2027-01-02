package app.linkpoint.viewer.ui

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.isLocalGroupModerator
import app.linkpoint.core.offerTeleportResult
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun ChatDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
    actionCoordinator: DetailInspectorActionCoordinator = rememberCurrentDetailInspectorActionCoordinator(),
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val moderationFallbackError = stringResource(FeatureSocialR.string.social_chat_group_roster_moderation_failed)
    val chat by host.session.chat.collectAsStateWithLifecycle()
    val conferenceChat by host.session.conferenceChat.collectAsStateWithLifecycle()
    val groupChat by host.session.groupChat.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val nearby by host.visibleNearby.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val groupRosters by host.session.groupSessionRosters.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val selfId = host.session.selfId
    val privacy = rememberDetailInspectorPrivacyPolicy(host)
    val hiddenLocationLabel = stringResource(UiComponentsR.string.shell_root_location_hidden)
    val redactedResidentLabel = stringResource(UiComponentsR.string.social_people_radar_legend_resident)
    val thread = selectionState.selectedChatThread
    var pendingMuteTargetIds by remember(thread) { mutableStateOf<Set<UUID>>(emptySet()) }
    var pendingTeleportPrompt by remember(thread) { mutableStateOf<PendingTeleportPrompt?>(null) }
    val togglePersonalMute: (UUID, String, Boolean) -> Unit = { targetId, targetName, currentlyMuted ->
        if (isConnected && targetId !in pendingMuteTargetIds) {
            pendingMuteTargetIds = pendingMuteTargetIds + targetId
            scope.launch {
                try {
                    if (currentlyMuted) {
                        host.session.unmuteEntity(targetId, targetName)
                    } else {
                        host.session.muteEntity(targetId, targetName, isObject = false)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    actionCoordinator.showError(
                        e.toUserFacingError(
                            context,
                            fallbackResId = FeatureSocialR.string.social_profile_error_update_block_status,
                        ),
                    )
                } finally {
                    pendingMuteTargetIds = pendingMuteTargetIds - targetId
                }
            }
        }
    }

    val threadTitle = when (thread) {
        ChatDetailSelection.Local -> stringResource(FeatureSocialR.string.inbound_share_dest_local_chat)

        ChatDetailSelection.ImList -> stringResource(FeatureSocialR.string.chat_im_inbox_heading)

        ChatDetailSelection.GroupList -> stringResource(FeatureSocialR.string.inbound_share_dest_group_chat)

        is ChatDetailSelection.Im -> privacy.redactResidentName(
            rawName = thread.peerName,
            avatarId = thread.peerId,
            fallback = redactedResidentLabel,
        )

        is ChatDetailSelection.Conference -> privacy.redactConferenceTitle(thread.name)

        is ChatDetailSelection.Group -> thread.groupName.ifBlank { "—" }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .compactChromeAdaptiveVerticalScroll()
            .padding(bottom = LocalShellOverlayInsets.current.calculateBottomPadding())
            .testTag("detail_inspector_chat"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
    ) {
        ThemedCard(modifier = Modifier.fillMaxWidth().testTag("detail_chat_summary_card")) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = threadTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("detail_chat_thread_title"),
                )
                DetailMetadataRow(
                    label = stringResource(UiComponentsR.string.split_detail_label_region),
                    value = privacy.redactRegionName(
                        rawRegionName = region?.name,
                        hiddenFallback = hiddenLocationLabel,
                    ),
                )
                DetailMetadataRow(
                    label = stringResource(UiComponentsR.string.inventory_share_tab_nearby),
                    value = LocaleFormatters.formatInteger(nearby.size),
                )
            }
        }

        when (thread) {
            ChatDetailSelection.ImList -> ChatDetailListContextCard(
                isConnected = isConnected,
                countLabelRes = FeatureSocialR.string.chat_im_inbox_heading,
                count = remember(chat, conferenceChat) {
                    chat.asSequence().filter { it.kind == ChatKind.IM }.mapNotNull { it.sessionId }.distinct().count() +
                        conferenceChat.size
                },
                secondaryLabelRes = FeatureSocialR.string.tab_friends,
                secondaryCount = remember(friends) { friends.count { it.online == true } },
                emptyMessageRes = FeatureSocialR.string.chat_im_empty_message,
                showEmpty = remember(chat, conferenceChat) {
                    chat.none { it.kind == ChatKind.IM } && conferenceChat.isEmpty()
                },
            )

            ChatDetailSelection.GroupList -> ChatDetailListContextCard(
                isConnected = isConnected,
                countLabelRes = FeatureSocialR.string.tab_groups,
                count = groups.size,
                secondaryLabelRes = FeatureSocialR.string.chat_group_session_active,
                secondaryCount = remember(groupChat) { groupChat.count { it.value.isNotEmpty() } },
                emptyMessageRes = FeatureSocialR.string.chat_group_empty,
                showEmpty = groups.isEmpty(),
            )

            ChatDetailSelection.Local -> ChatDetailLocalContextCard(
                chat = chat,
                nearby = nearby,
                isConnected = isConnected,
                privacy = privacy,
                redactedResidentLabel = redactedResidentLabel,
                onOpenProfile = host::openProfile,
            )

            is ChatDetailSelection.Im -> {
                val peerFriend = remember(friends, thread.peerId) {
                    friends.firstOrNull { it.id == thread.peerId }
                }
                val nearbyPeer = remember(nearby, thread.peerId) {
                    nearby.firstOrNull { it.id == thread.peerId }
                }
                val peerOnline = (peerFriend?.online == true) || nearbyPeer != null
                val peerMuted = thread.peerId in mutedIds
                val rawPeerDisplayName = thread.peerName.ifBlank { peerFriend?.name ?: nearbyPeer?.name ?: "—" }
                val peerDisplayName = privacy.redactResidentName(
                    rawName = rawPeerDisplayName,
                    avatarId = thread.peerId,
                    fallback = redactedResidentLabel,
                )
                val peerDistanceText = privacy.redactDistanceMeters(
                    distanceMeters = nearbyPeer?.distance?.toFloat(),
                    formatMeters = LocaleFormatters::formatMeters,
                )
                ThemedCard(modifier = Modifier.fillMaxWidth().testTag("detail_chat_context_card")) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        DetailMetadataRow(
                            label = stringResource(FeatureSocialR.string.transactions_receipt_label_status),
                            value = stringResource(
                                if (peerOnline) FeatureSocialR.string.presence_status_online else FeatureSocialR.string.presence_status_offline,
                            ),
                        )
                        DetailMetadataRow(
                            label = stringResource(UiComponentsR.string.inventory_share_tab_nearby),
                            value = peerDistanceText,
                        )
                        if (peerMuted) {
                            ThemedStatusBadge(
                                label = stringResource(FeatureSocialR.string.social_chat_group_roster_status_blocked_personally),
                                tone = StatusBadgeTone.WARNING,
                            )
                        }
                        ThemedHorizontalDivider()
                        ThemedFlowActionRow(
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (privacy.canOpenProfile(thread.peerId)) {
                                ThemedButton(
                                    onClick = { host.openProfile(thread.peerId, peerDisplayName) },
                                    variant = ThemedButtonVariant.PRIMARY,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("detail_chat_action_profile"),
                                ) {
                                    Text(stringResource(UiComponentsR.string.social_people_profile))
                                }
                            }
                            ThemedButton(
                                onClick = {
                                    togglePersonalMute(thread.peerId, rawPeerDisplayName, peerMuted)
                                },
                                enabled = isConnected && thread.peerId !in pendingMuteTargetIds,
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("detail_chat_action_mute"),
                            ) {
                                Text(
                                    stringResource(
                                        if (peerMuted) FeatureSocialR.string.group_mute_option_unmute else UiComponentsR.string.group_mute_chip_label,
                                    ),
                                )
                            }
                            ThemedButton(
                                onClick = {
                                    pendingTeleportPrompt = PendingTeleportPrompt(
                                        targetId = thread.peerId,
                                        recipientName = peerDisplayName,
                                        mode = TeleportMessageMode.OFFER,
                                        isFriend = peerFriend != null,
                                    )
                                },
                                enabled = isConnected && thread.peerId != selfId,
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("detail_chat_action_teleport"),
                            ) {
                                Text(stringResource(FeatureSocialR.string.shell_root_teleport))
                            }
                        }
                    }
                }
            }

            is ChatDetailSelection.Group -> {
                var pendingModerationIds by remember(thread.groupId) { mutableStateOf<Set<UUID>>(emptySet()) }
                val groupLines = remember(groupChat, thread.groupId) {
                    groupChat[thread.groupId].orEmpty()
                }
                val liveRoster = remember(groupRosters, thread.groupId) {
                    groupRosters[thread.groupId].orEmpty()
                }
                val canModerate = remember(thread.groupId, selfId, groups, liveRoster) {
                    isLocalGroupModerator(
                        groupId = thread.groupId,
                        selfId = selfId,
                        groups = groups,
                        liveRoster = liveRoster,
                    )
                }
                val rawRosterDisplayPolicy = remember(privacy.displayPrivacyPolicy) {
                    privacy.displayPrivacyPolicy.copy(hideNames = false)
                }
                CompositionLocalProvider(LocalDisplayPrivacyPolicy provides rawRosterDisplayPolicy) {
                    GroupRosterStateCollector(
                        lines = groupLines,
                        friendsFlow = host.session.friends,
                        nearbyFlow = host.visibleNearby,
                        contactsFlow = host.contacts,
                        mutedIds = mutedIds,
                        selfId = selfId,
                        liveParticipants = liveRoster,
                        knownNamesFlow = host.session.knownNames,
                        groupId = thread.groupId,
                        groupMembersFlow = host.session.groupMembers,
                        voiceParticipantsFlow = host.session.voice.participants,
                        isSpatialVoiceFlow = host.session.voice.isSpatialChannel,
                    ) { rosterParticipants ->
                        CompositionLocalProvider(LocalDisplayPrivacyPolicy provides privacy.displayPrivacyPolicy) {
                            val moderatorCount = rosterParticipants.count { it.isModerator }
                            val mutedCount = rosterParticipants.count { it.isTextMuted || it.isVoiceMuted || it.isBlocked }
                            ThemedCard(modifier = Modifier.fillMaxWidth().testTag("detail_chat_context_card")) {
                                val cs = MaterialTheme.colorScheme
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                                ) {
                                    Text(
                                        text = stringResource(FeatureSocialR.string.social_chat_group_roster),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.testTag("detail_chat_group_roster_section"),
                                    )
                                    DetailMetadataRow(
                                        label = stringResource(FeatureSocialR.string.chat_conference_roster),
                                        value = LocaleFormatters.formatInteger(rosterParticipants.size),
                                    )
                                    DetailMetadataRow(
                                        label = stringResource(FeatureSocialR.string.social_chat_group_roster_filter_moderators),
                                        value = LocaleFormatters.formatInteger(moderatorCount),
                                    )
                                    DetailMetadataRow(
                                        label = stringResource(FeatureSocialR.string.social_chat_group_roster_filter_muted),
                                        value = LocaleFormatters.formatInteger(mutedCount),
                                    )
                                    ThemedHorizontalDivider()
                                    if (rosterParticipants.isEmpty()) {
                                        Text(
                                            text = stringResource(FeatureSocialR.string.social_chat_group_roster_empty),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = cs.onSurfaceVariant,
                                        )
                                    } else {
                                        rosterParticipants.take(6).forEach { participant ->
                                            val displayParticipantName = privacy.redactResidentName(
                                                rawName = participant.name,
                                                avatarId = participant.id,
                                                fallback = redactedResidentLabel,
                                            )
                                            Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = displayParticipantName,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = cs.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    if (participant.isModerator) {
                                                        ThemedStatusBadge(
                                                            label = stringResource(FeatureSocialR.string.social_chat_group_roster_status_moderator),
                                                            tone = StatusBadgeTone.PRIMARY,
                                                        )
                                                    }
                                                    if (participant.isTextMuted || participant.isVoiceMuted) {
                                                        ThemedStatusBadge(
                                                            label = stringResource(
                                                                if (participant.isTextMuted) {
                                                                    FeatureSocialR.string.social_chat_group_roster_status_text_muted
                                                                } else {
                                                                    FeatureSocialR.string.social_chat_group_roster_status_voice_muted
                                                                },
                                                            ),
                                                            tone = StatusBadgeTone.WARNING,
                                                        )
                                                    }
                                                }
                                                if (!participant.isSelf) {
                                                    ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
                                                        if (privacy.canOpenProfile(participant.id)) {
                                                            ThemedButton(
                                                                onClick = { host.openProfile(participant.id, displayParticipantName) },
                                                                variant = ThemedButtonVariant.TONAL,
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                    .testTag("detail_chat_group_profile_${participant.id}"),
                                                            ) {
                                                                Text(stringResource(UiComponentsR.string.social_people_profile))
                                                            }
                                                        }
                                                        if (canModerate) {
                                                            val isModerationPending = participant.id in pendingModerationIds
                                                            ThemedButton(
                                                                onClick = {
                                                                    if (!isConnected || isModerationPending) return@ThemedButton
                                                                    pendingModerationIds = pendingModerationIds + participant.id
                                                                    scope.launch {
                                                                        try {
                                                                            val result = host.session.setGroupParticipantMute(
                                                                                groupId = thread.groupId,
                                                                                targetAgentId = participant.id,
                                                                                muteText = !participant.isTextMuted,
                                                                                muteVoice = participant.isVoiceMuted,
                                                                            )
                                                                            if (!result.ok) {
                                                                                result.diagnosticDetail?.let { detail ->
                                                                                    val _ = Log.w(
                                                                                        "GroupModeration",
                                                                                        "Group mute rejected by simulator: $detail",
                                                                                    )
                                                                                }
                                                                                actionCoordinator.showError(
                                                                                    result.failureReason?.formatLocalized(context)
                                                                                        ?: moderationFallbackError,
                                                                                )
                                                                            }
                                                                        } catch (e: CancellationException) {
                                                                            throw e
                                                                        } catch (e: Exception) {
                                                                            actionCoordinator.showError(
                                                                                e.toUserFacingError(
                                                                                    context,
                                                                                    fallbackResId = FeatureSocialR.string.social_chat_group_roster_moderation_failed,
                                                                                ),
                                                                            )
                                                                        } finally {
                                                                            pendingModerationIds = pendingModerationIds - participant.id
                                                                        }
                                                                    }
                                                                },
                                                                enabled = isConnected && !isModerationPending,
                                                                variant = ThemedButtonVariant.TONAL,
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                    .testTag("detail_chat_group_mute_${participant.id}"),
                                                            ) {
                                                                Text(
                                                                    stringResource(
                                                                        if (participant.isTextMuted) {
                                                                            FeatureSocialR.string.group_mute_option_unmute
                                                                        } else {
                                                                            UiComponentsR.string.group_mute_chip_label
                                                                        },
                                                                    ),
                                                                )
                                                            }
                                                        } else {
                                                            ThemedButton(
                                                                onClick = {
                                                                    togglePersonalMute(
                                                                        participant.id,
                                                                        participant.name,
                                                                        participant.isBlocked,
                                                                    )
                                                                },
                                                                enabled = isConnected && participant.id !in pendingMuteTargetIds,
                                                                variant = ThemedButtonVariant.TONAL,
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                    .testTag("detail_chat_group_block_${participant.id}"),
                                                            ) {
                                                                Text(
                                                                    stringResource(
                                                                        if (participant.isBlocked) {
                                                                            UiComponentsR.string.chat_action_unblock
                                                                        } else {
                                                                            FeatureSocialR.string.chat_action_block
                                                                        },
                                                                    ),
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            is ChatDetailSelection.Conference -> ChatDetailConferenceContextCard(
                conferenceLines = remember(conferenceChat, thread.sessionId) {
                    conferenceChat[thread.sessionId].orEmpty()
                },
                selfId = selfId,
                mutedIds = mutedIds,
                pendingMuteTargetIds = pendingMuteTargetIds,
                isConnected = isConnected,
                privacy = privacy,
                redactedResidentLabel = redactedResidentLabel,
                onOpenProfile = host::openProfile,
                onTogglePersonalMute = togglePersonalMute,
            )
        }
    }

    pendingTeleportPrompt?.let { prompt ->
        HostTeleportMessageDialog(
            host = host,
            prompt = prompt,
            onConfirm = { msg ->
                pendingTeleportPrompt = null
                try {
                    when (
                        val result = host.session.offerTeleportResult(
                            toId = prompt.targetId,
                            message = msg,
                            peerName = prompt.recipientName,
                        )
                    ) {
                        SessionActionResult.Executed -> {
                            actionCoordinator.showOutcome(
                                message = context.getString(
                                    FeatureSocialR.string.social_profile_status_sent_tp_offer,
                                    prompt.recipientName,
                                ),
                                isError = false,
                            )
                        }

                        is SessionActionResult.BlockedByRlva -> {
                            actionCoordinator.showError(
                                result.typedReason?.formatLocalized(context)
                                    ?: context.getString(UiComponentsR.string.core_notice_rlva_teleport_lure_restricted),
                            )
                        }

                        is SessionActionResult.Skipped -> Unit
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    actionCoordinator.showError(
                        e.toUserFacingError(
                            context,
                            fallbackResId = FeatureSocialR.string.social_profile_error_send_tp_offer,
                        ),
                    )
                }
            },
            onDismiss = { pendingTeleportPrompt = null },
        )
    }
}

@Composable
private fun ChatDetailLocalContextCard(
    chat: List<ChatEntry>,
    nearby: List<NearbyAvatar>,
    isConnected: Boolean,
    privacy: DetailInspectorPrivacyPolicy,
    redactedResidentLabel: String,
    onOpenProfile: (UUID, String) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val recentSpeakerNames = remember(chat, privacy, redactedResidentLabel) {
        chat
            .asSequence()
            .filter { it.kind == ChatKind.LOCAL || it.kind == ChatKind.OBJECT_IM }
            .map { privacy.redactChatSpeaker(it, fallback = redactedResidentLabel) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(5)
            .toList()
    }
    val nearbyPreview = remember(nearby) { nearby.sortedBy { it.distance }.take(5) }
    ThemedCard(modifier = Modifier.fillMaxWidth().testTag("detail_chat_context_card")) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            DetailMetadataRow(
                label = stringResource(FeatureSocialR.string.transactions_receipt_label_status),
                value = stringResource(
                    if (isConnected) FeatureSocialR.string.presence_status_online else FeatureSocialR.string.presence_status_offline,
                ),
            )
            DetailMetadataRow(
                label = stringResource(FeatureSocialR.string.chat_conference_roster),
                value = LocaleFormatters.formatInteger(maxOf(nearby.size, recentSpeakerNames.size)),
            )
            if (nearbyPreview.isNotEmpty()) {
                ThemedHorizontalDivider()
                nearbyPreview.forEach { avatar ->
                    val avatarName = privacy.redactResidentName(
                        rawName = avatar.name,
                        avatarId = avatar.id,
                        fallback = redactedResidentLabel,
                    )
                    val distanceText = privacy.redactDistanceMeters(
                        distanceMeters = avatar.distance?.toFloat(),
                        formatMeters = LocaleFormatters::formatMeters,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = avatarName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = distanceText,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (privacy.canOpenProfile(avatar.id)) {
                            ThemedButton(
                                onClick = { onOpenProfile(avatar.id, avatarName) },
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("detail_chat_nearby_profile_${avatar.id}"),
                            ) {
                                Text(stringResource(UiComponentsR.string.social_people_profile))
                            }
                        }
                    }
                }
            } else if (recentSpeakerNames.isNotEmpty()) {
                ThemedHorizontalDivider()
                recentSpeakerNames.forEach { speakerName ->
                    Text(
                        text = speakerName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatDetailConferenceContextCard(
    conferenceLines: List<ConferenceChatEntry>,
    selfId: UUID?,
    mutedIds: Set<UUID>,
    pendingMuteTargetIds: Set<UUID>,
    isConnected: Boolean,
    privacy: DetailInspectorPrivacyPolicy,
    redactedResidentLabel: String,
    onOpenProfile: (UUID, String) -> Unit,
    onTogglePersonalMute: (UUID, String, Boolean) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val participants = remember(conferenceLines, selfId) {
        conferenceLines
            .asSequence()
            .mapNotNull { entry ->
                val id = entry.fromId ?: return@mapNotNull null
                val name = entry.fromName.trim().ifEmpty { return@mapNotNull null }
                id to name
            }
            .distinctBy { it.first }
            .toList()
    }
    ThemedCard(modifier = Modifier.fillMaxWidth().testTag("detail_chat_context_card")) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            DetailMetadataRow(
                label = stringResource(UiComponentsR.string.split_detail_label_type),
                value = stringResource(FeatureSocialR.string.quick_reply_channel_conference_im),
            )
            DetailMetadataRow(
                label = stringResource(FeatureSocialR.string.chat_conference_roster),
                value = LocaleFormatters.formatInteger(participants.size),
            )
            if (participants.isNotEmpty()) {
                ThemedHorizontalDivider()
                participants.take(6).forEach { (participantId, participantName) ->
                    val isMuted = participantId in mutedIds
                    val isSelf = selfId != null && participantId == selfId
                    val displayParticipantName = privacy.redactResidentName(
                        rawName = participantName,
                        avatarId = participantId,
                        fallback = redactedResidentLabel,
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
                    ) {
                        Text(
                            text = displayParticipantName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!isSelf) {
                            ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
                                if (privacy.canOpenProfile(participantId)) {
                                    ThemedButton(
                                        onClick = { onOpenProfile(participantId, displayParticipantName) },
                                        variant = ThemedButtonVariant.TONAL,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("detail_chat_conf_profile_$participantId"),
                                    ) {
                                        Text(stringResource(UiComponentsR.string.social_people_profile))
                                    }
                                }
                                ThemedButton(
                                    onClick = {
                                        onTogglePersonalMute(participantId, participantName, isMuted)
                                    },
                                    enabled = isConnected && participantId !in pendingMuteTargetIds,
                                    variant = ThemedButtonVariant.TONAL,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("detail_chat_conf_mute_$participantId"),
                                ) {
                                    Text(
                                        stringResource(
                                            if (isMuted) {
                                                FeatureSocialR.string.group_mute_option_unmute
                                            } else {
                                                UiComponentsR.string.group_mute_chip_label
                                            },
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
