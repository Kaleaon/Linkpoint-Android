package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNoticeDigestRefreshState
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun GroupsNoticesDigestSubView(
    host: ViewerHost,
    groups: List<GroupInfo>,
    mergedNotices: List<GroupNoticeDigestItem>,
    refreshState: GroupNoticeDigestRefreshState,
    cachedLastRefreshedAtMs: Long?,
    isConnected: Boolean,
    disconnectedMsg: String,
    uiScope: CoroutineScope,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var attachmentsOnly by rememberSaveable { mutableStateOf(false) }
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    var sortMode by rememberSaveable { mutableStateOf(GroupNoticeSortMode.DATE_DESC) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var selectedGroupFilterId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedGroupFilter = remember(selectedGroupFilterId) {
        selectedGroupFilterId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    }
    var expandedNoticeId by remember { mutableStateOf<UUID?>(null) }
    var loadingNoticeId by remember { mutableStateOf<UUID?>(null) }
    var noticeLoadError by remember { mutableStateOf<Pair<UUID, String>?>(null) }
    var noticeLoadAttempt by remember { mutableIntStateOf(0) }
    var autoRefreshTriggered by remember { mutableStateOf(false) }

    val noticeLoadFailedMsg = stringResource(ViewerResourceBridge.stringResByName("group_notice_load_failed", "Could not load notice body."))
    val noticeLoadTimeoutMsg = stringResource(ViewerResourceBridge.stringResByName("group_notice_load_timeout", "Timed out loading notice."))

    val liveNoticeById = remember(mergedNotices) {
        mergedNotices.mapNotNull { item -> item.liveNotice?.let { item.noticeId to it } }.toMap()
    }

    fun requestNoticeBodySafe(groupId: UUID, noticeId: UUID) {
        if (!host.isDigestNoticeActionAllowed(groupId, noticeId)) return
        noticeLoadError = null
        loadingNoticeId = noticeId
        noticeLoadAttempt++
        var errorMsg: String? = null
        val dispatched = try {
            runConnectedSessionAction(
                session = host.session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { errorMsg = it },
            ) {
                host.session.requestGroupNoticeBody(noticeId)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            errorMsg = e.toUserFacingError(ctx, fallbackMessage = noticeLoadFailedMsg)
            false
        }
        if (!dispatched) {
            loadingNoticeId = null
            noticeLoadError = noticeId to (errorMsg ?: noticeLoadFailedMsg)
        }
    }

    // Trigger one paced background refresh on first open while connected if not refreshed yet.
    LaunchedEffect(isConnected, groups.size, refreshState.lastRefreshedAtMs) {
        if (isConnected && !autoRefreshTriggered && groups.isNotEmpty() &&
            refreshState.lastRefreshedAtMs == null && !refreshState.isRefreshing
        ) {
            autoRefreshTriggered = true
            val _ = host.session.refreshGroupNoticeDigest()
        }
    }

    LaunchedEffect(loadingNoticeId, noticeLoadError, liveNoticeById) {
        val target = loadingNoticeId
        if (target != null && liveNoticeById.containsKey(target)) {
            loadingNoticeId = null
        }
        val failedTarget = noticeLoadError?.first
        if (failedTarget != null && liveNoticeById.containsKey(failedTarget)) {
            noticeLoadError = null
        }
    }

    LaunchedEffect(loadingNoticeId, noticeLoadAttempt) {
        val target = loadingNoticeId ?: return@LaunchedEffect
        delay(GROUP_INLINE_LOAD_TIMEOUT_MS)
        if (loadingNoticeId == target && !liveNoticeById.containsKey(target)) {
            loadingNoticeId = null
            noticeLoadError = target to noticeLoadTimeoutMsg
        }
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val filteredNotices = remember(
        mergedNotices,
        searchQuery,
        selectedGroupFilter,
        attachmentsOnly,
        unreadOnly,
        sortMode,
        activeLocaleTags,
        defaultLocale,
    ) {
        GroupNoticeSortFilter.filterAndSortDigest(
            items = mergedNotices,
            query = searchQuery,
            groupIdFilter = selectedGroupFilter,
            attachmentsOnly = attachmentsOnly,
            unreadOnly = unreadOnly,
            sortMode = sortMode,
            locale = defaultLocale,
        )
    }

    val groupChipEntries = remember(mergedNotices, groups) {
        val counts = LinkedHashMap<UUID, Int>()
        val names = LinkedHashMap<UUID, String>()
        for (g in groups) {
            if (g.name.isNotBlank() && g.name != "—") {
                names[g.id] = g.name
            }
        }
        for (item in mergedNotices) {
            counts[item.groupId] = (counts[item.groupId] ?: 0) + 1
            if (item.groupId !in names && item.groupName.isNotBlank() && item.groupName != "—") {
                names[item.groupId] = item.groupName
            }
        }
        counts.entries
            .sortedByDescending { it.value }
            .map { (id, count) -> Triple(id, names[id] ?: "—", count) }
    }

    val effectiveUpdatedAtMs = refreshState.lastRefreshedAtMs ?: cachedLastRefreshedAtMs
    val formattedUpdatedAt = remember(effectiveUpdatedAtMs, activeLocaleTags, defaultLocale) {
        effectiveUpdatedAtMs?.let { GroupNoticeSortFilter.formatTimestampMs(it, locale = defaultLocale) }
    }

    val look = LocalLinkpointLook.current
    val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)

    ResponsiveLazyColumn(
        modifier = Modifier.fillMaxSize(),
        listModifier = Modifier.testTag("groups_notices_digest_list"),
        maxWidth = 760.dp,
        applyShellOverlayBottomPadding = true,
    ) {
        item(key = "digest_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = headerExtraBottomSpace),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.group_notices_digest_title, mergedNotices.size),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        modifier = Modifier.testTag("groups_digest_title"),
                    )
                    val statusText = when {
                        refreshState.isRefreshing -> pluralStringResource(
                            FeatureSocialR.plurals.group_notices_digest_refresh_progress,
                            refreshState.totalGroups,
                            refreshState.completedGroups,
                            refreshState.totalGroups,
                        )

                        formattedUpdatedAt != null -> stringResource(
                            FeatureSocialR.string.group_notices_digest_updated_at,
                            formattedUpdatedAt,
                        )

                        mergedNotices.any { it.fromCache } -> stringResource(
                            FeatureSocialR.string.group_notices_digest_cached_status,
                        )

                        else -> null
                    }
                    if (statusText != null) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("groups_digest_status"),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = {
                        val _ = runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                        ) {
                            val _ = host.session.refreshGroupNoticeDigest()
                        }
                    },
                    enabled = isConnected,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("groups_digest_refresh_button"),
                ) {
                    if (refreshState.isRefreshing) {
                        CrystalLoader(
                            modifier = Modifier
                                .size(18.dp)
                                .testTag("groups_digest_refresh_progress"),
                            variant = CrystalLoaderVariant.Inline,
                            contentDescription = null,
                        )
                    } else {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("group_notices_refresh_cd", "Refresh group notices")),
                        )
                    }
                }
            }
        }

        item(key = "digest_controls") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = headerExtraBottomSpace),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedSearchTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("group_notices_search_placeholder", "Search notices…")),
                    placeholder = { Text(stringResource(ViewerResourceBridge.stringResByName("group_notices_search_placeholder", "Search notices…"))) },
                    leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            ThemedIconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("groups_digest_search_clear"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("group_notices_search_clear_cd", "Clear notice search")),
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
                        .testTag("groups_digest_search_input"),
                )

                ThemedFlowActionRow {
                    ThemedChip(
                        selected = attachmentsOnly,
                        onClick = { attachmentsOnly = !attachmentsOnly },
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Comms.Attach,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("group_notices_filter_attachments", "Attachments"))) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("groups_digest_attachments_filter_chip"),
                    )
                    ThemedChip(
                        selected = unreadOnly,
                        onClick = { unreadOnly = !unreadOnly },
                        label = { Text(stringResource(FeatureSocialR.string.group_notices_filter_unread)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("groups_digest_unread_filter_chip"),
                    )
                    Box {
                        val sortLabelRes = when (sortMode) {
                            GroupNoticeSortMode.DATE_DESC -> ViewerResourceBridge.stringResByName("group_notices_sort_date_desc", "Newest first")
                            GroupNoticeSortMode.DATE_ASC -> ViewerResourceBridge.stringResByName("group_notices_sort_date_asc", "Oldest first")
                            GroupNoticeSortMode.SUBJECT_ASC -> ViewerResourceBridge.stringResByName("group_notices_sort_subject_asc", "Subject (A–Z)")
                            GroupNoticeSortMode.SENDER_ASC -> ViewerResourceBridge.stringResByName("group_notices_sort_sender_asc", "Sender (A–Z)")
                        }
                        ThemedChip(
                            selected = sortMode != GroupNoticeSortMode.DATE_DESC,
                            onClick = { sortMenuExpanded = true },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.System.Sliders,
                                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("group_notices_sort_cd", "Sort group notices")),
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text(stringResource(sortLabelRes)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("groups_digest_sort_button"),
                        )
                        ThemedDropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false },
                        ) {
                            GroupNoticeSortMode.entries.forEach { mode ->
                                val modeLabelRes = when (mode) {
                                    GroupNoticeSortMode.DATE_DESC -> ViewerResourceBridge.stringResByName("group_notices_sort_date_desc", "Newest first")
                                    GroupNoticeSortMode.DATE_ASC -> ViewerResourceBridge.stringResByName("group_notices_sort_date_asc", "Oldest first")
                                    GroupNoticeSortMode.SUBJECT_ASC -> ViewerResourceBridge.stringResByName("group_notices_sort_subject_asc", "Subject (A–Z)")
                                    GroupNoticeSortMode.SENDER_ASC -> ViewerResourceBridge.stringResByName("group_notices_sort_sender_asc", "Sender (A–Z)")
                                }
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(modeLabelRes)) },
                                    trailingIcon = if (sortMode == mode) {
                                        { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                    selected = sortMode == mode,
                                    onClick = {
                                        sortMode = mode
                                        sortMenuExpanded = false
                                    },
                                    modifier = Modifier.testTag(
                                        "groups_digest_sort_option_${mode.name.lowercase()}",
                                    ),
                                )
                            }
                        }
                    }
                }

                if (groupChipEntries.size > 1 || selectedGroupFilter != null) {
                    ThemedFlowActionRow(
                        modifier = Modifier.selectableGroup(),
                        horizontalSpacing = 6.dp,
                    ) {
                        ThemedChip(
                            selected = selectedGroupFilter == null,
                            onClick = { selectedGroupFilterId = null },
                            label = { Text(stringResource(FeatureSocialR.string.social_info_all)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("groups_digest_group_chip_all"),
                        )
                        groupChipEntries.forEach { (groupId, groupName, count) ->
                            ThemedChip(
                                selected = selectedGroupFilter == groupId,
                                onClick = {
                                    selectedGroupFilterId = if (selectedGroupFilter == groupId) {
                                        null
                                    } else {
                                        groupId.toString()
                                    }
                                },
                                label = {
                                    Text(
                                        text = "${LocaleFormatters.isolateBidi(groupName)} ($count)",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("groups_digest_group_chip_$groupId"),
                            )
                        }
                    }
                }
            }
        }

        if (mergedNotices.isEmpty()) {
            item(key = "digest_empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.sectionSpacing)
                        .testTag("groups_digest_empty_state"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureSocialR.string.group_notices_digest_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        } else if (filteredNotices.isEmpty()) {
            item(key = "digest_empty_filter") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.sectionSpacing)
                        .testTag("groups_digest_empty_filter_state"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("group_notices_empty_filter", "No notices match the current filter.")),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    ThemedButton(
                        onClick = {
                            searchQuery = ""
                            attachmentsOnly = false
                            unreadOnly = false
                            selectedGroupFilterId = null
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("groups_digest_filter_reset_button"),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("group_notices_filter_reset", "Clear filters")))
                    }
                }
            }
        } else {
            items(filteredNotices, key = { it.noticeId }) { item ->
                val isExpanded = expandedNoticeId == item.noticeId
                val isLoading = loadingNoticeId == item.noticeId
                val loadedNotice = item.liveNotice
                val noticeError = noticeLoadError?.takeIf { it.first == item.noticeId }?.second
                val formattedDate = remember(item.timestampMs, activeLocaleTags, defaultLocale) {
                    GroupNoticeSortFilter.formatTimestampMs(item.timestampMs, locale = defaultLocale)
                }
                val attachmentLabel = if (item.hasAttachment) {
                    val base = item.attachmentName
                        ?: item.attachmentTypeLabel
                        ?: stringResource(ViewerResourceBridge.stringResByName("group_notice_attachment_generic", "Attachment"))
                    when (item.attachmentState) {
                        NoticeAttachmentState.ACCEPTED ->
                            "$base · ${stringResource(FeatureSocialR.string.social_info_saved_to_inventory)}"

                        NoticeAttachmentState.DECLINED ->
                            "$base · ${stringResource(FeatureSocialR.string.social_info_declined)}"

                        NoticeAttachmentState.AVAILABLE -> base
                    }
                } else {
                    null
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                ) {
                    ThemedCard(
                        onClick = {
                            if (host.isDigestNoticeActionAllowed(item.groupId, item.noticeId)) {
                                host.markDigestNoticeRead(item.noticeId)
                            }
                            if (isExpanded) {
                                expandedNoticeId = null
                                if (loadingNoticeId == item.noticeId) {
                                    loadingNoticeId = null
                                }
                                if (noticeLoadError?.first == item.noticeId) {
                                    noticeLoadError = null
                                }
                            } else {
                                expandedNoticeId = item.noticeId
                                if (loadedNotice == null) {
                                    requestNoticeBodySafe(item.groupId, item.noticeId)
                                } else {
                                    loadingNoticeId = null
                                    if (noticeLoadError?.first == item.noticeId) {
                                        noticeLoadError = null
                                    }
                                }
                            }
                        },
                        borderColor = if (isExpanded) cs.primary else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("groups_digest_row_${item.noticeId}"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Icon(
                                LinkpointIcons.Comms.GroupNotice,
                                contentDescription = null,
                                tint = if (!item.isRead) contentCs.primary else contentCs.onSurfaceVariant,
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                ) {
                                    Text(
                                        text = LocaleFormatters.isolateBidi(item.groupName.ifBlank { "—" }),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = contentCs.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .testTag("groups_digest_group_${item.noticeId}"),
                                    )
                                    if (!item.isRead) {
                                        Text(
                                            text = stringResource(FeatureSocialR.string.group_notices_digest_unread_badge),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = contentCs.tertiary,
                                            modifier = Modifier.testTag("groups_digest_unread_badge_${item.noticeId}"),
                                        )
                                    }
                                }
                                Text(
                                    text = item.subject.ifBlank {
                                        stringResource(ViewerResourceBridge.stringResByName("group_notice_no_subject", "(No Subject)"))
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (!item.isRead) FontWeight.Bold else FontWeight.Medium,
                                )
                                val senderText = stringResource(
                                    ViewerResourceBridge.stringResByName("social_info_by_sender", "By %1\$s"),
                                    LocaleFormatters.isolateBidi(item.fromName.ifBlank { "—" }),
                                )
                                val metaText = if (formattedDate != null) {
                                    "$senderText · $formattedDate"
                                } else {
                                    senderText
                                }
                                Text(
                                    text = metaText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                    modifier = Modifier.testTag("groups_digest_meta_${item.noticeId}"),
                                )
                                if (attachmentLabel != null) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Comms.Attach,
                                            contentDescription = null,
                                            tint = contentCs.secondary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = attachmentLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentCs.secondary,
                                            modifier = Modifier.testTag("groups_digest_attachment_${item.noticeId}"),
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
                                            ViewerResourceBridge.stringResByName("group_notice_hide", "Hide")
                                        } else {
                                            ViewerResourceBridge.stringResByName("social_info_read", "Read")
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = contentCs.primary,
                                )
                            }
                        }
                    }

                    if (isExpanded) {
                        if (loadedNotice != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("groups_digest_inline_body_${item.noticeId}"),
                            ) {
                                GroupNoticeCard(
                                    notice = loadedNotice,
                                    host = host,
                                    exportScope = uiScope,
                                    showGroupName = true,
                                    digestScoped = true,
                                )
                            }
                        } else if (isLoading) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp)
                                    .linkpointPoliteStatus()
                                    .testTag("groups_digest_inline_loading_${item.noticeId}"),
                            ) {
                                SkeletonDetail(
                                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("group_notice_loading", "Loading notice…")),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        } else if (noticeError != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp)
                                    .testTag("groups_digest_inline_error_${item.noticeId}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                Text(
                                    text = noticeError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.error,
                                    modifier = Modifier.weight(1f),
                                )
                                ThemedEntityActionButton(
                                    actionLabel = stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")),
                                    entityName = item.subject,
                                    fallbackEntity = item.groupName,
                                    onClick = { requestNoticeBodySafe(item.groupId, item.noticeId) },
                                    style = EntityActionButtonStyle.OUTLINED,
                                    modifier = Modifier.testTag("groups_digest_retry_${item.noticeId}"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
