package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.group.GroupMemberInactivityFilter
import app.linkpoint.core.group.GroupMemberSortMode
import app.linkpoint.core.model.GroupAccountingState
import app.linkpoint.core.model.GroupAccountingSubView
import app.linkpoint.core.model.GroupBanListState
import app.linkpoint.core.model.GroupContributionResult
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupMembersState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.PersistedGroupSilence
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

fun LazyListScope.groupDetailOverviewItems(
    host: ViewerHost,
    current: GroupInfo,
    profile: GroupProfile?,
    groupTitles: List<GroupTitle>,
    groupRoles: List<GroupRoleData>,
    groupTitlesLoader: GroupInlineLoaderController,
    activeRoleTitle: String,
    totalMembersCount: Int,
    totalRolesCount: Int,
    totalContributedTier: Int?,
    isActive: Boolean,
    canSetGroup: Boolean = true,
    canChangeIdentity: Boolean,
    canSendNotices: Boolean,
    canInvite: Boolean,
    titleUpdateFailedMsg: String,
    prefUpdateFailedMsg: String,
    runGroupInlineSessionAction: (String, () -> Unit) -> Unit,
    modals: GroupsModalState,
    cs: ColorScheme,
) {
    item(key = "grp_role_card") {
        GroupActiveRoleCard(
            activeRoleTitle = activeRoleTitle,
            roleCount = totalRolesCount,
            canSendNotices = canSendNotices,
            canInvite = canInvite,
            onPostNotice = { modals.showPostNoticeFor = current },
            onInviteMember = {
                val _ = runCatching {
                    if (groupRoles.isEmpty()) host.session.requestGroupRoles(current.id)
                }
                modals.showInviteFor = current
            },
        )
    }

    item(key = "grp_titles_picker") {
        ThemedToolPanel(
            title = stringResource(FeatureSocialR.string.group_role_title_section),
            subtitle = activeRoleTitle,
        ) {
            if (groupTitles.isEmpty()) {
                GroupInlineLoaderStateView(
                    state = groupTitlesLoader.state,
                    loadingText = stringResource(FeatureSocialR.string.group_role_title_loading),
                    onRetry = groupTitlesLoader.retry,
                    loadingTestTag = "group_detail_titles_loading",
                    errorTestTag = "group_detail_titles_error",
                    retryTestTag = "group_detail_titles_retry",
                    skeletonCount = 1,
                    skeletonMinHeight = 0.dp,
                )
            } else {
                if (!canSetGroup) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("group_detail_titles_rlva_lock"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Locked,
                            contentDescription = null,
                            tint = cs.tertiary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(FeatureSocialR.string.social_rlva_group_locked_notice),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.tertiary,
                        )
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    groupTitles.forEach { roleTitle ->
                        val label = roleTitle.title.ifBlank { "—" }
                        ThemedChip(
                            label = label,
                            icon = if (canSetGroup) LinkpointIcons.Avatar.Badge else LinkpointIcons.System.Locked,
                            selected = roleTitle.selected,
                            enabled = canSetGroup,
                            stateDescription = if (!canSetGroup) stringResource(FeatureSocialR.string.social_rlva_flag_setgroup_locked) else null,
                            onClick = {
                                runGroupInlineSessionAction(titleUpdateFailedMsg) {
                                    host.session.updateGroupTitle(current.id, roleTitle.roleId)
                                }
                            },
                            modifier = Modifier.testTagForRoleId("group_title", roleTitle.roleId),
                        )
                    }
                }
            }
        }
    }

    item(key = "grp_preferences") {
        ThemedToolPanel(
            title = stringResource(FeatureSocialR.string.group_preferences_title),
            subtitle = stringResource(FeatureSocialR.string.group_preferences_subtitle),
        ) {
            GroupPreferenceToggleRow(
                label = stringResource(FeatureSocialR.string.group_pref_receive_notices),
                description = stringResource(FeatureSocialR.string.group_pref_receive_notices_desc),
                checked = current.acceptNotices,
                onCheckedChange = { enabled ->
                    runGroupInlineSessionAction(prefUpdateFailedMsg) {
                        host.session.setGroupAcceptNotices(
                            groupId = current.id,
                            acceptNotices = enabled,
                            listInProfile = current.listInProfile,
                        )
                    }
                },
                modifier = Modifier.testTag("group_toggle_receive_notices"),
            )
            ThemedHorizontalDivider()
            GroupPreferenceToggleRow(
                label = stringResource(FeatureSocialR.string.group_pref_show_in_profile),
                description = stringResource(FeatureSocialR.string.group_pref_show_in_profile_desc),
                checked = current.listInProfile,
                onCheckedChange = { visible ->
                    runGroupInlineSessionAction(prefUpdateFailedMsg) {
                        host.session.setGroupAcceptNotices(
                            groupId = current.id,
                            acceptNotices = current.acceptNotices,
                            listInProfile = visible,
                        )
                    }
                },
                modifier = Modifier.testTag("group_toggle_show_in_profile"),
            )
            ThemedHorizontalDivider()
            val groupSilenceState by host.groupChatSilence.collectAsStateWithLifecycle()
            val groupRulesState by host.groupNotificationRules.collectAsStateWithLifecycle()
            var silenceClockMs by remember(current.id) { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(groupSilenceState, current.id) {
                while (true) {
                    val now = System.currentTimeMillis()
                    silenceClockMs = now
                    val persistedRule = groupSilenceState.persisted[current.id] as? PersistedGroupSilence.SnoozedUntil
                        ?: break
                    val remaining = persistedRule.expiresAtMs - now
                    if (remaining <= 0L) break
                    kotlinx.coroutines.delay(minOf(remaining + 50L, 30_000L).coerceAtLeast(1_000L))
                }
            }
            GroupChatSilencePreferenceRow(
                groupName = current.name.ifBlank { "—" },
                activeRule = groupSilenceState.activeRuleFor(current.id, silenceClockMs),
                nowMs = silenceClockMs,
                onSilence = { duration -> host.silenceGroup(current.id, duration) },
                onUnmute = { host.unmuteGroup(current.id) },
                notificationRule = groupRulesState.ruleFor(current.id),
                onSaveRule = { rule -> host.updateGroupNotificationRule(current.id, rule) },
            )
        }
    }

    if (profile != null && profile.charter.isNotBlank()) {
        item(key = "grp_charter") {
            ThemedToolPanel(title = stringResource(FeatureSocialR.string.group_charter_section)) {
                Text(profile.charter, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (canChangeIdentity) {
        item(key = "grp_edit_info_cta") {
            ThemedButton(
                onClick = { modals.showEditInfoFor = current },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_edit_info_button"),
            ) {
                Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(stringResource(FeatureSocialR.string.group_action_edit_info))
            }
        }
    }

    item(key = "grp_leave_section") {
        val canLeaveGroup = canSetGroup || !isActive
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            if (!canLeaveGroup) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("group_leave_rlva_lock"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = null,
                        tint = cs.tertiary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                    Text(
                        text = stringResource(FeatureSocialR.string.social_rlva_leave_active_group_locked),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.tertiary,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                ThemedChip(
                    label = stringResource(FeatureSocialR.string.group_action_leave),
                    icon = if (canLeaveGroup) LinkpointIcons.System.Logout else LinkpointIcons.System.Locked,
                    accent = cs.error,
                    enabled = canLeaveGroup,
                    stateDescription = if (!canLeaveGroup) stringResource(FeatureSocialR.string.social_rlva_flag_setgroup_locked) else null,
                    onClick = { modals.confirmLeave = current },
                    modifier = Modifier.testTag("group_leave_button"),
                )
            }
        }
    }
}

fun LazyListScope.groupDetailNoticesItems(
    host: ViewerHost,
    current: GroupInfo,
    canSendNotices: Boolean,
    isConnected: Boolean = true,
    scheduledNotices: List<ScheduledGroupNotice> = emptyList(),
    onSendScheduledNoticeNow: (ScheduledGroupNotice) -> Unit = {},
    onCancelScheduledNotice: (ScheduledGroupNotice) -> Unit = {},
    noticeSearch: String,
    onNoticeSearchChange: (String) -> Unit,
    noticeAttachmentsOnly: Boolean,
    onNoticeAttachmentsOnlyChange: (Boolean) -> Unit,
    noticeSortMode: GroupNoticeSortMode,
    onNoticeSortModeChange: (GroupNoticeSortMode) -> Unit,
    noticeSortMenuExpanded: Boolean,
    onNoticeSortMenuExpandedChange: (Boolean) -> Unit,
    noticesRefreshing: Boolean,
    onRefreshNotices: () -> Unit,
    topLiveNotices: List<GroupNotice>,
    archivedNotices: List<GroupNoticeSummary>,
    filteredArchivedNotices: List<GroupNoticeSummary>,
    liveNoticesById: Map<UUID, GroupNotice>,
    expandedNoticeId: UUID?,
    onExpandedNoticeIdChange: (UUID?) -> Unit,
    loadingNoticeId: UUID?,
    onLoadingNoticeIdChange: (UUID?) -> Unit,
    noticeLoadError: Pair<UUID, String>?,
    onNoticeLoadErrorChange: (Pair<UUID, String>?) -> Unit,
    requestNoticeBodySafe: (UUID) -> Unit,
    modals: GroupsModalState,
    uiScope: CoroutineScope,
    cs: ColorScheme,
) {
    if (canSendNotices) {
        item(key = "grp_post_notice_cta") {
            ThemedButton(
                onClick = { modals.showPostNoticeFor = current },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_post_notice_button"),
            ) {
                Icon(LinkpointIcons.Comms.GroupNotice, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(stringResource(FeatureSocialR.string.group_action_post_notice))
            }
        }
    }

    if (scheduledNotices.isNotEmpty()) {
        item(key = "grp_scheduled_notices_queue") {
            ScheduledNoticesQueueCard(
                scheduledNotices = scheduledNotices,
                isConnected = isConnected,
                onSendNow = onSendScheduledNoticeNow,
                onCancelNotice = onCancelScheduledNotice,
            )
        }
    }

    if (topLiveNotices.isNotEmpty()) {
        item(key = "grp_live_notice_cards_hdr") {
            ThemedSectionTitle(stringResource(FeatureSocialR.string.social_info_received_notices_count, topLiveNotices.size))
        }
        items(topLiveNotices, key = { "detail_notice_${it.id}" }) { notice ->
            GroupNoticeCard(notice = notice, host = host, exportScope = uiScope, showGroupName = false)
        }
    }

    item(key = "grp_notices_hdr") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ThemedSectionTitle(
                title = stringResource(
                    FeatureSocialR.string.social_info_group_notices_count,
                    filteredArchivedNotices.size,
                ),
                modifier = Modifier.weight(1f),
            )
            ThemedIconButton(
                onClick = { onRefreshNotices() },
                enabled = !noticesRefreshing,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("group_notices_refresh_button"),
            ) {
                if (noticesRefreshing) {
                    CrystalLoader(
                        modifier = Modifier
                            .size(18.dp)
                            .testTag("group_notices_refresh_progress"),
                        variant = CrystalLoaderVariant.Inline,
                        contentDescription = null,
                    )
                } else {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = stringResource(FeatureSocialR.string.group_notices_refresh_cd),
                    )
                }
            }
        }
    }

    item(key = "grp_notices_controls") {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSearchTextField(
                value = noticeSearch,
                onValueChange = { onNoticeSearchChange(it) },
                accessibilityLabel = stringResource(FeatureSocialR.string.group_notices_search_placeholder),
                placeholder = {
                    Text(stringResource(FeatureSocialR.string.group_notices_search_placeholder))
                },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = if (noticeSearch.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { onNoticeSearchChange("") },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("group_notices_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(
                                    FeatureSocialR.string.group_notices_search_clear_cd,
                                ),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_notices_search_input"),
            )
            ThemedFlowActionRow {
                ThemedChip(
                    selected = noticeAttachmentsOnly,
                    onClick = { onNoticeAttachmentsOnlyChange(!noticeAttachmentsOnly) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Comms.Attach,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = {
                        Text(stringResource(FeatureSocialR.string.group_notices_filter_attachments))
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_notices_attachments_filter_chip"),
                )
                Box {
                    val sortLabelRes = when (noticeSortMode) {
                        GroupNoticeSortMode.DATE_DESC -> FeatureSocialR.string.group_notices_sort_date_desc
                        GroupNoticeSortMode.DATE_ASC -> FeatureSocialR.string.group_notices_sort_date_asc
                        GroupNoticeSortMode.SUBJECT_ASC -> FeatureSocialR.string.group_notices_sort_subject_asc
                        GroupNoticeSortMode.SENDER_ASC -> FeatureSocialR.string.group_notices_sort_sender_asc
                    }
                    ThemedChip(
                        selected = noticeSortMode != GroupNoticeSortMode.DATE_DESC,
                        onClick = { onNoticeSortMenuExpandedChange(true) },
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.SortAlpha,
                                contentDescription = stringResource(
                                    FeatureSocialR.string.group_notices_sort_cd,
                                ),
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text(stringResource(sortLabelRes)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_notices_sort_button"),
                    )
                    ThemedDropdownMenu(
                        expanded = noticeSortMenuExpanded,
                        onDismissRequest = { onNoticeSortMenuExpandedChange(false) },
                    ) {
                        GroupNoticeSortMode.entries.forEach { mode ->
                            val modeLabelRes = when (mode) {
                                GroupNoticeSortMode.DATE_DESC ->
                                    FeatureSocialR.string.group_notices_sort_date_desc

                                GroupNoticeSortMode.DATE_ASC ->
                                    FeatureSocialR.string.group_notices_sort_date_asc

                                GroupNoticeSortMode.SUBJECT_ASC ->
                                    FeatureSocialR.string.group_notices_sort_subject_asc

                                GroupNoticeSortMode.SENDER_ASC ->
                                    FeatureSocialR.string.group_notices_sort_sender_asc
                            }
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(modeLabelRes)) },
                                trailingIcon = if (noticeSortMode == mode) {
                                    { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                                } else {
                                    null
                                },
                                selected = noticeSortMode == mode,
                                onClick = {
                                    onNoticeSortModeChange(mode)
                                    onNoticeSortMenuExpandedChange(false)
                                },
                                modifier = Modifier.testTag(
                                    "group_notices_sort_option_${mode.name.lowercase(Locale.ROOT)}",
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    if (archivedNotices.isEmpty()) {
        item(key = "grp_no_notices") {
            Text(
                stringResource(FeatureSocialR.string.social_info_no_archived_notices_returned_by),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    } else if (filteredArchivedNotices.isEmpty()) {
        item(key = "grp_no_filtered_notices") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = LocalLinkpointDensity.current.sectionSpacing)
                    .testTag("group_notices_empty_filter_state"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.group_notices_empty_filter),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                ThemedButton(
                    onClick = {
                        onNoticeSearchChange("")
                        onNoticeAttachmentsOnlyChange(false)
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_notices_filter_reset_button"),
                ) {
                    Text(stringResource(FeatureSocialR.string.group_notices_filter_reset))
                }
            }
        }
    } else {
        items(filteredArchivedNotices, key = { it.noticeId }) { n ->
            val isExpanded = expandedNoticeId == n.noticeId
            val isLoading = loadingNoticeId == n.noticeId
            val loadedNotice = liveNoticesById[n.noticeId]
            val noticeError = noticeLoadError?.takeIf { it.first == n.noticeId }?.second
            val formattedDate = remember(n.timestamp) {
                GroupNoticeSortFilter.formatTimestamp(n.timestamp)
            }
            val attachmentLabel = if (n.hasAttachment) {
                n.attachmentTypeLabel
                    ?: stringResource(FeatureSocialR.string.group_notice_attachment_generic)
            } else {
                null
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedSurface(
                    onClick = {
                        if (isExpanded) {
                            onExpandedNoticeIdChange(null)
                            if (loadingNoticeId == n.noticeId) {
                                onLoadingNoticeIdChange(null)
                            }
                            if (noticeLoadError?.first == n.noticeId) {
                                onNoticeLoadErrorChange(null)
                            }
                        } else {
                            onExpandedNoticeIdChange(n.noticeId)
                            if (loadedNotice == null) {
                                requestNoticeBodySafe(n.noticeId)
                            } else {
                                onLoadingNoticeIdChange(null)
                                if (noticeLoadError?.first == n.noticeId) {
                                    onNoticeLoadErrorChange(null)
                                }
                            }
                        }
                    },
                    role = ThemedSurfaceRole.CARD,
                    selected = isExpanded,
                    shape = LocalLinkpointLook.current.tileShape,
                    containerColor = cs.surfaceContainerLow,
                    borderColor = if (isExpanded) {
                        cs.primary
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { role = Role.Button }
                        .testTag("group_notice_row_${n.noticeId}"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(LocalLinkpointDensity.current.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            LinkpointIcons.Comms.GroupNotice,
                            contentDescription = null,
                            tint = cs.primary,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = n.subject.ifBlank {
                                    stringResource(FeatureSocialR.string.group_notice_no_subject)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            val senderText = stringResource(
                                UiComponentsR.string.social_info_by_sender,
                                LocaleFormatters.isolateBidi(n.fromName.ifBlank { "—" }),
                            )
                            val metaText = if (formattedDate != null) {
                                "$senderText · $formattedDate"
                            } else {
                                senderText
                            }
                            Text(
                                text = metaText,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.testTag("group_notice_meta_${n.noticeId}"),
                            )
                            if (attachmentLabel != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Comms.Attach,
                                        contentDescription = null,
                                        tint = cs.secondary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = attachmentLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.secondary,
                                        modifier = Modifier.testTag(
                                            "group_notice_attachment_${n.noticeId}",
                                        ),
                                    )
                                }
                            }
                        }
                        if (isLoading) {
                            CrystalLoader(
                                modifier = Modifier.size(16.dp),
                                variant = CrystalLoaderVariant.Inline,
                                contentDescription = null,
                            )
                        } else {
                            Text(
                                text = stringResource(
                                    if (isExpanded) {
                                        FeatureSocialR.string.group_notice_hide
                                    } else {
                                        FeatureSocialR.string.social_info_read
                                    },
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.primary,
                            )
                        }
                    }
                }
                if (isExpanded) {
                    if (loadedNotice != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("group_notice_inline_body_${n.noticeId}"),
                        ) {
                            GroupNoticeCard(
                                notice = loadedNotice,
                                host = host,
                                exportScope = uiScope,
                                showGroupName = false,
                            )
                        }
                    } else if (isLoading) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = LocalLinkpointDensity.current.screenPadding,
                                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                                )
                                .linkpointPoliteStatus()
                                .testTag("group_notice_loading_${n.noticeId}"),
                        ) {
                            SkeletonDetail(
                                contentDescription = stringResource(FeatureSocialR.string.group_notice_loading),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    } else if (noticeError != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                                .testTag("group_notice_error_${n.noticeId}"),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            ThemedInlineStatusBanner(
                                message = noticeError,
                                tone = StatusBadgeTone.ERROR,
                                textStyle = MaterialTheme.typography.bodySmall,
                                liveRegionMode = LiveRegionMode.Assertive,
                                modifier = Modifier.testTag("group_notice_error_message_${n.noticeId}"),
                            )
                            ThemedButton(
                                onClick = { requestNoticeBodySafe(n.noticeId) },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("group_notice_retry_${n.noticeId}"),
                            ) {
                                Text(stringResource(UiComponentsR.string.action_retry))
                            }
                        }
                    }
                }
            }
        }
    }
}

fun LazyListScope.groupDetailMembersItems(
    host: ViewerHost,
    current: GroupInfo,
    membersState: GroupMembersState,
    groupRoles: List<GroupRoleData>,
    knownNames: Map<UUID, String>,
    friendIds: Set<UUID>,
    activeRoleTitle: String,
    totalRolesCount: Int,
    totalMembersCount: Int,
    canSendNotices: Boolean,
    banListState: GroupBanListState,
    isConnected: Boolean,
    canInvite: Boolean,
    canEject: Boolean,
    canBanAccess: Boolean,
    canManageMemberRoles: Boolean,
    scheduledNotices: List<ScheduledGroupNotice> = emptyList(),
    onManageScheduledNotices: () -> Unit = {},
    memberSearch: String,
    onMemberSearchChange: (String) -> Unit,
    selectedRoleFilter: String?,
    onSelectedRoleFilterChange: (String?) -> Unit,
    roleFilterExpanded: Boolean,
    onRoleFilterExpandedChange: (Boolean) -> Unit,
    inactivityFilter: GroupMemberInactivityFilter = GroupMemberInactivityFilter.ALL,
    onInactivityFilterChange: (GroupMemberInactivityFilter) -> Unit = {},
    memberSortMode: GroupMemberSortMode = GroupMemberSortMode.DEFAULT,
    onMemberSortModeChange: (GroupMemberSortMode) -> Unit = {},
    canBulkTriage: Boolean = false,
    selectionMode: Boolean = false,
    onToggleSelectionMode: () -> Unit = {},
    selectedMemberIds: Set<UUID> = emptySet(),
    onToggleMemberSelected: (UUID) -> Unit = {},
    eligibleVisibleCount: Int = 0,
    allEligibleSelected: Boolean = false,
    onToggleSelectAllVisible: () -> Unit = {},
    skippedProtectedCount: Int = 0,
    visibleMemberLimit: Int,
    onVisibleMemberLimitChange: (Int) -> Unit,
    filteredMembers: List<GroupMember>,
    displayedMembers: List<GroupMember>,
    disconnectedMsg: String,
    showMemberSnackbar: (String) -> Unit,
    modals: GroupsModalState,
    ctx: android.content.Context,
    cs: ColorScheme,
) {
    if (scheduledNotices.isNotEmpty()) {
        item(key = "grp_members_scheduled_strip") {
            ScheduledNoticesSummaryStrip(
                scheduledNotices = scheduledNotices,
                onManageClick = onManageScheduledNotices,
            )
        }
    }

    item(key = "grp_members_role_card") {
        GroupActiveRoleCard(
            activeRoleTitle = activeRoleTitle,
            roleCount = totalRolesCount,
            canSendNotices = canSendNotices,
            canInvite = canInvite,
            onPostNotice = { modals.showPostNoticeFor = current },
            onInviteMember = { modals.showInviteFor = current },
        )
    }

    item(key = "grp_members_search") {
        val searchHint = if (totalMembersCount > 0) {
            pluralStringResource(FeatureSocialR.plurals.group_search_members_hint, totalMembersCount, totalMembersCount)
        } else {
            stringResource(FeatureSocialR.string.group_search_members_generic)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSearchTextField(
                value = memberSearch,
                onValueChange = { onMemberSearchChange(it) },
                accessibilityLabel = stringResource(FeatureSocialR.string.group_search_members_generic),
                placeholder = { Text(searchHint) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = {
                    Box {
                        val activeRoleFilter = selectedRoleFilter
                        val roleFilterStateDescription = if (activeRoleFilter != null) {
                            stringResource(FeatureSocialR.string.group_filter_roles_state_active, activeRoleFilter)
                        } else {
                            stringResource(FeatureSocialR.string.group_filter_role_all)
                        }
                        ThemedIconButton(
                            onClick = { onRoleFilterExpandedChange(true) },
                            stateDescription = roleFilterStateDescription,
                            activeContainer = activeRoleFilter != null,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                LinkpointIcons.System.Sliders,
                                contentDescription = stringResource(FeatureSocialR.string.group_filter_roles_cd),
                                tint = if (activeRoleFilter != null) cs.primary else cs.onSurfaceVariant,
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = roleFilterExpanded,
                            onDismissRequest = { onRoleFilterExpandedChange(false) },
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(FeatureSocialR.string.group_filter_role_all)) },
                                onClick = {
                                    onSelectedRoleFilterChange(null)
                                    onRoleFilterExpandedChange(false)
                                },
                            )
                            val roleTitles = (
                                groupRoles.map { it.title.ifBlank { it.name } } +
                                    membersState.members.map { it.title }
                                ).filter { it.isNotBlank() }.distinct().sorted()
                            roleTitles.forEach { roleLabel ->
                                ThemedDropdownMenuItem(
                                    text = { Text(roleLabel) },
                                    onClick = {
                                        onSelectedRoleFilterChange(roleLabel)
                                        onRoleFilterExpandedChange(false)
                                    },
                                )
                            }
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_member_search_input"),
            )
        }
    }

    item(key = "grp_members_inactivity_filters") {
        GroupMembersInactivityFilterRow(
            inactivityFilter = inactivityFilter,
            onInactivityFilterChange = onInactivityFilterChange,
            sortMode = memberSortMode,
            onSortModeChange = onMemberSortModeChange,
            canBulkTriage = canBulkTriage,
            selectionMode = selectionMode,
            onToggleSelectionMode = onToggleSelectionMode,
            eligibleVisibleCount = eligibleVisibleCount,
            allEligibleSelected = allEligibleSelected,
            onToggleSelectAllVisible = onToggleSelectAllVisible,
        )
    }

    if (selectionMode && skippedProtectedCount > 0) {
        item(key = "grp_members_protected_excluded_notice") {
            ThemedInlineStatusBanner(
                message = pluralStringResource(
                    FeatureSocialR.plurals.group_bulk_protected_skipped_warning,
                    skippedProtectedCount,
                    skippedProtectedCount,
                ),
                tone = StatusBadgeTone.WARNING,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("group_members_protected_excluded_banner"),
            )
        }
    }

    if (modals.ejectError != null) {
        item(key = "grp_eject_error") {
            ThemedInlineStatusBanner(
                message = modals.ejectError.orEmpty(),
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("group_eject_error"),
            )
        }
    }

    if (membersState.loading && membersState.members.isEmpty()) {
        item(key = "grp_members_loading") {
            SkeletonCardList(
                contentDescription = stringResource(FeatureSocialR.string.group_members_loading),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
            )
        }
    } else if (filteredMembers.isEmpty()) {
        item(key = "grp_members_empty") {
            Text(
                text = stringResource(FeatureSocialR.string.group_members_empty),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            )
        }
    } else {
        items(displayedMembers, key = { "member_${it.agentId}" }) { member ->
            val (resolvedName, profileNameArg) = resolveGroupMemberTargetNames(
                knownNames[member.agentId],
            )
            val roleDisplay = member.title.ifBlank {
                if (member.isOwner) stringResource(FeatureSocialR.string.group_member_owner_badge) else "—"
            }
            val statusDisplay = member.onlineStatus.ifBlank {
                stringResource(FeatureSocialR.string.group_member_status_unknown)
            }
            val isSelfMember = member.agentId == host.session.selfId
            val isFriendMember = member.agentId in friendIds
            val canEjectThisMember = canEject && !member.isOwner && member.agentId != host.session.selfId
            val canBanThisMember = canBanAccess &&
                banListState.capAvailable &&
                !member.isOwner &&
                member.agentId != host.session.selfId
            val canAssignRolesToMember = canManageMemberRoles
            GroupMemberCard(
                agentId = member.agentId,
                displayName = resolvedName,
                subtitle = "$roleDisplay · $statusDisplay",
                isSelf = isSelfMember,
                isFriend = isFriendMember,
                isConnected = isConnected,
                canAssignRoles = canAssignRolesToMember,
                canEject = canEjectThisMember,
                canBan = canBanThisMember,
                onOpenProfile = { host.openProfile(member.agentId, profileNameArg) },
                onSendIm = { host.imTarget.value = member.agentId to resolvedName },
                onOfferTeleport = {
                    val prompt = PendingTeleportPrompt(
                        targetId = member.agentId,
                        recipientName = resolvedName,
                        mode = TeleportMessageMode.OFFER,
                        isFriend = isFriendMember,
                    )
                    modals.pendingTeleportOffer = prompt to { msg ->
                        var failed = false
                        val dispatched = runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = showMemberSnackbar,
                        ) {
                            val _ = runCatching { host.session.offerTeleport(member.agentId, msg) }
                                .onFailure { err ->
                                    if (err is CancellationException || err is IllegalStateException) {
                                        throw err
                                    }
                                    failed = true
                                    val errorText = err.toUserFacingError(
                                        ctx,
                                        fallbackResId = FeatureSocialR.string.group_member_teleport_offer_failed,
                                    )
                                    showMemberSnackbar(errorText)
                                }
                        }
                        if (dispatched && !failed) {
                            showMemberSnackbar(
                                ctx.getString(FeatureSocialR.string.group_member_teleport_offer_sent, LocaleFormatters.isolateBidi(resolvedName)),
                            )
                        }
                    }
                },
                onAddFriend = {
                    var failed = false
                    val dispatched = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = showMemberSnackbar,
                    ) {
                        val _ = runCatching { host.session.sendFriendRequest(member.agentId) }
                            .onFailure { err ->
                                if (err is CancellationException || err is IllegalStateException) {
                                    throw err
                                }
                                failed = true
                                val msg = err.toUserFacingError(
                                    ctx,
                                    fallbackResId = FeatureSocialR.string.group_member_friend_request_failed,
                                )
                                showMemberSnackbar(msg)
                            }
                    }
                    if (dispatched && !failed) {
                        showMemberSnackbar(
                            ctx.getString(FeatureSocialR.string.group_member_friend_request_sent, LocaleFormatters.isolateBidi(resolvedName)),
                        )
                    }
                },
                onAssignRoles = {
                    val _ = runCatching {
                        if (groupRoles.isEmpty()) host.session.requestGroupRoles(current.id)
                        host.session.requestGroupRoleMembers(current.id)
                    }
                    modals.assignRolesTarget = current to member
                },
                onEject = { modals.confirmEject = current to member },
                onBan = { modals.confirmBanTarget = Triple(current, member.agentId, resolvedName) },
                selectionMode = selectionMode,
                isSelected = member.agentId in selectedMemberIds,
                isProtected = member.isOwner || isSelfMember,
                onToggleSelect = { onToggleMemberSelected(member.agentId) },
            )
        }

        val remainingTotal = maxOf(filteredMembers.size, totalMembersCount)
        if (displayedMembers.size < filteredMembers.size || membersState.loading) {
            item(key = "grp_members_load_more") {
                ThemedButton(
                    onClick = { onVisibleMemberLimitChange(visibleMemberLimit + 20) },
                    enabled = displayedMembers.size < filteredMembers.size,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(
                        stringResource(
                            FeatureSocialR.string.group_members_load_more,
                            displayedMembers.size,
                            remainingTotal,
                        ),
                    )
                }
            }
        }
    }
}

fun LazyListScope.groupDetailAdminTabItems(
    activeTab: GroupDetailTab,
    host: ViewerHost,
    current: GroupInfo,
    groupRoles: List<GroupRoleData>,
    roleMembersMap: Map<UUID, Map<UUID, Set<UUID>>>,
    effectivePowers: Long,
    ownerRoleId: UUID,
    banListState: GroupBanListState,
    canBanAccess: Boolean,
    knownNames: Map<UUID, String>,
    unbanFailedMsg: String,
    banSelectionMode: Boolean = false,
    onToggleBanSelectionMode: () -> Unit = {},
    selectedBanIds: Set<UUID> = emptySet(),
    onToggleBanSelected: (UUID) -> Unit = {},
    onClearBanSelection: () -> Unit = {},
    parcelsState: GroupParcelsState,
    accountingState: GroupAccountingState,
    totalContributedTier: Int?,
    canViewAccounting: Boolean,
    accountingSubView: GroupAccountingSubView,
    onAccountingSubViewChange: (GroupAccountingSubView) -> Unit,
    accountingInterval: Int,
    onAccountingIntervalChange: (Int) -> Unit,
    landTeleportError: String?,
    onLandTeleportErrorChange: (String?) -> Unit,
    teleportFailedMsg: String,
    landOfflineMsg: String,
    isConnected: Boolean,
    uiScope: CoroutineScope,
    modals: GroupsModalState,
    requestGroupParcelsSafe: () -> Unit,
    requestGroupAccountingSafe: (GroupAccountingSubView, Int) -> Unit,
    rolesLoadState: GroupInlineLoadState,
    onRetryRoles: () -> Unit,
) {
    when (activeTab) {
        GroupDetailTab.ROLES -> {
            groupRolesTabContent(
                roles = groupRoles,
                ownerRoleId = ownerRoleId,
                effectivePowers = effectivePowers,
                onCreateRole = { modals.roleEditorState = current to null },
                onEditRole = { role -> modals.roleEditorState = current to role },
                onDeleteRole = { role -> modals.confirmDeleteRole = current to role },
                rolesLoadState = rolesLoadState,
                onRetryRoles = onRetryRoles,
            )
        }

        GroupDetailTab.BANS -> {
            groupBansTabContent(
                banListState = banListState,
                canBanAccess = canBanAccess,
                knownNames = knownNames,
                actionError = modals.banActionError,
                onRefresh = {
                    modals.banActionError = null
                    val _ = uiScope.launch {
                        val _ = host.session.fetchGroupBanList(current.id)
                    }
                },
                onAddBan = { modals.showAddBanFor = current },
                onUnban = { entry ->
                    modals.banActionError = null
                    val _ = uiScope.launch {
                        val ok = host.session.unbanGroupMembers(current.id, listOf(entry.agentId))
                        if (!ok) modals.banActionError = unbanFailedMsg
                    }
                },
                selectionMode = banSelectionMode,
                onToggleSelectionMode = onToggleBanSelectionMode,
                selectedBanIds = selectedBanIds,
                onToggleBanSelected = onToggleBanSelected,
                onBulkUnban = { ids ->
                    modals.banActionError = null
                    val _ = uiScope.launch {
                        val ok = host.session.unbanGroupMembers(current.id, ids)
                        if (ok) {
                            onClearBanSelection()
                        } else {
                            modals.banActionError = unbanFailedMsg
                        }
                    }
                },
            )
        }

        GroupDetailTab.LAND_AND_MONEY -> {
            groupLandAndMoneyTabContent(
                groupId = current.id,
                personalContribution = current.contribution,
                totalContributed = totalContributedTier,
                parcelsState = parcelsState,
                accountingState = accountingState.copy(currentInterval = accountingInterval),
                canViewAccounting = canViewAccounting,
                activeSubView = accountingSubView,
                onSelectSubView = { subView ->
                    onAccountingSubViewChange(subView)
                    requestGroupAccountingSafe(subView, accountingInterval)
                },
                onSelectInterval = { newInterval ->
                    val clamped = newInterval.coerceAtLeast(0)
                    onAccountingIntervalChange(clamped)
                    requestGroupAccountingSafe(accountingSubView, clamped)
                },
                onApplyContribution = { amount ->
                    var result: GroupContributionResult = GroupContributionResult.NotConnected
                    val dispatched = runConnectedSessionAction(host.session) {
                        result = host.session.setGroupContribution(current.id, amount)
                    }
                    if (dispatched) result else GroupContributionResult.NotConnected
                },
                onTeleportToParcel = { parcel ->
                    onLandTeleportErrorChange(null)
                    val _ = uiScope.launch {
                        val ok = try {
                            host.session.teleportToParcel(parcel)
                        } catch (err: kotlinx.coroutines.CancellationException) {
                            throw err
                        } catch (_: Exception) {
                            false
                        }
                        if (!ok) onLandTeleportErrorChange(teleportFailedMsg)
                    }
                },
                onRefreshParcels = {
                    requestGroupParcelsSafe()
                },
                onRefreshAccounting = {
                    requestGroupAccountingSafe(accountingSubView, accountingInterval)
                },
                teleportError = landTeleportError,
            )
        }

        else -> Unit
    }
}
