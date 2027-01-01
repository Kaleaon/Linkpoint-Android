package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.core.inventory.BrokenLinkReason
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.LinkMatch
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun LinkManagerSegmentedTabs(
    activeTab: LinkManagerTab,
    findCount: Int?,
    brokenCount: Int,
    onSelectTab: (LinkManagerTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val findLabel = if (findCount != null) {
        stringResource(FeatureInventoryR.string.link_manager_tab_find_count, findCount)
    } else {
        stringResource(ViewerResourceBridge.stringResByName("link_manager_tab_find", "Find Links"))
    }
    val replaceLabel = stringResource(ViewerResourceBridge.stringResByName("link_manager_tab_replace", "Replace"))
    val brokenLabel = if (brokenCount > 0) {
        stringResource(FeatureInventoryR.string.link_manager_tab_broken_count, brokenCount)
    } else {
        stringResource(ViewerResourceBridge.stringResByName("link_manager_tab_broken", "Broken Links"))
    }
    ThemedSegmentedSelector(
        options = listOf(
            ThemedSegmentedOption(
                value = LinkManagerTab.FIND_LINKS,
                label = findLabel,
                testTag = "link_manager_tab_find",
            ),
            ThemedSegmentedOption(
                value = LinkManagerTab.REPLACE,
                label = replaceLabel,
                testTag = "link_manager_tab_replace",
            ),
            ThemedSegmentedOption(
                value = LinkManagerTab.BROKEN_LINKS,
                label = brokenLabel,
                testTag = "link_manager_tab_broken",
            ),
        ),
        selectedValue = activeTab,
        onSelect = onSelectTab,
        compact = true,
        modifier = modifier,
    )
}

@Composable
fun UnloadedFoldersBanner(
    unloadedCount: Int,
    crawlProgress: InventoryCrawlProgress,
    onScanRemaining: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        modifier = modifier.testTag("link_manager_unloaded_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = contentCs.tertiary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (crawlProgress.isCrawling) {
                        stringResource(
                            FeatureInventoryR.string.link_manager_unloaded_crawling,
                            crawlProgress.loadedFolders,
                            crawlProgress.totalFolders,
                        )
                    } else {
                        pluralStringResource(FeatureInventoryR.plurals.link_manager_unloaded_warning, unloadedCount, unloadedCount)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            if (crawlProgress.isCrawling) {
                val fraction = if (crawlProgress.totalFolders > 0) {
                    (crawlProgress.loadedFolders.toFloat() / crawlProgress.totalFolders.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                ThemedLinearTrack(
                    progress = fraction,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                ThemedButton(
                    onClick = onScanRemaining,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("link_manager_scan_remaining"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("link_manager_scan_remaining_folders", "Scan Remaining Folders")))
                }
            }
        }
    }
}

@Composable
fun LinkManagerProgressBanner(
    progress: LinkBulkProgress,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        border = LocalLinkpointLook.current.borderStroke(color = cs.primary),
        modifier = modifier
            .linkpointPoliteStatus()
            .testTag("link_manager_progress_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = pluralStringResource(
                        FeatureInventoryR.plurals.link_manager_progress_running,
                        progress.totalFolders,
                        progress.completedFolders,
                        progress.totalFolders,
                        progress.succeededCount,
                        progress.skippedCount,
                        progress.failedCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                ThemedButton(
                    onClick = onCancel,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("link_manager_cancel_job"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.link_manager_cancel))
                }
            }
            val fraction = if (progress.totalFolders > 0) {
                (progress.completedFolders.toFloat() / progress.totalFolders.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            ThemedLinearTrack(
                progress = fraction,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun LinkManagerResultBanner(
    result: LinkBulkOperationResult,
    modifier: Modifier = Modifier,
    onRetryFailed: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val isError = result.failedCount > 0 || result.cancelled
    var detailsExpanded by rememberSaveable(
        result.succeededCount,
        result.skippedCount,
        result.failedCount,
        result.cancelled,
        result.errors.size,
    ) { mutableStateOf(false) }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = if (isError) {
            cs.themedSubtleContainerTint(ContainerTone.ERROR)
        } else {
            cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.2f)
        },
        border = LocalLinkpointLook.current.borderStroke(color = if (isError) cs.error else cs.primary),
        modifier = modifier.testTag("link_manager_result_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Text(
                text = if (result.cancelled) {
                    pluralStringResource(
                        FeatureInventoryR.plurals.link_manager_status_cancelled,
                        result.succeededCount,
                        result.succeededCount,
                        result.skippedCount,
                        result.failedCount,
                    )
                } else {
                    pluralStringResource(
                        FeatureInventoryR.plurals.link_manager_status_done,
                        result.succeededCount,
                        result.succeededCount,
                        result.skippedCount,
                        result.failedCount,
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurface,
                modifier = Modifier
                    .then(
                        if (isError) {
                            Modifier.linkpointAssertiveAlert()
                        } else {
                            Modifier.linkpointPoliteStatus()
                        },
                    )
                    .testTag("link_manager_result_summary"),
            )

            if (result.errors.isNotEmpty() || onRetryFailed != null) {
                ThemedFlowActionRow(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (result.errors.isNotEmpty()) {
                        ThemedButton(
                            onClick = { detailsExpanded = !detailsExpanded },
                            variant = ThemedButtonVariant.TEXT,
                            stateDescription = stringResource(
                                if (detailsExpanded) ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded") else ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed"),
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .linkpointExpandableState(
                                    expanded = detailsExpanded,
                                    expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")),
                                    collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")),
                                )
                                .testTag("link_manager_result_details_toggle"),
                        ) {
                            Text(
                                text = if (detailsExpanded) {
                                    stringResource(FeatureInventoryR.string.link_manager_hide_error_details)
                                } else {
                                    pluralStringResource(
                                        FeatureInventoryR.plurals.link_manager_show_error_details,
                                        result.errors.size,
                                        result.errors.size,
                                    )
                                },
                            )
                            Spacer(modifier = Modifier.size(LocalLinkpointDensity.current.microSpacing))
                            Icon(
                                imageVector = if (detailsExpanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (onRetryFailed != null) {
                        ThemedButton(
                            onClick = onRetryFailed,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("link_manager_retry_failed"),
                        ) {
                            Text(text = stringResource(ViewerResourceBridge.stringResByName("link_manager_retry_failed", "Retry Failed")))
                        }
                    }
                }
            }

            if (detailsExpanded && result.errors.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {}
                        .testTag("link_manager_result_errors_list"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    result.errors.forEachIndexed { index, error ->
                        val localized = error.formatLocalized()
                        val detail = error.detail?.trim()?.takeIf { it.isNotEmpty() && it != localized }
                        val line = if (detail != null) "$localized ($detail)" else localized
                        Text(
                            text = "• $line",
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.error,
                            modifier = Modifier
                                .semantics(mergeDescendants = true) {}
                                .testTag("link_manager_result_error_$index"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LinkManagerItemCard(
    label: String,
    title: String,
    subtitle: String,
    isFolder: Boolean,
    isBroken: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    cardTestTag: String,
    actionTestTag: String,
    accentIcon: Boolean = false,
    actionEnabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        AdaptiveCompactEntityHeader(
            title = {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
            },
            trailing = {
                ThemedButton(
                    onClick = onAction,
                    enabled = actionEnabled,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(actionTestTag),
                ) {
                    Text(actionLabel)
                }
            },
        )
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(cardTestTag),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(LocalLinkpointLook.current.tileShape)
                        .background(
                            when {
                                isBroken -> contentCs.themedSubtleContainerTint(ContainerTone.ERROR)
                                accentIcon -> contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.2f)
                                else -> contentCs.surfaceContainerHighest
                            },
                        ),
                ) {
                    Icon(
                        imageVector = when {
                            isBroken -> LinkpointIcons.Action.Unlink
                            isFolder -> LinkpointIcons.Inventory.Folder
                            else -> LinkpointIcons.Avatar.Outfit
                        },
                        contentDescription = null,
                        tint = when {
                            isBroken -> contentCs.error
                            accentIcon -> contentCs.primary
                            else -> contentCs.onSurfaceVariant
                        },
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun FindLinkRow(
    match: LinkMatch,
    selected: Boolean,
    enabled: Boolean,
    onToggleSelect: () -> Unit,
    onJump: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val rowPadding = PaddingValues(
        horizontal = LocalLinkpointDensity.current.listSpacing,
        vertical = LocalLinkpointDensity.current.microSpacing,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .testTag("link_manager_find_row_${match.linkItem.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val selectLabel = stringResource(ViewerResourceBridge.stringResByName("settings_parcel_bounds_select_mode", "Select"))
        val checkboxContentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
            action = selectLabel,
            entity = match.linkItem.name,
            fallbackEntity = match.folderBreadcrumb,
        )
        AdaptiveContentActionRow(
            modifier = Modifier.defaultMinSize(minHeight = 56.dp),
            contentPadding = rowPadding,
            horizontalSpacing = listSpacing,
            content = {
                ThemedCheckbox(
                    checked = selected,
                    onCheckedChange = { onToggleSelect() },
                    enabled = enabled && match.isMutableInBulk,
                    modifier = Modifier
                        .semantics { contentDescription = checkboxContentDescription }
                        .testTag("link_manager_find_cb_${match.linkItem.id}"),
                )
                Spacer(modifier = Modifier.width(listSpacing))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = match.linkItem.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            match.isInCurrentOutfit -> "${match.folderBreadcrumb} · ${stringResource(FeatureInventoryR.string.link_manager_protected_cof)}"
                            match.isInLibrary -> "${match.folderBreadcrumb} · ${stringResource(FeatureInventoryR.string.link_manager_protected_library)}"
                            else -> match.folderBreadcrumb
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            actions = {
                ThemedButton(
                    onClick = onJump,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("link_manager_jump_${match.linkItem.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.OpenExternal,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.size(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureInventoryR.string.link_manager_jump))
                }
            },
        )
    }
}

@Composable
fun ReplaceAffectedRow(
    match: LinkMatch,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    preservesLayerOrder: Boolean = match.preservesWearableLayerOrder,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .themedAudioToggleable(
                drawBorder = false,
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = { onToggle() },
            )
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
            .testTag("link_manager_replace_row_${match.linkItem.id}"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedCheckbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            modifier = Modifier.testTag("link_manager_replace_cb_${match.linkItem.id}"),
        )
        Column(modifier = Modifier.weight(1f).themedEnabledState(enabled)) {
            Text(
                text = match.parentFolderName,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (preservesLayerOrder) {
                    stringResource(FeatureInventoryR.string.link_manager_preserves_layer_order, match.folderBreadcrumb)
                } else {
                    match.folderBreadcrumb
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun BrokenLinkRow(
    entry: BrokenLinkEntry,
    selected: Boolean,
    enabled: Boolean,
    onToggleSelect: () -> Unit,
    onReplaceSource: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val reasonLabel = when (entry.reason) {
        BrokenLinkReason.NULL_OR_ZERO_TARGET -> stringResource(FeatureInventoryR.string.link_manager_broken_reason_null)
        BrokenLinkReason.SELF_OR_CYCLE -> stringResource(FeatureInventoryR.string.link_manager_broken_reason_cycle)
        BrokenLinkReason.TARGET_MISSING -> stringResource(FeatureInventoryR.string.link_manager_broken_reason_missing)
    }
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val rowPadding = PaddingValues(
        horizontal = LocalLinkpointDensity.current.listSpacing,
        vertical = LocalLinkpointDensity.current.microSpacing,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .testTag("link_manager_broken_row_${entry.linkItem.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val selectLabel = stringResource(ViewerResourceBridge.stringResByName("settings_parcel_bounds_select_mode", "Select"))
        val checkboxContentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
            action = selectLabel,
            entity = entry.linkItem.name,
            fallbackEntity = entry.folderBreadcrumb,
        )
        if (!entry.isFolderLink) {
            AdaptiveContentActionRow(
                modifier = Modifier.defaultMinSize(minHeight = 56.dp),
                contentPadding = rowPadding,
                horizontalSpacing = listSpacing,
                content = {
                    ThemedCheckbox(
                        checked = selected,
                        onCheckedChange = { onToggleSelect() },
                        enabled = enabled && entry.isDeletableInBulk,
                        modifier = Modifier
                            .semantics { contentDescription = checkboxContentDescription }
                            .testTag("link_manager_broken_cb_${entry.linkItem.id}"),
                    )
                    Spacer(modifier = Modifier.width(listSpacing))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.linkItem.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (entry.isInCurrentOutfit) {
                                "$reasonLabel · ${stringResource(FeatureInventoryR.string.link_manager_protected_cof)}"
                            } else {
                                reasonLabel
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    ThemedButton(
                        onClick = onReplaceSource,
                        enabled = enabled,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("link_manager_replace_source_${entry.linkItem.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.SwapHorizontal,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(FeatureInventoryR.string.link_manager_replace_source))
                    }
                },
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(rowPadding),
                horizontalArrangement = Arrangement.spacedBy(listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedCheckbox(
                    checked = selected,
                    onCheckedChange = { onToggleSelect() },
                    enabled = enabled && entry.isDeletableInBulk,
                    modifier = Modifier
                        .semantics { contentDescription = checkboxContentDescription }
                        .testTag("link_manager_broken_cb_${entry.linkItem.id}"),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.linkItem.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (entry.isInCurrentOutfit) {
                            "$reasonLabel · ${stringResource(FeatureInventoryR.string.link_manager_protected_cof)}"
                        } else {
                            reasonLabel
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun StickySheetFooter(
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
        ) {
            content()
        }
    }
}

@Composable
fun EmptyStateNote(text: String) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = contentCs.onSurfaceVariant,
            modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
        )
    }
}
