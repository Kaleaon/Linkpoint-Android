package app.linkpoint.viewer.ui

import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import android.content.ClipData
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.CachedImPeer
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.ChatLogWindow
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.loadCachedFavoriteLandmarks
import app.linkpoint.viewer.data.loadContacts
import app.linkpoint.viewer.offlineBuildStudio
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveLazyTileGrid
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.adaptiveGridMinCellSize
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

internal enum class OfflineHubTab { CHAT_LOGS, LANDMARKS, OUTFITS, INVENTORY, JOURNAL, OUTBOX, BUILD_STUDIO }

internal enum class OfflineHubWidthMode(
    val widthPolicy: PanelContentWidthPolicy,
) {
    READING(PanelContentWidthPolicy.READING),
    WIDE_GRID(PanelContentWidthPolicy.WIDE_GRID),
    FULL_WORKSPACE(PanelContentWidthPolicy.FULL_WORKSPACE),
    ;

    val maxWidth: Dp
        get() = widthPolicy.defaultMaxWidth

    val respectLookMeasure: Boolean
        get() = widthPolicy.respectLookMeasure
}

internal fun OfflineHubTab.widthMode(): OfflineHubWidthMode = when (this) {
    OfflineHubTab.BUILD_STUDIO -> OfflineHubWidthMode.FULL_WORKSPACE

    OfflineHubTab.OUTFITS -> OfflineHubWidthMode.WIDE_GRID

    OfflineHubTab.CHAT_LOGS,
    OfflineHubTab.LANDMARKS,
    OfflineHubTab.INVENTORY,
    OfflineHubTab.JOURNAL,
    OfflineHubTab.OUTBOX,
    -> OfflineHubWidthMode.READING
}

private data class OfflineChatStatus(
    val message: String,
    val isError: Boolean,
)

/**
 * Offline Companion Hub hosted inside [LoginScreen]'s `StartupOverlay.OFFLINE_HUB`.
 *
 * Reads local per-account disk & SharedPreferences data and stages encrypted per-account outbox
 * actions (IM replies, notecard drafts, deferred outfit changes) on [Dispatchers.IO]. Never touches
 * `host.session`, never opens network connections, and never reads or displays saved passwords.
 */
@Composable
internal fun OfflineCompanionHubScreen(
    host: ViewerHost,
    currentGridKey: String,
    currentResidentName: String,
    onConnectAndTeleport: (account: OfflineHubAccountOption, item: OfflineLandmarkItem) -> Unit,
    modifier: Modifier = Modifier,
    initialTab: OfflineHubTab = OfflineHubTab.CHAT_LOGS,
    onRequestExit: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val savedAccounts by host.savedAccounts.collectAsStateWithLifecycle()
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val accountOptions = remember(savedAccounts, currentGridKey, currentResidentName, customGrids) {
        OfflineCompanionHubLogic.buildAccountOptions(
            savedAccounts = savedAccounts,
            currentGridKey = currentGridKey,
            currentResidentName = currentResidentName,
            customGrids = customGrids,
            canonicalScopeResolver = { gridKey, residentName ->
                host.prefs.canonicalAccountScope(gridKey, residentName, customGrids)
            },
            gridCacheKeyResolver = { gridKey ->
                host.prefs.canonicalGridCacheKey(gridKey, customGrids)
            },
        )
    }
    var selectedScope by rememberSaveable { mutableStateOf("") }
    val selectedAccount = remember(accountOptions, selectedScope, currentGridKey, currentResidentName, customGrids) {
        accountOptions.firstOrNull { it.canonicalScope == selectedScope }
            ?: OfflineCompanionHubLogic.selectInitialAccount(
                options = accountOptions,
                currentGridKey = currentGridKey,
                currentResidentName = currentResidentName,
                canonicalScopeResolver = { gridKey, residentName ->
                    host.prefs.canonicalAccountScope(gridKey, residentName, customGrids)
                },
            )
    }
    LaunchedEffect(selectedAccount?.canonicalScope) {
        selectedAccount?.canonicalScope?.let { scope ->
            if (selectedScope != scope) {
                selectedScope = scope
            }
        }
    }

    var selectedTab by rememberSaveable(initialTab) { mutableStateOf(initialTab) }
    val outboxRevision by host.offlineOutboxStore.revision.collectAsStateWithLifecycle()
    val pendingOutboxCount by produceState(
        initialValue = 0,
        key1 = selectedAccount?.canonicalScope,
        key2 = outboxRevision,
    ) {
        val scopeKey = selectedAccount?.canonicalScope
        value = if (scopeKey.isNullOrBlank()) {
            0
        } else {
            withContext(Dispatchers.IO) {
                host.offlineOutboxStore.pendingCount(scopeKey)
            }
        }
    }

    val density = LocalLinkpointLook.current.densityTokens
    val widthMode = selectedTab.widthMode()
    ResponsiveScreenContainer(
        modifier = modifier.fillMaxSize(),
        maxWidth = widthMode.maxWidth,
        respectLookMeasure = widthMode.respectLookMeasure,
        widthPolicy = widthMode.widthPolicy,
        contentModifier = Modifier.testTag("offline_hub_screen"),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useCompactUnifiedHubScroll =
                (LocalWindowLayoutClass.current.isCompactHeight || maxHeight < COMPACT_HEIGHT_MIN_DP.dp) &&
                    selectedTab != OfflineHubTab.BUILD_STUDIO
            val hubHeader: @Composable () -> Unit = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.CloudOffline,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = if (pendingOutboxCount > 0) {
                                pluralStringResource(
                                    R.plurals.offline_hub_status_offline_queued,
                                    pendingOutboxCount,
                                    pendingOutboxCount,
                                )
                            } else {
                                stringResource(R.string.offline_hub_status_offline_empty)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("offline_hub_status_badge"),
                        )
                    }

                    if (accountOptions.isNotEmpty() && selectedAccount != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                            Text(
                                text = stringResource(ViewerHostR.string.offline_hub_accounts_label),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                            )
                            ThemedFlowActionRow(
                                modifier = Modifier
                                    .selectableGroup()
                                    .testTag("offline_hub_account_selector"),
                                horizontalSpacing = 8.dp,
                            ) {
                                for (account in accountOptions) {
                                    ThemedChip(
                                        label = account.displayLabel,
                                        icon = LinkpointIcons.Avatar.SwitchAccount,
                                        selected = account.canonicalScope == selectedAccount.canonicalScope,
                                        role = Role.Tab,
                                        onClick = { selectedScope = account.canonicalScope },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("offline_hub_account_${account.gridKey}_${account.residentName}"),
                                    )
                                }
                            }
                        }
                    }

                    val chatLogsTabLabel = stringResource(R.string.offline_hub_tab_chat_logs)
                    val landmarksTabLabel = stringResource(R.string.offline_hub_tab_landmarks)
                    val outfitsTabLabel = stringResource(R.string.offline_hub_tab_outfits)
                    val inventoryTabLabel = stringResource(R.string.offline_hub_tab_inventory)
                    val journalTabLabel = stringResource(R.string.offline_hub_tab_journal)
                    val outboxTabLabel = if (pendingOutboxCount > 0) {
                        stringResource(R.string.offline_hub_tab_outbox_count, pendingOutboxCount)
                    } else {
                        stringResource(R.string.offline_hub_tab_outbox)
                    }
                    val buildStudioTabLabel = stringResource(R.string.offline_hub_tab_build_studio)
                    val hubTabEntries = remember(
                        chatLogsTabLabel,
                        landmarksTabLabel,
                        outfitsTabLabel,
                        inventoryTabLabel,
                        journalTabLabel,
                        outboxTabLabel,
                        buildStudioTabLabel,
                    ) {
                        listOf(
                            SubViewEntry(id = "chat_logs", label = chatLogsTabLabel),
                            SubViewEntry(id = "landmarks", label = landmarksTabLabel),
                            SubViewEntry(id = "outfits", label = outfitsTabLabel),
                            SubViewEntry(id = "inventory", label = inventoryTabLabel),
                            SubViewEntry(id = "journal", label = journalTabLabel),
                            SubViewEntry(id = "outbox", label = outboxTabLabel),
                            SubViewEntry(id = "build_studio", label = buildStudioTabLabel),
                        )
                    }
                    ThemedSegmentedSubViewBar(
                        entries = hubTabEntries,
                        selectedId = selectedTab.name.lowercase(),
                        onSelect = { id ->
                            OfflineHubTab.entries.firstOrNull { it.name.lowercase() == id }?.let { selectedTab = it }
                        },
                        hideOnLcars = false,
                        rowTestTag = "offline_hub_tabs",
                        testTagProvider = { entry -> "offline_hub_tab_${entry.id}" },
                    )

                    ThemedHorizontalDivider()
                }
            }
            val movableChatLogsTab = rememberMovableSlot<(@Composable () -> Unit)?> { headerContent ->
                selectedAccount?.let { account ->
                    OfflineChatLogsTab(
                        host = host,
                        account = account,
                        hubHeaderContent = headerContent,
                    )
                }
            }
            val movableLandmarksTab = rememberMovableSlot<(@Composable () -> Unit)?> { headerContent ->
                selectedAccount?.let { account ->
                    OfflineLandmarksTab(
                        host = host,
                        account = account,
                        onConnectAndTeleport = { item ->
                            onConnectAndTeleport(account, item)
                        },
                        hubHeaderContent = headerContent,
                    )
                }
            }
            val movableOutfitsTab = rememberMovableSlot<(@Composable () -> Unit)?> { headerContent ->
                selectedAccount?.let { account ->
                    OfflineOutfitsTab(
                        host = host,
                        account = account,
                        hubHeaderContent = headerContent,
                    )
                }
            }
            val movableInventoryTab = rememberMovableSlot<(@Composable () -> Unit)?> { headerContent ->
                selectedAccount?.let { account ->
                    OfflineInventoryTab(
                        host = host,
                        account = account,
                        onConnectAndTeleport = { item ->
                            onConnectAndTeleport(account, item)
                        },
                        hubHeaderContent = headerContent,
                    )
                }
            }
            val movableJournalTab = rememberMovableSlot<(@Composable () -> Unit)?> { headerContent ->
                selectedAccount?.let { account ->
                    OfflineTravelJournalTab(
                        host = host,
                        account = account,
                        onConnectAndTeleport = { item ->
                            onConnectAndTeleport(account, item)
                        },
                        hubHeaderContent = headerContent,
                    )
                }
            }
            val movableOutboxTab = rememberMovableSlot<(@Composable () -> Unit)?> { headerContent ->
                selectedAccount?.let { account ->
                    OfflineOutboxTab(
                        host = host,
                        account = account,
                        hubHeaderContent = headerContent,
                    )
                }
            }

            if (useCompactUnifiedHubScroll && accountOptions.isNotEmpty() && selectedAccount != null) {
                when (selectedTab) {
                    OfflineHubTab.CHAT_LOGS -> movableChatLogsTab(hubHeader)
                    OfflineHubTab.LANDMARKS -> movableLandmarksTab(hubHeader)
                    OfflineHubTab.OUTFITS -> movableOutfitsTab(hubHeader)
                    OfflineHubTab.INVENTORY -> movableInventoryTab(hubHeader)
                    OfflineHubTab.JOURNAL -> movableJournalTab(hubHeader)
                    OfflineHubTab.OUTBOX -> movableOutboxTab(hubHeader)
                    OfflineHubTab.BUILD_STUDIO -> Unit
                }
            } else if (useCompactUnifiedHubScroll && (accountOptions.isEmpty() || selectedAccount == null)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    hubHeader()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            )
                            .testTag("offline_hub_no_accounts"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.offline_hub_no_account_selected),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    hubHeader()

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        if (selectedTab == OfflineHubTab.BUILD_STUDIO) {
                            val buildStudioGridKey = selectedAccount?.gridCacheKey
                                ?: host.prefs.canonicalGridCacheKey(currentGridKey, customGrids)
                            OfflineBuildStudioScreen(
                                controller = host.offlineBuildStudio,
                                textureStore = host.studioLocalAssetStore,
                                host = host,
                                gridKey = buildStudioGridKey,
                                accountScope = selectedAccount?.canonicalScope,
                                onRequestExit = onRequestExit,
                            )
                        } else if (accountOptions.isEmpty() || selectedAccount == null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("offline_hub_no_accounts"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.offline_hub_no_account_selected),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        } else {
                            when (selectedTab) {
                                OfflineHubTab.CHAT_LOGS -> movableChatLogsTab(null)
                                OfflineHubTab.LANDMARKS -> movableLandmarksTab(null)
                                OfflineHubTab.OUTFITS -> movableOutfitsTab(null)
                                OfflineHubTab.INVENTORY -> movableInventoryTab(null)
                                OfflineHubTab.JOURNAL -> movableJournalTab(null)
                                OfflineHubTab.OUTBOX -> movableOutboxTab(null)
                                OfflineHubTab.BUILD_STUDIO -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineChatLogsTab(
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

@Composable
private fun OfflineLandmarksTab(
    host: ViewerHost,
    account: OfflineHubAccountOption,
    onConnectAndTeleport: (OfflineLandmarkItem) -> Unit,
    hubHeaderContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val slurlCopiedMsg = stringResource(WorldToolsR.string.offline_hub_landmarks_slurl_copied)

    var searchQuery by rememberSaveable(account.canonicalScope) { mutableStateOf("") }
    var statusMessage by remember(account.canonicalScope) { mutableStateOf<String?>(null) }
    val listState = key(account.canonicalScope) { rememberLazyListState() }

    val loadedData by produceState<Pair<List<OfflineLandmarkItem>, List<OfflineLandmarkItem>>?>(
        initialValue = null,
        key1 = account.canonicalScope,
        key2 = account.gridKey,
        key3 = account.residentName,
    ) {
        value = withContext(Dispatchers.IO) {
            val favs = host.prefs
                .loadCachedFavoriteLandmarks(account.gridKey, account.residentName)
                .mapNotNull(OfflineCompanionHubLogic::favoriteToOfflineItem)
            val recents = host.prefs
                .loadRecentTeleportLocations(account.gridKey)
                .mapNotNull(OfflineCompanionHubLogic::recentToOfflineItem)
            favs to recents
        }
    }

    val favorites = remember(loadedData, searchQuery) {
        OfflineCompanionHubLogic.filterLandmarks(loadedData?.first.orEmpty(), searchQuery)
    }
    val recents = remember(loadedData, searchQuery) {
        OfflineCompanionHubLogic.filterLandmarks(loadedData?.second.orEmpty(), searchQuery)
    }
    val totalUnfiltered = (loadedData?.first?.size ?: 0) + (loadedData?.second?.size ?: 0)
    val look = LocalLinkpointLook.current
    val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
    val useUnifiedScroll = hubHeaderContent != null || LocalWindowLayoutClass.current.isCompactHeight

    val controlsContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(stringResource(R.string.offline_hub_landmarks_search_label)) },
                placeholder = { Text(stringResource(R.string.offline_hub_landmarks_search_placeholder)) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("offline_hub_landmarks_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(R.string.offline_hub_landmarks_clear_search_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_hub_landmarks_search_input"),
            )

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                    modifier = Modifier
                        .linkpointPoliteStatus(msg)
                        .testTag("offline_hub_landmarks_status"),
                )
            }
        }
    }

    val landmarkItems: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        if (favorites.isNotEmpty()) {
            item(key = "favorites_header") {
                ThemedSectionTitle(
                    title = stringResource(R.string.offline_hub_landmarks_favorites_header),
                    fillMaxWidth = true,
                    modifier = Modifier
                        .padding(top = 4.dp, bottom = headerExtraBottomSpace)
                        .testTag("offline_hub_favorites_header"),
                )
            }
            items(
                items = favorites,
                key = { item -> "fav_${item.title}_${item.startLocationUri}" },
            ) { item ->
                OfflineLandmarkCard(
                    item = item,
                    onCopySlurl = {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText("SLURL", item.slurl).toClipEntry(),
                            )
                            statusMessage = slurlCopiedMsg
                        }
                    },
                    onConnectAndTeleport = { onConnectAndTeleport(item) },
                    testTagPrefix = "offline_hub_favorite_${item.regionName}",
                )
            }
        }
        if (recents.isNotEmpty()) {
            item(key = "recents_header") {
                ThemedSectionTitle(
                    title = stringResource(R.string.offline_hub_landmarks_recents_header),
                    fillMaxWidth = true,
                    colorOverride = cs.secondary,
                    modifier = Modifier
                        .padding(
                            top = LocalLinkpointDensity.current.menuItemVerticalPadding,
                            bottom = headerExtraBottomSpace,
                        )
                        .testTag("offline_hub_recents_header"),
                )
            }
            items(
                items = recents,
                key = { item -> "recent_${item.startLocationUri}" },
            ) { item ->
                OfflineLandmarkCard(
                    item = item,
                    onCopySlurl = {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText("SLURL", item.slurl).toClipEntry(),
                            )
                            statusMessage = slurlCopiedMsg
                        }
                    },
                    onConnectAndTeleport = { onConnectAndTeleport(item) },
                    testTagPrefix = "offline_hub_recent_${item.regionName}",
                )
            }
        }
    }

    val latestControlsContent by rememberUpdatedState(controlsContent)
    val movableControlsContent = remember {
        movableContentOf { latestControlsContent() }
    }

    if (useUnifiedScroll) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_landmarks_tab"),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("offline_hub_landmarks_list"),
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
                item(key = "offline_hub_landmarks_controls") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = headerExtraBottomSpace),
                    ) {
                        movableControlsContent()
                    }
                }
                if (loadedData == null) {
                    item(key = "offline_hub_landmarks_loading") {
                        SkeletonCardList(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.listSpacing),
                        )
                    }
                } else if (favorites.isEmpty() && recents.isEmpty()) {
                    item(key = "offline_hub_landmarks_empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                )
                                .testTag("offline_hub_landmarks_empty"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(
                                    if (totalUnfiltered == 0) {
                                        R.string.offline_hub_landmarks_empty
                                    } else {
                                        R.string.offline_hub_landmarks_empty_search
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    landmarkItems()
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_landmarks_tab"),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            movableControlsContent()

            if (loadedData == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.TopStart,
                ) {
                    SkeletonCardList(modifier = Modifier.fillMaxWidth())
                }
            } else if (favorites.isEmpty() && recents.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("offline_hub_landmarks_empty"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (totalUnfiltered == 0) {
                                R.string.offline_hub_landmarks_empty
                            } else {
                                R.string.offline_hub_landmarks_empty_search
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("offline_hub_landmarks_list"),
                    verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                    contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                    content = landmarkItems,
                )
            }
        }
    }
}

@Composable
private fun OfflineLandmarkCard(
    item: OfflineLandmarkItem,
    onCopySlurl: () -> Unit,
    onConnectAndTeleport: () -> Unit,
    testTagPrefix: String,
) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = if (item.isFavorite) LinkpointIcons.Action.Favorite else LinkpointIcons.Nav.History,
                    contentDescription = null,
                    tint = if (item.isFavorite) contentCs.tertiary else contentCs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = item.coordinatesLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(WorldToolsR.string.offline_hub_landmarks_copy_slurl),
                        onClick = onCopySlurl,
                        variant = ThemedButtonVariant.OUTLINED,
                        icon = LinkpointIcons.Action.Copy,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
                        testTag = "${testTagPrefix}_copy_slurl",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(WorldToolsR.string.offline_hub_landmarks_connect_teleport),
                        onClick = onConnectAndTeleport,
                        variant = ThemedButtonVariant.PRIMARY,
                        icon = LinkpointIcons.System.Login,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
                        testTag = "${testTagPrefix}_connect_teleport",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            )
        }
    }
}

@Composable
private fun OfflineOutfitsTab(
    host: ViewerHost,
    account: OfflineHubAccountOption,
    hubHeaderContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fallbackTitle = stringResource(R.string.offline_hub_outfits_fallback_title)

    var searchQuery by rememberSaveable(account.canonicalScope) { mutableStateOf("") }
    var pinnedOnly by rememberSaveable(account.canonicalScope) { mutableStateOf(false) }
    var outfitStatus by remember(account.canonicalScope) { mutableStateOf<OfflineChatStatus?>(null) }
    var selectedDressingRoomOutfit by remember(account.canonicalScope) { mutableStateOf<OfflineOutfitEntry?>(null) }
    var lookbookRefreshRevision by remember(account.canonicalScope) { mutableIntStateOf(0) }
    val gridState = key(account.canonicalScope) { rememberLazyGridState() }

    val outboxRevision by host.offlineOutboxStore.revision.collectAsStateWithLifecycle()
    val queuedOutfitFolderIds by produceState<Set<java.util.UUID>>(
        initialValue = emptySet(),
        key1 = account.canonicalScope,
        key2 = outboxRevision,
    ) {
        value = withContext(Dispatchers.IO) {
            host.offlineOutboxStore.loadItems(account.canonicalScope)
                .mapNotNull { item ->
                    (item.payload as? OfflineOutboxPayload.DeferredOutfitEquip)?.folderUuidOrNull()
                }
                .toSet()
        }
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val outfits by produceState<List<OfflineOutfitEntry>?>(
        initialValue = null,
        key1 = account.canonicalScope,
        key2 = activeLocaleTags,
        key3 = Pair(defaultLocale, lookbookRefreshRevision),
    ) {
        value = withContext(Dispatchers.IO) {
            host.outfitLookbookStore.loadOfflineOutfits(
                accountScope = account.canonicalScope,
                locale = defaultLocale,
            )
        }
    }

    val allOutfits = outfits.orEmpty()
    var selectedTag by remember(account.canonicalScope) { mutableStateOf<OutfitTag?>(null) }
    var selectedColorArgb by remember(account.canonicalScope) { mutableStateOf<Int?>(null) }
    val availableTags = remember(allOutfits) {
        collectDistinctOutfitTags(allOutfits.map { it.tags })
    }
    val effectiveSelectedTag = remember(selectedTag, availableTags) {
        selectedTag?.takeIf { sel -> availableTags.any { it.matchesTag(sel) } }
    }
    val pinnedCount = remember(allOutfits) { allOutfits.count { it.isPinned } }
    val filteredOutfits = remember(allOutfits, searchQuery, pinnedOnly, fallbackTitle, effectiveSelectedTag, selectedColorArgb) {
        OfflineCompanionHubLogic.filterOutfits(
            entries = allOutfits,
            query = searchQuery,
            pinnedOnly = pinnedOnly,
            fallbackTitle = fallbackTitle,
            selectedTag = effectiveSelectedTag,
            targetColorArgb = selectedColorArgb,
        )
    }

    val useUnifiedScroll = hubHeaderContent != null || LocalWindowLayoutClass.current.isCompactHeight
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val outfitsControls: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(stringResource(R.string.offline_hub_outfits_search_label)) },
                placeholder = { Text(stringResource(R.string.offline_hub_outfits_search_placeholder)) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("offline_hub_outfits_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(R.string.offline_hub_outfits_clear_search_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_hub_outfits_search_input"),
            )

            ThemedFlowActionRow(
                modifier = Modifier
                    .selectableGroup()
                    .testTag("offline_hub_outfits_filters"),
                horizontalSpacing = 8.dp,
            ) {
                ThemedChip(
                    label = stringResource(R.string.offline_hub_outfits_filter_all, allOutfits.size),
                    selected = !pinnedOnly,
                    role = Role.Tab,
                    onClick = { pinnedOnly = false },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_hub_outfits_filter_all"),
                )
                ThemedChip(
                    label = stringResource(R.string.offline_hub_outfits_filter_pinned, pinnedCount),
                    selected = pinnedOnly,
                    role = Role.Tab,
                    onClick = { pinnedOnly = true },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_hub_outfits_filter_pinned"),
                )
            }

            OutfitColorSwatchFilterBar(
                selectedColorArgb = selectedColorArgb,
                onSelectColorArgb = { selectedColorArgb = it },
                testTagPrefix = "offline_hub_outfits",
                onMatchColorClick = null,
            )

            OutfitTagFilterChipsRow(
                availableTags = availableTags,
                selectedTag = effectiveSelectedTag,
                onSelectTag = { selectedTag = it },
                testTagPrefix = "offline_hub_outfits",
            )

            outfitStatus?.let { currentStatus ->
                if (currentStatus.isError) {
                    ThemedInlineStatusBanner(
                        message = currentStatus.message,
                        tone = StatusBadgeTone.ERROR,
                        icon = LinkpointIcons.Status.ErrorOutline,
                        liveRegionMode = LiveRegionMode.Assertive,
                        modifier = Modifier.testTag("offline_hub_outfits_status"),
                    )
                } else {
                    Text(
                        text = currentStatus.message,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier
                            .linkpointPoliteStatus(currentStatus.message)
                            .testTag("offline_hub_outfits_status"),
                    )
                }
            }
        }
    }

    val emptyOutfitsTextRes = when {
        allOutfits.isEmpty() -> R.string.offline_hub_outfits_empty
        selectedColorArgb != null -> R.string.outfits_color_filter_empty
        searchQuery.isNotBlank() -> R.string.offline_hub_outfits_empty_search
        pinnedOnly -> R.string.offline_hub_outfits_empty_pinned
        else -> R.string.offline_hub_outfits_empty
    }

    val renderOutfitGridItems: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit = {
        items(filteredOutfits, key = { it.folderId }) { entry ->
            val outfitTitle = entry.name?.takeIf { it.isNotBlank() } ?: fallbackTitle
            OfflineOutfitCard(
                host = host,
                accountScope = account.canonicalScope,
                entry = entry,
                fallbackTitle = fallbackTitle,
                thumbnailRevision = lookbookRefreshRevision,
                targetColorArgb = selectedColorArgb,
                isQueuedForNextLogin = entry.folderId in queuedOutfitFolderIds,
                onOpenDressingRoom = { selectedDressingRoomOutfit = entry },
                onWearOnNextLogin = {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            host.offlineOutboxStore.enqueueOutfitEquip(
                                accountScope = account.canonicalScope,
                                folderId = entry.folderId,
                                outfitTitle = outfitTitle,
                                replace = true,
                            )
                        }
                        outfitStatus = when (result) {
                            is OfflineOutboxResult.Ok -> OfflineChatStatus(
                                message = context.getString(
                                    R.string.offline_outbox_outfit_queued_status,
                                    outfitTitle,
                                ),
                                isError = false,
                            )

                            is OfflineOutboxResult.Error -> OfflineChatStatus(
                                message = formatOfflineOutboxError(context, result.code, result.detail),
                                isError = true,
                            )
                        }
                    }
                },
            )
        }
    }

    val latestOutfitsControls by rememberUpdatedState(outfitsControls)
    val movableOutfitsControls = remember {
        movableContentOf { latestOutfitsControls() }
    }

    if (useUnifiedScroll) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_outfits_tab"),
        ) {
            ResponsiveLazyTileGrid(
                minColumnWidth = adaptiveGridMinCellSize(156.dp),
                maxColumns = 4,
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                gridModifier = Modifier.testTag("offline_hub_outfits_grid"),
                horizontalArrangement = Arrangement.spacedBy(listSpacing),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
                contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
            ) {
                if (hubHeaderContent != null) {
                    item(
                        key = "offline_hub_header",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        hubHeaderContent()
                    }
                }
                item(
                    key = "offline_hub_outfits_controls",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    movableOutfitsControls()
                }
                when {
                    outfits == null -> {
                        item(
                            key = "offline_hub_outfits_loading",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            SkeletonCardList(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = LocalLinkpointDensity.current.listSpacing),
                            )
                        }
                    }

                    filteredOutfits.isEmpty() -> {
                        item(
                            key = "offline_hub_outfits_empty",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                    )
                                    .testTag("offline_hub_outfits_empty"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(emptyOutfitsTextRes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    else -> renderOutfitGridItems()
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_outfits_tab"),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            movableOutfitsControls()

            when {
                outfits == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        SkeletonCardList(modifier = Modifier.fillMaxWidth())
                    }
                }

                filteredOutfits.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("offline_hub_outfits_empty"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(emptyOutfitsTextRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }

                else -> {
                    ResponsiveLazyTileGrid(
                        minColumnWidth = adaptiveGridMinCellSize(156.dp),
                        maxColumns = 4,
                        state = gridState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        gridModifier = Modifier.testTag("offline_hub_outfits_grid"),
                        horizontalArrangement = Arrangement.spacedBy(listSpacing),
                        verticalArrangement = Arrangement.spacedBy(listSpacing),
                        contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                        content = renderOutfitGridItems,
                    )
                }
            }
        }
    }

    selectedDressingRoomOutfit?.let { previewEntry ->
        val previewTitle = previewEntry.name?.takeIf { it.isNotBlank() } ?: fallbackTitle
        OfflineDressingRoomSheet(
            host = host,
            account = account,
            entry = previewEntry,
            fallbackTitle = fallbackTitle,
            isQueuedForNextLogin = previewEntry.folderId in queuedOutfitFolderIds,
            onQueueForNextLogin = {
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        host.offlineOutboxStore.enqueueOutfitEquip(
                            accountScope = account.canonicalScope,
                            folderId = previewEntry.folderId,
                            outfitTitle = previewTitle,
                            replace = true,
                        )
                    }
                    outfitStatus = when (result) {
                        is OfflineOutboxResult.Ok -> OfflineChatStatus(
                            message = context.getString(
                                R.string.offline_outbox_outfit_queued_status,
                                previewTitle,
                            ),
                            isError = false,
                        )

                        is OfflineOutboxResult.Error -> OfflineChatStatus(
                            message = formatOfflineOutboxError(context, result.code, result.detail),
                            isError = true,
                        )
                    }
                }
            },
            onThumbnailSaved = { lookbookRefreshRevision += 1 },
            onDismiss = { selectedDressingRoomOutfit = null },
        )
    }
}

@Composable
private fun OfflineOutfitCard(
    host: ViewerHost,
    accountScope: String,
    entry: OfflineOutfitEntry,
    fallbackTitle: String,
    thumbnailRevision: Int,
    targetColorArgb: Int?,
    isQueuedForNextLogin: Boolean,
    onOpenDressingRoom: () -> Unit,
    onWearOnNextLogin: () -> Unit,
) {
    val displayTitle = entry.name?.takeIf { it.isNotBlank() } ?: fallbackTitle
    val thumbnailBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = accountScope,
        key2 = entry.folderId,
        key3 = Pair(entry.hasThumbnail, thumbnailRevision),
    ) {
        value = if (entry.hasThumbnail) {
            withContext(Dispatchers.IO) {
                host.outfitLookbookStore.loadThumbnailBitmap(accountScope, entry.folderId)
            }
        } else {
            null
        }
    }
    val imageBitmap = remember(thumbnailBitmap) {
        thumbnailBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_hub_outfit_card_${entry.folderId}"),
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: full-bleed 4:3 outfit thumbnail header
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .clip(LocalLinkpointLook.current.cardShape)
                    .background(contentCs.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .audioClickable(
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.offline_dressing_room_open_preview_cd, displayTitle),
                            onClick = onOpenDressingRoom,
                        )
                        .testTag("offline_hub_outfit_preview_${entry.folderId}"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (imageBitmap != null) {
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = displayTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.Outfit,
                            contentDescription = null,
                            tint = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .size(28.dp)
                                .testTag("offline_hub_outfit_fallback_icon_${entry.folderId}"),
                        )
                    }
                }
                if (entry.isPinned) {
                    ThemedSurface(
                        shape = LocalLinkpointLook.current.badgeShape,
                        containerColor = contentCs.primaryContainer,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .testTag("offline_hub_outfit_pinned_${entry.folderId}"),
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                vertical = 3.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Pin,
                                contentDescription = null,
                                tint = contentCs.onPrimaryContainer,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = stringResource(R.string.offline_hub_outfits_pinned_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = LocalLinkpointDensity.current.listSpacing,
                        end = LocalLinkpointDensity.current.listSpacing,
                        bottom = LocalLinkpointDensity.current.rowVerticalPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                entry.itemCount?.let { count ->
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.world_outfit_lookbook_item_count,
                            count,
                            count,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutfitDominantPaletteRow(
                    dominantColors = entry.dominantColors,
                    targetColorArgb = targetColorArgb,
                    modifier = Modifier.testTag("offline_hub_outfit_palette_${entry.folderId}"),
                )
                OutfitTagBadgesRow(
                    tags = entry.tags,
                    modifier = Modifier.testTag("offline_hub_outfit_tags_${entry.folderId}"),
                )
                val wearActionLabel = stringResource(
                    if (isQueuedForNextLogin) {
                        R.string.offline_hub_outfits_queued_next_login
                    } else {
                        R.string.offline_hub_outfits_wear_next_login
                    },
                )
                ThemedButton(
                    onClick = onWearOnNextLogin,
                    variant = if (isQueuedForNextLogin) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { stateDescription = wearActionLabel }
                        .testTag("offline_hub_outfit_wear_next_login_${entry.folderId}"),
                ) {
                    if (isQueuedForNextLogin) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = wearActionLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
