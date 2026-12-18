package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException

/**
 * Docked **Animation Explorer** panel (`WorldToolPresentationMode.DOCKED_VIEWPORT`) providing
 * Firestorm-parity inspection and targeted recovery of active and recent self-avatar animations
 * while keeping the live 3D avatar viewport visible above.
 */
@Composable
fun AnimationExplorerPanel(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val connState by host.session.state.collectAsState()
    val isConnected = connState == ConnectionState.CONNECTED
    val appearanceRevision by host.session.scene.appearanceRevision.collectAsState()
    val objectProperties by host.session.objectProperties.collectAsState()
    val objectOwners by host.session.objectOwners.collectAsState()
    val avatarNames by host.session.avatarNames.collectAsState()
    val blacklistSnapshot by host.assetBlacklist.collectAsState()

    var selectedTab by rememberSaveable { mutableStateOf(AnimationExplorerTab.ACTIVE) }
    var hideOwned by rememberSaveable { mutableStateOf(false) }
    var expandedRowKey by rememberSaveable { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var priorityRevision by remember { mutableIntStateOf(0) }
    var localCollapsed by rememberSaveable { mutableStateOf(false) }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localCollapsed = !localCollapsed
        }
    }

    val unknownSourceLabel = stringResource(R.string.world_animation_explorer_unknown_source)
    val previewingTemplate = stringResource(R.string.world_animation_explorer_status_previewing)
    val previewStoppedMsg = stringResource(R.string.world_animation_explorer_status_preview_stopped)
    val stoppedTemplate = stringResource(R.string.world_animation_explorer_status_stopped)
    val revokedTemplate = stringResource(R.string.world_animation_explorer_status_revoked)
    val blacklistedTemplate = stringResource(R.string.world_animation_explorer_status_blacklisted)

    val selfId = host.session.selfId ?: Messages.NULL_UUID
    val recentEntries = remember(appearanceRevision, selfId) {
        host.session.recentSelfAnimations()
    }
    val activePreviewAnimId = remember(appearanceRevision, selfId) {
        if (selfId != Messages.NULL_UUID) {
            host.session.scene.localPreviewAnimation(selfId)
        } else {
            null
        }
    }

    // Request missing object/avatar metadata and animation headers for priority display when connected
    LaunchedEffect(isConnected, recentEntries) {
        if (!isConnected || recentEntries.isEmpty()) return@LaunchedEffect
        val sourceIds = recentEntries.mapNotNull { it.sourceObjectId }.distinct()
        if (sourceIds.isNotEmpty()) {
            host.session.requestAnimationSourceMetadata(sourceIds)
        }
        val missingAnims = recentEntries
            .asSequence()
            .map { it.animationId }
            .distinct()
            .filter { host.animations.peek(it) == null }
            .take(16)
            .toList()
        var decodedAny = false
        for (animId in missingAnims) {
            val deferred = host.animations.request(animId) ?: continue
            val result = try {
                deferred.await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (result?.isSuccess == true) {
                decodedAny = true
            }
        }
        if (decodedAny) {
            priorityRevision++
        }
    }

    // Clear any local preview overlay when closing Animation Explorer
    DisposableEffect(host) {
        onDispose {
            host.clearLocalPreviewAnimationForSelf()
        }
    }

    val allRows = remember(
        recentEntries,
        selfId,
        objectProperties,
        objectOwners,
        avatarNames,
        activePreviewAnimId,
        blacklistSnapshot,
        priorityRevision,
        unknownSourceLabel,
    ) {
        AnimationExplorerLogic.buildRows(
            entries = recentEntries,
            selfId = selfId,
            scene = host.session.scene,
            objectProperties = objectProperties,
            objectOwners = objectOwners,
            avatarNames = avatarNames,
            activePreviewAnimId = activePreviewAnimId,
            blacklistedIds = blacklistSnapshot.allIds,
            priorityLookup = { animId -> host.animations.peek(animId)?.basePriority },
            unknownSourceLabel = unknownSourceLabel,
        )
    }

    val nowMs = remember(appearanceRevision, selectedTab, hideOwned) { System.currentTimeMillis() }

    AnimationExplorerPanelContent(
        rows = allRows,
        isConnected = isConnected,
        selectedTab = selectedTab,
        onSelectTab = { selectedTab = it },
        hideOwned = hideOwned,
        onToggleHideOwned = { hideOwned = it },
        expandedRowKey = expandedRowKey,
        onToggleExpandRow = { key ->
            expandedRowKey = if (expandedRowKey == key) null else key
        },
        statusMessage = statusMessage,
        nowMs = nowMs,
        collapsed = collapsed,
        onToggleCollapsed = toggleCollapsed,
        embeddedInSheet = embeddedInSheet,
        onClose = {
            host.clearLocalPreviewAnimationForSelf()
            onClose()
        },
        onPreview = { row ->
            val started = host.toggleLocalPreviewAnimation(row.animationId)
            statusMessage = if (started) {
                previewingTemplate.format(row.sourceName)
            } else {
                previewStoppedMsg
            }
        },
        onStop = { row ->
            val res = host.stopSingleAnimationForExplorer(row.animationId)
            statusMessage = if (res.success) {
                stoppedTemplate.format(row.sourceName)
            } else {
                res.message
            }
        },
        onStopAndRevoke = { row ->
            val res = host.stopAndRevokeAnimationSourceForExplorer(
                animationId = row.animationId,
                sourceObjectId = row.sourceObjectId,
            )
            statusMessage = if (res.success && res.revokedObjects > 0) {
                revokedTemplate.format(row.sourceName)
            } else if (res.success) {
                stoppedTemplate.format(row.sourceName)
            } else {
                res.message
            }
        },
        onBlacklist = { row ->
            val sourceId = row.sourceObjectId
            if (sourceId != null) {
                val type = if (row.isSourceAvatar) {
                    AssetBlacklistType.AVATAR
                } else {
                    AssetBlacklistType.OBJECT
                }
                val added = host.blacklistAnimationSource(
                    sourceObjectId = sourceId,
                    sourceName = row.sourceName,
                    type = type,
                )
                if (added) {
                    statusMessage = blacklistedTemplate.format(row.sourceName)
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
internal fun AnimationExplorerPanelContent(
    rows: List<AnimationExplorerRow>,
    isConnected: Boolean,
    selectedTab: AnimationExplorerTab,
    onSelectTab: (AnimationExplorerTab) -> Unit,
    hideOwned: Boolean,
    onToggleHideOwned: (Boolean) -> Unit,
    expandedRowKey: String?,
    onToggleExpandRow: (String) -> Unit,
    statusMessage: String?,
    nowMs: Long,
    collapsed: Boolean,
    onToggleCollapsed: () -> Unit,
    embeddedInSheet: Boolean,
    onClose: () -> Unit,
    onPreview: (AnimationExplorerRow) -> Unit,
    onStop: (AnimationExplorerRow) -> Unit,
    onStopAndRevoke: (AnimationExplorerRow) -> Unit,
    onBlacklist: (AnimationExplorerRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val offlineBanner = stringResource(R.string.world_animation_explorer_offline_hint)
    val activeCount = remember(rows, hideOwned) {
        AnimationExplorerLogic.filterRows(rows, AnimationExplorerTab.ACTIVE, hideOwned).size
    }
    val recentCount = remember(rows, hideOwned) {
        AnimationExplorerLogic.filterRows(rows, AnimationExplorerTab.RECENT, hideOwned).size
    }
    val visibleRows = remember(rows, selectedTab, hideOwned) {
        AnimationExplorerLogic.filterRows(rows, selectedTab, hideOwned)
    }

    ThemedToolPanel(
        title = stringResource(R.string.world_animation_explorer_title),
        accentColor = cs.primary,
        onClose = onClose,
        closeTestTag = "animation_explorer_close_button",
        closeContentDescription = stringResource(R.string.world_animation_explorer_close_cd),
        showBody = !collapsed,
        scrollableBody = false,
        embeddedInSheet = embeddedInSheet,
        bodyPaddingOverride = PaddingValues(0.dp),
        bodySpacingOverride = 0.dp,
        headerActions = {
            ThemedToolPanelCollapseButton(
                collapsed = collapsed,
                onToggle = onToggleCollapsed,
                testTag = "animation_explorer_collapse_button",
            )
        },
        modifier = modifier.testTag("animation_explorer_panel"),
    ) {
        // Single-row control bar: segmented Active/Recent tabs + Hide owned toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = look.buttonShape,
                color = cs.surface,
                border = BorderStroke(1.dp, cs.outlineVariant),
                modifier = Modifier.testTag("animation_explorer_tabs"),
            ) {
                Row(
                    modifier = Modifier.padding(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimationExplorerTabChip(
                        label = stringResource(R.string.world_animation_explorer_tab_active, activeCount),
                        isSelected = selectedTab == AnimationExplorerTab.ACTIVE,
                        onClick = { onSelectTab(AnimationExplorerTab.ACTIVE) },
                        modifier = Modifier.testTag("animation_explorer_tab_active"),
                    )
                    AnimationExplorerTabChip(
                        label = stringResource(R.string.world_animation_explorer_tab_recent, recentCount),
                        isSelected = selectedTab == AnimationExplorerTab.RECENT,
                        onClick = { onSelectTab(AnimationExplorerTab.RECENT) },
                        modifier = Modifier.testTag("animation_explorer_tab_recent"),
                    )
                }
            }

            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(look.buttonShape)
                    .toggleable(
                        value = hideOwned,
                        role = Role.Switch,
                        onValueChange = onToggleHideOwned,
                    )
                    .padding(horizontal = 6.dp)
                    .testTag("animation_explorer_hide_owned_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.world_animation_explorer_hide_owned),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ThemedSwitch(
                    checked = hideOwned,
                    onCheckedChange = null,
                )
            }
        }

        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))

        // Scrollable list of animation rows
        if (visibleRows.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp)
                    .testTag("animation_explorer_empty"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (selectedTab == AnimationExplorerTab.ACTIVE) {
                        stringResource(R.string.world_animation_explorer_empty_active)
                    } else {
                        stringResource(R.string.world_animation_explorer_empty_recent)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .testTag("animation_explorer_list"),
            ) {
                items(items = visibleRows, key = { it.key }) { row ->
                    val isExpanded = expandedRowKey == row.key
                    AnimationExplorerRowItem(
                        row = row,
                        nowMs = nowMs,
                        isConnected = isConnected,
                        expanded = isExpanded,
                        onToggleExpand = { onToggleExpandRow(row.key) },
                        onPreview = { onPreview(row) },
                        onStop = { onStop(row) },
                        onStopAndRevoke = { onStopAndRevoke(row) },
                        onBlacklist = { onBlacklist(row) },
                    )
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))
                }
            }
        }

        // Bottom single-line polite status bar
        val displayStatus = statusMessage ?: if (!isConnected) offlineBanner else null
        if (displayStatus != null) {
            Surface(
                color = cs.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = cs.outlineVariant)
                    Text(
                        text = displayStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (!isConnected && statusMessage == null) cs.error else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .linkpointPoliteStatus()
                            .testTag("animation_explorer_status"),
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimationExplorerTabChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(look.buttonShape)
            .background(if (isSelected) cs.primaryContainer.copy(alpha = 0.2f) else Color.Transparent)
            .semantics {
                selected = isSelected
            }
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (isSelected) cs.primary else cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AnimationExplorerRowItem(
    row: AnimationExplorerRow,
    nowMs: Long,
    isConnected: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onPreview: () -> Unit,
    onStop: () -> Unit,
    onStopAndRevoke: () -> Unit,
    onBlacklist: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val statusWord = if (row.active) {
        stringResource(R.string.world_animation_explorer_state_playing)
    } else {
        stringResource(R.string.world_animation_explorer_state_stopped)
    }
    val priorityLabel = if (row.priority != null) {
        stringResource(R.string.world_animation_explorer_priority_value, row.priority)
    } else {
        stringResource(R.string.world_animation_explorer_priority_unknown)
    }
    val tailLabel = when {
        row.isOwnedBySelf -> stringResource(R.string.world_animation_explorer_owned_badge)
        !row.ownerName.isNullOrBlank() -> row.ownerName
        else -> AnimationExplorerLogic.formatRelativeAge(row.startedAtMs, nowMs)
    }
    val metadataLine = "$statusWord · $priorityLabel · $tailLabel"

    val rowBg = if (expanded) cs.surfaceContainerHigh.copy(alpha = 0.5f) else Color.Transparent

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .clickable(role = Role.Button, onClick = onToggleExpand)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("animation_explorer_row_${row.animationId}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.sourceName,
                    style = if (expanded) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                    fontWeight = if (expanded) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (row.hasKnownSource) cs.onSurface else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = metadataLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (row.hasKnownSource) cs.onSurfaceVariant else cs.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (!expanded && row.active) {
                AnimationExplorerPillAction(
                    label = stringResource(R.string.world_animation_explorer_action_stop),
                    enabled = isConnected,
                    containerColor = cs.surface,
                    contentColor = cs.onSurface,
                    borderColor = cs.outlineVariant,
                    onClick = onStop,
                    modifier = Modifier.testTag("animation_explorer_quick_stop_${row.animationId}"),
                )
            }
        }

        if (expanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimationExplorerPillAction(
                    label = if (row.isPreviewing) {
                        stringResource(R.string.world_animation_explorer_action_preview_stop)
                    } else {
                        stringResource(R.string.world_animation_explorer_action_preview)
                    },
                    enabled = true,
                    containerColor = if (row.isPreviewing) cs.primaryContainer.copy(alpha = 0.2f) else cs.surface,
                    contentColor = if (row.isPreviewing) cs.primary else cs.onSurface,
                    borderColor = if (row.isPreviewing) cs.primary.copy(alpha = 0.35f) else cs.outlineVariant,
                    onClick = onPreview,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("animation_explorer_action_preview_${row.animationId}"),
                )
                AnimationExplorerPillAction(
                    label = stringResource(R.string.world_animation_explorer_action_stop),
                    enabled = isConnected && row.active,
                    containerColor = cs.surface,
                    contentColor = cs.onSurface,
                    borderColor = cs.outlineVariant,
                    onClick = onStop,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("animation_explorer_action_stop_${row.animationId}"),
                )
                AnimationExplorerPillAction(
                    label = stringResource(R.string.world_animation_explorer_action_stop_revoke),
                    enabled = isConnected && row.canRevokeOrBlacklist,
                    containerColor = cs.primaryContainer.copy(alpha = 0.2f),
                    contentColor = cs.primary,
                    borderColor = cs.primary.copy(alpha = 0.35f),
                    onClick = onStopAndRevoke,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("animation_explorer_action_stop_revoke_${row.animationId}"),
                )
                AnimationExplorerPillAction(
                    label = if (row.isBlacklisted) {
                        stringResource(R.string.world_animation_explorer_action_blacklisted)
                    } else {
                        stringResource(R.string.world_animation_explorer_action_blacklist)
                    },
                    enabled = row.canRevokeOrBlacklist && !row.isBlacklisted,
                    containerColor = cs.error.copy(alpha = 0.15f),
                    contentColor = cs.error,
                    borderColor = null,
                    onClick = onBlacklist,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("animation_explorer_action_blacklist_${row.animationId}"),
                )
            }
        }
    }
}

@Composable
private fun AnimationExplorerPillAction(
    label: String,
    enabled: Boolean,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val effectiveContainer = if (enabled) containerColor else containerColor.copy(alpha = 0.45f)
    val effectiveContent = if (enabled) contentColor else contentColor.copy(alpha = 0.42f)
    val effectiveBorder = borderColor?.let {
        BorderStroke(1.dp, if (enabled) it else it.copy(alpha = 0.4f))
    }
    Surface(
        shape = look.buttonShape,
        color = effectiveContainer,
        contentColor = effectiveContent,
        border = effectiveBorder,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(look.buttonShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
