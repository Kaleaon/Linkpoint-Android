package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ChatHistoryHydrator
import app.linkpoint.viewer.data.ChatLogExportRequest
import app.linkpoint.viewer.data.ChatLogNavigationTarget
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.ChatLogWindow
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.autoAcceptFriendTp
import app.linkpoint.viewer.data.autoAwayOnBackground
import app.linkpoint.viewer.data.autoAwayTimeoutSeconds
import app.linkpoint.viewer.data.autoResponseEnabled
import app.linkpoint.viewer.data.autoResponseMessage
import app.linkpoint.viewer.data.autoResponseMutedEnabled
import app.linkpoint.viewer.data.autoResponseMutedMessage
import app.linkpoint.viewer.data.autoResponseNonFriendsEnabled
import app.linkpoint.viewer.data.autoResponseNonFriendsMessage
import app.linkpoint.viewer.data.awayMessage
import app.linkpoint.viewer.data.busyAutoDeclineInventory
import app.linkpoint.viewer.data.busyAutoDeclineTp
import app.linkpoint.viewer.data.busyExemptFriendsFromTpDecline
import app.linkpoint.viewer.data.busyMessage
import app.linkpoint.viewer.data.chatLogsEnabled
import app.linkpoint.viewer.data.serverDmHistorySyncEnabled
import app.linkpoint.viewer.data.syncAndroidDndToBusy
import app.linkpoint.viewer.data.vipFriendsSkipAutoReply
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID

private val chatLogTimeFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)

/** Returns the Material icon representing [PresenceStatus]. */
internal fun PresenceStatus.icon(): ImageVector = when (this) {
    PresenceStatus.ONLINE -> LinkpointIcons.Status.CheckCircle
    PresenceStatus.AWAY -> LinkpointIcons.Status.PresenceAway
    PresenceStatus.BUSY -> LinkpointIcons.Status.DoNotDisturb
}

/**
 * Searchable, per-account app-private Chat & IM log history sheet with channel filters,
 * SAF plain-text export (`CreateDocument`), and Android Share sheet support.
 */
private enum class ChatLogTimeWindow(val durationMs: Long?) {
    ALL(null),
    LAST_HOUR(60L * 60L * 1000L),
    LAST_3_HOURS(3L * 60L * 60L * 1000L),
    LAST_24_HOURS(24L * 60L * 60L * 1000L),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatLogHistorySheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onOpenLocal: (() -> Unit)? = null,
    onOpenIm: ((peerId: UUID, peerName: String) -> Unit)? = null,
    onOpenGroup: ((groupId: UUID, groupName: String) -> Unit)? = null,
    initialChannelKey: String = ChatLogStore.CHANNEL_ALL,
    initialQuery: String = "",
    initialIcOnly: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val logsEnabled by host.chatLogsEnabled.collectAsStateWithLifecycle()
    val serverDmSyncEnabled by host.serverDmHistorySyncEnabled.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val selfId = host.session.selfId
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val activeGrid by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val openedAccount = remember(host) { host.captureChatLogAccountScope() }
    LaunchedEffect(connectionState, activeGrid, selfId) {
        if (openedAccount != host.captureChatLogAccountScope()) onDismiss()
    }
    // Never keep the previous account's transcript rendered after a context change.
    if (openedAccount != host.captureChatLogAccountScope()) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val initialDisplayLimit = remember(host.deviceTier) { host.defaultChatLogDisplayWindow() }
    var displayLimit by remember { mutableIntStateOf(initialDisplayLimit) }
    var window by remember {
        mutableStateOf(
            ChatLogWindow(
                records = emptyList(),
                totalStoredCount = 0,
                totalMatchingCount = 0,
                channels = listOf(ChatLogStore.CHANNEL_ALL to context.getString(R.string.social_logs_channel_all)),
                hasMore = false,
            ),
        )
    }
    var loading by remember { mutableStateOf(true) }
    var searchQuery by remember(initialQuery) { mutableStateOf(initialQuery) }
    var debouncedQuery by remember(initialQuery) { mutableStateOf(initialQuery) }
    var selectedChannel by remember(initialChannelKey) { mutableStateOf(initialChannelKey) }
    var icOnly by remember(initialIcOnly) { mutableStateOf(initialIcOnly) }
    var timeWindow by remember { mutableStateOf(ChatLogTimeWindow.ALL) }
    var filtered by remember { mutableStateOf<List<ChatLogRecord>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var reloadRevision by remember { mutableIntStateOf(0) }

    val channels = window.channels
    val allChannelsLabel = stringResource(R.string.social_logs_channel_all_channels)
    val allChannelChipLabel =
        stringResource(R.string.social_logs_channel_all_count, window.totalStoredCount)
    val authorYouLabel = stringResource(R.string.social_logs_author_you)
    val authorIncomingLabel = stringResource(R.string.social_logs_author_incoming)
    val authorOutgoingLabel = stringResource(R.string.social_logs_author_outgoing)
    val selectedChannelLabel =
        remember(channels, selectedChannel, allChannelsLabel) {
            if (selectedChannel == ChatLogStore.CHANNEL_ALL) {
                allChannelsLabel
            } else {
                channels.firstOrNull { it.first == selectedChannel }?.second ?: selectedChannel
            }
        }

    LaunchedEffect(searchQuery) {
        if (searchQuery == debouncedQuery) return@LaunchedEffect
        if (searchQuery.isEmpty()) {
            debouncedQuery = ""
        } else {
            delay(180L)
            debouncedQuery = searchQuery
        }
    }

    LaunchedEffect(debouncedQuery, selectedChannel, icOnly, timeWindow, displayLimit, reloadRevision) {
        loading = true
        val startTimestampMs = timeWindow.durationMs?.let { System.currentTimeMillis() - it }
        val loaded =
            host.loadChatLogWindow(
                query = debouncedQuery,
                channelKey = selectedChannel,
                limit = displayLimit,
                icOnly = icOnly,
                startTimestampMs = startTimestampMs,
                accountScope = openedAccount,
            )
        val refined =
            withContext(Dispatchers.Default) {
                ChatLogStore.filter(
                    records = loaded.records,
                    query = debouncedQuery,
                    channelKey = selectedChannel,
                    icOnly = icOnly,
                    startTimestampMs = startTimestampMs,
                )
            }
        window = loaded
        filtered = refined
        loading = false
    }

    fun captureExportRequest() = ChatLogExportRequest(
        account = openedAccount,
        query = searchQuery,
        channelKey = selectedChannel,
        channelLabel = selectedChannelLabel,
        icOnly = icOnly,
        startTimestampMs = timeWindow.durationMs?.let { System.currentTimeMillis() - it },
    )
    var pendingExport by remember { mutableStateOf<ChatLogExportRequest?>(null) }

    val exportLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("text/plain"),
        ) { uri ->
            val request = pendingExport
            pendingExport = null
            if (uri == null || request == null || request.account != host.captureChatLogAccountScope()) {
                return@rememberLauncherForActivityResult
            }
            scope.launch {
                val result =
                    withContext(Dispatchers.IO) {
                        SafDocumentWriter.writeStream(
                            context = context,
                            uri = uri,
                            openErrorMessage = context.getString(R.string.social_logs_export_open_failed),
                        ) { out ->
                            host.exportChatLogsToStream(output = out, request = request)
                        }
                    }
                statusMessage =
                    result.fold(
                        onSuccess = { exportedCount ->
                            context.resources.getQuantityString(R.plurals.social_logs_status_saved_lines, exportedCount, exportedCount)
                        },
                        onFailure = {
                            context.getString(
                                R.string.social_logs_status_export_failed,
                                it.message ?: context.getString(R.string.social_logs_unknown_error),
                            )
                        },
                    )
            }
        }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = stringResource(R.string.social_presence_and_logs_chat_im_logs),
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("chat_log_history_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        ViewportBoundedSheetBody(
            modifier = Modifier.padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
            maxHeight = 620.dp,
            horizontalPadding = LocalLinkpointDensity.current.sectionSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            header = {
                AdaptiveCompactEntityHeader(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                    leading = {
                        Icon(LinkpointIcons.Nav.History, contentDescription = null, tint = cs.primary)
                    },
                    title = {
                        Text(
                            text = stringResource(R.string.social_presence_and_logs_chat_im_logs),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text =
                            stringResource(
                                R.string.social_presence_and_logs_stored_lines,
                                openedAccount.accountLabel,
                                window.totalStoredCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailing = {
                        ThemedIconButton(
                            onClick = {
                                val request = captureExportRequest()
                                if (request.account != host.captureChatLogAccountScope()) {
                                    onDismiss()
                                    return@ThemedIconButton
                                }
                                pendingExport = request
                                val safeName =
                                    request.account.accountLabel
                                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                                        .ifBlank { "linkpoint" }
                                val _ = exportLauncher.safeLaunch("linkpoint_chat_$safeName.txt") {
                                    pendingExport = null
                                    statusMessage = context.getString(R.string.picker_file_unavailable)
                                }
                            },
                            enabled = window.totalMatchingCount > 0,
                            modifier =
                            Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_logs_save_button"),
                        ) {
                            Icon(LinkpointIcons.Action.Download, contentDescription = stringResource(R.string.social_logs_save_text_cd))
                        }
                        ThemedIconButton(
                            onClick = {
                                val request = captureExportRequest()
                                if (request.account != host.captureChatLogAccountScope()) {
                                    onDismiss()
                                    return@ThemedIconButton
                                }
                                scope.launch {
                                    val safeName =
                                        request.account.accountLabel
                                            .replace(Regex("[^A-Za-z0-9._-]"), "_")
                                            .ifBlank { "linkpoint" }
                                    val shareResult =
                                        withContext(Dispatchers.IO) {
                                            runCatching {
                                                val sharedDir = prepareSharedChatExportDir(context.cacheDir)
                                                // Never overwrite an already granted URI with a later account/filter export.
                                                val shareFile = File.createTempFile("linkpoint_chat_${safeName.take(64)}_", ".txt", sharedDir)
                                                val exportedCount =
                                                    FileOutputStream(shareFile).use { out ->
                                                        host.exportChatLogsToStream(output = out, request = request)
                                                    }
                                                val uri =
                                                    FileProvider.getUriForFile(
                                                        context,
                                                        "${context.packageName}.files",
                                                        shareFile,
                                                    )
                                                uri to exportedCount
                                            }
                                        }
                                    shareResult.fold(
                                        onSuccess = { (uri, _) ->
                                            if (request.account != host.captureChatLogAccountScope()) return@fold
                                            val chooser =
                                                buildChatLogShareIntent(
                                                    context = context,
                                                    uri = uri,
                                                    subject = context.getString(
                                                        R.string.social_logs_share_subject,
                                                        openedAccount.accountLabel,
                                                    ),
                                                )
                                            val _ =
                                                runCatching {
                                                    context.startActivity(chooser)
                                                }.onFailure { error ->
                                                    if (error is CancellationException) throw error
                                                    statusMessage = context.getString(R.string.shell_logs_share_unavailable)
                                                }
                                        },
                                        onFailure = {
                                            val errDetail = it.message?.takeIf { m -> m.isNotBlank() }
                                                ?: context.getString(R.string.shell_dest_unknown_error)
                                            statusMessage = context.getString(R.string.shell_logs_share_failed, errDetail)
                                        },
                                    )
                                }
                            },
                            enabled = window.totalMatchingCount > 0,
                            modifier =
                            Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_logs_share_button"),
                        ) {
                            Icon(LinkpointIcons.Action.Share, contentDescription = stringResource(R.string.offline_hub_chat_export_share_cd))
                        }
                        ThemedIconButton(
                            onClick = { confirmClear = true },
                            enabled = window.totalStoredCount > 0,
                            modifier =
                            Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_logs_clear_button"),
                        ) {
                            Icon(LinkpointIcons.Action.DeleteOutline, contentDescription = stringResource(R.string.social_logs_clear_cd), tint = cs.error)
                        }
                    },
                )
            },
            body = { listModifier ->
                val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
                ResponsiveLazyColumn(
                    modifier = listModifier.testTag("chat_logs_body_list"),
                    contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: parent ThemedBottomSheet already applies sheet padding
                ) {
                    item(key = "chat_logs_controls") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = headerExtraBottomSpace),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            ThemedSwitchRow(
                                title = stringResource(R.string.social_logs_record_title),
                                summary = stringResource(R.string.social_logs_record_summary),
                                checked = logsEnabled,
                                onCheckedChange = { host.setChatLogsEnabled(it) },
                                modifier = Modifier.testTag("chat_logs_enable_switch"),
                            )

                            ThemedSwitchRow(
                                title = stringResource(R.string.social_logs_sync_dm_title),
                                summary = stringResource(R.string.social_logs_sync_dm_summary),
                                checked = serverDmSyncEnabled,
                                onCheckedChange = { host.setServerDmHistorySyncEnabled(it) },
                                modifier = Modifier.testTag("server_dm_history_sync_switch"),
                            )

                            ThemedSwitchRow(
                                title = stringResource(R.string.social_logs_ic_only_title),
                                summary = stringResource(R.string.social_logs_ic_only_summary),
                                checked = icOnly,
                                onCheckedChange = {
                                    icOnly = it
                                    displayLimit = initialDisplayLimit
                                },
                                modifier = Modifier.testTag("chat_logs_ic_only_switch"),
                            )

                            ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                                for (option in ChatLogTimeWindow.entries) {
                                    val labelRes = when (option) {
                                        ChatLogTimeWindow.ALL -> R.string.social_logs_range_all
                                        ChatLogTimeWindow.LAST_HOUR -> R.string.social_logs_range_1h
                                        ChatLogTimeWindow.LAST_3_HOURS -> R.string.social_logs_range_3h
                                        ChatLogTimeWindow.LAST_24_HOURS -> R.string.social_logs_range_24h
                                    }
                                    ThemedChip(
                                        label = stringResource(labelRes),
                                        selected = timeWindow == option,
                                        onClick = {
                                            timeWindow = option
                                            displayLimit = initialDisplayLimit
                                        },
                                        modifier = Modifier.testTag("chat_logs_range_${option.name.lowercase()}"),
                                    )
                                }
                            }

                            ThemedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                label = { Text(stringResource(R.string.social_presence_and_logs_search_transcripts)) },
                                placeholder = { Text(stringResource(R.string.social_presence_and_logs_filter_by_resident_channel_or)) },
                                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        ThemedIconButton(onClick = { searchQuery = "" }) {
                                            Icon(LinkpointIcons.Action.ClearInput, contentDescription = stringResource(R.string.social_logs_clear_search_cd))
                                        }
                                    }
                                },
                                singleLine = true,
                                modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .worldTextInputFocus(host.worldInput)
                                    .testTag("chat_logs_search_input"),
                            )

                            if (channels.size > 1) {
                                val partitionedChannels = partitionChatLogChannelIndices(
                                    channels = channels,
                                    selectedChannel = selectedChannel,
                                )
                                ThemedFlowActionRow(
                                    modifier = Modifier.selectableGroup(),
                                    horizontalSpacing = 6.dp,
                                ) {
                                    for (channelIndex in partitionedChannels.inline) {
                                        val (key, label) = channels[channelIndex]
                                        val chipLabel = if (key == ChatLogStore.CHANNEL_ALL) allChannelChipLabel else label
                                        ThemedChip(
                                            label = chipLabel,
                                            selected = selectedChannel == key,
                                            role = Role.Tab,
                                            onClick = {
                                                selectedChannel = key
                                                displayLimit = initialDisplayLimit
                                            },
                                            modifier = Modifier.testTag("chat_logs_filter_$key"),
                                        )
                                    }
                                    if (partitionedChannels.overflow.isNotEmpty()) {
                                        val overflowActions = partitionedChannels.overflow.map { channelIndex ->
                                            val (key, label) = channels[channelIndex]
                                            val chipLabel = if (key == ChatLogStore.CHANNEL_ALL) allChannelChipLabel else label
                                            OverflowMenuAction(
                                                label = chipLabel,
                                                testTag = "chat_logs_filter_overflow_$key",
                                                onClick = {
                                                    selectedChannel = key
                                                    displayLimit = initialDisplayLimit
                                                },
                                            )
                                        }
                                        ThemedOverflowActionMenu(
                                            actions = overflowActions,
                                            contentDescription = stringResource(
                                                R.string.chat_logs_channels_more_cd,
                                                overflowActions.size,
                                            ),
                                            triggerTestTag = "chat_logs_channels_overflow_button",
                                            menuTestTag = "chat_logs_channels_overflow_menu",
                                        )
                                    }
                                }
                            }

                            statusMessage?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.primary,
                                    modifier = Modifier.linkpointPoliteStatus(),
                                )
                            }

                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                    }

                    when {
                        loading -> {
                            item(key = "chat_logs_loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LinkpointLoadingState(
                                        layout = LinkpointLoadingLayout.Block,
                                        label = stringResource(R.string.social_chat_logs_loading),
                                    )
                                }
                            }
                        }

                        filtered.isEmpty() -> {
                            item(key = "chat_logs_empty") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text =
                                        if (window.totalStoredCount == 0) {
                                            stringResource(R.string.social_logs_no_saved_transcripts)
                                        } else {
                                            stringResource(R.string.social_logs_no_matching_entries)
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        else -> {
                            items(
                                items = filtered,
                                key = { "${it.timestampMs}_${it.channelKey}_${it.senderName}_${it.message.hashCode()}" },
                            ) { entry ->
                                val navTarget =
                                    remember(entry, selfId, knownNames, friends, groups) {
                                        ChatHistoryHydrator.resolveNavigationTarget(
                                            record = entry,
                                            selfId = selfId,
                                            knownNames = knownNames,
                                            friends = friends,
                                            groups = groups,
                                        )
                                    }
                                val canNavigate =
                                    when (navTarget) {
                                        is ChatLogNavigationTarget.Local -> onOpenLocal != null
                                        is ChatLogNavigationTarget.Im -> onOpenIm != null
                                        is ChatLogNavigationTarget.Group -> onOpenGroup != null
                                        null -> false
                                    }
                                val openLabel = stringResource(R.string.social_presence_and_logs_open_conversation)
                                ThemedCard(
                                    onClick = if (canNavigate) {
                                        {
                                            when (val target = navTarget) {
                                                is ChatLogNavigationTarget.Local -> onOpenLocal?.invoke()
                                                is ChatLogNavigationTarget.Im -> onOpenIm?.invoke(target.peerId, target.peerName)
                                                is ChatLogNavigationTarget.Group -> onOpenGroup?.invoke(target.groupId, target.groupName)
                                                null -> Unit
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                    modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .themedEnabledState(canNavigate)
                                        .clip(look.cardShape)
                                        .then(
                                            if (canNavigate) {
                                                Modifier.semantics {
                                                    onClick(label = openLabel, action = null)
                                                }
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .testTag("chat_log_card_${entry.channelKey}"),
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                        ) {
                                            val authorshipPrefix = if (entry.outgoing) authorYouLabel else authorIncomingLabel
                                            Text(
                                                text = "$authorshipPrefix · ${entry.senderName}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (entry.outgoing) cs.primary else cs.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier =
                                                Modifier
                                                    .weight(1f)
                                                    .semantics(
                                                        properties =
                                                        AccessibleControlsDefaults.buildStatusSemantics(
                                                            label = entry.senderName,
                                                            state = if (entry.outgoing) authorOutgoingLabel else authorIncomingLabel,
                                                        ),
                                                    ),
                                            )
                                            val entryTime =
                                                Instant.ofEpochMilli(entry.timestampMs)
                                                    .atZone(ZoneId.systemDefault())
                                                    .format(chatLogTimeFmt.withLocale(Locale.getDefault()))
                                            Text(
                                                text = "${entry.channelLabel} · $entryTime",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = cs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                softWrap = false,
                                            )
                                        }
                                        Text(
                                            text = entry.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurface,
                                        )
                                    }
                                }
                            }
                            if (window.hasMore) {
                                item(key = "chat_logs_load_more") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        ThemedButton(
                                            onClick = { displayLimit += initialDisplayLimit },
                                            variant = ThemedButtonVariant.TEXT,
                                            modifier = Modifier.testTag("chat_logs_load_more_button"),
                                        ) {
                                            Text(
                                                pluralStringResource(
                                                    R.plurals.social_logs_load_older_entries,
                                                    window.totalMatchingCount - filtered.size,
                                                    window.totalMatchingCount - filtered.size,
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    if (confirmClear) {
        ThemedDialog(
            title = stringResource(R.string.social_presence_and_logs_clear_chat_logs),
            onDismissRequest = { confirmClear = false },
            confirmButton = {
                ThemedButton(
                    colors =
                    ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
                    ),
                    onClick = {
                        confirmClear = false
                        scope.launch {
                            if (openedAccount != host.captureChatLogAccountScope()) {
                                onDismiss()
                                return@launch
                            }
                            host.clearChatLogs(openedAccount)
                            displayLimit = initialDisplayLimit
                            window =
                                ChatLogWindow(
                                    records = emptyList(),
                                    totalStoredCount = 0,
                                    totalMatchingCount = 0,
                                    channels = listOf(ChatLogStore.CHANNEL_ALL to context.getString(R.string.social_logs_channel_all)),
                                    hasMore = false,
                                )
                            filtered = emptyList()
                            reloadRevision++
                            statusMessage = context.getString(R.string.shell_logs_cleared)
                        }
                    },
                ) { Text(stringResource(R.string.social_presence_and_logs_clear)) }
            },
            dismissButton = {
                ThemedButton(onClick = {
                    confirmClear = false
                }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.social_info_cancel)) }
            },
        ) {
            Text(
                stringResource(
                    R.string.social_presence_and_logs_delete_all_stored_local_chat,
                    openedAccount.accountLabel,
                ),
            )
        }
    }
}

internal fun buildChatLogShareIntent(
    context: Context,
    uri: Uri,
    subject: String,
    chooserTitle: CharSequence? = null,
    addNewTaskFlag: Boolean = context !is Activity,
): Intent {
    val resolvedChooserTitle =
        chooserTitle ?: context.getString(R.string.social_logs_share_chooser_title)
    val shareIntent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, resolvedChooserTitle, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    return Intent.createChooser(shareIntent, resolvedChooserTitle).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (addNewTaskFlag) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

internal const val CHAT_LOG_CHANNELS_MAX_INLINE = 6

/**
 * Splits [ChatLogHistorySheet] channel entries into bounded inline chips (capped at [maxInline])
 * and overflow entries for [ThemedOverflowActionMenu], always keeping both
 * [ChatLogStore.CHANNEL_ALL] and [selectedChannel] visible inline when present.
 */
internal fun partitionChatLogChannelIndices(
    channels: List<Pair<String, String>>,
    selectedChannel: String,
    maxInline: Int = CHAT_LOG_CHANNELS_MAX_INLINE,
): PartitionedSwitcherIndices {
    val totalCount = channels.size
    if (totalCount <= 0) {
        return PartitionedSwitcherIndices(inline = emptyList(), overflow = emptyList())
    }
    val allIndices = (0 until totalCount).toList()
    if (maxInline <= 0 || totalCount <= maxInline) {
        return PartitionedSwitcherIndices(inline = allIndices, overflow = emptyList())
    }
    val allChannelIndex = channels.indexOfFirst { it.first == ChatLogStore.CHANNEL_ALL }.takeIf { it >= 0 }
    val selectedIndex = channels.indexOfFirst { it.first == selectedChannel }.takeIf { it >= 0 }
    val pinned = buildList {
        if (allChannelIndex != null) add(allChannelIndex)
        if (selectedIndex != null && selectedIndex != allChannelIndex) add(selectedIndex)
    }
    val inline = allIndices.take(maxInline).toMutableList()
    for (pinnedIdx in pinned) {
        if (pinnedIdx !in inline) {
            val replacePos = inline.indexOfLast { it !in pinned }
            if (replacePos >= 0) {
                inline[replacePos] = pinnedIdx
            }
        }
    }
    val inlineSet = inline.toSet()
    val overflow = allIndices.filterNot { it in inlineSet }
    return PartitionedSwitcherIndices(inline = inline, overflow = overflow)
}

/**
 * Ensures `cacheDir/shared` exists and sweeps expired FileProvider export files before writing a
 * new chat log share export.
 */
internal fun prepareSharedChatExportDir(
    cacheDir: File,
    nowMs: Long = System.currentTimeMillis(),
): File {
    val sharedDir = File(cacheDir, "shared").apply {
        val _ = mkdirs()
    }
    val _ = app.linkpoint.viewer.diagnostics.AutoBugReporter.sweepExpiredSharedExports(
        sharedDir = sharedDir,
        nowMs = nowMs,
    )
    return sharedDir
}
