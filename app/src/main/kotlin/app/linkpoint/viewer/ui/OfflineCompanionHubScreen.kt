package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.offlineBuildStudio
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

internal data class OfflineChatStatus(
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
    HingeSafeModalFrame(
        modifier = modifier.fillMaxSize(),
        fillWindowWhenUnconstrained = true,
        paneTestTag = "hinge_safe_offline_hub_pane",
    ) {
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxSize(),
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
                                    text = stringResource(R.string.offline_hub_accounts_label),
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
}
