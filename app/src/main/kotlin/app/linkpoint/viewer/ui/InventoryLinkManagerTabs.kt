package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.LinkMatch
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.calibrateThemedButtonColors
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.UUID

@Composable
internal fun ColumnScope.LinkManagerReplaceTab(
    columnCount: Int,
    inv: InventoryState,
    source: LinkManagerSource?,
    replacementItem: InventoryItem?,
    deleteLinksOnly: Boolean,
    linkMatches: List<LinkMatch>,
    selectedReplaceLinkIds: Set<UUID>,
    isRunning: Boolean,
    onPickSource: () -> Unit,
    onPickReplacement: () -> Unit,
    onDeleteLinksOnlyChange: (Boolean) -> Unit,
    onToggleLinkSelection: (UUID, Boolean) -> Unit,
    onRequestDelete: (List<InventoryItem>) -> Unit,
    onLaunchReplace: (List<InventoryItem>, InventoryItem) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val mutableMatches = remember(linkMatches) { linkMatches.filter { it.isMutableInBulk } }
    val protectedCount = linkMatches.size - mutableMatches.size
    val selectedReplaceLinks = remember(mutableMatches, selectedReplaceLinkIds) {
        mutableMatches.filter { it.linkItem.id in selectedReplaceLinkIds }.map { it.linkItem }
    }
    val isFolderReplaceBlocked = source?.isFolder == true ||
        (selectedReplaceLinks.isNotEmpty() && selectedReplaceLinks.all { it.assetType == InventoryActionLogic.ASSET_LINK_FOLDER })
    val validReplacement = replacementItem?.takeIf { inv.canCreateLinkTo(it) && it.id != source?.targetId }
    val canExecute = !isRunning &&
        source != null &&
        selectedReplaceLinks.isNotEmpty() &&
        (deleteLinksOnly || (!isFolderReplaceBlocked && validReplacement != null))

    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val renderUnifiedNonLazy = unifiedScroll && mutableMatches.size <= LINK_MANAGER_UNIFIED_NON_LAZY_LIMIT
    val renderReplaceSourceCard: @Composable () -> Unit = {
        LinkManagerItemCard(
            label = stringResource(R.string.link_manager_source_item),
            title = source?.displayName ?: stringResource(R.string.link_manager_choose_source),
            subtitle = source?.let { src ->
                if (src.isBrokenSource) {
                    pluralStringResource(R.plurals.link_manager_source_broken_summary, mutableMatches.size, mutableMatches.size)
                } else {
                    pluralStringResource(R.plurals.link_manager_source_summary, mutableMatches.size, src.folderBreadcrumb, mutableMatches.size)
                }
            } ?: stringResource(R.string.link_manager_empty_find_no_source),
            isFolder = source?.isFolder == true,
            isBroken = source?.isBrokenSource == true,
            actionLabel = stringResource(R.string.link_manager_change),
            onAction = { if (!isRunning) onPickSource() },
            cardTestTag = "link_manager_source_card",
            actionTestTag = "link_manager_change_source",
        )
    }
    val renderReplaceTargetCard: @Composable () -> Unit = {
        val replacementBreadcrumb = replacementItem?.let {
            InventoryLinkScanner.folderBreadcrumb(inv, it.parentId)
        }
        val replacementDisabled = deleteLinksOnly || isFolderReplaceBlocked
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .themedEnabledState(!replacementDisabled),
        ) {
            LinkManagerItemCard(
                label = stringResource(R.string.link_manager_replacement_item),
                title = replacementItem?.name ?: stringResource(R.string.link_manager_choose_replacement),
                subtitle = replacementBreadcrumb
                    ?: stringResource(R.string.link_manager_choose_replacement_subtitle),
                isFolder = false,
                isBroken = false,
                accentIcon = replacementItem != null,
                actionLabel = stringResource(R.string.link_manager_change),
                actionEnabled = !replacementDisabled && !isRunning,
                onAction = { if (!replacementDisabled && !isRunning) onPickReplacement() },
                cardTestTag = "link_manager_replacement_card",
                actionTestTag = "link_manager_change_replacement",
            )
        }
    }
    val renderFolderReplaceNote: @Composable () -> Unit = {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerHigh,
            border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .testTag("link_manager_folder_replace_note"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Info,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.link_manager_folder_links_replace_blocked_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
    val renderDeleteOnlyToggle: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .audioToggleable(
                        value = deleteLinksOnly,
                        enabled = !isRunning,
                        role = Role.Switch,
                        onValueChange = { onDeleteLinksOnlyChange(it) },
                    )
                    .padding(vertical = LocalLinkpointDensity.current.rowVerticalPadding)
                    .testTag("link_manager_delete_only_row"),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.link_manager_delete_links_only),
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.link_manager_delete_links_only_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                ThemedSwitch(
                    checked = deleteLinksOnly,
                    onCheckedChange = null,
                    enabled = !isRunning,
                    modifier = Modifier.testTag("link_manager_delete_only_switch"),
                )
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        }
    }
    val renderAffectedHeader: @Composable () -> Unit = {
        Text(
            text = stringResource(R.string.link_manager_affected_folders, mutableMatches.size),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.linkpointHeading(),
        )
    }
    val renderAffectedBody: @Composable () -> Unit = {
        if (mutableMatches.isEmpty()) {
            EmptyStateNote(text = stringResource(R.string.link_manager_empty_replace))
        } else {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val rowChunks = mutableMatches.chunked(columnCount)
                    rowChunks.forEachIndexed { rowIndex, rowMatches ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            rowMatches.forEach { match ->
                                val checked = match.linkItem.id in selectedReplaceLinkIds
                                ReplaceAffectedRow(
                                    match = match,
                                    checked = checked,
                                    enabled = !isRunning,
                                    onToggle = { onToggleLinkSelection(match.linkItem.id, checked) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (rowMatches.size < columnCount) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                        if (rowIndex < rowChunks.lastIndex) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                    }
                }
            }
        }
    }
    val renderCofNote: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.Info,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = if (protectedCount > 0) {
                    pluralStringResource(R.plurals.link_manager_cof_skipped_note_with_count, protectedCount, protectedCount)
                } else {
                    stringResource(R.string.link_manager_cof_skipped_note)
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }

    if (renderUnifiedNonLazy) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .testTag("link_manager_replace_list"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            renderReplaceSourceCard()
            renderReplaceTargetCard()
            if (isFolderReplaceBlocked) {
                renderFolderReplaceNote()
            }
            renderDeleteOnlyToggle()
            renderAffectedHeader()
            renderAffectedBody()
            renderCofNote()
            Spacer(modifier = Modifier.height(LocalLinkpointDensity.current.listSpacing))
        }
    } else {
        LazyColumn(
            modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f, fill = false))
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .testTag("link_manager_replace_list"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            item(key = "replace_source_card") { renderReplaceSourceCard() }
            item(key = "replace_target_card") { renderReplaceTargetCard() }
            if (isFolderReplaceBlocked) {
                item(key = "replace_folder_links_note") { renderFolderReplaceNote() }
            }
            item(key = "replace_delete_only_toggle") { renderDeleteOnlyToggle() }
            item(key = "replace_affected_header") { renderAffectedHeader() }
            item(key = "replace_affected_list") { renderAffectedBody() }
            item(key = "replace_cof_note") { renderCofNote() }
            item(key = "replace_bottom_spacer") {
                Spacer(modifier = Modifier.height(LocalLinkpointDensity.current.listSpacing))
            }
        }
    }

    // Sticky Primary Action Footer
    StickySheetFooter {
        val count = selectedReplaceLinks.size
        val look = LocalLinkpointLook.current
        val buttonColors = calibrateThemedButtonColors(
            colors = if (deleteLinksOnly) {
                ButtonDefaults.buttonColors(
                    containerColor = cs.error,
                    contentColor = cs.onError,
                )
            } else {
                ButtonDefaults.buttonColors(
                    containerColor = cs.primaryContainer,
                    contentColor = cs.onPrimaryContainer,
                )
            },
            variant = ThemedButtonVariant.PRIMARY,
            look = look,
            colorScheme = cs,
        )
        val label = if (deleteLinksOnly) {
            pluralStringResource(R.plurals.link_manager_delete_cta, count, count)
        } else {
            pluralStringResource(R.plurals.link_manager_replace_cta, count, count)
        }
        ThemedButton(
            onClick = {
                if (deleteLinksOnly) {
                    onRequestDelete(selectedReplaceLinks)
                } else if (!isFolderReplaceBlocked && validReplacement != null) {
                    onLaunchReplace(selectedReplaceLinks, validReplacement)
                }
            },
            enabled = canExecute,
            colors = buttonColors,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("link_manager_primary_cta"),
        ) {
            Text(text = label, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun ColumnScope.LinkManagerBrokenLinksTab(
    columnCount: Int,
    brokenLinks: List<BrokenLinkEntry>,
    brokenScope: BrokenLinkScope,
    selectedBrokenLinkIds: Set<UUID>,
    isCrawlComplete: Boolean,
    isRunning: Boolean,
    onBrokenScopeChange: (BrokenLinkScope) -> Unit,
    onToggleBrokenSelection: (UUID, Boolean) -> Unit,
    onReplaceSource: (InventoryItem) -> Unit,
    onRequestDelete: (List<InventoryItem>) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val groupedBroken = remember(brokenLinks) {
        brokenLinks.groupBy { it.folderBreadcrumb }
    }
    val selectedBrokenLinks = remember(brokenLinks, selectedBrokenLinkIds) {
        brokenLinks.filter { it.isDeletableInBulk && it.linkItem.id in selectedBrokenLinkIds }
            .map { it.linkItem }
    }

    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val renderUnifiedNonLazy = unifiedScroll && brokenLinks.size <= LINK_MANAGER_UNIFIED_NON_LAZY_LIMIT
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = false)),
    ) {
        // Scope filter chips: My Outfits vs All Inventory
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .padding(bottom = LocalLinkpointDensity.current.rowVerticalPadding)
                .selectableGroup(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) {
            ThemedChip(
                selected = brokenScope == BrokenLinkScope.MY_OUTFITS,
                onClick = { onBrokenScopeChange(BrokenLinkScope.MY_OUTFITS) },
                label = { Text(stringResource(R.string.link_manager_scope_my_outfits)) },
                modifier = Modifier.testTag("link_manager_scope_my_outfits"),
            )
            ThemedChip(
                selected = brokenScope == BrokenLinkScope.ALL_INVENTORY,
                onClick = { onBrokenScopeChange(BrokenLinkScope.ALL_INVENTORY) },
                label = { Text(stringResource(R.string.link_manager_scope_all_inventory)) },
                modifier = Modifier.testTag("link_manager_scope_all_inventory"),
            )
        }

        val renderBrokenEmpty: @Composable () -> Unit = {
            EmptyStateNote(
                text = if (!isCrawlComplete) {
                    stringResource(R.string.link_manager_empty_broken_partial)
                } else {
                    stringResource(R.string.link_manager_empty_broken)
                },
            )
        }
        val renderBrokenSingleRow: @Composable (BrokenLinkEntry) -> Unit = { entry ->
            val checked = entry.linkItem.id in selectedBrokenLinkIds
            BrokenLinkRow(
                entry = entry,
                selected = checked,
                enabled = !isRunning,
                onToggleSelect = {
                    if (entry.isDeletableInBulk) {
                        onToggleBrokenSelection(entry.linkItem.id, checked)
                    }
                },
                onReplaceSource = { onReplaceSource(entry.linkItem) },
            )
        }
        val renderBrokenChunkedRow: @Composable (List<BrokenLinkEntry>) -> Unit = { rowEntries ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(
                    LocalLinkpointLook.current.densityTokens.listSpacing,
                ),
            ) {
                rowEntries.forEach { entry ->
                    val checked = entry.linkItem.id in selectedBrokenLinkIds
                    BrokenLinkRow(
                        entry = entry,
                        selected = checked,
                        enabled = !isRunning,
                        onToggleSelect = {
                            if (entry.isDeletableInBulk) {
                                onToggleBrokenSelection(entry.linkItem.id, checked)
                            }
                        },
                        onReplaceSource = { onReplaceSource(entry.linkItem) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowEntries.size < columnCount) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
        if (renderUnifiedNonLazy) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (brokenLinks.isEmpty()) {
                    renderBrokenEmpty()
                } else {
                    groupedBroken.forEach { (breadcrumb, entries) ->
                        key("broken_group_$breadcrumb") {
                            Text(
                                text = breadcrumb,
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(top = LocalLinkpointDensity.current.microSpacing, bottom = 2.dp)
                                    .linkpointHeading(),
                            )
                        }
                        if (columnCount == 1) {
                            entries.forEach { entry ->
                                key(entry.linkItem.id) {
                                    renderBrokenSingleRow(entry)
                                }
                            }
                        } else {
                            entries.chunked(columnCount).forEach { rowEntries ->
                                key(rowEntries.first().linkItem.id) {
                                    renderBrokenChunkedRow(rowEntries)
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(LocalLinkpointDensity.current.itemSpacing))
            }
        } else {
            LazyColumn(
                modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f, fill = false))
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (brokenLinks.isEmpty()) {
                    item(key = "broken_empty") { renderBrokenEmpty() }
                } else {
                    groupedBroken.forEach { (breadcrumb, entries) ->
                        item(key = "broken_group_$breadcrumb") {
                            Text(
                                text = breadcrumb,
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(top = LocalLinkpointDensity.current.microSpacing, bottom = 2.dp)
                                    .linkpointHeading(),
                            )
                        }
                        if (columnCount == 1) {
                            items(items = entries, key = { it.linkItem.id }) { entry ->
                                renderBrokenSingleRow(entry)
                            }
                        } else {
                            items(
                                items = entries.chunked(columnCount),
                                key = { it.first().linkItem.id },
                            ) { rowEntries ->
                                renderBrokenChunkedRow(rowEntries)
                            }
                        }
                    }
                }
                item(key = "broken_bottom_spacer") { Spacer(modifier = Modifier.height(LocalLinkpointDensity.current.itemSpacing)) }
            }
        }
    }

    StickySheetFooter {
        ThemedButton(
            onClick = { onRequestDelete(selectedBrokenLinks) },
            enabled = !isRunning && selectedBrokenLinks.isNotEmpty(),
            colors = ButtonDefaults.buttonColors(
                containerColor = cs.error,
                contentColor = cs.onError,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("link_manager_broken_delete_cta"),
        ) {
            Text(
                text = stringResource(R.string.link_manager_delete_selected_cta, selectedBrokenLinks.size),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
