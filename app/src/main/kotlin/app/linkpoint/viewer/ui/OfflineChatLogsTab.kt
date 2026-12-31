package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.CachedImPeer
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.ChatLogWindow
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.loadContacts
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun OfflineChatLogsTab(
    host: ViewerHost,
    account: OfflineHubAccountOption,
    hubHeaderContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pageSize = remember(host) { host.defaultChatLogDisplayWindow().coerceAtLeast(100) }

    var searchQuery by rememberSaveable(account.canonicalScope) { mutableStateOf("") }
    var debouncedQuery by remember(account.canonicalScope) { mutableStateOf("") }
    var selectedChannel by rememberSaveable(account.canonicalScope) { mutableStateOf(ChatLogStore.CHANNEL_ALL) }
    var displayLimit by remember(account.canonicalScope, debouncedQuery, selectedChannel) {
        mutableIntStateOf(pageSize)
    }
    var status by remember(account.canonicalScope) { mutableStateOf<OfflineChatStatus?>(null) }
    var replyTargetPeer by remember(account.canonicalScope) { mutableStateOf<ResolvedOfflineImPeer?>(null) }
    val cachedContacts by produceState(
        initialValue = emptyList(),
        key1 = account.gridKey,
    ) {
        value = withContext(Dispatchers.IO) {
            host.prefs.loadContacts(account.gridKey)
        }
    }
    val cachedPeers by produceState<List<CachedImPeer>>(
        initialValue = emptyList(),
        key1 = account.canonicalScope,
    ) {
        value = withContext(Dispatchers.IO) {
            host.offlineOutboxStore.loadImPeers(account.canonicalScope)
        }
    }
    var hasLoadedWindow by remember(account.canonicalScope, debouncedQuery, selectedChannel) {
        mutableStateOf(false)
    }
    var initialLoading by remember(account.canonicalScope, debouncedQuery, selectedChannel) {
        mutableStateOf(true)
    }
    var loadingMore by remember(account.canonicalScope, debouncedQuery, selectedChannel) {
        mutableStateOf(false)
    }
    val listState = key(account.canonicalScope, debouncedQuery, selectedChannel) {
        rememberLazyListState()
    }
    var window by remember(account.canonicalScope) {
        mutableStateOf(
            ChatLogWindow(
                records = emptyList(),
                totalStoredCount = 0,
                totalMatchingCount = 0,
                channels = listOf(ChatLogStore.CHANNEL_ALL to "All"),
                hasMore = false,
            ),
        )
    }

    LaunchedEffect(account.canonicalScope, searchQuery) {
        if (searchQuery.isEmpty()) {
            debouncedQuery = ""
        } else {
            delay(180L)
            debouncedQuery = searchQuery
        }
    }

    LaunchedEffect(account.canonicalScope, debouncedQuery, selectedChannel, displayLimit) {
        val isInitialLoad = !hasLoadedWindow
        if (isInitialLoad) {
            initialLoading = true
        } else {
            loadingMore = true
        }
        try {
            val loaded = withContext(Dispatchers.IO) {
                host.chatLogStore.loadWindow(
                    accountKey = account.canonicalScope,
                    query = debouncedQuery,
                    channelKey = selectedChannel,
                    limit = displayLimit,
                    legacyAccountKey = account.legacyAccountKey,
                )
            }
            window = loaded
            hasLoadedWindow = true
        } finally {
            initialLoading = false
            loadingMore = false
        }
    }

    val allChannelsLabel = stringResource(R.string.offline_hub_chat_all_channels_label)
    val selectedChannelLabel = remember(window.channels, selectedChannel, allChannelsLabel) {
        if (selectedChannel == ChatLogStore.CHANNEL_ALL) {
            allChannelsLabel
        } else {
            window.channels.firstOrNull { it.first == selectedChannel }?.second ?: selectedChannel
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                SafDocumentWriter.writeStream(
                    context = context,
                    uri = uri,
                    openErrorMessage = context.getString(R.string.offline_hub_chat_export_open_failed),
                ) { out ->
                    host.chatLogStore.exportPlainText(
                        accountKey = account.canonicalScope,
                        output = out,
                        accountLabel = account.displayLabel,
                        query = debouncedQuery,
                        channelKey = selectedChannel,
                        channelLabel = selectedChannelLabel,
                        legacyAccountKey = account.legacyAccountKey,
                    )
                }
            }
            status = result.fold(
                onSuccess = { count ->
                    OfflineChatStatus(
                        message = context.resources.getQuantityString(R.plurals.offline_hub_chat_export_saved, count, count),
                        isError = false,
                    )
                },
                onFailure = { err ->
                    OfflineChatStatus(
                        message = context.getString(
                            R.string.offline_hub_chat_export_failed,
                            err.message?.takeIf { it.isNotBlank() } ?: "—",
                        ),
                        isError = true,
                    )
                },
            )
        }
    }

    val look = LocalLinkpointLook.current
    val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("offline_hub_chat_tab"),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_chat_list"),
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
        ) {
            if (hubHeaderContent != null) {
                item(key = "offline_hub_header") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = headerExtraBottomSpace),
                    ) {
                        hubHeaderContent()
                    }
                }
            }
            item(key = "offline_hub_chat_controls") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = headerExtraBottomSpace),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.offline_hub_chat_stored_summary,
                                window.totalStoredCount,
                                window.totalStoredCount,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("offline_hub_chat_count"),
                        )
                        ThemedIconButton(
                            onClick = {
                                val safeName = account.residentName
                                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                                    .ifBlank { "linkpoint" }
                                val _ = exportLauncher.safeLaunch("linkpoint_chat_$safeName.txt") {
                                    status = OfflineChatStatus(
                                        message = context.getString(UiComponentsR.string.picker_file_unavailable),
                                        isError = true,
                                    )
                                }
                            },
                            enabled = window.totalMatchingCount > 0,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("offline_hub_chat_export_save"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Download,
                                contentDescription = stringResource(R.string.offline_hub_chat_export_save_cd),
                            )
                        }
                        ThemedIconButton(
                            onClick = {
                                scope.launch {
                                    val safeName = account.residentName
                                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                                        .ifBlank { "linkpoint" }
                                    val shareResult = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val sharedDir = prepareSharedChatExportDir(context.cacheDir)
                                            val shareFile = File(sharedDir, "linkpoint_chat_$safeName.txt")
                                            val exportedCount = FileOutputStream(shareFile).use { out ->
                                                host.chatLogStore.exportPlainText(
                                                    accountKey = account.canonicalScope,
                                                    output = out,
                                                    accountLabel = account.displayLabel,
                                                    query = debouncedQuery,
                                                    channelKey = selectedChannel,
                                                    channelLabel = selectedChannelLabel,
                                                    legacyAccountKey = account.legacyAccountKey,
                                                )
                                            }
                                            val uri = FileProvider.getUriForFile(
                                                context,
                                                "${context.packageName}.files",
                                                shareFile,
                                            )
                                            uri to exportedCount
                                        }
                                    }
                                    shareResult.fold(
                                        onSuccess = { (uri, _) ->
                                            val chooser = buildChatLogShareIntent(
                                                context = context,
                                                uri = uri,
                                                subject = context.getString(
                                                    R.string.offline_hub_chat_share_subject,
                                                    account.displayLabel,
                                                ),
                                            )
                                            val _ = runCatching {
                                                context.startActivity(chooser)
                                            }.onFailure { error ->
                                                if (error is CancellationException) throw error
                                                status = OfflineChatStatus(
                                                    message = context.getString(R.string.offline_hub_chat_share_unavailable),
                                                    isError = true,
                                                )
                                            }
                                        },
                                        onFailure = { error ->
                                            if (error is CancellationException) throw error
                                            status = OfflineChatStatus(
                                                message = context.getString(
                                                    R.string.offline_hub_chat_share_failed,
                                                    error.message?.takeIf { it.isNotBlank() } ?: "—",
                                                ),
                                                isError = true,
                                            )
                                        },
                                    )
                                }
                            },
                            enabled = window.totalMatchingCount > 0,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("offline_hub_chat_export_share"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Share,
                                contentDescription = stringResource(SocialR.string.offline_hub_chat_export_share_cd),
                            )
                        }
                    }

                    ThemedSearchTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text(stringResource(R.string.offline_hub_chat_search_label)) },
                        placeholder = { Text(stringResource(R.string.offline_hub_chat_search_placeholder)) },
                        leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                ThemedIconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("offline_hub_chat_search_clear"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.ClearInput,
                                        contentDescription = stringResource(R.string.offline_hub_chat_clear_search_cd),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("offline_hub_chat_search_input"),
                    )

                    if (window.channels.size > 1) {
                        ThemedFlowActionRow(
                            modifier = Modifier
                                .selectableGroup()
                                .testTag("offline_hub_chat_channels"),
                            horizontalSpacing = 6.dp,
                        ) {
                            for ((key, label) in window.channels) {
                                val chipLabel = if (key == ChatLogStore.CHANNEL_ALL) {
                                    stringResource(R.string.offline_hub_chat_all_channel, window.totalStoredCount)
                                } else {
                                    label
                                }
                                ThemedChip(
                                    label = chipLabel,
                                    selected = selectedChannel == key,
                                    role = Role.Tab,
                                    onClick = {
                                        selectedChannel = key
                                        displayLimit = pageSize
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("offline_hub_chat_channel_$key"),
                                )
                            }
                        }
                    }

                    status?.let { currentStatus ->
                        if (currentStatus.isError) {
                            ThemedInlineStatusBanner(
                                message = currentStatus.message,
                                tone = StatusBadgeTone.ERROR,
                                icon = LinkpointIcons.Status.ErrorOutline,
                                textStyle = MaterialTheme.typography.labelMedium,
                                liveRegionMode = LiveRegionMode.Assertive,
                                trailingAction = {
                                    ThemedIconButton(
                                        onClick = { status = null },
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("offline_hub_chat_status_dismiss"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.Close,
                                            contentDescription = stringResource(InventoryR.string.offline_hub_chat_dismiss_status_cd),
                                            tint = cs.error,
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("offline_hub_chat_status"),
                            )
                        } else {
                            Text(
                                text = currentStatus.message,
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.primary,
                                modifier = Modifier
                                    .linkpointPoliteStatus(currentStatus.message)
                                    .testTag("offline_hub_chat_status"),
                            )
                        }
                    }
                }
            }

            if (initialLoading) {
                item(key = "offline_hub_chat_loading") {
                    SkeletonCardList(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = LocalLinkpointDensity.current.listSpacing),
                    )
                }
            } else if (window.records.isEmpty()) {
                item(key = "offline_hub_chat_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            )
                            .testTag("offline_hub_chat_empty"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(
                                if (window.totalStoredCount == 0) {
                                    R.string.offline_hub_chat_empty
                                } else {
                                    R.string.offline_hub_chat_empty_search
                                },
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(
                    items = window.records,
                    key = { rec -> "${rec.timestampMs}_${rec.channelKey}_${rec.senderName}_${rec.message.hashCode()}" },
                ) { rec ->
                    val youLabel = stringResource(R.string.offline_hub_chat_you)
                    val locale = Locale.getDefault()
                    val tsLabel = remember(rec.timestampMs, locale) {
                        LocaleFormatters.formatLocalizedDateTime(rec.timestampMs, locale = locale)
                    }
                    ThemedCard(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing / 2),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (rec.outgoing) youLabel else rec.senderName.ifBlank { "—" },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (rec.outgoing) contentCs.primary else contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                                Text(
                                    text = tsLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = rec.channelLabel.ifBlank { rec.channelKey },
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = rec.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurface,
                            )
                            val resolvedPeer = remember(rec, cachedPeers, cachedContacts) {
                                OfflineCompanionHubLogic.resolveImPeerForChatRecord(
                                    record = rec,
                                    cachedPeers = cachedPeers,
                                    cachedContacts = cachedContacts,
                                )
                            }
                            if (resolvedPeer != null) {
                                ThemedButton(
                                    onClick = { replyTargetPeer = resolvedPeer },
                                    variant = ThemedButtonVariant.TONAL,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("offline_hub_chat_queue_im_${rec.channelKey}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Comms.Reply,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.offline_hub_chat_queue_im_reply))
                                }
                            }
                        }
                    }
                }
                if (window.hasMore) {
                    item(key = "load_more") {
                        val remaining = (window.totalMatchingCount - window.records.size).coerceAtLeast(0)
                        ThemedButton(
                            onClick = {
                                if (!loadingMore) {
                                    loadingMore = true
                                    displayLimit += pageSize
                                }
                            },
                            enabled = !loadingMore,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_hub_chat_load_more"),
                        ) {
                            if (loadingMore) {
                                LinkpointLoadingState(
                                    layout = LinkpointLoadingLayout.Inline,
                                    size = 18.dp,
                                    label = stringResource(R.string.offline_hub_chat_loading_more),
                                    contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: LinkpointLoadingLayout.Inline inside load-more button
                                    modifier = Modifier.testTag("offline_hub_chat_load_more_loading"),
                                )
                            } else {
                                Text(pluralStringResource(R.plurals.offline_hub_chat_load_more, remaining, remaining))
                            }
                        }
                    }
                }
            }
        }
    }

    replyTargetPeer?.let { peer ->
        OfflineOutboxImReplyDialog(
            recipientName = peer.displayName,
            initialBody = "",
            isEditing = false,
            onDismiss = { replyTargetPeer = null },
            onSave = { body, onError ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        host.offlineOutboxStore.enqueueImReply(
                            accountScope = account.canonicalScope,
                            peerId = peer.peerId,
                            peerDisplayName = peer.displayName,
                            messageBody = body,
                        )
                    }
                    when (result) {
                        is OfflineOutboxResult.Ok -> {
                            replyTargetPeer = null
                            status = OfflineChatStatus(
                                message = context.getString(R.string.offline_outbox_im_queued_status, peer.displayName),
                                isError = false,
                            )
                        }

                        is OfflineOutboxResult.Error -> {
                            onError(formatOfflineOutboxError(context, result.code, result.detail))
                        }
                    }
                }
            },
        )
    }
}
